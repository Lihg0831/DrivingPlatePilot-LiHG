package com.jiakao.ydt.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.entity.SysMediaFile;
import com.jiakao.ydt.mapper.SysMediaFileMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import com.jiakao.ydt.storage.LocalDiskObjectStorageService;
import com.jiakao.ydt.storage.MediaFileValidator;
import com.jiakao.ydt.storage.MediaStorageService;
import com.jiakao.ydt.storage.MediaUrlSigner;
import com.jiakao.ydt.storage.StorageProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = Pkg3MigrationContractTest.SecurityTestConfig.class)
class Pkg3MigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path V_SQL = MIGRATIONS_DIR.resolve("V20261232__saas_pkg3_packages_billing_and_alipay.sql");
    private static final Path R_SQL = MIGRATIONS_DIR.resolve("R20261232__saas_pkg3_packages_billing_and_alipay.sql");

    @Autowired
    private WebApplicationContext webContext;

    @TempDir
    Path tempDir;

    @Test
    void v20261232AndR20261232EnforceAdditiveSchemaUtf8mb4ZeroForeignKeysAndCleanRollback() throws IOException {
        assertThat(V_SQL).exists().isRegularFile();
        assertThat(R_SQL).exists().isRegularFile();

        String vSql = Files.readString(V_SQL);
        String rSql = Files.readString(R_SQL);

        List<String> expectedTables = List.of(
                "biz_training_package",
                "biz_agreement_template",
                "biz_tuition_order",
                "biz_tuition_bill",
                "biz_payment_transaction",
                "biz_training_agreement",
                "biz_refund_request",
                "biz_school_ledger"
        );
        for (String table : expectedTables) {
            assertThat(vSql).contains("CREATE TABLE IF NOT EXISTS `" + table + "`");
            assertThat(rSql).contains("DROP TABLE IF EXISTS `" + table + "`");
        }

        Matcher engineMatcher = Pattern.compile("\\) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci").matcher(vSql);
        int engineCount = 0;
        while (engineMatcher.find()) {
            engineCount++;
        }
        assertThat(engineCount).isEqualTo(8);

        assertThat(vSql)
                .doesNotContainIgnoringCase("FOREIGN KEY")
                .doesNotContainIgnoringCase("biz_review")
                .contains("ALTER TABLE `biz_enrollment`")
                .contains("ADD COLUMN `order_id`")
                .contains("ADD COLUMN `package_name`")
                .contains("ADD KEY `idx_enrollment_order`");

        int dropIdxPos = rSql.indexOf("DROP INDEX `idx_enrollment_order`");
        int dropColPos = rSql.indexOf("DROP COLUMN `order_id`");
        assertThat(dropIdxPos).isGreaterThan(-1);
        assertThat(dropColPos).isGreaterThan(dropIdxPos);
    }

    @Test
    void ydtApplicationScansBillingMappersAndEnablesScheduling() {
        MapperScan scan = YdtApplication.class.getAnnotation(MapperScan.class);
        assertThat(scan).isNotNull();
        assertThat(scan.value()).contains("com.jiakao.ydt.billing.mapper");
        assertThat(YdtApplication.class.getAnnotation(EnableScheduling.class)).isNotNull();
    }

    @Test
    void mediaStorageServiceBlocksAgreementDocFromGenericPublicAndPrivateEndpoints() {
        SysMediaFileMapper mediaFileMapper = mock(SysMediaFileMapper.class);
        SysMediaFile agreementDoc = new SysMediaFile();
        agreementDoc.setId(88L);
        agreementDoc.setBizScope(MediaStorageService.SCOPE_AGREEMENT_DOC);
        agreementDoc.setVisibility(MediaFileValidator.VISIBILITY_PRIVATE);
        agreementDoc.setObjectKey("agreements/2026/12/30/abc.html");
        agreementDoc.setDeleted(0);
        when(mediaFileMapper.selectById(88L)).thenReturn(agreementDoc);

        StorageProperties props = new StorageProperties();
        props.setLocalRoot(tempDir.toString());
        props.setUrlSigningSecret("test-signing-secret-minimum-32-bytes-long-012345");
        Clock clock = Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), ZoneOffset.UTC);
        MediaUrlSigner signer = new MediaUrlSigner(props.getUrlSigningSecret(), 900L, 7200L, clock);

        MediaStorageService storageService = new MediaStorageService(
                props,
                new LocalDiskObjectStorageService(tempDir.toString()),
                new MediaFileValidator(),
                signer,
                mediaFileMapper,
                null,
                null,
                null,
                clock
        );

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        assertThatThrownBy(() -> storageService.refreshSignedUrl(admin, 88L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        String forgedUrl = signer.signPrivateUrl(88L);
        String query = forgedUrl.substring(forgedUrl.indexOf('?') + 1);
        long exp = Long.parseLong(query.split("&")[0].split("=")[1]);
        String sig = query.split("&")[1].split("=")[1];

        assertThatThrownBy(() -> storageService.loadPrivateContent(88L, null, exp, sig))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        agreementDoc.setVisibility(MediaFileValidator.VISIBILITY_PUBLIC);
        assertThat(storageService.loadPublicContent(88L)).isNull();
    }

    @Test
    void securityConfigPermitsPublicPackageAndPaymentCallbacksWithoutAuthentication() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext).apply(springSecurity()).build();

        mvc.perform(get("/api/packages/public").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("pkg-list"));

        mvc.perform(get("/api/packages/public/10").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("pkg-10"));

        mvc.perform(post("/api/payments/alipay/notify").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("success"));

        mvc.perform(get("/api/payments/mock-cashier/info").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("info"));

        mvc.perform(post("/api/payments/mock-cashier/confirm").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("confirm"));

        // Private billing order endpoint must remain protected
        String protectedResp = mvc.perform(get("/api/billing/orders").contextPath("/api"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(protectedResp).contains("\"code\":401").doesNotContain("orders-reached");
    }

    @Test
    void publicRateLimitGuardEnforcesBillingAndPaymentQuotas() {
        PublicRateLimitProperties props = new PublicRateLimitProperties();
        props.setPaymentLaunchPerMinute(2);
        props.setMockCashierPerMinute(2);
        props.setAlipayNotifyPerMinute(2);
        props.setBillingOrderCreatePerTenMinutes(2);
        props.setPublicPackagesPerMinute(2);

        PublicRateLimitGuard guard = new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), props);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.55");

        guard.checkPaymentLaunch(10L);
        guard.checkPaymentLaunch(10L);
        assertThatThrownBy(() -> guard.checkPaymentLaunch(10L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        guard.checkBillingOrderCreate(10L);
        guard.checkBillingOrderCreate(10L);
        assertThatThrownBy(() -> guard.checkBillingOrderCreate(10L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        guard.checkMockCashier(req);
        guard.checkMockCashier(req);
        assertThatThrownBy(() -> guard.checkMockCashier(req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        guard.checkAlipayNotify(req);
        guard.checkAlipayNotify(req);
        assertThatThrownBy(() -> guard.checkAlipayNotify(req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        guard.checkPublicPackages(req);
        guard.checkPublicPackages(req);
        assertThatThrownBy(() -> guard.checkPublicPackages(req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class SecurityTestConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        JwtAuthFilter jwtAuthFilter() {
            return new JwtAuthFilter(
                    mock(JwtUtils.class),
                    new ObjectMapper(),
                    mock(SysUserMapper.class),
                    mock(SysSchoolMapper.class));
        }

        @Bean
        DummyBillingController dummyBillingController() {
            return new DummyBillingController();
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }

    @RestController
    static class DummyBillingController {
        @GetMapping("/packages/public")
        String publicList() {
            return "pkg-list";
        }

        @GetMapping("/packages/public/{id}")
        String publicDetail(@PathVariable Long id) {
            return "pkg-" + id;
        }

        @PostMapping("/payments/alipay/notify")
        String notifyCallback() {
            return "success";
        }

        @GetMapping("/payments/mock-cashier/info")
        String mockInfo() {
            return "info";
        }

        @PostMapping("/payments/mock-cashier/confirm")
        String mockConfirm() {
            return "confirm";
        }

        @GetMapping("/billing/orders")
        String protectedOrders() {
            return "orders-reached";
        }
    }
}
