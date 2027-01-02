package com.jiakao.ydt.storage;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * 媒体元数据治理、上传校验、原子绑定、签名刷新与权限删除核心服务（包 2 §3.2 / §3.3）。
 */
@Slf4j
@Service
public class MediaStorageService {

    public static final String BIND_PENDING = "PENDING_BIND";
    public static final String BIND_BOUND = "BOUND";
    public static final String BIND_DELETED = "DELETED";

    public static final String REF_CHAT_MESSAGE = "CHAT_MESSAGE";
    public static final String REF_REVIEW_APPEAL = "REVIEW_APPEAL";
    public static final String SCOPE_AGREEMENT_DOC = "AGREEMENT_DOC";
    public static final String SCOPE_COMPLIANCE_EXPORT = "COMPLIANCE_EXPORT";

    public record PrivateFilePayload(
            StoredObjectData data,
            String originalFilename,
            boolean attachment
    ) {
    }

    private static final DateTimeFormatter PATH_DATE_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final StorageProperties storageProperties;
    private final ObjectStorageService objectStorageService;
    private final MediaFileValidator fileValidator;
    private final MediaUrlSigner urlSigner;
    private final SysMediaFileMapper mediaFileMapper;
    private final BizChatMessageMapper chatMessageMapper;
    private final BizChatParticipantMapper chatParticipantMapper;
    private final PublicRateLimitGuard rateLimitGuard;
    private final Clock clock;

    @Autowired
    public MediaStorageService(
            StorageProperties storageProperties,
            ObjectStorageService objectStorageService,
            MediaFileValidator fileValidator,
            MediaUrlSigner urlSigner,
            SysMediaFileMapper mediaFileMapper,
            BizChatMessageMapper chatMessageMapper,
            BizChatParticipantMapper chatParticipantMapper,
            PublicRateLimitGuard rateLimitGuard) {
        this(storageProperties, objectStorageService, fileValidator, urlSigner,
                mediaFileMapper, chatMessageMapper, chatParticipantMapper, rateLimitGuard, Clock.systemDefaultZone());
    }

