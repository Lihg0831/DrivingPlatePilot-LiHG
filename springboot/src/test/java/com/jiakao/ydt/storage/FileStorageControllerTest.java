package com.jiakao.ydt.storage;

import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FileStorageControllerTest {

    private static final byte[] PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x10, 0x00, 0x00, 0x00, 0x10,
            0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88
    };
    private static final byte[] WEBM_BYTES = new byte[]{
            0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0x01, 0x02, 0x03, 0x04,
            0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10
    };

    @TempDir
    Path tempDir;

    private Map<Long, SysMediaFile> db;
    private AtomicLong idSeq;
    private SysMediaFileMapper mediaFileMapper;
    private BizChatMessageMapper chatMessageMapper;
    private BizChatParticipantMapper chatParticipantMapper;
    private ChatIdentityResolver identityResolver;
    private MediaStorageService storageService;
    private FileStorageController controller;
    private MockMvc mvc;
    private Clock fixedClock;

    @BeforeEach
    void setUp() {
        db = new ConcurrentHashMap<>();
        idSeq = new AtomicLong(100L);
        mediaFileMapper = mock(SysMediaFileMapper.class);
        chatMessageMapper = mock(BizChatMessageMapper.class);
        chatParticipantMapper = mock(BizChatParticipantMapper.class);
        identityResolver = mock(ChatIdentityResolver.class);

        when(mediaFileMapper.insert(any(SysMediaFile.class))).thenAnswer(inv -> {
            SysMediaFile f = inv.getArgument(0);
            if (f.getId() == null) {
                f.setId(idSeq.incrementAndGet());
            }
            db.put(f.getId(), copy(f));
            return 1;
        });
        when(mediaFileMapper.selectById(anyLong())).thenAnswer(inv -> {
            SysMediaFile f = db.get(inv.getArgument(0));
            return f == null ? null : copy(f);
        });
        when(mediaFileMapper.updateById(any(SysMediaFile.class))).thenAnswer(inv -> {
            SysMediaFile f = inv.getArgument(0);
            db.put(f.getId(), copy(f));
            return 1;
        });
        when(mediaFileMapper.bindPendingFile(anyLong(), anyString(), anyString(), anyLong(), any(LocalDateTime.class)))
                .thenAnswer(inv -> {
                    Long id = inv.getArgument(0);
                    String expectedScope = inv.getArgument(1);
                    String ownerRefType = inv.getArgument(2);
                    Long ownerRefId = inv.getArgument(3);
                    LocalDateTime now = inv.getArgument(4);
                    SysMediaFile existing = db.get(id);
                    if (existing == null
                            || !expectedScope.equals(existing.getBizScope())
                            || !"PENDING_BIND".equals(existing.getBindStatus())
                            || Integer.valueOf(1).equals(existing.getDeleted())
                            || (existing.getExpiresAt() != null && !existing.getExpiresAt().isAfter(now))) {
                        return 0;
                    }
                    existing.setBindStatus("BOUND");
                    existing.setOwnerRefType(ownerRefType);
                    existing.setOwnerRefId(ownerRefId);
                    existing.setExpiresAt(null);
                    return 1;
                });

        fixedClock = Clock.fixed(Instant.parse("2026-12-29T12:00:00Z"), ZoneOffset.UTC);
        StorageProperties props = new StorageProperties();
        props.setLocalRoot(tempDir.toString());
        props.setSignedUrlTtlSeconds(900L);
        props.setOnboardingBindTtlSeconds(7200L);
        props.setUrlSigningSecret("test-controller-signing-secret-minimum-32-bytes-0123");

        LocalDiskObjectStorageService disk = new LocalDiskObjectStorageService(tempDir.toString());
        MediaFileValidator validator = new MediaFileValidator();
        MediaUrlSigner signer = new MediaUrlSigner(
                props.getUrlSigningSecret(), props.getSignedUrlTtlSeconds(), props.getOnboardingBindTtlSeconds(), fixedClock);
        PublicRateLimitGuard rateLimitGuard = new PublicRateLimitGuard(
                new InMemoryRateLimitCounterStore(), new PublicRateLimitProperties());

        storageService = new MediaStorageService(
                props, disk, validator, signer, mediaFileMapper, chatMessageMapper, chatParticipantMapper, rateLimitGuard, fixedClock);
        controller = new FileStorageController(storageService, identityResolver);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enforcesRoleScopeRbacForStudentSchoolAndGuest() throws Exception {
        ChatIdentity student = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        when(identityResolver.resolveRequired(any())).thenReturn(student);

        MockMultipartFile png = new MockMultipartFile("file", "pic.png", "image/png", PNG_BYTES);
        mvc.perform(multipart("/files/upload").file(png).param("scope", "QUESTION_IMAGE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        mvc.perform(multipart("/files/upload").file(png).param("scope", "APPEAL_EVIDENCE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // SCHOOL allowed on APPEAL_EVIDENCE + cross-school IDOR blocked on bindAppealEvidence
        ChatIdentity school = ChatIdentity.user(20L, Roles.SCHOOL, 8L, "阳光驾校");
        when(identityResolver.resolveRequired(any())).thenReturn(school);
        MediaUploadVO appealVo = storageService.uploadForActor(school, png, "APPEAL_EVIDENCE", null, new MockHttpServletRequest());
        assertThat(appealVo.scope()).isEqualTo("APPEAL_EVIDENCE");
        assertThatThrownBy(() -> storageService.bindAppealEvidence(appealVo.fileId(), 999L, 55L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
        SysMediaFile boundAppeal = storageService.bindAppealEvidence(appealVo.fileId(), 8L, 55L);
        assertThat(boundAppeal.getBindStatus()).isEqualTo("BOUND");

        // GUEST allowed on CHAT_MEDIA image, rejected on CHAT_MEDIA audio
        ChatIdentity guest = ChatIdentity.guest(301L, "游客301");
        when(identityResolver.resolveRequired(any())).thenReturn(guest);
        mvc.perform(multipart("/files/upload").file(png).param("scope", "CHAT_MEDIA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.visibility").value("PRIVATE"));

        MockMultipartFile webm = new MockMultipartFile("file", "voice.webm", "audio/webm", WEBM_BYTES);
        mvc.perform(multipart("/files/upload").file(webm).param("scope", "CHAT_MEDIA").param("durationSec", "8"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void onboardingUploadReturnsBindTokenAndEnforcesSingleUseCasBinding() throws Exception {
        MockMultipartFile license = new MockMultipartFile("file", "license.png", "image/png", PNG_BYTES);
        MediaUploadVO vo = storageService.uploadForOnboarding(license, new MockHttpServletRequest());
        assertThat(vo.fileId()).isNotNull();
        assertThat(vo.previewUrl()).startsWith("/api/files/private/");
        assertThat(vo.bindToken()).isNotBlank();

        // Tampered or missing bindToken rejected
        assertThatThrownBy(() -> storageService.bindPendingQualification(vo.fileId(), "wrong-token", "SCHOOL", 12L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
        assertThatThrownBy(() -> storageService.bindPendingQualification(vo.fileId(), "", "SCHOOL", 12L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        // First bind succeeds
        SysMediaFile bound = storageService.bindPendingQualification(vo.fileId(), vo.bindToken(), "SCHOOL", 12L);
        assertThat(bound.getBindStatus()).isEqualTo("BOUND");

        // Replay rejected (already BOUND)
        assertThatThrownBy(() -> storageService.bindPendingQualification(vo.fileId(), vo.bindToken(), "SCHOOL", 13L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));
    }

    @Test
    void publicAndPrivateEndpointsSupportRange206AndRevokeImmediatelyOnChatRecall() throws Exception {
        // 1) Public avatar upload & GET
        ChatIdentity student = ChatIdentity.user(11L, Roles.STUDENT, 1L, "学员乙");
        MockMultipartFile avatar = new MockMultipartFile("file", "av.png", "image/png", PNG_BYTES);
        MediaUploadVO pubVo = storageService.uploadForActor(student, avatar, "AVATAR", null, new MockHttpServletRequest());

        mvc.perform(get("/files/public/" + pubVo.fileId()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "public, max-age=86400"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Accept-Ranges", "bytes"));

        // 2) Private CHAT_MEDIA audio upload, bind to message 500, test Range 206 + recall 404
        MockMultipartFile audio = new MockMultipartFile("file", "voice.webm", "audio/webm", WEBM_BYTES);
        MediaUploadVO audioVo = storageService.uploadForActor(student, audio, "CHAT_MEDIA", 12, new MockHttpServletRequest());
        SysMediaFile verified = storageService.verifyChatMediaBeforeSend(student, audioVo.fileId(), "AUDIO");
        assertThat(verified.getDurationSec()).isEqualTo(12);
        storageService.bindChatMediaToMessage(audioVo.fileId(), 500L);

        BizChatMessage activeMsg = new BizChatMessage();
        activeMsg.setId(500L);
        activeMsg.setConversationId(77L);
        activeMsg.setRecalled(0);
        when(chatMessageMapper.selectById(500L)).thenReturn(activeMsg);

        String signedChatUrl = storageService.buildSignedChatMediaUrl(audioVo.fileId(), 500L);
        String queryPart = signedChatUrl.substring(signedChatUrl.indexOf('?'));

        // Full GET 200
        mvc.perform(get("/files/private/" + audioVo.fileId() + queryPart))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Accept-Ranges", "bytes"));

        // HTTP Range 206 Partial Content
        var rangeResult = mvc.perform(get("/files/private/" + audioVo.fileId() + queryPart)
                        .header("Range", "bytes=0-9"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 0-9/" + WEBM_BYTES.length))
                .andExpect(header().string("Content-Length", "10"))
                .andReturn();
        assertThat(rangeResult.getResponse().getContentAsByteArray()).hasSize(10);

        // Tampered signature -> 403
        mvc.perform(get("/files/private/" + audioVo.fileId() + queryPart + "X"))
                .andExpect(status().isForbidden());

        // Recall message 500 -> existing valid signed URL IMMEDIATELY returns 404
        activeMsg.setRecalled(1);
        mvc.perform(get("/files/private/" + audioVo.fileId() + queryPart))
                .andExpect(status().isNotFound());

        // Forwarded msgId=501 isolation: independent non-recalled message stays accessible via its own signed msgId
        BizChatMessage forwardedMsg = new BizChatMessage();
        forwardedMsg.setId(501L);
        forwardedMsg.setConversationId(78L);
        forwardedMsg.setRecalled(0);
        when(chatMessageMapper.selectById(501L)).thenReturn(forwardedMsg);
        String forwardedUrl = storageService.buildSignedChatMediaUrl(audioVo.fileId(), 501L);
        String forwardedQuery = forwardedUrl.substring(forwardedUrl.indexOf('?'));
        mvc.perform(get("/files/private/" + audioVo.fileId() + forwardedQuery))
                .andExpect(status().isOk());
        forwardedMsg.setRecalled(1);
        mvc.perform(get("/files/private/" + audioVo.fileId() + forwardedQuery))
                .andExpect(status().isNotFound());

        // Public endpoint refuses private file -> 404
        mvc.perform(get("/files/public/" + audioVo.fileId()))
                .andExpect(status().isNotFound());

        // Refresh signed URL also blocked for recalled message
        BizChatParticipant participant = new BizChatParticipant();
        participant.setConversationId(77L);
        participant.setUserId(11L);
        when(chatParticipantMapper.selectOne(any())).thenReturn(participant);
        SecurityUser secStudent = new SecurityUser(11L, "stu11", "", Roles.STUDENT, 1L, true);
        assertThatThrownBy(() -> storageService.refreshSignedUrl(secStudent, audioVo.fileId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(404));
    }

    @Test
    void deleteFileGuardrailBlocksBoundBusinessMediaForNonAdminAllowsPendingAvatarAndAdminAndHasAuditLog() throws Exception {
        Method deleteMethod = MediaStorageService.class.getMethod("deleteFile", SecurityUser.class, Long.class);
        AuditLog audit = deleteMethod.getAnnotation(AuditLog.class);
        assertThat(audit).isNotNull();
        assertThat(audit.module()).isEqualTo("STORAGE");
        assertThat(audit.action()).isEqualTo("FILE_DELETE");

        ChatIdentity studentIdentity = ChatIdentity.user(30L, Roles.STUDENT, 1L, "学员丙");
        SecurityUser studentUser = new SecurityUser(30L, "stu30", "", Roles.STUDENT, 1L, true);
        SecurityUser adminUser = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);

        MockMultipartFile png = new MockMultipartFile("file", "pic.png", "image/png", PNG_BYTES);
        MediaUploadVO chatPending = storageService.uploadForActor(studentIdentity, png, "CHAT_MEDIA", null, new MockHttpServletRequest());
        MediaUploadVO chatBound = storageService.uploadForActor(studentIdentity, png, "CHAT_MEDIA", null, new MockHttpServletRequest());
        storageService.bindChatMediaToMessage(chatBound.fileId(), 600L);
        MediaUploadVO avatar = storageService.uploadForActor(studentIdentity, png, "AVATAR", null, new MockHttpServletRequest());

        // Non-admin CAN delete PENDING_BIND & AVATAR
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(studentUser, null, studentUser.getAuthorities()));
        mvc.perform(delete("/files/" + chatPending.fileId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(delete("/files/" + avatar.fileId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // Non-admin CANNOT delete BOUND CHAT_MEDIA -> 403
        mvc.perform(delete("/files/" + chatBound.fileId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("已关联业务记录的附件不支持直接删除"));

        // ADMIN CAN delete BOUND CHAT_MEDIA
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(adminUser, null, adminUser.getAuthorities()));
        mvc.perform(delete("/files/" + chatBound.fileId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        assertThat(db.get(chatBound.fileId()).getDeleted()).isEqualTo(1);
    }

    @Test
    void globalExceptionHandlerMapsMaxUploadSizeExceededToHttp200Code400() throws Exception {
        when(identityResolver.resolveRequired(any())).thenThrow(new MaxUploadSizeExceededException(12L * 1024 * 1024));
        MockMultipartFile png = new MockMultipartFile("file", "big.png", "image/png", PNG_BYTES);
        mvc.perform(multipart("/files/upload").file(png).param("scope", "AVATAR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("上传文件大小超出限制或格式错误"));
    }

    private static SysMediaFile copy(SysMediaFile src) {
        SysMediaFile c = new SysMediaFile();
        c.setId(src.getId());
        c.setObjectKey(src.getObjectKey());
        c.setStorageProvider(src.getStorageProvider());
        c.setBucket(src.getBucket());
        c.setBizScope(src.getBizScope());
        c.setVisibility(src.getVisibility());
        c.setOriginalFilename(src.getOriginalFilename());
        c.setMimeType(src.getMimeType());
        c.setSizeBytes(src.getSizeBytes());
        c.setSha256(src.getSha256());
        c.setDurationSec(src.getDurationSec());
        c.setWidth(src.getWidth());
        c.setHeight(src.getHeight());
        c.setUploaderUserId(src.getUploaderUserId());
        c.setUploaderGuestSessionId(src.getUploaderGuestSessionId());
        c.setSchoolId(src.getSchoolId());
        c.setOwnerRefType(src.getOwnerRefType());
        c.setOwnerRefId(src.getOwnerRefId());
        c.setBindStatus(src.getBindStatus());
        c.setExpiresAt(src.getExpiresAt());
        c.setDeleted(src.getDeleted());
        c.setDeletedAt(src.getDeletedAt());
        c.setDeletedBy(src.getDeletedBy());
        c.setCreateTime(src.getCreateTime());
        return c;
    }
}
