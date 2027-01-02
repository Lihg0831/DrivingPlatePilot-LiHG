package com.jiakao.ydt.ocr.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.ocr.config.OcrProperties;
import com.jiakao.ydt.ocr.dto.OcrAuditCompareVO;
import com.jiakao.ydt.ocr.dto.OcrRecognizeRequest;
import com.jiakao.ydt.ocr.dto.OcrRecognizeVO;
import com.jiakao.ydt.ocr.entity.BizOcrTaskLog;
import com.jiakao.ydt.ocr.mapper.BizOcrTaskLogMapper;
import com.jiakao.ydt.ocr.model.OcrDocType;
import com.jiakao.ydt.ocr.model.OcrFieldResult;
import com.jiakao.ydt.ocr.model.OcrResult;
import com.jiakao.ydt.ocr.provider.AliyunOcrAdapter;
import com.jiakao.ydt.ocr.provider.BaiduOcrAdapter;
import com.jiakao.ydt.ocr.provider.LocalMockOcrAdapter;
import com.jiakao.ydt.ocr.spi.OcrRecognitionService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.storage.AwsSigV4Signer;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import com.jiakao.ydt.storage.MediaUrlSigner;
import com.jiakao.ydt.storage.ObjectStorageService;
import com.jiakao.ydt.storage.StoredObjectData;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 证件 OCR 自动识别、防刷鉴权、脱敏任务落库与审核差异比对核心服务（FEAT-02）。
 */
@Slf4j
@Service
public class OcrService {

    private static final Set<String> ALLOWED_OCR_MIMES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final int MAX_MASKED_SUMMARY_CHARS = 512;
    private static final DateTimeFormatter REVIEW_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final OcrProperties ocrProperties;
    private final AliyunOcrAdapter aliyunOcrAdapter;
    private final BaiduOcrAdapter baiduOcrAdapter;
    private final LocalMockOcrAdapter localMockOcrAdapter;
    private final BizOcrTaskLogMapper ocrTaskLogMapper;
    private final SysMediaFileMapper mediaFileMapper;
    private final ObjectStorageService objectStorageService;
    private final MediaFileValidator mediaFileValidator;
    private final MediaUrlSigner mediaUrlSigner;
    private final MediaStorageService mediaStorageService;
    private final PublicRateLimitGuard rateLimitGuard;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysUserMapper userMapper;
    private final BizEnrollmentMapper enrollmentMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public OcrService(
            OcrProperties ocrProperties,
            AliyunOcrAdapter aliyunOcrAdapter,
            BaiduOcrAdapter baiduOcrAdapter,
            LocalMockOcrAdapter localMockOcrAdapter,
            BizOcrTaskLogMapper ocrTaskLogMapper,
            SysMediaFileMapper mediaFileMapper,
            ObjectStorageService objectStorageService,
            MediaFileValidator mediaFileValidator,
            MediaUrlSigner mediaUrlSigner,
            ObjectProvider<MediaStorageService> mediaStorageServiceProvider,
            ObjectProvider<PublicRateLimitGuard> rateLimitGuardProvider,
            ObjectProvider<SysSchoolMapper> schoolMapperProvider,
            ObjectProvider<SysCoachMapper> coachMapperProvider,
            ObjectProvider<SysUserMapper> userMapperProvider,
            ObjectProvider<BizEnrollmentMapper> enrollmentMapperProvider,
            ObjectMapper objectMapper) {
        this(ocrProperties, aliyunOcrAdapter, baiduOcrAdapter, localMockOcrAdapter,
                ocrTaskLogMapper, mediaFileMapper, objectStorageService, mediaFileValidator, mediaUrlSigner,
                mediaStorageServiceProvider == null ? null : mediaStorageServiceProvider.getIfAvailable(),
                rateLimitGuardProvider == null ? null : rateLimitGuardProvider.getIfAvailable(),
                schoolMapperProvider == null ? null : schoolMapperProvider.getIfAvailable(),
                coachMapperProvider == null ? null : coachMapperProvider.getIfAvailable(),
                userMapperProvider == null ? null : userMapperProvider.getIfAvailable(),
                enrollmentMapperProvider == null ? null : enrollmentMapperProvider.getIfAvailable(),
                objectMapper, Clock.systemDefaultZone());
    }