    public MediaStorageService(
            StorageProperties storageProperties,
            ObjectStorageService objectStorageService,
            MediaFileValidator fileValidator,
            MediaUrlSigner urlSigner,
            SysMediaFileMapper mediaFileMapper,
            BizChatMessageMapper chatMessageMapper,
            BizChatParticipantMapper chatParticipantMapper,
            PublicRateLimitGuard rateLimitGuard,
            Clock clock) {
        this.storageProperties = Objects.requireNonNull(storageProperties, "storageProperties");
        this.objectStorageService = Objects.requireNonNull(objectStorageService, "objectStorageService");
        this.fileValidator = Objects.requireNonNull(fileValidator, "fileValidator");
        this.urlSigner = Objects.requireNonNull(urlSigner, "urlSigner");
        this.mediaFileMapper = Objects.requireNonNull(mediaFileMapper, "mediaFileMapper");
        this.chatMessageMapper = chatMessageMapper;
        this.chatParticipantMapper = chatParticipantMapper;
        this.rateLimitGuard = rateLimitGuard;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    public MediaUploadVO uploadForActor(
            ChatIdentity actor,
            MultipartFile file,
            String scope,
            Integer durationSec,
            HttpServletRequest request) {
        if (actor == null) {
            throw new BusinessException(401, "请先登录或开启在线咨询会话");
        }
        if (rateLimitGuard != null) {
            rateLimitGuard.checkFileUpload(actor.identityKey(), actor.isGuest());
        }
        byte[] bytes = readBytes(file);
        MediaFileValidator.ValidatedMedia validated = fileValidator.validate(
                scope, bytes, file.getOriginalFilename(), actor.roleCode(), actor.isGuest(), durationSec);

        LocalDateTime now = nowSec();
        String objectKey = generateObjectKey(validated.scope(), validated.extension(), now.toLocalDate());
        objectStorageService.putObject(objectKey, bytes, validated.mimeType());

        boolean requiresLateBind = MediaFileValidator.SCOPE_CHAT_MEDIA.equals(validated.scope())
                || MediaFileValidator.SCOPE_APPEAL_EVIDENCE.equals(validated.scope())
                || MediaFileValidator.SCOPE_QUALIFICATION_DOC.equals(validated.scope());

        SysMediaFile entity = new SysMediaFile();
        entity.setObjectKey(objectKey);
        entity.setStorageProvider(objectStorageService.providerName());
        entity.setBucket(ObjectStorageService.PROVIDER_S3.equals(objectStorageService.providerName())
                ? storageProperties.getS3().getBucket() : null);
        entity.setBizScope(validated.scope());
        entity.setVisibility(validated.visibility());
        entity.setOriginalFilename(validated.safeOriginalFilename());
        entity.setMimeType(validated.mimeType());
        entity.setSizeBytes(validated.sizeBytes());
        entity.setSha256(validated.sha256());
        entity.setDurationSec(validated.durationSec());
        entity.setWidth(validated.width());
        entity.setHeight(validated.height());
        entity.setUploaderUserId(actor.isUser() ? actor.userId() : null);
        entity.setUploaderGuestSessionId(actor.isGuest() ? actor.guestSessionId() : null);
        entity.setSchoolId(actor.schoolId());
        if (requiresLateBind) {
            entity.setBindStatus(BIND_PENDING);
            entity.setExpiresAt(now.plusSeconds(Math.max(300L, storageProperties.getOnboardingBindTtlSeconds())));
        } else {
            entity.setBindStatus(BIND_BOUND);
            entity.setOwnerRefType(validated.scope());
            entity.setOwnerRefId(actor.userId());
            entity.setExpiresAt(null);
        }
        entity.setDeleted(0);
        entity.setCreateTime(now);

        persistWithStorageCleanup(entity, objectKey);

        String accessUrl = buildAccessUrl(entity);
        return new MediaUploadVO(
                entity.getId(),
                entity.getBizScope(),
                entity.getVisibility(),
                accessUrl,
                accessUrl,
                entity.getMimeType(),
                entity.getSizeBytes(),
                entity.getDurationSec(),
                entity.getWidth(),
                entity.getHeight(),
                null
        );
    }

    public MediaUploadVO uploadForOnboarding(MultipartFile file, HttpServletRequest request) {
        if (rateLimitGuard != null) {
            rateLimitGuard.checkOnboardingUpload(request);
        }
        byte[] bytes = readBytes(file);
        MediaFileValidator.ValidatedMedia validated = fileValidator.validateOnboarding(bytes, file.getOriginalFilename());

        LocalDateTime now = nowSec();
        LocalDateTime expiresAt = now.plusSeconds(Math.max(300L, storageProperties.getOnboardingBindTtlSeconds()));
        String objectKey = generateObjectKey(validated.scope(), validated.extension(), now.toLocalDate());
        objectStorageService.putObject(objectKey, bytes, validated.mimeType());

        SysMediaFile entity = new SysMediaFile();
        entity.setObjectKey(objectKey);
        entity.setStorageProvider(objectStorageService.providerName());
        entity.setBucket(ObjectStorageService.PROVIDER_S3.equals(objectStorageService.providerName())
                ? storageProperties.getS3().getBucket() : null);
        entity.setBizScope(MediaFileValidator.SCOPE_QUALIFICATION_DOC);
        entity.setVisibility(MediaFileValidator.VISIBILITY_PRIVATE);
        entity.setOriginalFilename(validated.safeOriginalFilename());
        entity.setMimeType(validated.mimeType());
        entity.setSizeBytes(validated.sizeBytes());
        entity.setSha256(validated.sha256());
        entity.setWidth(validated.width());
        entity.setHeight(validated.height());
        entity.setBindStatus(BIND_PENDING);
        entity.setExpiresAt(expiresAt);
        entity.setDeleted(0);
        entity.setCreateTime(now);

        persistWithStorageCleanup(entity, objectKey);

        String previewUrl = urlSigner.signPrivateUrl(entity.getId());
        String bindToken = urlSigner.generateOnboardingBindToken(
                entity.getId(), entity.getObjectKey(), MediaFileValidator.SCOPE_QUALIFICATION_DOC, expiresAt);

        return new MediaUploadVO(
                entity.getId(),
                entity.getBizScope(),
                entity.getVisibility(),
                previewUrl,
                previewUrl,
                entity.getMimeType(),
                entity.getSizeBytes(),
                null,
                entity.getWidth(),
                entity.getHeight(),
                bindToken
        );
    }

    public SysMediaFile bindPendingQualification(Long fileId, String bindToken, String ownerRefType, Long ownerRefId) {
        if (fileId == null || ownerRefId == null || ownerRefType == null || ownerRefType.isBlank()) {
            throw new BusinessException(400, "资质附件绑定参数不完整");
        }
        if (bindToken == null || bindToken.isBlank()) {
            throw new BusinessException(400, "缺少资质附件绑定凭证");
        }
        SysMediaFile file = mediaFileMapper.selectById(fileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw new BusinessException(404, "资质附件不存在或已删除");
        }
        if (!MediaFileValidator.SCOPE_QUALIFICATION_DOC.equals(file.getBizScope())) {
            throw new BusinessException(400, "该文件不是入驻资质附件");
        }
        if (!BIND_PENDING.equals(file.getBindStatus())) {
            throw new BusinessException(400, "资质附件已被绑定或已失效，请重新上传");
        }
        if (!urlSigner.verifyOnboardingBindToken(
                file.getId(), file.getObjectKey(), MediaFileValidator.SCOPE_QUALIFICATION_DOC, file.getExpiresAt(), bindToken)) {
            throw new BusinessException(403, "资质附件绑定凭证无效或已过期");
        }
        int updated = mediaFileMapper.bindPendingFile(
                fileId, MediaFileValidator.SCOPE_QUALIFICATION_DOC, ownerRefType.trim().toUpperCase(Locale.ROOT), ownerRefId, nowSec());
        if (updated != 1) {
            throw new BusinessException(400, "资质附件已被使用或已过期，请重新上传");
        }
        file.setBindStatus(BIND_BOUND);
        file.setOwnerRefType(ownerRefType.trim().toUpperCase(Locale.ROOT));
        file.setOwnerRefId(ownerRefId);
        file.setExpiresAt(null);
        return file;
    }

    public SysMediaFile bindAppealEvidence(Long fileId, Long schoolId, Long appealId) {
        if (fileId == null || schoolId == null || appealId == null) {
            throw new BusinessException(400, "申诉佐证绑定参数不完整");
        }
        SysMediaFile file = mediaFileMapper.selectById(fileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw new BusinessException(404, "申诉佐证附件不存在或已删除");
        }
        if (!MediaFileValidator.SCOPE_APPEAL_EVIDENCE.equals(file.getBizScope())) {
            throw new BusinessException(400, "该文件不是评价申诉佐证图");
        }
        if (!Objects.equals(schoolId, file.getSchoolId())) {
            throw new BusinessException(403, "无权引用其他驾校的申诉佐证附件");
        }
        if (!BIND_PENDING.equals(file.getBindStatus())) {
            throw new BusinessException(400, "申诉佐证附件已被绑定或已过期，请重新上传");
        }
        int updated = mediaFileMapper.bindPendingFile(
                fileId, MediaFileValidator.SCOPE_APPEAL_EVIDENCE, REF_REVIEW_APPEAL, appealId, nowSec());
        if (updated != 1) {
            throw new BusinessException(400, "申诉佐证附件已被绑定或已过期，请重新上传");
        }
        file.setBindStatus(BIND_BOUND);
        file.setOwnerRefType(REF_REVIEW_APPEAL);
        file.setOwnerRefId(appealId);
        file.setExpiresAt(null);
        return file;
    }

    /**
     * IM 发送前只读前置校验（严禁在此阶段改写 DB，以完整兼容 {@code clientMsgId} 幂等重试）。
     */
    public SysMediaFile verifyChatMediaBeforeSend(ChatIdentity actor, Long fileId, String expectedCategory) {
        if (actor == null) {
            throw new BusinessException(401, "请先登录或开启在线咨询会话");
        }
        if (fileId == null) {
            throw new BusinessException(400, "媒体消息缺少有效 fileId");
        }
        SysMediaFile file = mediaFileMapper.selectById(fileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted()) || BIND_DELETED.equals(file.getBindStatus())) {
            throw new BusinessException(404, "媒体文件不存在或已删除");
        }
        if (!MediaFileValidator.SCOPE_CHAT_MEDIA.equals(file.getBizScope())) {
            throw new BusinessException(400, "该文件不可用于聊天消息");
        }
        boolean ownsFile = actor.isUser()
                ? Objects.equals(actor.userId(), file.getUploaderUserId())
                : Objects.equals(actor.guestSessionId(), file.getUploaderGuestSessionId());
        if (!ownsFile) {
            throw new BusinessException(403, "无权发送他人上传的媒体文件");
        }

        String cat = expectedCategory == null ? "" : expectedCategory.trim().toUpperCase(Locale.ROOT);
        String mime = file.getMimeType() == null ? "" : file.getMimeType().toLowerCase(Locale.ROOT);
        if (MediaFileValidator.CATEGORY_IMAGE.equals(cat)) {
            if (!mime.startsWith("image/")) {
                throw new BusinessException(400, "文件类型与图片消息不匹配");
            }
        } else if (MediaFileValidator.CATEGORY_AUDIO.equals(cat)) {
            if (actor.isGuest()) {
                throw new BusinessException(403, "游客暂不支持发送语音消息");
            }
            if (!mime.startsWith("audio/")) {
                throw new BusinessException(400, "文件类型与语音消息不匹配");
            }
            if (file.getDurationSec() == null || file.getDurationSec() < 1 || file.getDurationSec() > 60) {
                throw new BusinessException(400, "语音时长须在 1 至 60 秒之间");
            }
        } else {
            throw new BusinessException(400, "不支持的聊天媒体类型: " + expectedCategory);
        }

        if (BIND_PENDING.equals(file.getBindStatus())
                && file.getExpiresAt() != null
                && !file.getExpiresAt().isAfter(nowSec())) {
            throw new BusinessException(400, "媒体文件已过期，请重新上传");
        }
        return file;
    }

