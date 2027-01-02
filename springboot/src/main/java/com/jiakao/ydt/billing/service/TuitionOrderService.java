package com.jiakao.ydt.billing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.dto.InstallmentPhaseConfig;
import com.jiakao.ydt.billing.dto.TrainingAgreementVO;
import com.jiakao.ydt.billing.dto.TuitionBillVO;
import com.jiakao.ydt.billing.dto.TuitionOrderCreateRequest;
import com.jiakao.ydt.billing.dto.TuitionOrderVO;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingAgreementMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingPackageMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionBillMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OnboardingAuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 学费选班下单、账单拆期、订单查询与未付取消服务（包 3 §4.3）。
 */
@Service
public class TuitionOrderService {

    public static final String MODE_FULL = "FULL";
    public static final String MODE_INSTALLMENT = "INSTALLMENT";

    public static final String ORDER_STATUS_PENDING_PAY = "PENDING_PAY";
    public static final String ORDER_STATUS_PARTIAL_PAID = "PARTIAL_PAID";
    public static final String ORDER_STATUS_PAID = "PAID";
    public static final String ORDER_STATUS_CANCELLED = "CANCELLED";
    public static final String ORDER_STATUS_CLOSED = "CLOSED";

    public static final String BILL_STATUS_UNPAID = "UNPAID";
    public static final String BILL_STATUS_PAYING = "PAYING";
    public static final String BILL_STATUS_PAID = "PAID";
    public static final String BILL_STATUS_CLOSED = "CLOSED";

    private static final DateTimeFormatter NO_DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final BigDecimal MAX_PLATFORM_FEE_RATE = new BigDecimal("0.3000");

    private final BizTuitionOrderMapper orderMapper;
    private final BizTuitionBillMapper billMapper;
    private final BizPaymentTransactionMapper paymentTxMapper;
    private final BizTrainingPackageMapper packageMapper;
    private final BizTrainingAgreementMapper agreementMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysUserMapper userMapper;
    private final TrainingPackageService packageService;
    private final TrainingAgreementService agreementService;
    private final PaymentProperties paymentProperties;
    private final Clock clock;

    @Autowired
    public TuitionOrderService(
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper paymentTxMapper,
            BizTrainingPackageMapper packageMapper,
            BizTrainingAgreementMapper agreementMapper,
            SysSchoolMapper schoolMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            TrainingPackageService packageService,
            TrainingAgreementService agreementService,
            PaymentProperties paymentProperties) {
        this(orderMapper, billMapper, paymentTxMapper, packageMapper, agreementMapper,
                schoolMapper, studentMapper, coachMapper, userMapper,
                packageService, agreementService, paymentProperties, Clock.systemDefaultZone());
    }

