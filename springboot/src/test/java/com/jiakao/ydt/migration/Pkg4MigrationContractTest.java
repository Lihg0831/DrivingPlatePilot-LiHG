package com.jiakao.ydt.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.QuestionExamVO;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import com.jiakao.ydt.security.ratelimit.InMemoryRateLimitCounterStore;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitProperties;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = Pkg4MigrationContractTest.SecurityTestConfig.class)
class Pkg4MigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path V_SQL = MIGRATIONS_DIR.resolve("V20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql");
    private static final Path R_SQL = MIGRATIONS_DIR.resolve("R20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql");
    private static final String MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Autowired
    private WebApplicationContext webContext;

    @Test
    void v20261233AndR20261233EnforceAdditiveSchemaUtf8mb4ZeroForeignKeysZeroDataSeedAndCleanRollback() throws IOException {
        assertThat(V_SQL).exists().isRegularFile();
        assertThat(R_SQL).exists().isRegularFile();

        String vSql = Files.readString(V_SQL);
        String rSql = Files.readString(R_SQL);

        List<String> expectedTables = List.of(
                "biz_practice_progress",
                "biz_study_checkin",
                "biz_external_reminder_pref",
                "biz_external_reminder_log"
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
        assertThat(engineCount).isEqualTo(4);

        assertThat(vSql)
                .doesNotContainIgnoringCase("FOREIGN KEY")
                .doesNotContainIgnoringCase("INSERT INTO")
                .doesNotContainIgnoringCase("biz_review")
                .contains("ALTER TABLE `biz_question`")
                .contains("ADD COLUMN `license_types`")
                .contains("ADD COLUMN `region_code`")
                .contains("ADD COLUMN `special_topic`")
                .contains("ADD KEY `idx_question_subject_topic`")
                .contains("ADD KEY `idx_question_region`");

        int dropRegionIdxPos = rSql.indexOf("DROP INDEX `idx_question_region`");
        int dropTopicIdxPos = rSql.indexOf("DROP INDEX `idx_question_subject_topic`");
        int dropSpecialTopicColPos = rSql.indexOf("DROP COLUMN `special_topic`");
        int dropRegionColPos = rSql.indexOf("DROP COLUMN `region_code`");
        int dropLicenseColPos = rSql.indexOf("DROP COLUMN `license_types`");
        assertThat(dropRegionIdxPos).isGreaterThan(-1);
        assertThat(dropTopicIdxPos).isGreaterThan(-1);
        assertThat(dropSpecialTopicColPos).isGreaterThan(Math.max(dropRegionIdxPos, dropTopicIdxPos));
        assertThat(dropRegionColPos).isGreaterThan(dropSpecialTopicColPos);
        assertThat(dropLicenseColPos).isGreaterThan(dropRegionColPos);

        int dropLogPos = rSql.indexOf("DROP TABLE IF EXISTS `biz_external_reminder_log`");
        int dropPrefPos = rSql.indexOf("DROP TABLE IF EXISTS `biz_external_reminder_pref`");
        int dropCheckinPos = rSql.indexOf("DROP TABLE IF EXISTS `biz_study_checkin`");
        int dropProgressPos = rSql.indexOf("DROP TABLE IF EXISTS `biz_practice_progress`");
        assertThat(dropLogPos).isGreaterThan(dropLicenseColPos);
        assertThat(dropPrefPos).isGreaterThan(dropLogPos);
        assertThat(dropCheckinPos).isGreaterThan(dropPrefPos);
        assertThat(dropProgressPos).isGreaterThan(dropCheckinPos);
    }

    @Test
    void ydtApplicationScansStudyPlusAndExtNotifyMappers() {
        MapperScan scan = YdtApplication.class.getAnnotation(MapperScan.class);
        assertThat(scan).isNotNull();
        assertThat(scan.value()).contains(
                "com.jiakao.ydt.studyplus.mapper",
                "com.jiakao.ydt.extnotify.mapper"
        );
        assertThat(YdtApplication.class.getAnnotation(EnableScheduling.class)).isNotNull();
    }

    @Test
    void piiCryptoServiceEncryptsAndDecryptsCaseSensitiveSecretsWithAadAndRejectsMissingMasterKey() {
        PiiCryptoService configured = new PiiCryptoService(MASTER_KEY, false);
        assertThat(configured.isMasterKeyConfigured()).isTrue();

        String rawSecret = "WhSec_MixedCase_Token_012345!@#";
        String c1 = configured.encryptSecret(rawSecret, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET);
        String c2 = configured.encryptSecret(rawSecret, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET);

        assertThat(c1).startsWith("ENC:v1:");
        assertThat(c1).isNotEqualTo(c2);
        assertThat(configured.decryptSecret(c1, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET))
                .isEqualTo(rawSecret);
        assertThat(configured.encryptSecret("   ", PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET)).isNull();
        assertThat(configured.decryptSecret("   ", PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET)).isNull();

        assertThatThrownBy(() -> configured.decryptSecret(c1, PiiCryptoService.AAD_STUDENT))
                .isInstanceOf(BusinessException.class);
        String tampered = c1.substring(0, c1.length() - 2) + "AA";
        assertThatThrownBy(() -> configured.decryptSecret(tampered, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET))
                .isInstanceOf(BusinessException.class);

        PiiCryptoService unconfigured = new PiiCryptoService("", false);
        assertThat(unconfigured.isMasterKeyConfigured()).isFalse();
        assertThatThrownBy(() -> unconfigured.encryptSecret(rawSecret, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(ResultCode.BAD_REQUEST.getCode()));
        assertThatThrownBy(() -> unconfigured.decryptSecret(c1, PiiCryptoService.AAD_EXTERNAL_WEBHOOK_SECRET))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(ResultCode.SERVER_ERROR.getCode()));
    }

    @Test
    void securityConfigPermitsOnlyPublicStudyPlusEndpointsAndProtectsPrivateRoutes() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webContext).apply(springSecurity()).build();

        mvc.perform(get("/api/study-plus/catalog").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("catalog"));

        mvc.perform(get("/api/study-plus/questions").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("questions"));

        mvc.perform(get("/api/study-plus/offline-pack").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("offline-pack"));

        mvc.perform(post("/api/study-plus/mnemonic").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(content().string("mnemonic"));

        for (String protectedResp : List.of(
                mvc.perform(get("/api/study-plus/progress").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                mvc.perform(put("/api/study-plus/progress").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                mvc.perform(post("/api/study-plus/checkin").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                mvc.perform(get("/api/study-plus/heatmap").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                mvc.perform(post("/api/study-plus/offline-sync").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                mvc.perform(get("/api/appointments/1/ics").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                mvc.perform(get("/api/exam-registrations/1/ics").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                mvc.perform(get("/api/external-reminders/preferences").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                mvc.perform(post("/api/external-reminders/test").contextPath("/api"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()
        )) {
            assertThat(protectedResp).contains("\"code\":401").doesNotContain("reached");
        }
    }

    @Test
    void publicRateLimitGuardEnforcesStudyPlusAndExternalReminderQuotas() {
        PublicRateLimitProperties props = new PublicRateLimitProperties();
        props.setStudyPlusPublicPerMinute(2);
        props.setStudyPlusMnemonicPerMinute(2);
        props.setExternalReminderTestPerTenMinutes(2);

        PublicRateLimitGuard guard = new PublicRateLimitGuard(new InMemoryRateLimitCounterStore(), props);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.77");

        guard.checkStudyPlusPublic(req);
        guard.checkStudyPlusPublic(req);
        assertThatThrownBy(() -> guard.checkStudyPlusPublic(req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        guard.checkStudyPlusMnemonic(null, req);
        guard.checkStudyPlusMnemonic(null, req);
        assertThatThrownBy(() -> guard.checkStudyPlusMnemonic(null, req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        guard.checkStudyPlusMnemonic(88L, req);
        guard.checkStudyPlusMnemonic(88L, req);
        assertThatThrownBy(() -> guard.checkStudyPlusMnemonic(88L, req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        guard.checkExternalReminderTest(88L);
        guard.checkExternalReminderTest(88L);
        assertThatThrownBy(() -> guard.checkExternalReminderTest(88L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));
    }

    @Test
    void entityAndDtoExposeMultiLicenseRegionAndSpecialTopicFieldsCleanly() throws Exception {
        BizQuestion q = new BizQuestion();
        q.setLicenseTypes("A,B");
        q.setRegionCode("HB");
        q.setSpecialTopic("TRAFFIC_SIGN");
        assertThat(q.getLicenseTypes()).isEqualTo("A,B");
        assertThat(q.getRegionCode()).isEqualTo("HB");
        assertThat(q.getSpecialTopic()).isEqualTo("TRAFFIC_SIGN");

        MockStartRequest startReq = new MockStartRequest();
        startReq.setLicenseType("D");
        startReq.setRegionCode("GD");
        startReq.setSpecialTopic("POLICE_GESTURE");
        assertThat(startReq.getLicenseType()).isEqualTo("D");
        assertThat(startReq.getRegionCode()).isEqualTo("GD");
        assertThat(startReq.getSpecialTopic()).isEqualTo("POLICE_GESTURE");

        ObjectMapper mapper = new ObjectMapper();
        QuestionExamVO emptyVo = new QuestionExamVO();
        emptyVo.setId(1L);
        String emptyJson = mapper.writeValueAsString(emptyVo);
        assertThat(emptyJson).doesNotContain("licenseTypes").doesNotContain("regionCode").doesNotContain("specialTopic");

        emptyVo.setLicenseTypes("C1,C2");
        emptyVo.setRegionCode("HB");
        emptyVo.setSpecialTopic("TRAFFIC_SIGN");
        String populatedJson = mapper.writeValueAsString(emptyVo);
        assertThat(populatedJson).contains("\"licenseTypes\":\"C1,C2\"").contains("\"regionCode\":\"HB\"").contains("\"specialTopic\":\"TRAFFIC_SIGN\"");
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
        DummyStudyPlusAndExtController dummyController() {
            return new DummyStudyPlusAndExtController();
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }

    @RestController
    static class DummyStudyPlusAndExtController {
        @GetMapping("/study-plus/catalog")
        String catalog() {
            return "catalog";
        }

        @GetMapping("/study-plus/questions")
        String questions() {
            return "questions";
        }

        @GetMapping("/study-plus/offline-pack")
        String offlinePack() {
            return "offline-pack";
        }

        @PostMapping("/study-plus/mnemonic")
        String mnemonic() {
            return "mnemonic";
        }

        @GetMapping("/study-plus/progress")
        String getProgress() {
            return "reached";
        }

        @PutMapping("/study-plus/progress")
        String putProgress() {
            return "reached";
        }

        @PostMapping("/study-plus/checkin")
        String checkin() {
            return "reached";
        }

        @GetMapping("/study-plus/heatmap")
        String heatmap() {
            return "reached";
        }

        @PostMapping("/study-plus/offline-sync")
        String offlineSync() {
            return "reached";
        }

        @GetMapping("/appointments/{id}/ics")
        String apptIcs(@PathVariable Long id) {
            return "reached-" + id;
        }

        @GetMapping("/exam-registrations/{id}/ics")
        String examIcs(@PathVariable Long id) {
            return "reached-" + id;
        }

        @GetMapping("/external-reminders/preferences")
        String prefs() {
            return "reached";
        }

        @PostMapping("/external-reminders/test")
        String testReminder() {
            return "reached";
        }
    }
}