    /**
     * IM 消息写库成功后调用，原子 CAS 将 {@code PENDING_BIND -> BOUND}。
     */
    public void bindChatMediaToMessage(Long fileId, Long messageId) {
        if (fileId == null || messageId == null) {
            throw new BusinessException(400, "聊天媒体绑定参数不完整");
        }
        int updated = mediaFileMapper.bindPendingFile(
                fileId, MediaFileValidator.SCOPE_CHAT_MEDIA, REF_CHAT_MESSAGE, messageId, nowSec());
        if (updated == 1) {
            return;
        }
        SysMediaFile existing = mediaFileMapper.selectById(fileId);
        if (existing != null
                && !Integer.valueOf(1).equals(existing.getDeleted())
                && BIND_BOUND.equals(existing.getBindStatus())
                && REF_CHAT_MESSAGE.equals(existing.getOwnerRefType())
                && Objects.equals(messageId, existing.getOwnerRefId())) {
            return;
        }
        throw new BusinessException(400, "媒体文件已被其他消息使用或已过期");
    }

    /**
     * 仅限内部后端（PIPL 个人数据脱敏导出）调用：直接写入私有 ZIP 导出文件并绑定至归属用户。
     * 用户上传端点 {@link MediaFileValidator} 依然严格拒绝 ZIP 压缩包。
     */
    public SysMediaFile storeComplianceExport(Long userId, byte[] zipBytes, String filename, long ttlSeconds) {
        if (userId == null) {
            throw new BusinessException(400, "导出用户标识不能为空");
        }
        if (zipBytes == null || zipBytes.length == 0) {
            throw new BusinessException(400, "导出数据包内容为空");
        }
        String safeName = sanitizeExportFilename(filename);
        LocalDateTime now = nowSec();
        long effectiveTtl = ttlSeconds > 0 ? ttlSeconds : 86400L;
        String objectKey = generateObjectKey(SCOPE_COMPLIANCE_EXPORT, "zip", now.toLocalDate());
        objectStorageService.putObject(objectKey, zipBytes, "application/zip");

        SysMediaFile entity = new SysMediaFile();
        entity.setObjectKey(objectKey);
        entity.setStorageProvider(objectStorageService.providerName());
        entity.setBucket(ObjectStorageService.PROVIDER_S3.equals(objectStorageService.providerName())
                ? storageProperties.getS3().getBucket() : null);
        entity.setBizScope(SCOPE_COMPLIANCE_EXPORT);
        entity.setVisibility(MediaFileValidator.VISIBILITY_PRIVATE);
        entity.setOriginalFilename(safeName);
        entity.setMimeType("application/zip");
        entity.setSizeBytes((long) zipBytes.length);
        entity.setSha256(AwsSigV4Signer.sha256Hex(zipBytes));
        entity.setUploaderUserId(userId);
        entity.setBindStatus(BIND_BOUND);
        entity.setOwnerRefType(SCOPE_COMPLIANCE_EXPORT);
        entity.setOwnerRefId(userId);
        entity.setExpiresAt(now.plusSeconds(effectiveTtl));
        entity.setDeleted(0);
        entity.setCreateTime(now);

        persistWithStorageCleanup(entity, objectKey);
        return entity;
    }