    public TuitionOrderService(
            BizTuitionOrderMapper orderMapper,
            BizTuitionBillMapper billMapper,
            BizPaymentTransactionMapper paymentTxMapper,
            BizTrainingPackageMapper packageMapper,
            BizTrainingAgreementMapper agreementMapper,
            SysSchoolMapper schoolMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            TrainingPackageService packageService,
            TrainingAgreementService agreementService,
            PaymentProperties paymentProperties,
            Clock clock) {
        this.orderMapper = Objects.requireNonNull(orderMapper, "orderMapper");
        this.billMapper = Objects.requireNonNull(billMapper, "billMapper");
        this.paymentTxMapper = Objects.requireNonNull(paymentTxMapper, "paymentTxMapper");
        this.packageMapper = Objects.requireNonNull(packageMapper, "packageMapper");
        this.agreementMapper = Objects.requireNonNull(agreementMapper, "agreementMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.packageService = Objects.requireNonNull(packageService, "packageService");
        this.agreementService = Objects.requireNonNull(agreementService, "agreementService");
        this.paymentProperties = Objects.requireNonNull(paymentProperties, "paymentProperties");
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    @Transactional(rollbackFor = Exception.class)
    public TuitionOrderVO createOrder(SecurityUser actor, TuitionOrderCreateRequest req, String clientIp) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equals(actor.getRoleCode())) {
            throw new BusinessException(403, "仅学员账号可提交选班下单");
        }
        if (!Boolean.TRUE.equals(req.getAgreedToTerms())) {
            throw new BusinessException(400, "请先阅读并勾选同意电子培训协议");
        }
        if (req.getApplicantName() == null || req.getApplicantName().isBlank()) {
            throw new BusinessException(400, "报名人姓名不能为空");
        }
        if (req.getPhone() == null || req.getPhone().isBlank()) {
            throw new BusinessException(400, "联系电话不能为空");
        }

        BizTrainingPackage pkg = packageMapper.selectById(req.getPackageId());
        if (pkg == null || Integer.valueOf(1).equals(pkg.getDeleted())
                || !TrainingPackageService.STATUS_ACTIVE.equals(pkg.getStatus())) {
            throw new BusinessException(400, "所选班型套餐不存在或已下架");
        }
        if (pkg.getPrice() == null || pkg.getPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(400, "班型价格配置异常");
        }

        SysSchool school = schoolMapper.selectById(pkg.getSchoolId());
        if (!TrainingPackageService.isSchoolApprovedAndEnabled(school)) {
            throw new BusinessException(400, "所选驾校未通过审核或已停用");
        }

        String coachName = null;
        if (req.getCoachId() != null) {
            SysCoach coach = coachMapper.selectById(req.getCoachId());
            if (coach == null || !Objects.equals(coach.getSchoolId(), pkg.getSchoolId())) {
                throw new BusinessException(400, "所选教练不属于该驾校");
            }
            if (coach.getAuditStatus() != null && !coach.getAuditStatus().isBlank()
                    && !OnboardingAuditService.STATUS_APPROVED.equalsIgnoreCase(coach.getAuditStatus().trim())) {
                throw new BusinessException(400, "所选教练尚未通过资质审核");
            }
            if (coach.getUserId() != null) {
                SysUser coachUser = userMapper.selectById(coach.getUserId());
                if (coachUser != null && Integer.valueOf(0).equals(coachUser.getStatus())) {
                    throw new BusinessException(400, "所选教练账号已停用");
                }
                if (coachUser != null) {
                    coachName = (coachUser.getNickname() != null && !coachUser.getNickname().isBlank())
                            ? coachUser.getNickname().trim() : coachUser.getUsername();
                }
            }
        }

        SysStudent student = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, actor.getId())
                .last("LIMIT 1"));
        if (student != null && student.getSchoolId() != null
                && !Objects.equals(student.getSchoolId(), pkg.getSchoolId())) {
            throw new BusinessException(400, "您当前已绑定其他驾校学籍，如需换校请先办理退学或转校");
        }

        String paymentMode = normalizePaymentMode(req.getPaymentMode());
        BigDecimal tuitionPrice = pkg.getPrice().setScale(2, RoundingMode.HALF_UP);
        List<InstallmentPhaseConfig> phases = List.of();
        if (MODE_INSTALLMENT.equals(paymentMode)) {
            if (!Integer.valueOf(1).equals(pkg.getAllowInstallment())) {
                throw new BusinessException(400, "该班型暂不支持分期付款");
            }
            phases = packageService.parseInstallmentPlan(pkg.getInstallmentPlanJson());
            phases = packageService.validateInstallmentPlan(phases, tuitionPrice);
        }

        boolean insuranceSelected = Boolean.TRUE.equals(req.getInsuranceSelected());
        BigDecimal insurancePremiumYuan = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        if (insuranceSelected) {
            if (Integer.valueOf(0).equals(pkg.getInsuranceOptional())) {
                throw new BusinessException(400, "该班型暂不支持加购不过包赔考试险");
            }
            int premiumCents = pkg.getInsurancePremiumCents() != null && pkg.getInsurancePremiumCents() >= 0
                    ? pkg.getInsurancePremiumCents() : 9900;
            insurancePremiumYuan = BigDecimal.valueOf(premiumCents)
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }

        LocalDateTime now = nowSec();
        BigDecimal totalAmount = tuitionPrice.add(insurancePremiumYuan).setScale(2, RoundingMode.HALF_UP);
        BigDecimal platformFeeRate = resolvePlatformFeeRate();
        int expireMinutes = Math.max(1, paymentProperties.getOrderExpireMinutes());

        BizTuitionOrder order = new BizTuitionOrder();
        order.setOrderNo(generateNo("ORD", now));
        order.setSchoolId(pkg.getSchoolId());
        order.setPackageId(pkg.getId());
        order.setPackageName(pkg.getName());
        order.setLicenseType(pkg.getLicenseType());
        order.setCoachId(req.getCoachId());
        order.setStudentUserId(actor.getId());
        order.setStudentId(student != null ? student.getId() : null);
        order.setApplicantName(req.getApplicantName().trim());
        order.setPhone(req.getPhone().trim());
        order.setEmail(trimToNull(req.getEmail()));
        order.setPaymentMode(paymentMode);
        order.setTotalAmount(totalAmount);
        order.setPaidAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
        order.setRefundedAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
        order.setPlatformFeeRate(platformFeeRate);
        order.setStatus(ORDER_STATUS_PENDING_PAY);
        order.setAutoEnrolled(0);
        order.setInsuranceSelected(insuranceSelected ? 1 : 0);
        order.setInsurancePolicyId(null);
        order.setRemark(trimToNull(req.getRemark()));
        order.setExpireTime(now.plusMinutes(expireMinutes));
        order.setCreateTime(now);
        order.setUpdateTime(now);
        orderMapper.insert(order);

        List<BizTuitionBill> bills = buildAndInsertBills(
                order, tuitionPrice, insurancePremiumYuan, paymentMode, phases, now);

        BizTrainingAgreement agreement = agreementService.signAndArchiveAgreement(
                order, school, pkg, student, req.getIdCardNo(), bills, clientIp);

        order.setAgreementId(agreement.getId());
        orderMapper.updateById(order);

        TuitionOrderVO vo = toOrderVO(order, school.getName(), coachName, agreement.getAgreementNo());
        vo.setBills(bills.stream().map(TuitionOrderService::toBillVO).collect(Collectors.toList()));
        vo.setAgreement(agreementService.toVO(agreement, school.getName()));
        return vo;
    }

    public List<TuitionOrderVO> listOrders(SecurityUser actor, Long schoolId, String status) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        String role = actor.getRoleCode();
        LambdaQueryWrapper<BizTuitionOrder> query = new LambdaQueryWrapper<BizTuitionOrder>()
                .orderByDesc(BizTuitionOrder::getCreateTime)
                .orderByDesc(BizTuitionOrder::getId);

        if (Roles.STUDENT.equals(role)) {
            query.eq(BizTuitionOrder::getStudentUserId, actor.getId());
        } else if (Roles.SCHOOL.equals(role)) {
            Long ownSchoolId = packageService.resolveSchoolIdForActor(actor);
            query.eq(BizTuitionOrder::getSchoolId, ownSchoolId);
        } else if (Roles.ADMIN.equals(role)) {
            if (schoolId != null) {
                query.eq(BizTuitionOrder::getSchoolId, schoolId);
            }
        } else {
            throw new BusinessException(403, "无权查看学费订单列表");
        }

        if (status != null && !status.isBlank()) {
            query.eq(BizTuitionOrder::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }

        List<BizTuitionOrder> orders = orderMapper.selectList(query);
        if (orders == null || orders.isEmpty()) {
            return List.of();
        }
        return enrichOrders(orders);
    }

    public TuitionOrderVO getOrderDetail(SecurityUser actor, Long id) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (id == null) {
            throw new BusinessException(400, "订单ID不能为空");
        }
        BizTuitionOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw new BusinessException(404, "学费订单不存在");
        }
        authorizeOrderRead(actor, order);

        SysSchool school = schoolMapper.selectById(order.getSchoolId());
        String schoolName = school == null ? null : school.getName();
        String coachName = resolveCoachName(order.getCoachId());

        List<BizTuitionBill> bills = billMapper.selectByOrderId(order.getId());
        BizTrainingAgreement agreement = order.getAgreementId() != null
                ? agreementMapper.selectById(order.getAgreementId())
                : agreementMapper.selectByOrderId(order.getId());

        TuitionOrderVO vo = toOrderVO(order, schoolName, coachName,
                agreement != null ? agreement.getAgreementNo() : null);
        vo.setBills(bills == null ? List.of() : bills.stream()
                .map(TuitionOrderService::toBillVO).collect(Collectors.toList()));
        vo.setAgreement(agreementService.toVO(agreement, schoolName));
        return vo;
    }

    @Transactional(rollbackFor = Exception.class)
    public TuitionOrderVO cancelOrder(SecurityUser actor, Long id) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equals(actor.getRoleCode())) {
            throw new BusinessException(403, "仅下单学员本人可取消未支付订单");
        }
        if (id == null) {
            throw new BusinessException(400, "订单ID不能为空");
        }

        // 规范行锁获取顺序：order -> bills -> open txs
        BizTuitionOrder order = orderMapper.selectByIdForUpdate(id);
        if (order == null) {
            throw new BusinessException(404, "学费订单不存在");
        }
        if (!Objects.equals(actor.getId(), order.getStudentUserId())) {
            throw new BusinessException(403, "无权取消他人学费订单");
        }
        List<BizTuitionBill> bills = billMapper.selectByOrderIdForUpdate(order.getId());
        List<BizPaymentTransaction> openTxs = paymentTxMapper.selectOpenByOrderIdForUpdate(order.getId());

        if (order.getPaidAmount() != null && order.getPaidAmount().compareTo(BigDecimal.ZERO) > 0) {
            throw new BusinessException(400, "订单已产生实付金额，无法直接取消，请申请原路退款");
        }
        if (!ORDER_STATUS_PENDING_PAY.equals(order.getStatus())) {
            throw new BusinessException(400, "当前订单状态不允许取消（" + order.getStatus() + "）");
        }

        LocalDateTime now = nowSec();
        order.setStatus(ORDER_STATUS_CANCELLED);
        order.setUpdateTime(now);
        orderMapper.updateById(order);

        if (bills != null) {
            for (BizTuitionBill bill : bills) {
                if (BILL_STATUS_UNPAID.equals(bill.getStatus()) || BILL_STATUS_PAYING.equals(bill.getStatus())) {
                    bill.setStatus(BILL_STATUS_CLOSED);
                    bill.setUpdateTime(now);
                    billMapper.updateById(bill);
                }
            }
        }
        if (openTxs != null) {
            for (BizPaymentTransaction tx : openTxs) {
                if ("INIT".equals(tx.getStatus()) || "WAIT_BUYER_PAY".equals(tx.getStatus())) {
                    tx.setStatus("CLOSED");
                    tx.setUpdateTime(now);
                    paymentTxMapper.updateById(tx);
                }
            }
        }

        SysSchool school = schoolMapper.selectById(order.getSchoolId());
        String schoolName = school == null ? null : school.getName();
        BizTrainingAgreement agreement = order.getAgreementId() != null
                ? agreementMapper.selectById(order.getAgreementId())
                : agreementMapper.selectByOrderId(order.getId());
        TuitionOrderVO vo = toOrderVO(order, schoolName, resolveCoachName(order.getCoachId()),
                agreement != null ? agreement.getAgreementNo() : null);
        vo.setBills(bills == null ? List.of() : bills.stream()
                .map(TuitionOrderService::toBillVO).collect(Collectors.toList()));
        vo.setAgreement(agreementService.toVO(agreement, schoolName));
        return vo;
    }

    private List<BizTuitionBill> buildAndInsertBills(
            BizTuitionOrder order,
            BigDecimal tuitionPrice,
            BigDecimal insurancePremiumYuan,
            String paymentMode,
            List<InstallmentPhaseConfig> phases,
            LocalDateTime now) {
        LocalDate baseDate = now.toLocalDate();
        List<BizTuitionBill> bills = new ArrayList<>();
        BigDecimal extraInsurance = insurancePremiumYuan == null ? BigDecimal.ZERO : insurancePremiumYuan;
        if (MODE_FULL.equals(paymentMode)) {
            BizTuitionBill bill = new BizTuitionBill();
            bill.setBillNo(generateNo("BIL", now));
            bill.setOrderId(order.getId());
            bill.setSchoolId(order.getSchoolId());
            bill.setStudentUserId(order.getStudentUserId());
            bill.setPhaseNo(1);
            bill.setPhaseTitle(extraInsurance.compareTo(BigDecimal.ZERO) > 0 ? "全款学费（含考试险）" : "全款学费");
            bill.setAmount(tuitionPrice.add(extraInsurance).setScale(2, RoundingMode.HALF_UP));
            bill.setPaidAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
            bill.setRefundedAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
            bill.setDueDate(baseDate);
            bill.setStatus(BILL_STATUS_UNPAID);
            bill.setCreateTime(now);
            bill.setUpdateTime(now);
            billMapper.insert(bill);
            bills.add(bill);
            return bills;
        }

        List<BigDecimal> amounts = packageService.computeInstallmentAmounts(tuitionPrice, phases);
        for (int i = 0; i < phases.size(); i++) {
            InstallmentPhaseConfig phase = phases.get(i);
            BizTuitionBill bill = new BizTuitionBill();
            bill.setBillNo(generateNo("BIL", now));
            bill.setOrderId(order.getId());
            bill.setSchoolId(order.getSchoolId());
            bill.setStudentUserId(order.getStudentUserId());
            bill.setPhaseNo(phase.getPhaseNo());
            bill.setPhaseTitle(i == 0 && extraInsurance.compareTo(BigDecimal.ZERO) > 0
                    ? phase.getTitle() + "（含考试险）"
                    : phase.getTitle());
            BigDecimal phaseAmt = amounts.get(i);
            if (i == 0 && extraInsurance.compareTo(BigDecimal.ZERO) > 0) {
                phaseAmt = phaseAmt.add(extraInsurance).setScale(2, RoundingMode.HALF_UP);
            }
            bill.setAmount(phaseAmt);
            bill.setPaidAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
            bill.setRefundedAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
            bill.setDueDate(baseDate.plusDays(phase.getDueDays()));
            bill.setStatus(BILL_STATUS_UNPAID);
            bill.setCreateTime(now);
            bill.setUpdateTime(now);
            billMapper.insert(bill);
            bills.add(bill);
        }
        return bills;
    }

    private List<TuitionOrderVO> enrichOrders(List<BizTuitionOrder> orders) {
        List<Long> orderIds = orders.stream().map(BizTuitionOrder::getId).toList();
        Set<Long> schoolIds = orders.stream().map(BizTuitionOrder::getSchoolId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> coachIds = orders.stream().map(BizTuitionOrder::getCoachId)
                .filter(Objects::nonNull).collect(Collectors.toSet());

        Map<Long, String> schoolNameMap = loadSchoolNameMap(schoolIds);
        Map<Long, String> coachNameMap = loadCoachNameMap(coachIds);
        Map<Long, List<TuitionBillVO>> billsByOrder = loadBillsByOrderIds(orderIds);
        Map<Long, String> agreementNoByOrder = loadAgreementNoByOrderIds(orderIds);

        List<TuitionOrderVO> result = new ArrayList<>(orders.size());
        for (BizTuitionOrder o : orders) {
            TuitionOrderVO vo = toOrderVO(
                    o,
                    schoolNameMap.get(o.getSchoolId()),
                    o.getCoachId() == null ? null : coachNameMap.get(o.getCoachId()),
                    agreementNoByOrder.get(o.getId()));
            vo.setBills(billsByOrder.getOrDefault(o.getId(), List.of()));
            result.add(vo);
        }
        return result;
    }

    private Map<Long, String> loadSchoolNameMap(Set<Long> schoolIds) {
        if (schoolIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysSchool> schools = schoolMapper.selectBatchIds(schoolIds);
        if (schools == null || schools.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>();
        for (SysSchool s : schools) {
            if (s != null && s.getId() != null) {
                map.put(s.getId(), s.getName());
            }
        }
        return map;
    }

    private Map<Long, String> loadCoachNameMap(Set<Long> coachIds) {
        if (coachIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysCoach> coaches = coachMapper.selectBatchIds(coachIds);
        if (coaches == null || coaches.isEmpty()) {
            return Collections.emptyMap();
        }
        Set<Long> userIds = coaches.stream().map(SysCoach::getUserId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, SysUser> userMap = new HashMap<>();
        if (!userIds.isEmpty()) {
            List<SysUser> users = userMapper.selectBatchIds(userIds);
            if (users != null) {
                for (SysUser u : users) {
                    if (u != null && u.getId() != null) {
                        userMap.put(u.getId(), u);
                    }
                }
            }
        }
        Map<Long, String> map = new HashMap<>();
        for (SysCoach c : coaches) {
            if (c != null && c.getId() != null) {
                SysUser u = userMap.get(c.getUserId());
                if (u != null) {
                    map.put(c.getId(), (u.getNickname() != null && !u.getNickname().isBlank())
                            ? u.getNickname().trim() : u.getUsername());
                }
            }
        }
        return map;
    }

    private Map<Long, List<TuitionBillVO>> loadBillsByOrderIds(List<Long> orderIds) {
        if (orderIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<BizTuitionBill> bills = billMapper.selectList(new LambdaQueryWrapper<BizTuitionBill>()
                .in(BizTuitionBill::getOrderId, orderIds)
                .orderByAsc(BizTuitionBill::getOrderId)
                .orderByAsc(BizTuitionBill::getPhaseNo));
        if (bills == null || bills.isEmpty()) {
            return Collections.emptyMap();
        }
        return bills.stream().collect(Collectors.groupingBy(
                BizTuitionBill::getOrderId,
                Collectors.mapping(TuitionOrderService::toBillVO, Collectors.toList())));
    }

    private Map<Long, String> loadAgreementNoByOrderIds(List<Long> orderIds) {
        if (orderIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<BizTrainingAgreement> agreements = agreementMapper.selectList(
                new LambdaQueryWrapper<BizTrainingAgreement>()
                        .in(BizTrainingAgreement::getOrderId, orderIds));
        if (agreements == null || agreements.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>();
        for (BizTrainingAgreement a : agreements) {
            if (a != null && a.getOrderId() != null) {
                map.put(a.getOrderId(), a.getAgreementNo());
            }
        }
        return map;
    }

    private String resolveCoachName(Long coachId) {
        if (coachId == null) {
            return null;
        }
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null || coach.getUserId() == null) {
            return null;
        }
        SysUser user = userMapper.selectById(coach.getUserId());
        if (user == null) {
            return null;
        }
        return (user.getNickname() != null && !user.getNickname().isBlank())
                ? user.getNickname().trim() : user.getUsername();
    }

    private void authorizeOrderRead(SecurityUser actor, BizTuitionOrder order) {
        if (Roles.ADMIN.equals(actor.getRoleCode())) {
            return;
        }
        if (Roles.STUDENT.equals(actor.getRoleCode())) {
            if (!Objects.equals(actor.getId(), order.getStudentUserId())) {
                throw new BusinessException(403, "无权查看他人学费订单");
            }
            return;
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            Long ownSchoolId = packageService.resolveSchoolIdForActor(actor);
            if (!Objects.equals(ownSchoolId, order.getSchoolId())) {
                throw new BusinessException(403, "无权查看其他驾校的学费订单");
            }
            return;
        }
        throw new BusinessException(403, "无权查看学费订单");
    }

    private BigDecimal resolvePlatformFeeRate() {
        BigDecimal rate = paymentProperties.getPlatformFeeRate();
        if (rate == null) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.UNNECESSARY);
        }
        if (rate.compareTo(BigDecimal.ZERO) < 0 || rate.compareTo(MAX_PLATFORM_FEE_RATE) > 0) {
            throw new BusinessException(500, "平台服务费率配置超出合法区间 [0, 0.3000]");
        }
        return rate.setScale(4, RoundingMode.HALF_UP);
    }

    private static String normalizePaymentMode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "请选择支付方式");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!MODE_FULL.equals(upper) && !MODE_INSTALLMENT.equals(upper)) {
            throw new BusinessException(400, "不支持的支付方式: " + raw);
        }
        return upper;
    }

    public static TuitionOrderVO toOrderVO(
            BizTuitionOrder o,
            String schoolName,
            String coachName,
            String agreementNo) {
        TuitionOrderVO vo = new TuitionOrderVO();
        vo.setId(o.getId());
        vo.setOrderNo(o.getOrderNo());
        vo.setSchoolId(o.getSchoolId());
        vo.setSchoolName(schoolName);
        vo.setPackageId(o.getPackageId());
        vo.setPackageName(o.getPackageName());
        vo.setLicenseType(o.getLicenseType());
        vo.setCoachId(o.getCoachId());
        vo.setCoachName(coachName);
        vo.setStudentUserId(o.getStudentUserId());
        vo.setStudentId(o.getStudentId());
        vo.setEnrollmentId(o.getEnrollmentId());
        vo.setApplicantName(o.getApplicantName());
        vo.setPhone(o.getPhone());
        vo.setEmail(o.getEmail());
        vo.setPaymentMode(o.getPaymentMode());
        vo.setTotalAmount(o.getTotalAmount());
        vo.setPaidAmount(o.getPaidAmount());
        vo.setRefundedAmount(o.getRefundedAmount());
        vo.setPlatformFeeRate(o.getPlatformFeeRate());
        vo.setStatus(o.getStatus());
        vo.setAgreementId(o.getAgreementId());
        vo.setAgreementNo(agreementNo);
        vo.setAutoEnrolled(o.getAutoEnrolled());
        vo.setInsuranceSelected(o.getInsuranceSelected() == null ? 0 : o.getInsuranceSelected());
        vo.setInsurancePolicyId(o.getInsurancePolicyId());
        vo.setRemark(o.getRemark());
        vo.setExpireTime(o.getExpireTime());
        vo.setPaidAt(o.getPaidAt());
        vo.setCreateTime(o.getCreateTime());
        vo.setUpdateTime(o.getUpdateTime());
        return vo;
    }

    public static TuitionBillVO toBillVO(BizTuitionBill b) {
        TuitionBillVO vo = new TuitionBillVO();
        vo.setId(b.getId());
        vo.setBillNo(b.getBillNo());
        vo.setOrderId(b.getOrderId());
        vo.setSchoolId(b.getSchoolId());
        vo.setStudentUserId(b.getStudentUserId());
        vo.setPhaseNo(b.getPhaseNo());
        vo.setPhaseTitle(b.getPhaseTitle());
        vo.setAmount(b.getAmount());
        vo.setPaidAmount(b.getPaidAmount());
        vo.setRefundedAmount(b.getRefundedAmount());
        vo.setDueDate(b.getDueDate());
        vo.setStatus(b.getStatus());
        vo.setPaidAt(b.getPaidAt());
        vo.setCreateTime(b.getCreateTime());
        return vo;
    }

    private String generateNo(String prefix, LocalDateTime now) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return prefix + NO_DATE_FMT.format(now) + suffix;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private LocalDateTime nowSec() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }
}