    public OcrService(
            OcrProperties ocrProperties,
            AliyunOcrAdapter aliyunOcrAdapter,
            BaiduOcrAdapter baiduOcrAdapter,
            LocalMockOcrAdapter localMockOcrAdapter,
            BizOcrTaskLogMapper ocrTaskLogMapper,
            SysMediaFileMapper mediaFileMapper,
            ObjectStorageService objectStorageService,
            MediaFileValidator mediaFileValidator,
            MediaUrlSigner mediaUrlSigner,
            MediaStorageService mediaStorageService,
            PublicRateLimitGuard rateLimitGuard,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            BizEnrollmentMapper enrollmentMapper,
            ObjectMapper objectMapper,
            Clock clock) {
        this.ocrProperties = Objects.requireNonNull(ocrProperties, "ocrProperties");
        this.aliyunOcrAdapter = aliyunOcrAdapter;
        this.baiduOcrAdapter = baiduOcrAdapter;
        this.localMockOcrAdapter = Objects.requireNonNull(localMockOcrAdapter, "localMockOcrAdapter");
        this.ocrTaskLogMapper = Objects.requireNonNull(ocrTaskLogMapper, "ocrTaskLogMapper");
        this.mediaFileMapper = Objects.requireNonNull(mediaFileMapper, "mediaFileMapper");
        this.objectStorageService = Objects.requireNonNull(objectStorageService, "objectStorageService");
        this.mediaFileValidator = Objects.requireNonNull(mediaFileValidator, "mediaFileValidator");
        this.mediaUrlSigner = Objects.requireNonNull(mediaUrlSigner, "mediaUrlSigner");
        this.mediaStorageService = mediaStorageService;
        this.rateLimitGuard = rateLimitGuard;
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.userMapper = userMapper;
        this.enrollmentMapper = enrollmentMapper;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    /**
     * 触发证件 OCR 识别。仅返回表单建议值与置信度（Human-in-the-Loop），绝不自动写入业务主表。
     */
    @AuditLog(
            module = "OCR",
            action = "OCR_RECOGNIZE",
            resourceType = "MEDIA_FILE",
            resourceIdSpel = "#req?.mediaFileId",
            summary = "触发证件 OCR 自动识别")
    public OcrRecognizeVO recognize(OcrRecognizeRequest req, SecurityUser currentUser, HttpServletRequest httpRequest) {
        if (req == null || req.getMediaFileId() == null) {
            throw new BusinessException(400, "媒体文件 ID 不能为空");
        }
        OcrDocType docType = OcrDocType.fromCode(req.getDocType());

        String bindToken = trimToNull(req.getOnboardingBindToken());
        if (currentUser == null && bindToken == null) {
            throw new BusinessException(401, "请先登录或提供有效的入驻上传凭证");
        }

        SysMediaFile mediaFile = mediaFileMapper.selectById(req.getMediaFileId());
        if (mediaFile == null || Integer.valueOf(1).equals(mediaFile.getDeleted())
                || MediaStorageService.BIND_DELETED.equals(mediaFile.getBindStatus())) {
            throw new BusinessException(404, "证件图片不存在或已删除");
        }

        String sessionKey;
        if (currentUser != null) {
            verifyAuthenticatedOwnership(currentUser, mediaFile);
            sessionKey = "user:" + currentUser.getId();
            enforceOcrRateLimit(sessionKey);
        } else {
            verifyOnboardingOwnership(mediaFile, bindToken);
            String ipHash = sha256Prefix(resolveClientIp(httpRequest), 16);
            String tokenHash = sha256Prefix(bindToken, 16);
            sessionKey = "onboard:" + ipHash + ":" + tokenHash;
            enforceOcrRateLimit("onboard-ip:" + ipHash);
            enforceOcrRateLimit(sessionKey);
        }

        StoredObjectData stored = objectStorageService.getObject(mediaFile.getObjectKey());
        if (stored == null || stored.content() == null || stored.content().length == 0) {
            throw new BusinessException(404, "证件图片内容不存在");
        }
        byte[] imageBytes = stored.content();
        if (imageBytes.length > MediaFileValidator.MAX_BYTES_5MB) {
            throw new BusinessException(400, "证件图片大小不能超过 5 MB");
        }
        MediaFileValidator.DetectedType detected = mediaFileValidator.detectMediaType(imageBytes);
        if (!ALLOWED_OCR_MIMES.contains(detected.mimeType())) {
            throw new BusinessException(400, "证件识别仅支持 JPG、PNG、WEBP 格式图片");
        }

        OcrRecognitionService adapter = selectAdapter();
        OcrResult result;
        try {
            result = adapter.recognize(docType, imageBytes, detected.mimeType(), mediaFile.getOriginalFilename());
        } catch (BusinessException ex) {
            persistTaskLog(currentUser, sessionKey, docType, mediaFile.getId(),
                    adapter.providerCode(), "FAILED", 0.0, null, 0);
            throw ex;
        }

        String maskedSummaryJson = buildMaskedSummaryJson(result.fields());
        String status = result.degradedMock() ? "DEGRADED_MOCK" : "SUCCEEDED";
        BizOcrTaskLog taskLog = persistTaskLog(
                currentUser,
                sessionKey,
                docType,
                mediaFile.getId(),
                result.provider(),
                status,
                result.avgConfidence(),
                maskedSummaryJson,
                result.costCents());

        Map<String, OcrRecognizeVO.OcrFieldVO> fieldVos = new LinkedHashMap<>();
        boolean hasLowConfidence = false;
        if (result.fields() != null) {
            for (Map.Entry<String, OcrFieldResult> entry : result.fields().entrySet()) {
                OcrFieldResult f = entry.getValue();
                if (f.needsReview()) {
                    hasLowConfidence = true;
                }
                fieldVos.put(entry.getKey(), new OcrRecognizeVO.OcrFieldVO(
                        f.label(), f.value(), f.confidence(), f.needsReview()));
            }
        }

        return new OcrRecognizeVO(
                taskLog.getId(),
                docType.name(),
                result.provider(),
                result.degradedMock(),
                result.avgConfidence(),
                hasLowConfidence,
                fieldVos);
    }

    /**
     * 表单确认落库前校验 {@code ocrTaskId} 的归属权、证件类型与关联文件一致性，严防跨租户 IDOR 与审计篡改。
     */
    public BizOcrTaskLog validateSubmissionOcrTask(
            SecurityUser actor,
            Long ocrTaskId,
            String expectedDocType,
            Long expectedMediaFileId,
            Collection<Long> submittedMediaFileIds) {
        if (ocrTaskId == null) {
            return null;
        }
        BizOcrTaskLog taskLog = ocrTaskLogMapper.selectById(ocrTaskId);
        if (taskLog == null) {
            throw new BusinessException(400, "关联的 OCR 识别记录不存在");
        }
        if (expectedDocType == null || expectedDocType.isBlank()
                || taskLog.getDocType() == null
                || !expectedDocType.trim().equalsIgnoreCase(taskLog.getDocType().trim())) {
            throw new BusinessException(400, "OCR 识别证件类型与当前业务不匹配");
        }

        Set<Long> submittedIds = new HashSet<>();
        if (submittedMediaFileIds != null) {
            for (Long id : submittedMediaFileIds) {
                if (id != null) {
                    submittedIds.add(id);
                }
            }
        }
        if (expectedMediaFileId != null) {
            submittedIds.add(expectedMediaFileId);
        }

        Long taskUserId = taskLog.getUserId();
        Long taskMediaId = taskLog.getMediaFileId();

        if (actor == null) {
            // 匿名入驻提交：严禁认领已登录用户的 OCR 记录，且必须严格匹配已验签绑定的资质附件
            if (taskUserId != null || expectedMediaFileId == null || !Objects.equals(taskMediaId, expectedMediaFileId)) {
                throw new BusinessException(403, "无权关联他人或其它证件的 OCR 识别记录");
            }
            return taskLog;
        }

        boolean isAdmin = Roles.ADMIN.equals(actor.getRoleCode());
        if (!isAdmin) {
            boolean sameUploaderUser = taskUserId != null && Objects.equals(taskUserId, actor.getId());
            boolean matchedSubmittedFile = taskMediaId != null && submittedIds.contains(taskMediaId);
            if (taskUserId != null) {
                if (!sameUploaderUser && !matchedSubmittedFile) {
                    throw new BusinessException(403, "无权关联他人证件的 OCR 识别记录");
                }
            } else {
                if (!matchedSubmittedFile) {
                    throw new BusinessException(403, "无权关联未绑定当前提交文件的 OCR 识别记录");
                }
            }
            if (expectedMediaFileId != null
                    && !Objects.equals(taskMediaId, expectedMediaFileId)
                    && !sameUploaderUser) {
                throw new BusinessException(403, "OCR 识别记录与提交的证件附件不匹配");
            }
        }

        return taskLog;
    }

    /**
     * 表单确认落库时调用：校验提交归属权与类型后，比对提交值与 OCR 脱敏摘要并更新 {@code extracted_diff_flag}。
     */
    public void recordSubmissionDiff(
            SecurityUser actor,
            Long ocrTaskId,
            String expectedDocType,
            Long expectedMediaFileId,
            Collection<Long> submittedMediaFileIds,
            Map<String, String> submittedValues) {
        if (ocrTaskId == null) {
            return;
        }
        BizOcrTaskLog taskLog = validateSubmissionOcrTask(
                actor, ocrTaskId, expectedDocType, expectedMediaFileId, submittedMediaFileIds);
        if (taskLog == null || submittedValues == null || submittedValues.isEmpty()) {
            return;
        }

        Map<String, StoredMaskedField> ocrFields = parseMaskedSummary(taskLog.getExtractedSummaryMasked());
        if (ocrFields.isEmpty()) {
            return;
        }

        boolean hasDiff = false;
        for (Map.Entry<String, String> entry : submittedValues.entrySet()) {
            StoredMaskedField ocrField = ocrFields.get(entry.getKey());
            if (ocrField == null || ocrField.value() == null || ocrField.value().isBlank()) {
                continue;
            }
            String submittedVal = normalizeForCompare(entry.getKey(), entry.getValue());
            if (submittedVal == null) {
                continue;
            }
            String ocrVal = normalizeForCompare(entry.getKey(), ocrField.value());
            if (!Objects.equals(submittedVal, ocrVal)) {
                hasDiff = true;
                break;
            }
        }

        taskLog.setExtractedDiffFlag(hasDiff ? 1 : 0);
        try {
            ocrTaskLogMapper.updateById(taskLog);
        } catch (RuntimeException ex) {
            log.warn("ocr_diff_update_failed taskId={} errorType={}", ocrTaskId, ex.getClass().getSimpleName());
        }
    }

    /**
     * 招生线索落库时，将已上传的待绑定证件附件（身份证/体检表）原子绑定至 {@code ENROLLMENT}。
     */
    public void bindEnrollmentDocuments(
            SecurityUser actor, Long enrollmentId, Long idCardFileId, Long medicalCertFileId) {
        if (actor == null || enrollmentId == null) {
            return;
        }
        bindSingleEnrollmentDoc(actor, enrollmentId, idCardFileId);
        bindSingleEnrollmentDoc(actor, enrollmentId, medicalCertFileId);
    }

    private void bindSingleEnrollmentDoc(SecurityUser actor, Long enrollmentId, Long fileId) {
        if (fileId == null) {
            return;
        }
        SysMediaFile file = mediaFileMapper.selectById(fileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())
                || MediaStorageService.BIND_DELETED.equals(file.getBindStatus())) {
            throw new BusinessException(404, "证件附件不存在或已删除");
        }
        if (!MediaFileValidator.SCOPE_QUALIFICATION_DOC.equals(file.getBizScope())) {
            throw new BusinessException(400, "附件作用域必须是资质/证件类型");
        }
        verifyAuthenticatedOwnership(actor, file);
        if (MediaStorageService.BIND_PENDING.equals(file.getBindStatus())) {
            int updated = mediaFileMapper.bindPendingFile(
                    fileId, MediaFileValidator.SCOPE_QUALIFICATION_DOC, "ENROLLMENT", enrollmentId, nowSec());
            if (updated != 1) {
                throw new BusinessException(400, "证件附件已被使用或已过期，请重新上传");
            }
            return;
        }
        boolean boundToSameEnrollment = MediaStorageService.BIND_BOUND.equals(file.getBindStatus())
                && "ENROLLMENT".equals(file.getOwnerRefType())
                && Objects.equals(enrollmentId, file.getOwnerRefId());
        if (!boundToSameEnrollment) {
            throw new BusinessException(400, "证件附件已被其他业务记录绑定，请重新上传");
        }
    }