    public String buildSignedComplianceExportUrl(Long fileId, long ttlSeconds) {
        return urlSigner.signPrivateUrl(fileId, null, ttlSeconds > 0 ? ttlSeconds : 86400L);
    }

    public String buildPublicUrl(Long fileId) {
        return urlSigner.buildPublicUrl(fileId);
    }

    public String buildSignedPrivateUrl(Long fileId) {
        return urlSigner.signPrivateUrl(fileId);
    }

    public String buildSignedChatMediaUrl(Long fileId, Long msgId) {
        return urlSigner.signPrivateUrl(fileId, msgId);
    }

    public String buildAccessUrl(SysMediaFile file) {
        if (file == null || file.getId() == null) {
            return null;
        }
        if (MediaFileValidator.VISIBILITY_PUBLIC.equalsIgnoreCase(file.getVisibility())) {
            return buildPublicUrl(file.getId());
        }
        if (MediaFileValidator.SCOPE_CHAT_MEDIA.equals(file.getBizScope())
                && REF_CHAT_MESSAGE.equals(file.getOwnerRefType())
                && file.getOwnerRefId() != null) {
            return buildSignedChatMediaUrl(file.getId(), file.getOwnerRefId());
        }
        return buildSignedPrivateUrl(file.getId());
    }

    public String refreshSignedUrl(SecurityUser actor, Long fileId) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        SysMediaFile file = mediaFileMapper.selectById(fileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw new BusinessException(404, "文件不存在或已删除");
        }
        if (SCOPE_AGREEMENT_DOC.equalsIgnoreCase(file.getBizScope())) {
            throw new BusinessException(403, "电子培训协议不支持通用私密预览链接");
        }
        if (MediaFileValidator.VISIBILITY_PUBLIC.equalsIgnoreCase(file.getVisibility())) {
            return buildPublicUrl(fileId);
        }

