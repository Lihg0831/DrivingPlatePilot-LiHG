package com.jiakao.ydt.compliance;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.JsonNode;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.exceptions.PersistenceException;
import org.junit.jupiter.api.BeforeAll;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.compliance.dto.ConsentStatusVO;
import com.jiakao.ydt.compliance.dto.ConsentSubmitRequest;
import com.jiakao.ydt.compliance.dto.LegalDocumentPublishRequest;
import com.jiakao.ydt.compliance.dto.LegalDocumentVO;
import com.jiakao.ydt.compliance.entity.SysLegalDocument;
import com.jiakao.ydt.compliance.entity.SysUserConsentLog;
import com.jiakao.ydt.compliance.mapper.SysLegalDocumentMapper;
import com.jiakao.ydt.compliance.mapper.SysUserConsentLogMapper;
import com.jiakao.ydt.compliance.service.ConsentGateInterceptor;
import com.jiakao.ydt.compliance.service.ConsentService;
import com.jiakao.ydt.compliance.service.LegalDocumentService;
import com.jiakao.ydt.observability.ApiEnvelopeMetricsFilter;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Method;
import java.sql.SQLSyntaxErrorException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ComplianceServiceAndGateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2027-01-02T08:00:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initMyBatisPlusTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysLegalDocument.class);
        TableInfoHelper.initTableInfo(assistant, SysUserConsentLog.class);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void legalDocumentServiceProvidesChineseThirdPartyFallbackAndPublishesNewVersionWithAudit() throws Exception {
        SysLegalDocumentMapper docMapper = mock(SysLegalDocumentMapper.class);
        LegalDocumentService service = new LegalDocumentService(docMapper, FIXED_CLOCK);

        when(docMapper.selectList(any())).thenReturn(List.of());
        List<LegalDocumentVO> fallbackDocs = service.getCurrentDocuments();
        assertThat(fallbackDocs).hasSize(3);
        LegalDocumentVO thirdParty = fallbackDocs.stream()
                .filter(d -> LegalDocumentService.DOC_THIRD_PARTY_SHARING.equals(d.docType()))
                .findFirst().orElseThrow();
        assertThat(thirdParty.builtInFallback()).isTrue();
        assertThat(thirdParty.contentMd())
                .contains("高德地图")
                .contains("支付宝")
                .contains("短信")
                .contains("OCR")
                .contains("考试险");

        // Duplicate version rejected
        when(docMapper.selectCount(any())).thenReturn(1L);
        LegalDocumentPublishRequest dupReq = new LegalDocumentPublishRequest();
        dupReq.setDocType("PRIVACY_POLICY");
        dupReq.setVersion("v1.0");
        dupReq.setTitle("隐私政策");
        dupReq.setContentMd("正文");
        assertThatThrownBy(() -> service.publishDocument(1L, dupReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(409));

        // New version succeeds and marks previous non-current
        when(docMapper.selectCount(any())).thenReturn(0L);
        when(docMapper.insert(any(SysLegalDocument.class))).thenAnswer(inv -> {
            SysLegalDocument doc = inv.getArgument(0);
            doc.setId(99L);
            return 1;
        });
        dupReq.setVersion("v2.0");
        LegalDocumentVO published = service.publishDocument(1L, dupReq);
        assertThat(published.id()).isEqualTo(99L);
        assertThat(published.version()).isEqualTo("v2.0");
        assertThat(published.isCurrent()).isTrue();
        verify(docMapper).update(any(), any());

        Method publishMethod = LegalDocumentService.class.getMethod("publishDocument", Long.class, LegalDocumentPublishRequest.class);
        AuditLog audit = publishMethod.getAnnotation(AuditLog.class);
        assertThat(audit).isNotNull();
        assertThat(audit.module()).isEqualTo("COMPLIANCE");
        assertThat(audit.action()).isEqualTo("LEGAL_DOC_PUBLISH");
    }

    @Test
    void consentServiceTracksLatestActionPerDocVersionAndRecordsIpHashAndUa() {
        SysLegalDocumentMapper docMapper = mock(SysLegalDocumentMapper.class);
        SysUserConsentLogMapper logMapper = mock(SysUserConsentLogMapper.class);
        LegalDocumentService docService = new LegalDocumentService(docMapper, FIXED_CLOCK);
        ComplianceProperties props = new ComplianceProperties();
        ConsentService consentService = new ConsentService(docService, logMapper, props, FIXED_CLOCK);

        SysLegalDocument privacyV2 = new SysLegalDocument();
        privacyV2.setId(11L);
        privacyV2.setDocType(LegalDocumentService.DOC_PRIVACY_POLICY);
        privacyV2.setVersion("v2.0");
        privacyV2.setTitle("隐私政策 v2.0");
        privacyV2.setContentMd("内容");
        privacyV2.setIsMajor(1);
        privacyV2.setIsCurrent(1);
        privacyV2.setEffectiveAt(LocalDateTime.of(2027, 1, 1, 0, 0));

        when(docMapper.selectCount(null)).thenReturn(1L);
        when(docMapper.selectList(any())).thenReturn(List.of(privacyV2));
        when(logMapper.selectList(any())).thenReturn(List.of());

        ConsentStatusVO statusBefore = consentService.getConsentStatus(100L);
        assertThat(statusBefore.seededInDb()).isTrue();
        assertThat(statusBefore.pendingRequired()).isTrue();
        assertThat(statusBefore.pendingDocuments()).hasSize(1);

        ConsentSubmitRequest req = new ConsentSubmitRequest();
        ConsentSubmitRequest.ConsentItem item = new ConsentSubmitRequest.ConsentItem();
        item.setDocType("PRIVACY_POLICY");
        item.setVersion("v2.0");
        item.setAction("ACCEPT");
        req.setItems(List.of(item));

        SysUserConsentLog savedLog = new SysUserConsentLog();
        savedLog.setId(501L);
        savedLog.setUserId(100L);
        savedLog.setDocType(LegalDocumentService.DOC_PRIVACY_POLICY);
        savedLog.setVersion("v2.0");
        savedLog.setAction("ACCEPT");
        savedLog.setIpHash(ConsentService.hashClientIp("10.0.0.1"));
        savedLog.setUaSummary("Mozilla/5.0");
        when(logMapper.insert(any(SysUserConsentLog.class))).thenAnswer(inv -> {
            SysUserConsentLog arg = inv.getArgument(0);
            assertThat(arg.getIpHash()).hasSize(64).doesNotContain("10.0.0.1");
            assertThat(arg.getUaSummary()).isEqualTo("Mozilla/5.0");
            return 1;
        });
        when(logMapper.selectList(any())).thenReturn(List.of(savedLog));

        ConsentStatusVO statusAfter = consentService.submitConsent(100L, req, "10.0.0.1", "Mozilla/5.0");
        assertThat(statusAfter.pendingRequired()).isFalse();
        assertThat(statusAfter.pendingDocuments()).isEmpty();
        assertThat(statusAfter.recentLogs()).hasSize(1);
    }

    @Test
    void consentGateInterceptorBlocksOnlyAuthenticatedProtectedWritesAndReturnsAdr0002Envelope40301() throws Exception {
        ConsentService consentService = mock(ConsentService.class);
        ComplianceProperties props = new ComplianceProperties();
        props.setEnforceConsentGate(true);
        ConsentGateInterceptor interceptor = new ConsentGateInterceptor(consentService, props, MAPPER);

        when(consentService.hasPendingMajorConsent(77L)).thenReturn(true);

        // 1. Anonymous write -> allowed
        SecurityContextHolder.clearContext();
        MockHttpServletRequest anonPost = new MockHttpServletRequest("POST", "/api/appointments");
        anonPost.setContextPath("/api");
        assertThat(interceptor.preHandle(anonPost, new MockHttpServletResponse(), new Object())).isTrue();

        // Set authenticated user
        SecurityUser su = new SecurityUser();
        su.setId(77L);
        su.setUsername("stu77");
        su.setRoleCode("STUDENT");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(su, null, su.getAuthorities()));

        // 2. GET request -> allowed
        MockHttpServletRequest getReq = new MockHttpServletRequest("GET", "/api/appointments");
        getReq.setContextPath("/api");
        assertThat(interceptor.preHandle(getReq, new MockHttpServletResponse(), new Object())).isTrue();

        // 3. Allowlisted write paths -> allowed
        for (String path : List.of(
                "/api/auth/logout",
                "/api/compliance/consent",
                "/api/sandbox/reset",
                "/api/payments/alipay/notify",
                "/api/payments/mock-cashier/confirm",
                "/api/chat/guest/session",
                "/api/files/upload/onboarding",
                "/api/ocr/recognize")) {
            MockHttpServletRequest allowReq = new MockHttpServletRequest("POST", path);
            allowReq.setContextPath("/api");
            MockHttpServletResponse allowRes = new MockHttpServletResponse();
            assertThat(interceptor.preHandle(allowReq, allowRes, new Object()))
                    .as("Expected allowlisted path %s to pass", path)
                    .isTrue();
        }

        // 4. Protected write with pending consent -> HTTP 200 + R.fail(40301, ...)
        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/appointments");
        blockedReq.setContextPath("/api");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        boolean allowed = interceptor.preHandle(blockedReq, blockedRes, new Object());
        assertThat(allowed).isFalse();
        assertThat(blockedRes.getStatus()).isEqualTo(200);
        assertThat(blockedReq.getAttribute(ApiEnvelopeMetricsFilter.ATTR_R_CODE)).isEqualTo(40301);
        JsonNode json = MAPPER.readTree(blockedRes.getContentAsString());
        assertThat(json.path("code").asInt()).isEqualTo(40301);
        assertThat(json.path("message").asText()).isEqualTo(ConsentGateInterceptor.CONSENT_REQUIRED_MSG);
    }

    @Test
    void consentGateSkipsWhenDbHasNoSeededDocsAndRequireWhenSeededOnlyIsTrue() {
        SysLegalDocumentMapper docMapper = mock(SysLegalDocumentMapper.class);
        SysUserConsentLogMapper logMapper = mock(SysUserConsentLogMapper.class);
        LegalDocumentService docService = new LegalDocumentService(docMapper, FIXED_CLOCK);
        ComplianceProperties props = new ComplianceProperties();
        props.setEnforceConsentGate(true);
        props.setRequireWhenSeededOnly(true);
        ConsentService consentService = new ConsentService(docService, logMapper, props, FIXED_CLOCK);

        when(docMapper.selectList(any())).thenReturn(List.of());
        assertThat(consentService.hasPendingMajorConsent(88L)).isFalse();
        verifyNoInteractions(logMapper);

        props.setRequireWhenSeededOnly(false);
        when(logMapper.selectList(any())).thenReturn(List.of());
        assertThat(consentService.hasPendingMajorConsent(88L)).isTrue();
    }

    @Test
    void consentGateDegradesSafelyOnTableMissingOrUnstubbedMockDataSourceOnlyWhenSeededOnlyIsTrue() {
        SysLegalDocumentMapper docMapper = mock(SysLegalDocumentMapper.class);
        SysUserConsentLogMapper logMapper = mock(SysUserConsentLogMapper.class);
        LegalDocumentService docService = new LegalDocumentService(docMapper, FIXED_CLOCK);
        ComplianceProperties props = new ComplianceProperties();
        props.setEnforceConsentGate(true);
        props.setRequireWhenSeededOnly(true);
        ConsentService consentService = new ConsentService(docService, logMapper, props, FIXED_CLOCK);

        // 1. Mock DataSource unstubbed PreparedStatement -> PersistenceException(NullPointerException)
        doThrow(new PersistenceException("Error querying database",
                new NullPointerException("Cannot invoke \"java.sql.PreparedStatement.setInt(int, int)\" because \"ps\" is null")))
                .when(docMapper).selectList(any());
        assertThat(consentService.hasPendingMajorConsent(88L)).isFalse();
        verifyNoInteractions(logMapper);

        // 2. Rolling upgrade missing table -> RuntimeException wrapping SQLSyntaxErrorException
        doThrow(new PersistenceException("Table 'ydt.sys_legal_document' doesn't exist",
                new SQLSyntaxErrorException("Table 'ydt.sys_legal_document' doesn't exist")))
                .when(docMapper).selectList(any());
        assertThat(consentService.hasPendingMajorConsent(88L)).isFalse();

        // 3. When requireWhenSeededOnly == false, exceptions must NOT be swallowed
        props.setRequireWhenSeededOnly(false);
        assertThatThrownBy(() -> consentService.hasPendingMajorConsent(88L))
                .isInstanceOf(PersistenceException.class);

        // 4. When real DB returns an effective major doc under seeded-only mode, 40301 gate still blocks unconsented users
        props.setRequireWhenSeededOnly(true);
        SysLegalDocument seededDoc = new SysLegalDocument();
        seededDoc.setId(1L);
        seededDoc.setDocType(LegalDocumentService.DOC_PRIVACY_POLICY);
        seededDoc.setVersion("v2.0");
        seededDoc.setIsMajor(1);
        seededDoc.setIsCurrent(1);
        seededDoc.setEffectiveAt(LocalDateTime.of(2027, 1, 1, 0, 0));
        org.mockito.Mockito.reset(docMapper);
        when(docMapper.selectList(any())).thenReturn(List.of(seededDoc));
        when(logMapper.selectList(any())).thenReturn(List.of());
        assertThat(consentService.hasPendingMajorConsent(88L)).isTrue();
        verify(logMapper).selectList(any());
        verify(docMapper, never()).selectCount(any());
    }
}
