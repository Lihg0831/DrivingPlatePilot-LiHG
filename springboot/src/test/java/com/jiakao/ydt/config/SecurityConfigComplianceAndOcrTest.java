package com.jiakao.ydt.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = SecurityConfigComplianceAndOcrTest.TestConfig.class)
class SecurityConfigComplianceAndOcrTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void permitsPublicComplianceDocsSiteInfoSmsAndOcrWhileProtectingAuthenticatedComplianceRoutes() throws Exception {
        mvc().perform(get("/compliance/documents/current")).andExpect(status().isOk());
        mvc().perform(get("/compliance/site-info")).andExpect(status().isOk());
        mvc().perform(post("/ocr/recognize")).andExpect(status().isOk());
        mvc().perform(post("/auth/sms/send")).andExpect(status().isOk());
        mvc().perform(post("/auth/login/sms")).andExpect(status().isOk());

        assertCode(mvc().perform(get("/compliance/consent/status")).andReturn(), 401);
        assertCode(mvc().perform(post("/compliance/export")).andReturn(), 401);
        assertCode(mvc().perform(post("/compliance/deletion/request")).andReturn(), 401);
        assertCode(mvc().perform(post("/compliance/admin/documents")).andReturn(), 401);
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    void studentCanAccessSelfComplianceEndpointsButNotAdminDocuments() throws Exception {
        mvc().perform(get("/compliance/consent/status")).andExpect(status().isOk());
        mvc().perform(post("/compliance/export")).andExpect(status().isOk());
        mvc().perform(post("/compliance/deletion/request")).andExpect(status().isOk());
        assertCode(mvc().perform(post("/compliance/admin/documents")).andReturn(), 403);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanPublishLegalDocuments() throws Exception {
        mvc().perform(post("/compliance/admin/documents")).andExpect(status().isOk());
    }

    private static void assertCode(MvcResult result, int expected) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode json = MAPPER.readTree(result.getResponse().getContentAsString());
        assertThat(json.path("code").asInt(-1)).isEqualTo(expected);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class TestConfig {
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
        StubComplianceController stubComplianceController() {
            return new StubComplianceController();
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }

    @RestController
    static class StubComplianceController {
        @GetMapping("/compliance/documents/current")
        String docs() { return "OK"; }

        @GetMapping("/compliance/site-info")
        String siteInfo() { return "OK"; }

        @GetMapping("/compliance/consent/status")
        String consentStatus() { return "OK"; }

        @PostMapping("/compliance/export")
        String exportData() { return "OK"; }

        @PostMapping("/compliance/deletion/request")
        String deletionRequest() { return "OK"; }

        @PostMapping("/compliance/admin/documents")
        String adminPublish() { return "OK"; }

        @PostMapping("/ocr/recognize")
        String ocrRecognize() { return "OK"; }

        @PostMapping("/auth/sms/send")
        String smsSend() { return "OK"; }

        @PostMapping("/auth/login/sms")
        String smsLogin() { return "OK"; }
    }
}