        boolean isAdmin = Roles.ADMIN.equals(actor.getRoleCode());
        boolean isUploader = Objects.equals(actor.getId(), file.getUploaderUserId());

        if (SCOPE_COMPLIANCE_EXPORT.equalsIgnoreCase(file.getBizScope())) {
            if (!isUploader) {
                throw new BusinessException(403, "仅数据导出本人可获取下载链接");
            }
            if (file.getExpiresAt() != null && !file.getExpiresAt().isAfter(nowSec())) {
                throw new BusinessException(403, "导出数据包已过期，请重新生成");
            }
            long remainingSeconds = file.getExpiresAt() != null
                    ? Math.max(60L, ChronoUnit.SECONDS.between(nowSec(), file.getExpiresAt()))
                    : 86400L;
            return urlSigner.signPrivateUrl(fileId, null, Math.min(86400L, remainingSeconds));
        }
        if (MediaFileValidator.SCOPE_APPEAL_EVIDENCE.equals(file.getBizScope())) {
            boolean sameSchool = Roles.SCHOOL.equals(actor.getRoleCode())
                    && actor.getSchoolId() != null
                    && Objects.equals(actor.getSchoolId(), file.getSchoolId());
            if (!isAdmin && !sameSchool) {
                throw new BusinessException(403, "仅管理员或所属驾校可预览评价申诉佐证图");
            }
            return buildSignedPrivateUrl(fileId);
        }