    /**
     * 管理员 / 驾校审核差异比对视图（水印原图 + OCR 脱敏字段 + 提交填报值 + 一致/存疑高亮）。
     */
    @AuditLog(
            module = "OCR",
            action = "OCR_AUDIT_COMPARE",
            resourceType = "#targetType",
            resourceIdSpel = "#targetId",
            summarySpel = "'查看OCR审核比对: ' + (#targetType ?: '') + ' #' + (#targetId ?: '')")
    public OcrAuditCompareVO compareForAudit(SecurityUser actor, String targetType, Long targetId) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (targetId == null) {
            throw new BusinessException(400, "审核对象 ID 不能为空");
        }
        String normalizedType = targetType == null ? "" : targetType.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("SCHOOL", "COACH", "ENROLLMENT").contains(normalizedType)) {
            throw new BusinessException(400, "不支持的审核比对类型: " + targetType);
        }
        boolean isAdmin = Roles.ADMIN.equals(actor.getRoleCode());
        boolean isSchool = Roles.SCHOOL.equals(actor.getRoleCode());
        if (!isAdmin && !isSchool) {
            throw new BusinessException(403, "无权查看证件审核比对信息");
        }
        if ("SCHOOL".equals(normalizedType) && !isAdmin) {
            throw new BusinessException(403, "仅平台管理员可查看驾校入驻审核比对");
        }

        return switch (normalizedType) {
            case "SCHOOL" -> buildSchoolCompare(actor, targetId);
            case "COACH" -> buildCoachCompare(actor, targetId);
            case "ENROLLMENT" -> buildEnrollmentCompare(actor, targetId);
            default -> throw new BusinessException(400, "不支持的审核比对类型");
        };
    }

    private OcrAuditCompareVO buildSchoolCompare(SecurityUser actor, Long schoolId) {
        if (schoolMapper == null) {
            throw new BusinessException(500, "驾校档案服务未就绪");
        }
        SysSchool school = schoolMapper.selectById(schoolId);
        if (school == null) {
            throw new BusinessException(404, "驾校不存在");
        }
        Long ocrTaskId = safeFindSchoolOcrTaskId(schoolId);
        BizOcrTaskLog taskLog = loadTaskLogSafely(ocrTaskId);

        List<OcrAuditCompareVO.CompareImageVO> images = new ArrayList<>();
        addSignedImageIfPresent(images, "营业执照 / 办学许可证", school.getLicenseAttachmentFileId());
        if (images.isEmpty() && taskLog != null) {
            addSignedImageIfPresent(images, "OCR 识别证件原图", taskLog.getMediaFileId());
        }

        Map<String, String> submitted = new LinkedHashMap<>();
        submitted.put("companyName", trimToNull(school.getName()));
        submitted.put("creditCode", trimToNull(school.getLicenseNo()));
        submitted.put("legalRepresentative", trimToNull(school.getContactName()));

        List<OcrAuditCompareVO.CompareFieldVO> items = buildCompareItems(
                taskLog,
                submitted,
                List.of(
                        new FieldMeta("companyName", "驾校全称"),
                        new FieldMeta("creditCode", "经营许可证号 / 统一社会信用代码"),
                        new FieldMeta("legalRepresentative", "法定代表人 / 联系人"),
                        new FieldMeta("validUntil", "营业期限")));

        return buildCompareVo(actor, "SCHOOL", schoolId, taskLog, images, items);
    }

    private OcrAuditCompareVO buildCoachCompare(SecurityUser actor, Long coachId) {
        if (coachMapper == null) {
            throw new BusinessException(500, "教练档案服务未就绪");
        }
        SysCoach coach = coachMapper.selectById(coachId);
        if (coach == null) {
            throw new BusinessException(404, "教练档案不存在");
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())
                && (actor.getSchoolId() == null || !Objects.equals(actor.getSchoolId(), coach.getSchoolId()))) {
            throw new BusinessException(403, "无权查看其他驾校的教练审核比对");
        }

        Long ocrTaskId = safeFindCoachOcrTaskId(coachId);
        BizOcrTaskLog taskLog = loadTaskLogSafely(ocrTaskId);

        List<OcrAuditCompareVO.CompareImageVO> images = new ArrayList<>();
        addSignedImageIfPresent(images, "教练员证照片", coach.getLicenseAttachmentFileId());
        if (images.isEmpty() && taskLog != null) {
            addSignedImageIfPresent(images, "OCR 识别证件原图", taskLog.getMediaFileId());
        }

        String coachName = null;
        if (userMapper != null && coach.getUserId() != null) {
            SysUser u = userMapper.selectById(coach.getUserId());
            if (u != null) {
                coachName = trimToNull(u.getNickname()) != null ? trimToNull(u.getNickname()) : trimToNull(u.getUsername());
            }
        }

        Map<String, String> submitted = new LinkedHashMap<>();
        submitted.put("licenseNo", trimToNull(coach.getLicenseNo()));
        submitted.put("coachName", coachName);

        List<OcrAuditCompareVO.CompareFieldVO> items = buildCompareItems(
                taskLog,
                submitted,
                List.of(
                        new FieldMeta("licenseNo", "教练证号"),
                        new FieldMeta("coachName", "教练姓名 / 昵称"),
                        new FieldMeta("allowedVehicles", "准教车型"),
                        new FieldMeta("issueDate", "发证日期")));

        return buildCompareVo(actor, "COACH", coachId, taskLog, images, items);
    }

    private OcrAuditCompareVO buildEnrollmentCompare(SecurityUser actor, Long enrollmentId) {
        if (enrollmentMapper == null) {
            throw new BusinessException(500, "招生档案服务未就绪");
        }
        BizEnrollment enrollment = enrollmentMapper.selectById(enrollmentId);
        if (enrollment == null) {
            throw new BusinessException(404, "招生线索不存在");
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())
                && (actor.getSchoolId() == null || !Objects.equals(actor.getSchoolId(), enrollment.getSchoolId()))) {
            throw new BusinessException(403, "无权查看其他驾校的招生审核比对");
        }

        BizOcrTaskLogMapper.EnrollmentOcrRefs refs = safeFindEnrollmentOcrRefs(enrollmentId);
        BizOcrTaskLog taskLog = loadTaskLogSafely(refs == null ? null : refs.ocrTaskId());

        List<OcrAuditCompareVO.CompareImageVO> images = new ArrayList<>();
        if (refs != null) {
            addSignedImageIfPresent(images, "身份证正面", refs.idCardFileId());
            addSignedImageIfPresent(images, "体检证明", refs.medicalCertFileId());
        }
        if (images.isEmpty() && taskLog != null) {
            addSignedImageIfPresent(images, "OCR 识别证件原图", taskLog.getMediaFileId());
        }

        String maskedId = PiiCryptoService.noKeyFallback().resolveMasked(
                enrollment.getIdCardMasked(), enrollment.getIdCard());

        Map<String, String> submitted = new LinkedHashMap<>();
        submitted.put("name", trimToNull(enrollment.getApplicantName()));
        submitted.put("idCardNo", trimToNull(maskedId));

        List<OcrAuditCompareVO.CompareFieldVO> items = buildCompareItems(
                taskLog,
                submitted,
                List.of(
                        new FieldMeta("name", "学员姓名"),
                        new FieldMeta("idCardNo", "身份证号（脱敏）"),
                        new FieldMeta("gender", "性别"),
                        new FieldMeta("birthDate", "出生日期"),
                        new FieldMeta("address", "住址")));

        return buildCompareVo(actor, "ENROLLMENT", enrollmentId, taskLog, images, items);
    }

    private List<OcrAuditCompareVO.CompareFieldVO> buildCompareItems(
            BizOcrTaskLog taskLog,
            Map<String, String> submitted,
            List<FieldMeta> fieldMetas) {
        Map<String, StoredMaskedField> ocrFields = taskLog == null
                ? Map.of()
                : parseMaskedSummary(taskLog.getExtractedSummaryMasked());

        List<OcrAuditCompareVO.CompareFieldVO> items = new ArrayList<>();
        for (FieldMeta meta : fieldMetas) {
            StoredMaskedField ocr = ocrFields.get(meta.key());
            String ocrVal = ocr == null ? null : trimToNull(ocr.value());
            Double conf = ocr == null ? null : ocr.confidence();
            boolean needsReview = conf != null && conf < OcrFieldResult.REVIEW_CONFIDENCE_THRESHOLD;
            String subVal = trimToNull(submitted.get(meta.key()));

            if (ocrVal == null && subVal == null) {
                continue;
            }
            Boolean matched = null;
            String statusLabel = "仅参考";
            if (ocrVal != null && subVal != null) {
                String normOcr = normalizeForCompare(meta.key(), ocrVal);
                String normSub = normalizeForCompare(meta.key(), subVal);
                boolean eq = Objects.equals(normOcr, normSub);
                matched = eq;
                statusLabel = (eq && !needsReview) ? "一致" : "存疑";
                if (needsReview) {
                    matched = false;
                }
            } else if (ocrVal != null && meta.key().equals("licenseNo")) {
                matched = false;
                statusLabel = "存疑";
            } else if (subVal != null && taskLog != null) {
                matched = false;
                statusLabel = "存疑";
            }

            items.add(new OcrAuditCompareVO.CompareFieldVO(
                    meta.key(),
                    meta.label(),
                    ocrVal,
                    conf,
                    needsReview,
                    subVal,
                    matched,
                    statusLabel));
        }
        return items;
    }

    private OcrAuditCompareVO buildCompareVo(
            SecurityUser actor,
            String targetType,
            Long targetId,
            BizOcrTaskLog taskLog,
            List<OcrAuditCompareVO.CompareImageVO> images,
            List<OcrAuditCompareVO.CompareFieldVO> items) {
        String reviewerLabel = (actor.getUsername() == null || actor.getUsername().isBlank())
                ? "审核员#" + actor.getId()
                : actor.getUsername();
        String reviewedAt = REVIEW_TIME_FMT.format(nowSec());
        return new OcrAuditCompareVO(
                targetType,
                targetId,
                taskLog == null ? null : taskLog.getId(),
                taskLog == null ? null : taskLog.getDocType(),
                taskLog == null ? null : taskLog.getProvider(),
                taskLog == null || taskLog.getAvgConfidence() == null ? null : taskLog.getAvgConfidence().doubleValue(),
                taskLog == null ? null : taskLog.getExtractedDiffFlag(),
                reviewerLabel,
                reviewedAt,
                images,
                items);
    }

    private void addSignedImageIfPresent(List<OcrAuditCompareVO.CompareImageVO> images, String label, Long fileId) {
        if (fileId == null) {
            return;
        }
        String url = mediaStorageService != null
                ? mediaStorageService.buildSignedPrivateUrl(fileId)
                : mediaUrlSigner.signPrivateUrl(fileId);
        if (url != null && !url.isBlank()) {
            images.add(new OcrAuditCompareVO.CompareImageVO(label, fileId, url));
        }
    }

    private void verifyAuthenticatedOwnership(SecurityUser currentUser, SysMediaFile mediaFile) {
        String role = currentUser.getRoleCode();
        if (Roles.ADMIN.equals(role)) {
            return;
        }
        if (Objects.equals(currentUser.getId(), mediaFile.getUploaderUserId())) {
            return;
        }
        if (Roles.SCHOOL.equals(role)
                && currentUser.getSchoolId() != null
                && Objects.equals(currentUser.getSchoolId(), mediaFile.getSchoolId())) {
            return;
        }
        throw new BusinessException(403, "无权识别他人上传的证件文件");
    }

    private void verifyOnboardingOwnership(SysMediaFile mediaFile, String bindToken) {
        if (mediaFile.getUploaderUserId() != null) {
            throw new BusinessException(403, "该证件文件归属已注册账号，请登录后识别");
        }
        if (!MediaFileValidator.SCOPE_QUALIFICATION_DOC.equals(mediaFile.getBizScope())) {
            throw new BusinessException(403, "入驻未登录会话仅可识别资质证件图片");
        }
        if (!mediaUrlSigner.verifyOnboardingBindToken(
                mediaFile.getId(),
                mediaFile.getObjectKey(),
                MediaFileValidator.SCOPE_QUALIFICATION_DOC,
                mediaFile.getExpiresAt(),
                bindToken)) {
            throw new BusinessException(403, "证件识别凭证无效或已过期，请重新上传");
        }
    }

    private void enforceOcrRateLimit(String subjectKey) {
        if (rateLimitGuard == null) {
            return;
        }
        int limit = Math.max(1, ocrProperties.getRateLimitPerMinute());
        rateLimitGuard.checkCustom(
                "ocr-recognize",
                subjectKey,
                limit,
                Duration.ofMinutes(1),
                "证件识别请求过于频繁（每分钟最多 " + limit + " 次），请稍后再试");
    }

    private OcrRecognitionService selectAdapter() {
        String configured = ocrProperties.getProvider() == null
                ? "local"
                : ocrProperties.getProvider().trim().toLowerCase(Locale.ROOT);
        if ("aliyun".equals(configured) && aliyunOcrAdapter != null && aliyunOcrAdapter.isReady()) {
            return aliyunOcrAdapter;
        }
        if ("baidu".equals(configured) && baiduOcrAdapter != null && baiduOcrAdapter.isReady()) {
            return baiduOcrAdapter;
        }
        return localMockOcrAdapter;
    }

    private BizOcrTaskLog persistTaskLog(
            SecurityUser currentUser,
            String sessionKey,
            OcrDocType docType,
            Long mediaFileId,
            String provider,
            String status,
            double avgConfidence,
            String maskedSummaryJson,
            int costCents) {
        BizOcrTaskLog row = new BizOcrTaskLog();
        row.setUserId(currentUser == null ? null : currentUser.getId());
        row.setSessionKey(truncate(sessionKey, 64));
        row.setDocType(docType.name());
        row.setMediaFileId(mediaFileId);
        row.setProvider(truncate(provider, 24));
        row.setStatus(truncate(status, 24));
        row.setAvgConfidence(BigDecimal.valueOf(avgConfidence).setScale(2, RoundingMode.HALF_UP));
        row.setExtractedDiffFlag(0);
        row.setExtractedSummaryMasked(maskedSummaryJson);
        row.setCostCents(Math.max(0, costCents));
        row.setCreatedAt(nowSec());
        ocrTaskLogMapper.insert(row);
        return row;
    }

    String buildMaskedSummaryJson(Map<String, OcrFieldResult> fields) {
        if (fields == null || fields.isEmpty()) {
            return "{}";
        }
        Map<String, Map<String, Object>> compact = new LinkedHashMap<>();
        for (Map.Entry<String, OcrFieldResult> entry : fields.entrySet()) {
            String key = entry.getKey();
            OcrFieldResult f = entry.getValue();
            String val = f.value() == null ? "" : f.value().trim();
            if ("idCardNo".equals(key)) {
                val = PiiCryptoService.maskIdCard(val);
                if (val == null) {
                    val = "";
                }
            }
            if (val.length() > 64) {
                val = val.substring(0, 64);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("v", val);
            item.put("c", f.confidence());
            compact.put(key, item);
        }
        try {
            String json = objectMapper.writeValueAsString(compact);
            if (json.length() <= MAX_MASKED_SUMMARY_CHARS) {
                return json;
            }
            // Shrink verbose fields (such as address) if compact summary approaches 512 chars
            if (compact.containsKey("address")) {
                compact.get("address").put("v", truncate(String.valueOf(compact.get("address").get("v")), 24));
                json = objectMapper.writeValueAsString(compact);
            }
            if (json.length() <= MAX_MASKED_SUMMARY_CHARS) {
                return json;
            }
            Map<String, Map<String, Object>> minimal = new LinkedHashMap<>();
            for (String key : List.of("name", "idCardNo", "companyName", "creditCode", "licenseNo", "coachName", "conclusion")) {
                if (compact.containsKey(key)) {
                    minimal.put(key, compact.get(key));
                }
            }
            String minimalJson = objectMapper.writeValueAsString(minimal);
            return minimalJson.length() <= MAX_MASKED_SUMMARY_CHARS ? minimalJson : "{}";
        } catch (Exception ex) {
            return "{}";
        }
    }

    private Map<String, StoredMaskedField> parseMaskedSummary(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!root.isObject()) {
                return Map.of();
            }
            Map<String, StoredMaskedField> out = new LinkedHashMap<>();
            root.fields().forEachRemaining(e -> {
                JsonNode node = e.getValue();
                String val = node.path("v").asText("");
                Double conf = node.has("c") && node.get("c").isNumber() ? node.get("c").asDouble() : null;
                out.put(e.getKey(), new StoredMaskedField(val, conf));
            });
            return out;
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private String normalizeForCompare(String key, String raw) {
        String clean = trimToNull(raw);
        if (clean == null) {
            return null;
        }
        if ("idCardNo".equals(key)) {
            String masked = PiiCryptoService.looksLikeMasked(clean) ? clean : PiiCryptoService.maskIdCard(clean);
            return masked == null ? null : masked.trim().toUpperCase(Locale.ROOT);
        }
        return clean.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private BizOcrTaskLog loadTaskLogSafely(Long taskId) {
        if (taskId == null) {
            return null;
        }
        try {
            return ocrTaskLogMapper.selectById(taskId);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private Long safeFindSchoolOcrTaskId(Long schoolId) {
        try {
            return ocrTaskLogMapper.findSchoolOcrTaskId(schoolId);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private Long safeFindCoachOcrTaskId(Long coachId) {
        try {
            return ocrTaskLogMapper.findCoachOcrTaskId(coachId);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private BizOcrTaskLogMapper.EnrollmentOcrRefs safeFindEnrollmentOcrRefs(Long enrollmentId) {
        try {
            return ocrTaskLogMapper.findEnrollmentOcrRefs(enrollmentId);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (rateLimitGuard != null && request != null) {
            return rateLimitGuard.resolveClientIp(request);
        }
        return request == null ? "unknown" : ChatIdentityResolver.extractClientIp(request);
    }

    private static String sha256Prefix(String raw, int len) {
        String hex = AwsSigV4Signer.sha256Hex((raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8));
        return hex.length() <= len ? hex : hex.substring(0, len);
    }

    private static String trimToNull(String val) {
        if (val == null) {
            return null;
        }
        String t = val.trim();
        return t.isEmpty() ? null : t;
    }

    private static String truncate(String val, int max) {
        if (val == null || val.length() <= max) {
            return val;
        }
        return val.substring(0, max);
    }

    private LocalDateTime nowSec() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }

    private record StoredMaskedField(String value, Double confidence) {
    }

    private record FieldMeta(String key, String label) {
    }
}
