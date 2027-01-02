package com.jiakao.ydt.billing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.billing.dto.InstallmentPhaseConfig;
import com.jiakao.ydt.billing.dto.TrainingPackageSaveRequest;
import com.jiakao.ydt.billing.dto.TrainingPackageVO;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OnboardingAuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 驾校班型套餐管理与分期计算服务（包 3 §4.1）。
 */
@Service
@RequiredArgsConstructor
public class TrainingPackageService {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_INACTIVE = "INACTIVE";
    public static final int MIN_INSTALLMENT_PHASES = 2;
    public static final int MAX_INSTALLMENT_PHASES = 6;

    private static final Set<String> ALLOWED_MODES = Set.of("STANDARD", "VIP", "EXPRESS", "NIGHT");
    private static final Set<String> ALLOWED_STATUSES = Set.of(STATUS_ACTIVE, STATUS_INACTIVE);

    private final BizTrainingPackageMapper packageMapper;
    private final SysSchoolMapper schoolMapper;
    private final BizAgreementTemplateMapper agreementTemplateMapper;
    private final ObjectMapper objectMapper;

    public List<TrainingPackageVO> listPublic(Long schoolId, String licenseType) {
        Map<Long, SysSchool> approvedSchools = loadApprovedEnabledSchools(schoolId);
        if (approvedSchools.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapper<BizTrainingPackage> query = new LambdaQueryWrapper<BizTrainingPackage>()
                .eq(BizTrainingPackage::getDeleted, 0)
                .eq(BizTrainingPackage::getStatus, STATUS_ACTIVE)
                .in(BizTrainingPackage::getSchoolId, approvedSchools.keySet())
                .orderByAsc(BizTrainingPackage::getSortOrder)
                .orderByAsc(BizTrainingPackage::getId);
        if (licenseType != null && !licenseType.isBlank()) {
            query.eq(BizTrainingPackage::getLicenseType, normalizeLicenseType(licenseType));
        }
        List<BizTrainingPackage> list = packageMapper.selectList(query);
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        return list.stream()
                .map(pkg -> toVO(pkg, approvedSchools.get(pkg.getSchoolId())))
                .collect(Collectors.toList());
    }

    public TrainingPackageVO getPublicDetail(Long id) {
        if (id == null) {
            throw new BusinessException(400, "班型ID不能为空");
        }
        BizTrainingPackage pkg = packageMapper.selectById(id);
        if (pkg == null || Integer.valueOf(1).equals(pkg.getDeleted()) || !STATUS_ACTIVE.equals(pkg.getStatus())) {
            throw new BusinessException(404, "班型套餐不存在或已下架");
        }
        SysSchool school = schoolMapper.selectById(pkg.getSchoolId());
        if (!isSchoolApprovedAndEnabled(school)) {
            throw new BusinessException(404, "所属驾校未启用或未通过审核");
        }
        return toVO(pkg, school);
    }

    public List<TrainingPackageVO> listForActor(SecurityUser actor, Long schoolId, String licenseType, String status) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        String role = actor.getRoleCode();
        if (Roles.STUDENT.equals(role)) {
            return listPublic(schoolId, licenseType);
        }
        if (!Roles.ADMIN.equals(role) && !Roles.SCHOOL.equals(role)) {
            throw new BusinessException(403, "无权访问班型套餐列表");
        }
        LambdaQueryWrapper<BizTrainingPackage> query = new LambdaQueryWrapper<BizTrainingPackage>()
                .eq(BizTrainingPackage::getDeleted, 0)
                .orderByAsc(BizTrainingPackage::getSortOrder)
                .orderByAsc(BizTrainingPackage::getId);

        if (Roles.SCHOOL.equals(role)) {
            Long ownSchoolId = resolveSchoolIdForActor(actor);
            query.eq(BizTrainingPackage::getSchoolId, ownSchoolId);
        } else if (schoolId != null) {
            query.eq(BizTrainingPackage::getSchoolId, schoolId);
        }

        if (licenseType != null && !licenseType.isBlank()) {
            query.eq(BizTrainingPackage::getLicenseType, normalizeLicenseType(licenseType));
        }
        if (status != null && !status.isBlank()) {
            query.eq(BizTrainingPackage::getStatus, normalizeStatus(status));
        }

        List<BizTrainingPackage> rows = packageMapper.selectList(query);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<Long, SysSchool> schoolMap = loadSchoolsByIds(rows.stream()
                .map(BizTrainingPackage::getSchoolId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return rows.stream()
                .map(pkg -> toVO(pkg, schoolMap.get(pkg.getSchoolId())))
                .collect(Collectors.toList());
    }

    @Transactional(rollbackFor = Exception.class)
    public TrainingPackageVO createPackage(SecurityUser actor, TrainingPackageSaveRequest req) {
        Long targetSchoolId = resolveTargetSchoolForWrite(actor, req.getSchoolId());
        SysSchool school = schoolMapper.selectById(targetSchoolId);
        if (school == null) {
            throw new BusinessException(404, "所属驾校不存在");
        }

        String packageCode = normalizePackageCode(req.getPackageCode());
        long duplicateCount = packageMapper.selectCount(new LambdaQueryWrapper<BizTrainingPackage>()
                .eq(BizTrainingPackage::getSchoolId, targetSchoolId)
                .eq(BizTrainingPackage::getPackageCode, packageCode));
        if (duplicateCount > 0) {
            throw new BusinessException(400, "该驾校下已存在相同班型编码: " + packageCode);
        }

        BizTrainingPackage pkg = new BizTrainingPackage();
        pkg.setSchoolId(targetSchoolId);
        pkg.setPackageCode(packageCode);
        applyAndValidateFields(pkg, req, targetSchoolId);
        pkg.setDeleted(0);

        packageMapper.insert(pkg);
        return toVO(pkg, school);
    }

    @Transactional(rollbackFor = Exception.class)
    public TrainingPackageVO updatePackage(SecurityUser actor, Long id, TrainingPackageSaveRequest req) {
        if (id == null) {
            throw new BusinessException(400, "班型ID不能为空");
        }
        BizTrainingPackage pkg = packageMapper.selectById(id);
        if (pkg == null || Integer.valueOf(1).equals(pkg.getDeleted())) {
            throw new BusinessException(404, "班型套餐不存在");
        }
        verifySchoolOwnershipForWrite(actor, pkg.getSchoolId());

        String packageCode = normalizePackageCode(req.getPackageCode());
        long duplicateCount = packageMapper.selectCount(new LambdaQueryWrapper<BizTrainingPackage>()
                .eq(BizTrainingPackage::getSchoolId, pkg.getSchoolId())
                .eq(BizTrainingPackage::getPackageCode, packageCode)
                .ne(BizTrainingPackage::getId, id));
        if (duplicateCount > 0) {
            throw new BusinessException(400, "该驾校下已存在相同班型编码: " + packageCode);
        }

        pkg.setPackageCode(packageCode);
        applyAndValidateFields(pkg, req, pkg.getSchoolId());
        packageMapper.updateById(pkg);

        SysSchool school = schoolMapper.selectById(pkg.getSchoolId());
        return toVO(pkg, school);
    }

    @Transactional(rollbackFor = Exception.class)
    public TrainingPackageVO updatePackageStatus(SecurityUser actor, Long id, String status) {
        if (id == null) {
            throw new BusinessException(400, "班型ID不能为空");
        }
        BizTrainingPackage pkg = packageMapper.selectById(id);
        if (pkg == null || Integer.valueOf(1).equals(pkg.getDeleted())) {
            throw new BusinessException(404, "班型套餐不存在");
        }
        verifySchoolOwnershipForWrite(actor, pkg.getSchoolId());

        String normalizedStatus = normalizeStatus(status);
        pkg.setStatus(normalizedStatus);
        packageMapper.updateById(pkg);

        SysSchool school = schoolMapper.selectById(pkg.getSchoolId());
        return toVO(pkg, school);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deletePackage(SecurityUser actor, Long id) {
        if (id == null) {
            throw new BusinessException(400, "班型ID不能为空");
        }
        BizTrainingPackage pkg = packageMapper.selectById(id);
        if (pkg == null || Integer.valueOf(1).equals(pkg.getDeleted())) {
            throw new BusinessException(404, "班型套餐不存在");
        }
        verifySchoolOwnershipForWrite(actor, pkg.getSchoolId());

        pkg.setDeleted(1);
        pkg.setStatus(STATUS_INACTIVE);
        packageMapper.updateById(pkg);
    }

    /**
     * 校验并规范化分期计划；要求 {@code 2..6} 期、{@code phaseNo} 为 {@code 1..N} 连续整数、
     * 每期 {@code ratio > 0} 且精确求和为 {@code 1.0000}、{@code dueDays >= 0} 单调非降。
     */
    public List<InstallmentPhaseConfig> validateInstallmentPlan(List<InstallmentPhaseConfig> phases, BigDecimal totalPrice) {
        if (phases == null || phases.size() < MIN_INSTALLMENT_PHASES || phases.size() > MAX_INSTALLMENT_PHASES) {
            throw new BusinessException(400, "分期计划需包含 2 至 6 期配置");
        }
        List<InstallmentPhaseConfig> normalized = new ArrayList<>(phases.size());
        BigDecimal ratioSum = BigDecimal.ZERO;
        int prevDueDays = -1;

        for (int i = 0; i < phases.size(); i++) {
            InstallmentPhaseConfig phase = phases.get(i);
            if (phase == null) {
                throw new BusinessException(400, "分期计划存在空期次配置");
            }
            int expectedPhaseNo = i + 1;
            if (phase.getPhaseNo() == null || phase.getPhaseNo() != expectedPhaseNo) {
                throw new BusinessException(400, "分期期次编号必须从 1 开始连续递增（期望第 " + expectedPhaseNo + " 期）");
            }
            if (phase.getTitle() == null || phase.getTitle().isBlank()) {
                throw new BusinessException(400, "第 " + expectedPhaseNo + " 期名称不能为空");
            }
            if (phase.getRatio() == null || phase.getRatio().compareTo(BigDecimal.ZERO) <= 0
                    || phase.getRatio().compareTo(BigDecimal.ONE) >= 0) {
                throw new BusinessException(400, "第 " + expectedPhaseNo + " 期比例必须大于 0 且小于 1");
            }
            if (phase.getRatio().scale() > 4) {
                throw new BusinessException(400, "第 " + expectedPhaseNo + " 期比例最多保留 4 位小数");
            }
            if (phase.getDueDays() == null || phase.getDueDays() < 0) {
                throw new BusinessException(400, "第 " + expectedPhaseNo + " 期缴费天数不能为负数");
            }
            if (phase.getDueDays() < prevDueDays) {
                throw new BusinessException(400, "分期建议缴费天数必须单调递增");
            }
            prevDueDays = phase.getDueDays();
            ratioSum = ratioSum.add(phase.getRatio());

            normalized.add(new InstallmentPhaseConfig(
                    expectedPhaseNo,
                    phase.getTitle().trim(),
                    phase.getRatio().stripTrailingZeros().scale() < 0
                            ? phase.getRatio().setScale(2, RoundingMode.UNNECESSARY)
                            : phase.getRatio(),
                    phase.getDueDays()));
        }

        if (ratioSum.compareTo(BigDecimal.ONE) != 0) {
            throw new BusinessException(400, "分期比例之和必须精确等于 1.00（当前为 " + ratioSum.toPlainString() + "）");
        }

        if (totalPrice != null) {
            computeInstallmentAmounts(totalPrice, normalized);
        }
        return normalized;
    }

    /**
     * 按分期计划拆分各期应付金额：前 {@code N-1} 期 {@link RoundingMode#DOWN} 截断至分，
     * 最后一期吸收余差 {@code totalAmount - sum(1..N-1)}，保证分期总额与总价 1 分不差。
     */
    public List<BigDecimal> computeInstallmentAmounts(BigDecimal totalAmount, List<InstallmentPhaseConfig> phases) {
        if (totalAmount == null || totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(400, "订单总金额必须大于 0");
        }
        if (phases == null || phases.size() < MIN_INSTALLMENT_PHASES) {
            throw new BusinessException(400, "分期计划至少包含 2 期");
        }
        BigDecimal normalizedTotal = totalAmount.setScale(2, RoundingMode.HALF_UP);
        List<BigDecimal> amounts = new ArrayList<>(phases.size());
        BigDecimal prefixSum = BigDecimal.ZERO;

        for (int i = 0; i < phases.size(); i++) {
            BigDecimal phaseAmount;
            if (i < phases.size() - 1) {
                phaseAmount = normalizedTotal.multiply(phases.get(i).getRatio()).setScale(2, RoundingMode.DOWN);
                prefixSum = prefixSum.add(phaseAmount);
            } else {
                phaseAmount = normalizedTotal.subtract(prefixSum).setScale(2, RoundingMode.HALF_UP);
            }
            if (phaseAmount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(400, "第 " + (i + 1) + " 期拆算金额必须大于 0 元");
            }
            amounts.add(phaseAmount);
        }
        return amounts;
    }

    public List<InstallmentPhaseConfig> parseInstallmentPlan(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<InstallmentPhaseConfig> list = objectMapper.readValue(
                    json, new TypeReference<List<InstallmentPhaseConfig>>() {});
            return list == null ? List.of() : list;
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    public List<String> parseFeatures(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return list == null ? List.of() : list;
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    public Long resolveSchoolIdForActor(SecurityUser actor) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (actor.getSchoolId() != null) {
            return actor.getSchoolId();
        }
        SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                .eq(SysSchool::getUserId, actor.getId())
                .last("LIMIT 1"));
        if (school == null) {
            throw new BusinessException(403, "当前账号未绑定驾校");
        }
        return school.getId();
    }

    public static boolean isSchoolApprovedAndEnabled(SysSchool school) {
        if (school == null || !Integer.valueOf(1).equals(school.getStatus())) {
            return false;
        }
        String audit = school.getAuditStatus();
        return audit == null || audit.isBlank()
                || OnboardingAuditService.STATUS_APPROVED.equalsIgnoreCase(audit.trim());
    }

    private void applyAndValidateFields(BizTrainingPackage pkg, TrainingPackageSaveRequest req, Long schoolId) {
        if (req.getName() == null || req.getName().isBlank()) {
            throw new BusinessException(400, "班型名称不能为空");
        }
        if (req.getPrice() == null || req.getPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(400, "班型价格必须大于 0");
        }
        BigDecimal price = req.getPrice().setScale(2, RoundingMode.HALF_UP);
        BigDecimal originalPrice = null;
        if (req.getOriginalPrice() != null) {
            if (req.getOriginalPrice().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(400, "划线原价必须大于 0");
            }
            originalPrice = req.getOriginalPrice().setScale(2, RoundingMode.HALF_UP);
            if (originalPrice.compareTo(price) < 0) {
                throw new BusinessException(400, "划线原价不能低于班型现价");
            }
        }
        BigDecimal includedHours = null;
        if (req.getIncludedHours() != null) {
            if (req.getIncludedHours().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException(400, "包含学时不能为负数");
            }
            includedHours = req.getIncludedHours().setScale(1, RoundingMode.HALF_UP);
        }

        if (req.getAgreementTemplateId() != null) {
            BizAgreementTemplate tpl = agreementTemplateMapper.selectById(req.getAgreementTemplateId());
            if (tpl == null) {
                throw new BusinessException(400, "指定的电子培训协议模板不存在");
            }
            if (!Objects.equals(tpl.getSchoolId(), 0L) && !Objects.equals(tpl.getSchoolId(), schoolId)) {
                throw new BusinessException(403, "无权绑定其他驾校的电子培训协议模板");
            }
        }

        int allowInstallment = Integer.valueOf(1).equals(req.getAllowInstallment()) ? 1 : 0;
        String installmentPlanJson = null;
        if (allowInstallment == 1) {
            List<InstallmentPhaseConfig> phases = resolveInstallmentInput(req);
            List<InstallmentPhaseConfig> validated = validateInstallmentPlan(phases, price);
            installmentPlanJson = writeJson(validated);
        }

        List<String> features = resolveFeaturesInput(req);
        String featuresJson = features.isEmpty() ? null : writeJson(features);

        pkg.setName(req.getName().trim());
        pkg.setLicenseType(normalizeLicenseType(req.getLicenseType()));
        pkg.setTrainingMode(normalizeTrainingMode(req.getTrainingMode()));
        pkg.setPrice(price);
        pkg.setOriginalPrice(originalPrice);
        pkg.setAllowInstallment(allowInstallment);
        pkg.setInstallmentPlanJson(installmentPlanJson);
        pkg.setIncludedHours(includedHours);
        pkg.setFeaturesJson(featuresJson);
        pkg.setDescription(req.getDescription() == null ? null : req.getDescription().trim());
        pkg.setAgreementTemplateId(req.getAgreementTemplateId());
        int insuranceOptional = req.getInsuranceOptional() == null ? 1 : (Integer.valueOf(1).equals(req.getInsuranceOptional()) ? 1 : 0);
        int insurancePremiumCents = req.getInsurancePremiumCents() == null ? 9900 : req.getInsurancePremiumCents();
        int insuranceCoverageCents = req.getInsuranceCoverageCents() == null ? 50000 : req.getInsuranceCoverageCents();
        if (insurancePremiumCents < 0 || insurancePremiumCents > 500000) {
            throw new BusinessException(400, "考试险保费范围必须在 0 至 5000 元之间");
        }
        if (insuranceCoverageCents < 0 || insuranceCoverageCents > 5000000) {
            throw new BusinessException(400, "考试险保额范围必须在 0 至 50000 元之间");
        }
        pkg.setInsuranceOptional(insuranceOptional);
        pkg.setInsurancePremiumCents(insurancePremiumCents);
        pkg.setInsuranceCoverageCents(insuranceCoverageCents);
        pkg.setSortOrder(req.getSortOrder() == null ? 0 : req.getSortOrder());
        pkg.setStatus(normalizeStatus(req.getStatus()));
    }

    private List<InstallmentPhaseConfig> resolveInstallmentInput(TrainingPackageSaveRequest req) {
        if (req.getInstallmentPlan() != null && !req.getInstallmentPlan().isEmpty()) {
            return req.getInstallmentPlan();
        }
        if (req.getInstallmentPlanJson() != null && !req.getInstallmentPlanJson().isBlank()) {
            try {
                return objectMapper.readValue(
                        req.getInstallmentPlanJson(), new TypeReference<List<InstallmentPhaseConfig>>() {});
            } catch (JsonProcessingException ex) {
                throw new BusinessException(400, "分期计划 JSON 格式无效");
            }
        }
        throw new BusinessException(400, "开启分期后必须配置分期计划");
    }

    private List<String> resolveFeaturesInput(TrainingPackageSaveRequest req) {
        List<String> raw = req.getFeatures();
        if ((raw == null || raw.isEmpty()) && req.getFeaturesJson() != null && !req.getFeaturesJson().isBlank()) {
            try {
                raw = objectMapper.readValue(req.getFeaturesJson(), new TypeReference<List<String>>() {});
            } catch (JsonProcessingException ex) {
                throw new BusinessException(400, "班型权益标签 JSON 格式无效");
            }
        }
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .limit(20)
                .collect(Collectors.toList());
    }

    private Long resolveTargetSchoolForWrite(SecurityUser actor, Long reqSchoolId) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (Roles.ADMIN.equals(actor.getRoleCode())) {
            if (reqSchoolId == null || reqSchoolId <= 0) {
                throw new BusinessException(400, "管理员代建班型必须指定所属驾校");
            }
            return reqSchoolId;
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            Long ownSchoolId = resolveSchoolIdForActor(actor);
            if (reqSchoolId != null && !Objects.equals(reqSchoolId, ownSchoolId)) {
                throw new BusinessException(403, "仅可维护本校班型套餐");
            }
            return ownSchoolId;
        }
        throw new BusinessException(403, "仅驾校或平台管理员可维护班型套餐");
    }

    private void verifySchoolOwnershipForWrite(SecurityUser actor, Long packageSchoolId) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (Roles.ADMIN.equals(actor.getRoleCode())) {
            return;
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            Long ownSchoolId = resolveSchoolIdForActor(actor);
            if (!Objects.equals(ownSchoolId, packageSchoolId)) {
                throw new BusinessException(403, "无权操作其他驾校的班型套餐");
            }
            return;
        }
        throw new BusinessException(403, "仅驾校或平台管理员可操作班型套餐");
    }

    private Map<Long, SysSchool> loadApprovedEnabledSchools(Long schoolId) {
        if (schoolId != null) {
            SysSchool school = schoolMapper.selectById(schoolId);
            if (!isSchoolApprovedAndEnabled(school)) {
                return Collections.emptyMap();
            }
            return Map.of(school.getId(), school);
        }
        List<SysSchool> schools = schoolMapper.selectList(new LambdaQueryWrapper<SysSchool>()
                .eq(SysSchool::getStatus, 1)
                .and(w -> w.eq(SysSchool::getAuditStatus, OnboardingAuditService.STATUS_APPROVED)
                        .or()
                        .isNull(SysSchool::getAuditStatus)
                        .or()
                        .eq(SysSchool::getAuditStatus, "")));
        if (schools == null || schools.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, SysSchool> map = new HashMap<>();
        for (SysSchool s : schools) {
            if (s != null && s.getId() != null) {
                map.put(s.getId(), s);
            }
        }
        return map;
    }

    private Map<Long, SysSchool> loadSchoolsByIds(Set<Long> schoolIds) {
        if (schoolIds == null || schoolIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysSchool> schools = schoolMapper.selectBatchIds(schoolIds);
        if (schools == null || schools.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, SysSchool> map = new HashMap<>();
        for (SysSchool s : schools) {
            if (s != null && s.getId() != null) {
                map.put(s.getId(), s);
            }
        }
        return map;
    }

    private TrainingPackageVO toVO(BizTrainingPackage pkg, SysSchool school) {
        TrainingPackageVO vo = new TrainingPackageVO();
        vo.setId(pkg.getId());
        vo.setSchoolId(pkg.getSchoolId());
        if (school != null) {
            vo.setSchoolName(school.getName());
            vo.setSchoolShortName(school.getShortName());
            vo.setSchoolCity(school.getCity());
        }
        vo.setPackageCode(pkg.getPackageCode());
        vo.setName(pkg.getName());
        vo.setLicenseType(pkg.getLicenseType());
        vo.setTrainingMode(pkg.getTrainingMode());
        vo.setPrice(pkg.getPrice());
        vo.setOriginalPrice(pkg.getOriginalPrice());
        vo.setAllowInstallment(pkg.getAllowInstallment());
        vo.setInstallmentPlan(parseInstallmentPlan(pkg.getInstallmentPlanJson()));
        vo.setIncludedHours(pkg.getIncludedHours());
        vo.setFeatures(parseFeatures(pkg.getFeaturesJson()));
        vo.setDescription(pkg.getDescription());
        vo.setAgreementTemplateId(pkg.getAgreementTemplateId());
        vo.setInsuranceOptional(pkg.getInsuranceOptional() == null ? 1 : pkg.getInsuranceOptional());
        vo.setInsurancePremiumCents(pkg.getInsurancePremiumCents() == null ? 9900 : pkg.getInsurancePremiumCents());
        vo.setInsuranceCoverageCents(pkg.getInsuranceCoverageCents() == null ? 50000 : pkg.getInsuranceCoverageCents());
        vo.setSortOrder(pkg.getSortOrder());
        vo.setStatus(pkg.getStatus());
        vo.setCreateTime(pkg.getCreateTime());
        vo.setUpdateTime(pkg.getUpdateTime());
        return vo;
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(500, "序列化配置失败");
        }
    }

    private static String normalizePackageCode(String code) {
        if (code == null || code.isBlank()) {
            throw new BusinessException(400, "班型编码不能为空");
        }
        String trimmed = code.trim().toUpperCase(Locale.ROOT);
        if (trimmed.length() > 32) {
            throw new BusinessException(400, "班型编码长度不能超过32个字符");
        }
        return trimmed;
    }

    private static String normalizeLicenseType(String raw) {
        if (raw == null || raw.isBlank()) {
            return "C1";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!"C1".equals(upper) && !"C2".equals(upper)) {
            throw new BusinessException(400, "驾照类型仅支持 C1 或 C2");
        }
        return upper;
    }

    private static String normalizeTrainingMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "STANDARD";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_MODES.contains(upper)) {
            throw new BusinessException(400, "不支持的班型模式: " + raw);
        }
        return upper;
    }

    private static String normalizeStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return STATUS_ACTIVE;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_STATUSES.contains(upper)) {
            throw new BusinessException(400, "不支持的班型状态: " + raw);
        }
        return upper;
    }
}