        if (MediaFileValidator.SCOPE_QUALIFICATION_DOC.equals(file.getBizScope())) {
            boolean sameSchool = Roles.SCHOOL.equals(actor.getRoleCode())
                    && actor.getSchoolId() != null
                    && (Objects.equals(actor.getSchoolId(), file.getSchoolId())
                    || ("SCHOOL".equals(file.getOwnerRefType()) && Objects.equals(actor.getSchoolId(), file.getOwnerRefId())));
            if (!isAdmin && !isUploader && !sameSchool) {
                throw new BusinessException(403, "无权查看该资质附件");
            }
            return buildSignedPrivateUrl(fileId);
        }

        if (MediaFileValidator.SCOPE_CHAT_MEDIA.equals(file.getBizScope())) {
            if (REF_CHAT_MESSAGE.equals(file.getOwnerRefType()) && file.getOwnerRefId() != null) {
                BizChatMessage msg = chatMessageMapper == null ? null : chatMessageMapper.selectById(file.getOwnerRefId());
                if (msg == null || Integer.valueOf(1).equals(msg.getRecalled())) {
                    throw new BusinessException(404, "消息已撤回，媒体文件不可访问");
                }
                if (!isAdmin && !isUploader && !isConversationParticipant(msg.getConversationId(), actor.getId())) {
                    throw new BusinessException(403, "无权查看该会话媒体文件");
                }
                return buildSignedChatMediaUrl(fileId, msg.getId());
            }
            if (!isAdmin && !isUploader) {
                throw new BusinessException(403, "无权查看该媒体文件");
            }
            return buildSignedPrivateUrl(fileId);
        }

