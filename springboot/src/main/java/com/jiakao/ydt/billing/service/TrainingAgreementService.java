package com.jiakao.ydt.billing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.billing.dto.AgreementTemplateSaveRequest;
import com.jiakao.ydt.billing.dto.TrainingAgreementVO;
import com.jiakao.ydt.billing.entity.BizAgreementTemplate;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import com.jiakao.ydt.billing.entity.BizTrainingPackage;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import com.jiakao.ydt.billing.mapper.BizAgreementTemplateMapper;
import com.jiakao.ydt.billing.mapper.BizTrainingAgreementMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import com.jiakao.ydt.storage.ObjectStorageService;
import com.jiakao.ydt.storage.StorageProperties;
import com.jiakao.ydt.storage.StoredObjectData;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 电子培训协议模板管理、不可变快照签署与对象存储归档服务（包 3 §4.2）。
 */
@Slf4j
@Service
public class TrainingAgreementService {

    public static final String STATUS_SIGNED = "SIGNED";
    public static final String STATUS_VOIDED = "VOIDED";
    public static final String OWNER_REF_TYPE_AGREEMENT = "TRAINING_AGREEMENT";

    private static final DateTimeFormatter ARCHIVE_DATE_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");
    private static final DateTimeFormatter DISPLAY_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter NO_DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private static final Pattern SCRIPT_BLOCK = Pattern.compile(
            "(?is)<script\\b[^>]*>[\\s\\S]*?</script>");
    private static final Pattern IFRAME_BLOCK = Pattern.compile(
            "(?is)<iframe\\b[^>]*>[\\s\\S]*?</iframe>");
    private static final Pattern OBJECT_BLOCK = Pattern.compile(
            "(?is)<object\\b[^>]*>[\\s\\S]*?</object>");
    private static final Pattern EMBED_BLOCK = Pattern.compile(
            "(?is)<embed\\b[^>]*>[\\s\\S]*?</embed>");
    private static final Pattern SVG_BLOCK = Pattern.compile(
            "(?is)<svg\\b[^>]*>[\\s\\S]*?</svg>");
    private static final Pattern MATH_BLOCK = Pattern.compile(
            "(?is)<math\\b[^>]*>[\\s\\S]*?</math>");
    private static final Pattern DANGEROUS_SINGLE_TAGS = Pattern.compile(
            "(?is)</?(?:script|iframe|object|embed|svg|math|base|meta)\\b[^>]*>");
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^<>]+>");
    private static final Pattern EVENT_HANDLER_ATTR = Pattern.compile(
            "(?is)(?:[\\s/]+)on[a-z0-9_-]+\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s\"'=<>`/]+)");
    private static final Pattern NUMERIC_ENTITY = Pattern.compile(
            "(?i)&#(?:x([0-9a-f]{1,6})|([0-9]{1,7}));?");
    private static final Pattern NAMED_URI_ENTITY = Pattern.compile(
            "(?i)&(?:colon|tab|newline);");
    private static final Pattern JAVASCRIPT_URI = Pattern.compile(
            "(?is)j[\\s\\x00-\\x1f]*a[\\s\\x00-\\x1f]*v[\\s\\x00-\\x1f]*a[\\s\\x00-\\x1f]*s[\\s\\x00-\\x1f]*c[\\s\\x00-\\x1f]*r[\\s\\x00-\\x1f]*i[\\s\\x00-\\x1f]*p[\\s\\x00-\\x1f]*t[\\s\\x00-\\x1f]*:");
    private static final Pattern VBSCRIPT_URI = Pattern.compile(
            "(?is)v[\\s\\x00-\\x1f]*b[\\s\\x00-\\x1f]*s[\\s\\x00-\\x1f]*c[\\s\\x00-\\x1f]*r[\\s\\x00-\\x1f]*i[\\s\\x00-\\x1f]*p[\\s\\x00-\\x1f]*t[\\s\\x00-\\x1f]*:");
    private static final Pattern DATA_HTML_URI = Pattern.compile(
            "(?is)d[\\s\\x00-\\x1f]*a[\\s\\x00-\\x1f]*t[\\s\\x00-\\x1f]*a[\\s\\x00-\\x1f]*:[\\s\\x00-\\x1f]*text[\\s\\x00-\\x1f]*/[\\s\\x00-\\x1f]*html");

    private static final String BUILTIN_DEFAULT_TITLE = "机动车驾驶培训电子服务协议";
    private static final String BUILTIN_DEFAULT_VERSION = "v1.0-platform";
    private static final String BUILTIN_DEFAULT_HTML = """
            <div class="agreement-doc" style="font-family:'PingFang SC','Microsoft YaHei',sans-serif;color:#1e293b;line-height:1.75;max-width:780px;margin:0 auto;padding:24px;">
              <h1 style="text-align:center;font-size:20px;margin-bottom:8px;">{{title}}</h1>
              <p style="text-align:center;color:#64748b;font-size:13px;margin-top:0;">协议编号：{{agreementNo}} ｜ 关联订单：{{orderNo}} ｜ 版本：{{templateVersion}}</p>
              <hr style="border:none;border-top:1px solid #cbd5e1;margin:16px 0;"/>
              <h2 style="font-size:15px;">一、合同双方</h2>
              <p><strong>甲方（培训机构）：</strong>{{schoolName}}（许可证号：{{schoolLicenseNo}}，联系电话：{{schoolPhone}}，地址：{{schoolAddress}}）</p>
              <p><strong>乙方（学员）：</strong>{{studentName}}（联系电话：{{studentPhone}}，证件号：{{studentIdCardMasked}}）</p>
              <h2 style="font-size:15px;">二、班型套餐与学费约定</h2>
              <p>乙方自愿选报甲方开设的 <strong>{{packageName}}</strong>（编码：{{packageCode}}，准驾车型：{{licenseType}}，培训模式：{{trainingMode}}，包含学时：{{includedHours}} 小时）。</p>
              <p>本协议约定学费总额为 <strong>¥{{totalAmount}}</strong>，付款方式：<strong>{{paymentModeLabel}}</strong>。账期明细：{{installmentSummary}}。</p>
              <h2 style="font-size:15px;">三、双方权利与义务</h2>
              <p>1. 甲方应按交通管理部门及行业规范提供合规教学车辆、教练员及预约训练服务，保障学员合法学车权益。</p>
              <p>2. 乙方支付成功后，系统将自动完成学籍建档并同步培训群组；若选择分期付款，须按期足额支付对应期次账单。</p>
              <p>3. 乙方在未产生学时或因转校/退学经驾校审核同意后，未发生或可退部分学费按平台原路退款规则退回原支付账户。</p>
              <h2 style="font-size:15px;">四、签署确认</h2>
              <p>本电子协议自乙方线上勾选同意并提交订单之时起成立并留存不可变快照（SHA-256 防篡改存证）。</p>
              <p style="color:#475569;font-size:13px;">签署时间：{{signedAt}} ｜ 签署IP：{{signedIp}}</p>
            </div>
            """;

    private final BizAgreementTemplateMapper templateMapper;
    private final BizTrainingAgreementMapper agreementMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysMediaFileMapper mediaFileMapper;
    private final ObjectStorageService objectStorageService;
    private final StorageProperties storageProperties;
    private final PiiCryptoService piiCryptoService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public TrainingAgreementService(
            BizAgreementTemplateMapper templateMapper,
            BizTrainingAgreementMapper agreementMapper,
            SysSchoolMapper schoolMapper,
            SysMediaFileMapper mediaFileMapper,
            @Autowired(required = false) ObjectStorageService objectStorageService,
            @Autowired(required = false) StorageProperties storageProperties,
            @Autowired(required = false) PiiCryptoService piiCryptoService,
            ObjectMapper objectMapper) {
        this(templateMapper, agreementMapper, schoolMapper, mediaFileMapper,
                objectStorageService, storageProperties, piiCryptoService, objectMapper,
                Clock.systemDefaultZone());
    }

    public TrainingAgreementService(
            BizAgreementTemplateMapper templateMapper,
            BizTrainingAgreementMapper agreementMapper,
            SysSchoolMapper schoolMapper,
            SysMediaFileMapper mediaFileMapper,
            ObjectStorageService objectStorageService,
            StorageProperties storageProperties,
            PiiCryptoService piiCryptoService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.templateMapper = Objects.requireNonNull(templateMapper, "templateMapper");
        this.agreementMapper = Objects.requireNonNull(agreementMapper, "agreementMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.mediaFileMapper = Objects.requireNonNull(mediaFileMapper, "mediaFileMapper");
        this.objectStorageService = objectStorageService;
        this.storageProperties = storageProperties;
        this.piiCryptoService = piiCryptoService == null ? PiiCryptoService.noKeyFallback() : piiCryptoService;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    public List<BizAgreementTemplate> listTemplates(SecurityUser actor, Long schoolId) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        String role = actor.getRoleCode();
        if (!Roles.ADMIN.equals(role) && !Roles.SCHOOL.equals(role)) {
            throw new BusinessException(403, "无权访问电子协议模板");
        }

        LambdaQueryWrapper<BizAgreementTemplate> query = new LambdaQueryWrapper<BizAgreementTemplate>()
                .orderByDesc(BizAgreementTemplate::getIsDefault)
                .orderByDesc(BizAgreementTemplate::getId);

        if (Roles.SCHOOL.equals(role)) {
            Long ownSchoolId = resolveSchoolIdForActor(actor);
            query.and(w -> w.eq(BizAgreementTemplate::getSchoolId, ownSchoolId)
                    .or(p -> p.eq(BizAgreementTemplate::getSchoolId, 0L)
                            .eq(BizAgreementTemplate::getStatus, "ACTIVE")));
        } else if (schoolId != null) {
            query.eq(BizAgreementTemplate::getSchoolId, schoolId);
        }

        List<BizAgreementTemplate> list = templateMapper.selectList(query);
        return list == null ? List.of() : list;
    }

    @Transactional(rollbackFor = Exception.class)
    public BizAgreementTemplate createTemplate(SecurityUser actor, AgreementTemplateSaveRequest req) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        Long targetSchoolId;
        if (Roles.ADMIN.equals(actor.getRoleCode())) {
            targetSchoolId = req.getSchoolId() == null ? 0L : req.getSchoolId();
            if (targetSchoolId > 0 && schoolMapper.selectById(targetSchoolId) == null) {
                throw new BusinessException(404, "指定驾校不存在");
            }
            if (targetSchoolId < 0) {
                throw new BusinessException(400, "schoolId 不能为负数");
            }
        } else if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            Long ownSchoolId = resolveSchoolIdForActor(actor);
            if (req.getSchoolId() != null && !Objects.equals(req.getSchoolId(), ownSchoolId)) {
                throw new BusinessException(403, "无权为其他驾校或平台创建协议模板");
            }
            targetSchoolId = ownSchoolId;
        } else {
            throw new BusinessException(403, "仅驾校或平台管理员可管理协议模板");
        }

        String sanitizedHtml = sanitizeAndRequireHtml(req.getContentHtml());

        BizAgreementTemplate tpl = new BizAgreementTemplate();
        tpl.setSchoolId(targetSchoolId);
        tpl.setTitle(req.getTitle().trim());
        tpl.setVersion(req.getVersion().trim());
        tpl.setContentHtml(sanitizedHtml);
        tpl.setClausesJson(trimToNull(req.getClausesJson()));
        tpl.setIsDefault(Integer.valueOf(1).equals(req.getIsDefault()) ? 1 : 0);
        tpl.setStatus(normalizeStatus(req.getStatus()));

        templateMapper.insert(tpl);
        if (Integer.valueOf(1).equals(tpl.getIsDefault()) && tpl.getId() != null) {
            templateMapper.clearDefaultForSchool(targetSchoolId, tpl.getId());
        }
        return tpl;
    }

    @Transactional(rollbackFor = Exception.class)
    public BizAgreementTemplate updateTemplate(SecurityUser actor, Long id, AgreementTemplateSaveRequest req) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (id == null) {
            throw new BusinessException(400, "模板ID不能为空");
        }
        BizAgreementTemplate tpl = templateMapper.selectById(id);
        if (tpl == null) {
            throw new BusinessException(404, "电子协议模板不存在");
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            Long ownSchoolId = resolveSchoolIdForActor(actor);
            if (!Objects.equals(ownSchoolId, tpl.getSchoolId())) {
                throw new BusinessException(403, "无权修改平台默认或其他驾校协议模板");
            }
        } else if (!Roles.ADMIN.equals(actor.getRoleCode())) {
            throw new BusinessException(403, "仅驾校或平台管理员可修改协议模板");
        }

        String sanitizedHtml = sanitizeAndRequireHtml(req.getContentHtml());

        tpl.setTitle(req.getTitle().trim());
        tpl.setVersion(req.getVersion().trim());
        tpl.setContentHtml(sanitizedHtml);
        tpl.setClausesJson(trimToNull(req.getClausesJson()));
        tpl.setIsDefault(Integer.valueOf(1).equals(req.getIsDefault()) ? 1 : 0);
        if (req.getStatus() != null && !req.getStatus().isBlank()) {
            tpl.setStatus(normalizeStatus(req.getStatus()));
        }

        templateMapper.updateById(tpl);
        if (Integer.valueOf(1).equals(tpl.getIsDefault())) {
            templateMapper.clearDefaultForSchool(tpl.getSchoolId(), tpl.getId());
        }
        return tpl;
    }

    @Transactional(rollbackFor = Exception.class)
    public BizTrainingAgreement signAndArchiveAgreement(
            BizTuitionOrder order,
            SysSchool school,
            BizTrainingPackage pkg,
            SysStudent student,
            String rawIdCardInput,
            List<BizTuitionBill> bills,
            String signedIp) {
        LocalDateTime now = nowSec();
        ResolvedTemplate resolved = resolveTemplate(pkg, school.getId());

        String idCardMasked = resolveMaskedIdCard(student, rawIdCardInput);
        String agreementNo = generateAgreementNo(now);

        Map<String, Object> partyA = new LinkedHashMap<>();
        partyA.put("schoolId", school.getId());
        partyA.put("name", safeStr(school.getName()));
        partyA.put("shortName", safeStr(school.getShortName()));
        partyA.put("licenseNo", safeStr(school.getLicenseNo()));
        partyA.put("address", safeStr(school.getAddress()));
        partyA.put("contactPhone", safeStr(school.getContactPhone()));

        Map<String, Object> partyB = new LinkedHashMap<>();
        partyB.put("studentUserId", order.getStudentUserId());
        partyB.put("applicantName", safeStr(order.getApplicantName()));
        partyB.put("phone", safeStr(order.getPhone()));
        partyB.put("email", safeStr(order.getEmail()));
        partyB.put("idCardMasked", idCardMasked);

        Map<String, Object> pkgSnap = new LinkedHashMap<>();
        pkgSnap.put("packageId", pkg.getId());
        pkgSnap.put("packageCode", safeStr(pkg.getPackageCode()));
        pkgSnap.put("packageName", safeStr(pkg.getName()));
        pkgSnap.put("licenseType", safeStr(pkg.getLicenseType()));
        pkgSnap.put("trainingMode", safeStr(pkg.getTrainingMode()));
        pkgSnap.put("includedHours", pkg.getIncludedHours());
        pkgSnap.put("totalAmount", order.getTotalAmount());
        pkgSnap.put("paymentMode", order.getPaymentMode());
        pkgSnap.put("phaseCount", bills == null ? 1 : bills.size());

        String renderedHtml = renderAgreementHtml(
                resolved, agreementNo, order, school, pkg, idCardMasked, bills, now, signedIp);
        byte[] utf8Bytes = renderedHtml.getBytes(StandardCharsets.UTF_8);
        String sha256 = sha256Hex(utf8Bytes);

        BizTrainingAgreement agreement = new BizTrainingAgreement();
        agreement.setAgreementNo(agreementNo);
        agreement.setOrderId(order.getId());
        agreement.setTemplateId(resolved.templateId());
        agreement.setTemplateVersion(resolved.version());
        agreement.setSchoolId(school.getId());
        agreement.setStudentUserId(order.getStudentUserId());
        agreement.setEnrollmentId(order.getEnrollmentId());
        agreement.setTitle(resolved.title());
        agreement.setPartyASnapshotJson(writeJson(partyA));
        agreement.setPartyBSnapshotJson(writeJson(partyB));
        agreement.setPackageSnapshotJson(writeJson(pkgSnap));
        agreement.setContentHtml(renderedHtml);
        agreement.setContentSha256(sha256);
        agreement.setStatus(STATUS_SIGNED);
        agreement.setSignedIp(trimToNull(signedIp));
        agreement.setSignedAt(now);
        agreement.setCreateTime(now);

        agreementMapper.insert(agreement);

        Long archiveFileId = archiveToObjectStorage(agreement, utf8Bytes, now);
        if (archiveFileId != null) {
            agreement.setArchiveFileId(archiveFileId);
            agreementMapper.updateById(agreement);
        }

        return agreement;
    }

    public TrainingAgreementVO getAgreement(SecurityUser actor, Long id) {
        BizTrainingAgreement agreement = loadAuthorizedAgreement(actor, id);
        SysSchool school = schoolMapper.selectById(agreement.getSchoolId());
        return toVO(agreement, school == null ? null : school.getName());
    }

    public ArchiveDownload downloadArchive(SecurityUser actor, Long id) {
        BizTrainingAgreement agreement = loadAuthorizedAgreement(actor, id);
        byte[] bytes = null;
        if (agreement.getArchiveFileId() != null && objectStorageService != null) {
            SysMediaFile mediaFile = mediaFileMapper.selectById(agreement.getArchiveFileId());
            if (mediaFile != null && !Integer.valueOf(1).equals(mediaFile.getDeleted())) {
                try {
                    StoredObjectData stored = objectStorageService.getObject(mediaFile.getObjectKey());
                    if (stored != null && stored.content() != null && stored.content().length > 0) {
                        bytes = stored.content();
                    }
                } catch (RuntimeException ex) {
                    log.warn("agreement_archive_storage_read_failed agreementId={} fileId={} error={}",
                            agreement.getId(), agreement.getArchiveFileId(), ex.getMessage());
                }
            }
        }
        if (bytes == null) {
            String html = agreement.getContentHtml() == null ? "" : agreement.getContentHtml();
            bytes = html.getBytes(StandardCharsets.UTF_8);
        }
        return new ArchiveDownload(agreement.getAgreementNo(), bytes);
    }

    public TrainingAgreementVO toVO(BizTrainingAgreement entity, String schoolName) {
        if (entity == null) {
            return null;
        }
        TrainingAgreementVO vo = new TrainingAgreementVO();
        vo.setId(entity.getId());
        vo.setAgreementNo(entity.getAgreementNo());
        vo.setOrderId(entity.getOrderId());
        vo.setTemplateId(entity.getTemplateId());
        vo.setTemplateVersion(entity.getTemplateVersion());
        vo.setSchoolId(entity.getSchoolId());
        vo.setSchoolName(schoolName);
        vo.setStudentUserId(entity.getStudentUserId());
        vo.setEnrollmentId(entity.getEnrollmentId());
        vo.setTitle(entity.getTitle());
        vo.setPartyASnapshotJson(entity.getPartyASnapshotJson());
        vo.setPartyBSnapshotJson(entity.getPartyBSnapshotJson());
        vo.setPackageSnapshotJson(entity.getPackageSnapshotJson());
        vo.setContentHtml(entity.getContentHtml());
        vo.setContentSha256(entity.getContentSha256());
        vo.setArchiveFileId(entity.getArchiveFileId());
        vo.setStatus(entity.getStatus());
        vo.setSignedIp(entity.getSignedIp());
        vo.setSignedAt(entity.getSignedAt());
        vo.setCreateTime(entity.getCreateTime());
        return vo;
    }

    /**
     * 剥离危险标签与脚本向量：&lt;script&gt;、&lt;iframe&gt;、&lt;object&gt;、&lt;embed&gt;、on*= 事件、
     * javascript:/vbscript:/data:text/html URI。
     */
    public static String sanitizeHtmlTemplate(String rawHtml) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return "";
        }
        String sanitized = rawHtml;
        sanitized = SCRIPT_BLOCK.matcher(sanitized).replaceAll("");
        sanitized = IFRAME_BLOCK.matcher(sanitized).replaceAll("");
        sanitized = OBJECT_BLOCK.matcher(sanitized).replaceAll("");
        sanitized = EMBED_BLOCK.matcher(sanitized).replaceAll("");
        sanitized = SVG_BLOCK.matcher(sanitized).replaceAll("");
        sanitized = MATH_BLOCK.matcher(sanitized).replaceAll("");
        sanitized = DANGEROUS_SINGLE_TAGS.matcher(sanitized).replaceAll("");
        sanitized = sanitizeAttributesInsideTags(sanitized);
        sanitized = JAVASCRIPT_URI.matcher(sanitized).replaceAll("blocked:");
        sanitized = VBSCRIPT_URI.matcher(sanitized).replaceAll("blocked:");
        sanitized = DATA_HTML_URI.matcher(sanitized).replaceAll("blocked:text/plain");
        return sanitized.trim();
    }

    private static String sanitizeAttributesInsideTags(String html) {
        var matcher = HTML_TAG_PATTERN.matcher(html);
        StringBuilder sb = new StringBuilder(html.length());
        while (matcher.find()) {
            String tag = matcher.group();
            String cleanedTag = tag;
            while (EVENT_HANDLER_ATTR.matcher(cleanedTag).find()) {
                cleanedTag = EVENT_HANDLER_ATTR.matcher(cleanedTag).replaceAll("");
            }
            String decodedTag = decodeNumericAndUriEntities(cleanedTag);
            if (JAVASCRIPT_URI.matcher(decodedTag).find()
                    || VBSCRIPT_URI.matcher(decodedTag).find()
                    || DATA_HTML_URI.matcher(decodedTag).find()) {
                cleanedTag = JAVASCRIPT_URI.matcher(decodedTag).replaceAll("blocked:");
                cleanedTag = VBSCRIPT_URI.matcher(cleanedTag).replaceAll("blocked:");
                cleanedTag = DATA_HTML_URI.matcher(cleanedTag).replaceAll("blocked:text/plain");
            }
            matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(cleanedTag));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String decodeNumericAndUriEntities(String input) {
        String step1 = NAMED_URI_ENTITY.matcher(input).replaceAll(match -> {
            String token = match.group().toLowerCase(Locale.ROOT);
            if ("&colon;".equals(token)) {
                return ":";
            }
            return " ";
        });
        var m = NUMERIC_ENTITY.matcher(step1);
        StringBuilder sb = new StringBuilder(step1.length());
        while (m.find()) {
            String replacement = "";
            try {
                int cp = m.group(1) != null
                        ? Integer.parseInt(m.group(1), 16)
                        : Integer.parseInt(m.group(2), 10);
                if (cp > 0 && cp <= 0x10FFFF && cp != '<' && cp != '>' && cp != '"' && cp != '\'') {
                    replacement = new String(Character.toChars(cp));
                }
            } catch (IllegalArgumentException ignored) {
                replacement = "";
            }
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private Long archiveToObjectStorage(BizTrainingAgreement agreement, byte[] bytes, LocalDateTime now) {
        if (objectStorageService == null) {
            return null;
        }
        String dateDir = ARCHIVE_DATE_FMT.format(now.toLocalDate());
        String objectKey = "agreements/" + dateDir + "/" + UUID.randomUUID().toString().replace("-", "") + ".html";
        try {
            objectStorageService.putObject(objectKey, bytes, "text/html; charset=utf-8");
        } catch (RuntimeException ex) {
            log.warn("agreement_archive_put_failed agreementNo={} key={} error={}",
                    agreement.getAgreementNo(), objectKey, ex.getMessage());
            return null;
        }

        SysMediaFile mediaFile = new SysMediaFile();
        mediaFile.setObjectKey(objectKey);
        mediaFile.setStorageProvider(objectStorageService.providerName());
        mediaFile.setBucket(ObjectStorageService.PROVIDER_S3.equals(objectStorageService.providerName())
                && storageProperties != null && storageProperties.getS3() != null
                ? storageProperties.getS3().getBucket()
                : null);
        mediaFile.setBizScope(MediaStorageService.SCOPE_AGREEMENT_DOC);
        mediaFile.setVisibility(MediaFileValidator.VISIBILITY_PRIVATE);
        mediaFile.setOriginalFilename("agreement-" + agreement.getAgreementNo() + ".html");
        mediaFile.setMimeType("text/html");
        mediaFile.setSizeBytes((long) bytes.length);
        mediaFile.setSha256(agreement.getContentSha256());
        mediaFile.setUploaderUserId(agreement.getStudentUserId());
        mediaFile.setSchoolId(agreement.getSchoolId());
        mediaFile.setOwnerRefType(OWNER_REF_TYPE_AGREEMENT);
        mediaFile.setOwnerRefId(agreement.getId());
        mediaFile.setBindStatus(MediaStorageService.BIND_BOUND);
        mediaFile.setDeleted(0);
        mediaFile.setCreateTime(now);

        try {
            mediaFileMapper.insert(mediaFile);
            return mediaFile.getId();
        } catch (RuntimeException ex) {
            try {
                objectStorageService.deleteObject(objectKey);
            } catch (RuntimeException cleanupEx) {
                log.warn("agreement_archive_cleanup_failed key={}", objectKey, cleanupEx);
            }
            log.warn("agreement_media_insert_failed agreementNo={} error={}",
                    agreement.getAgreementNo(), ex.getMessage());
            return null;
        }
    }

    private BizTrainingAgreement loadAuthorizedAgreement(SecurityUser actor, Long id) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        if (id == null) {
            throw new BusinessException(400, "协议ID不能为空");
        }
        BizTrainingAgreement agreement = agreementMapper.selectById(id);
        if (agreement == null) {
            throw new BusinessException(404, "电子培训协议不存在");
        }
        if (Roles.ADMIN.equals(actor.getRoleCode())) {
            return agreement;
        }
        if (Roles.STUDENT.equals(actor.getRoleCode())) {
            if (!Objects.equals(actor.getId(), agreement.getStudentUserId())) {
                throw new BusinessException(403, "无权查看他人电子培训协议");
            }
            return agreement;
        }
        if (Roles.SCHOOL.equals(actor.getRoleCode())) {
            Long ownSchoolId = resolveSchoolIdForActor(actor);
            if (!Objects.equals(ownSchoolId, agreement.getSchoolId())) {
                throw new BusinessException(403, "无权查看其他驾校的电子培训协议");
            }
            return agreement;
        }
        throw new BusinessException(403, "无权查看电子培训协议");
    }

    private ResolvedTemplate resolveTemplate(BizTrainingPackage pkg, Long schoolId) {
        if (pkg.getAgreementTemplateId() != null) {
            BizAgreementTemplate specified = templateMapper.selectById(pkg.getAgreementTemplateId());
            if (specified != null && "ACTIVE".equals(specified.getStatus())
                    && (Objects.equals(specified.getSchoolId(), schoolId)
                    || Objects.equals(specified.getSchoolId(), 0L))) {
                return ResolvedTemplate.from(specified);
            }
        }
        BizAgreementTemplate schoolTpl = findPreferredTemplate(schoolId);
        if (schoolTpl != null) {
            return ResolvedTemplate.from(schoolTpl);
        }
        BizAgreementTemplate platformTpl = findPreferredTemplate(0L);
        if (platformTpl != null) {
            return ResolvedTemplate.from(platformTpl);
        }
        return new ResolvedTemplate(0L, BUILTIN_DEFAULT_TITLE, BUILTIN_DEFAULT_VERSION, BUILTIN_DEFAULT_HTML);
    }

    private BizAgreementTemplate findPreferredTemplate(Long schoolId) {
        BizAgreementTemplate defaultTpl = templateMapper.selectOne(new LambdaQueryWrapper<BizAgreementTemplate>()
                .eq(BizAgreementTemplate::getSchoolId, schoolId)
                .eq(BizAgreementTemplate::getStatus, "ACTIVE")
                .eq(BizAgreementTemplate::getIsDefault, 1)
                .orderByDesc(BizAgreementTemplate::getId)
                .last("LIMIT 1"));
        if (defaultTpl != null) {
            return defaultTpl;
        }
        return templateMapper.selectOne(new LambdaQueryWrapper<BizAgreementTemplate>()
                .eq(BizAgreementTemplate::getSchoolId, schoolId)
                .eq(BizAgreementTemplate::getStatus, "ACTIVE")
                .orderByDesc(BizAgreementTemplate::getId)
                .last("LIMIT 1"));
    }

    private String renderAgreementHtml(
            ResolvedTemplate template,
            String agreementNo,
            BizTuitionOrder order,
            SysSchool school,
            BizTrainingPackage pkg,
            String idCardMasked,
            List<BizTuitionBill> bills,
            LocalDateTime signedAt,
            String signedIp) {
        String sanitizedTemplate = sanitizeHtmlTemplate(template.contentHtml());
        if (sanitizedTemplate.isBlank()) {
            sanitizedTemplate = BUILTIN_DEFAULT_HTML;
        }

        String installmentSummary = buildInstallmentSummary(bills);
        String paymentModeLabel = "INSTALLMENT".equalsIgnoreCase(order.getPaymentMode()) ? "分期付款" : "全款支付";
        String includedHours = pkg.getIncludedHours() == null ? "按驾校标准" : pkg.getIncludedHours().toPlainString();

        Map<String, String> values = new LinkedHashMap<>();
        values.put("{{title}}", escape(template.title()));
        values.put("{{templateVersion}}", escape(template.version()));
        values.put("{{agreementNo}}", escape(agreementNo));
        values.put("{{orderNo}}", escape(order.getOrderNo()));
        values.put("{{schoolName}}", escape(school.getName()));
        values.put("{{schoolShortName}}", escape(school.getShortName()));
        values.put("{{schoolLicenseNo}}", escape(orFallback(school.getLicenseNo(), "待完善")));
        values.put("{{schoolAddress}}", escape(orFallback(school.getAddress(), "详询驾校")));
        values.put("{{schoolPhone}}", escape(orFallback(school.getContactPhone(), "详询驾校")));
        values.put("{{studentName}}", escape(order.getApplicantName()));
        values.put("{{studentPhone}}", escape(order.getPhone()));
        values.put("{{studentEmail}}", escape(orFallback(order.getEmail(), "-")));
        values.put("{{studentIdCardMasked}}", escape(orFallback(idCardMasked, "未提供")));
        values.put("{{packageCode}}", escape(pkg.getPackageCode()));
        values.put("{{packageName}}", escape(pkg.getName()));
        values.put("{{licenseType}}", escape(pkg.getLicenseType()));
        values.put("{{trainingMode}}", escape(pkg.getTrainingMode()));
        values.put("{{includedHours}}", escape(includedHours));
        values.put("{{totalAmount}}", escape(order.getTotalAmount().toPlainString()));
        values.put("{{paymentModeLabel}}", escape(paymentModeLabel));
        values.put("{{installmentSummary}}", escape(installmentSummary));
        values.put("{{signedAt}}", escape(DISPLAY_TIME_FMT.format(signedAt)));
        values.put("{{signedIp}}", escape(orFallback(signedIp, "-")));

        String rendered = sanitizedTemplate;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            rendered = rendered.replace(entry.getKey(), entry.getValue());
        }
        return sanitizeHtmlTemplate(rendered);
    }

    private String resolveMaskedIdCard(SysStudent student, String rawIdCardInput) {
        if (student != null) {
            String fromStudent = piiCryptoService.resolveMasked(student.getIdCardMasked(), student.getIdCardNo());
            if (fromStudent != null && !fromStudent.isBlank()) {
                return fromStudent;
            }
        }
        if (rawIdCardInput != null && !rawIdCardInput.isBlank()) {
            return PiiCryptoService.maskIdCard(rawIdCardInput);
        }
        return "未提供";
    }

    private static String buildInstallmentSummary(List<BizTuitionBill> bills) {
        if (bills == null || bills.isEmpty()) {
            return "一次性全款支付";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bills.size(); i++) {
            BizTuitionBill b = bills.get(i);
            if (i > 0) {
                sb.append("；");
            }
            sb.append("第").append(b.getPhaseNo()).append("期（")
                    .append(b.getPhaseTitle()).append(" ¥").append(b.getAmount().toPlainString())
                    .append("）");
        }
        return sb.toString();
    }

    private Long resolveSchoolIdForActor(SecurityUser actor) {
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

    private String sanitizeAndRequireHtml(String rawHtml) {
        String sanitized = sanitizeHtmlTemplate(rawHtml);
        if (sanitized.isBlank()) {
            throw new BusinessException(400, "协议正文在安全过滤后不能为空");
        }
        return sanitized;
    }

    private static String normalizeStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ACTIVE";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(upper) && !"INACTIVE".equals(upper)) {
            throw new BusinessException(400, "不支持的模板状态: " + raw);
        }
        return upper;
    }

    private String generateAgreementNo(LocalDateTime now) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return "AGR" + NO_DATE_FMT.format(now) + suffix;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(500, "生成协议快照失败");
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String escape(String value) {
        String safe = value == null ? "" : value;
        safe = JAVASCRIPT_URI.matcher(safe).replaceAll("blocked:");
        safe = VBSCRIPT_URI.matcher(safe).replaceAll("blocked:");
        safe = DATA_HTML_URI.matcher(safe).replaceAll("blocked:text/plain");
        return HtmlUtils.htmlEscape(safe);
    }

    private static String safeStr(String value) {
        return value == null ? "" : value.trim();
    }

    private static String orFallback(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim();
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

    private record ResolvedTemplate(Long templateId, String title, String version, String contentHtml) {
        static ResolvedTemplate from(BizAgreementTemplate tpl) {
            return new ResolvedTemplate(tpl.getId(), tpl.getTitle(), tpl.getVersion(), tpl.getContentHtml());
        }
    }

    public record ArchiveDownload(String agreementNo, byte[] content) {
    }
}