        if (!isAdmin && !isUploader) {
            throw new BusinessException(403, "无权查看该私密文件");
        }
        return buildSignedPrivateUrl(fileId);
    }

    public StoredObjectData loadPublicContent(Long fileId) {
        if (fileId == null) {
            return null;
        }
        SysMediaFile file = mediaFileMapper.selectById(fileId);
        if (file == null
                || Integer.valueOf(1).equals(file.getDeleted())
                || SCOPE_AGREEMENT_DOC.equalsIgnoreCase(file.getBizScope())
                || !MediaFileValidator.VISIBILITY_PUBLIC.equalsIgnoreCase(file.getVisibility())) {
            return null;
        }
        StoredObjectData raw = objectStorageService.getObject(file.getObjectKey());
        if (raw == null) {
            return null;
        }
        return new StoredObjectData(raw.content(), file.getMimeType(), raw.contentLength());
    }

    public StoredObjectData loadPrivateContent(Long fileId, Long msgId, long exp, String sig) {
        PrivateFilePayload payload = loadPrivateFile(fileId, msgId, exp, sig);
        return payload == null ? null : payload.data();
    }

    public PrivateFilePayload loadPrivateFile(Long fileId, Long msgId, long exp, String sig) {
        if (!urlSigner.verifyPrivateSignature(fileId, msgId, exp, sig)) {
            throw new BusinessException(403, "文件签名无效或已过期");
        }
        SysMediaFile file = mediaFileMapper.selectById(fileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            return null;
        }
        if (SCOPE_AGREEMENT_DOC.equalsIgnoreCase(file.getBizScope())) {
            throw new BusinessException(403, "电子培训协议不允许通过通用私密链接访问");
        }
        boolean isComplianceExport = SCOPE_COMPLIANCE_EXPORT.equalsIgnoreCase(file.getBizScope());
        if (isComplianceExport) {
            SecurityUser currentUser = SecurityUtils.requireUser();
            if (!Objects.equals(currentUser.getId(), file.getUploaderUserId())) {
                throw new BusinessException(403, "无权下载他人个人数据导出包");
            }
            if (file.getExpiresAt() != null && !file.getExpiresAt().isAfter(nowSec())) {
                throw new BusinessException(403, "个人数据导出包已过期，请重新导出");
            }
        }
        if (MediaFileValidator.SCOPE_CHAT_MEDIA.equals(file.getBizScope())) {
            Long targetMsgId = msgId != null
                    ? msgId
                    : (REF_CHAT_MESSAGE.equals(file.getOwnerRefType()) ? file.getOwnerRefId() : null);
            if (targetMsgId != null && chatMessageMapper != null) {
                BizChatMessage msg = chatMessageMapper.selectById(targetMsgId);
                if (msg == null || Integer.valueOf(1).equals(msg.getRecalled())) {
                    return null;
                }
            }
        }
        StoredObjectData raw = objectStorageService.getObject(file.getObjectKey());
        if (raw == null) {
            return null;
        }
        return new PrivateFilePayload(
                new StoredObjectData(raw.content(), file.getMimeType(), raw.contentLength()),
                file.getOriginalFilename(),
                isComplianceExport
        );
    }

    @AuditLog(
            module = "STORAGE",
            action = "FILE_DELETE",
            resourceType = "MEDIA_FILE",
            resourceIdSpel = "#fileId",
            summary = "删除对象存储媒体文件")
    public void deleteFile(SecurityUser actor, Long fileId) {
        if (actor == null) {
            throw new BusinessException(401, "未登录");
        }
        SysMediaFile file = mediaFileMapper.selectById(fileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw new BusinessException(404, "文件不存在");
        }

        boolean isAdmin = Roles.ADMIN.equals(actor.getRoleCode());
        if (!isAdmin) {
            if (!Objects.equals(actor.getId(), file.getUploaderUserId())) {
                throw new BusinessException(403, "无权删除他人上传的文件");
            }
            boolean allowNonAdminDelete = BIND_PENDING.equals(file.getBindStatus())
                    || MediaFileValidator.SCOPE_AVATAR.equals(file.getBizScope());
            if (!allowNonAdminDelete) {
                throw new BusinessException(403, "已关联业务记录的附件不支持直接删除");
            }
        }

        file.setDeleted(1);
        file.setBindStatus(BIND_DELETED);
        file.setDeletedAt(nowSec());
        file.setDeletedBy(actor.getId());
        mediaFileMapper.updateById(file);

        try {
            objectStorageService.deleteObject(file.getObjectKey());
        } catch (RuntimeException ex) {
            log.warn("media_physical_delete_failed fileId={} key={} error={}",
                    fileId, file.getObjectKey(), ex.getMessage());
        }
    }

    private boolean isConversationParticipant(Long conversationId, Long userId) {
        if (chatParticipantMapper == null || conversationId == null || userId == null) {
            return false;
        }
        BizChatParticipant participant = chatParticipantMapper.selectOne(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, conversationId)
                .eq(BizChatParticipant::getUserId, userId));
        return participant != null;
    }

    private void persistWithStorageCleanup(SysMediaFile entity, String objectKey) {
        try {
            mediaFileMapper.insert(entity);
        } catch (RuntimeException ex) {
            try {
                objectStorageService.deleteObject(objectKey);
            } catch (RuntimeException cleanupEx) {
                log.warn("media_cleanup_after_db_error_failed key={}", objectKey, cleanupEx);
            }
            throw ex;
        }
    }

    private static byte[] readBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(400, "请选择要上传的文件");
        }
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(400, "读取上传文件失败");
        }
    }

    private static String generateObjectKey(String scope, String ext, LocalDate date) {
        String scopeDir = scope.toLowerCase(Locale.ROOT);
        String dateDir = PATH_DATE_FMT.format(date);
        String uuid = UUID.randomUUID().toString().replace("-", "");
        return scopeDir + "/" + dateDir + "/" + uuid + "." + ext.toLowerCase(Locale.ROOT);
    }

    private static String sanitizeExportFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "personal-data-export.zip";
        }
        String base = filename.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        String cleaned = base.replaceAll("[\\p{Cntrl}<>:\"|?*]", "").trim();
        if (cleaned.isEmpty()) {
            return "personal-data-export.zip";
        }
        if (!cleaned.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            cleaned = cleaned + ".zip";
        }
        return cleaned.length() <= 180 ? cleaned : cleaned.substring(0, 176) + ".zip";
    }

    private LocalDateTime nowSec() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }
}
