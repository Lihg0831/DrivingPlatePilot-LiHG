package com.jiakao.ydt.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelApiKeyAction;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigService;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelOverviewResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelRevisionItem;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelRevisionPageResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelTestResult;
import com.jiakao.ydt.agent.modelconfig.dto.EnvironmentFallbackView;
import com.jiakao.ydt.agent.modelconfig.dto.RoleConfigView;
import com.jiakao.ydt.agent.modelconfig.dto.SaveAgentModelConfigRequest;
import com.jiakao.ydt.agent.modelconfig.dto.ScopeConfigView;
import com.jiakao.ydt.agent.modelconfig.dto.TestAgentModelRequest;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.SecurityConfig;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T1-7 controller & real Spring Security filter chain + method security acceptance tests
 * (SPEC-01 FR-01-07, §14, §16, AC-01-01/04/09).
 */
@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = AgentModelConfigControllerTest.TestConfig.class)
class AgentModelConfigControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AgentModelConfigService service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void unauthenticatedRequestsReturnEnvelope401AcrossAllEndpoints() throws Exception {
        mvc.perform(get("/admin/ai-agent-models"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        mvc.perform(put("/admin/ai-agent-models/GLOBAL")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validSaveJson("sk-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        mvc.perform(post("/admin/ai-agent-models/GLOBAL/test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validTestJson("sk-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        mvc.perform(get("/admin/ai-agent-models/GLOBAL/revisions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        verifyNoInteractions(service);
    }

    @Test
    void nonAdminRolesAreRejectedWithEnvelope403AndChineseMessageAcrossAllEndpoints() throws Exception {
        for (String role : List.of("STUDENT", "COACH", "SCHOOL")) {
            Authentication auth = authFor(role);

            mvc.perform(get("/admin/ai-agent-models").with(authentication(auth)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403))
                    .andExpect(jsonPath("$.message").value("无权限访问"));

            mvc.perform(put("/admin/ai-agent-models/GLOBAL")
                            .with(authentication(auth))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSaveJson("sk-secret")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403))
                    .andExpect(jsonPath("$.message").value("无权限访问"));

            mvc.perform(post("/admin/ai-agent-models/GLOBAL/test")
                            .with(authentication(auth))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validTestJson("sk-secret")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403))
                    .andExpect(jsonPath("$.message").value("无权限访问"));

            mvc.perform(get("/admin/ai-agent-models/GLOBAL/revisions").with(authentication(auth)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403))
                    .andExpect(jsonPath("$.message").value("无权限访问"));
        }
        verifyNoInteractions(service);
    }

    @Test
    void adminEndpointsReturnOkWithoutSecretFieldsAndPropagate409And429Envelopes() throws Exception {
        Authentication adminAuth = authFor("ADMIN");

        AgentModelOverviewResponse overview = new AgentModelOverviewResponse(
                false,
                true,
                true,
                List.of("api.deepseek.com"),
                new EnvironmentFallbackView(true, "DASHSCOPE_NATIVE", "https://dashscope.aliyuncs.com", "qwen-plus", true),
                new ScopeConfigView(2, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                        true, true, "admin", "2026-11-24T21:00:00+08:00", "切换网关"),
                Map.of("COACH", new RoleConfigView("GLOBAL", 0, List.of(), null, null, null, false, false,
                        "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat", true,
                        null, null, null)));
        when(service.overview()).thenReturn(overview);

        String overviewBody = mvc.perform(get("/admin/ai-agent-models").with(authentication(adminAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.global.revision").value(2))
                .andExpect(jsonPath("$.data.allowedHostsConfigured").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(overviewBody).doesNotContain("ciphertext", "nonce", "fingerprint", "boundOrigin");

        ScopeConfigView saved = new ScopeConfigView(
                3, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-reasoner",
                true, true, "admin", "2026-11-24T22:00:00+08:00", "更新");
        when(service.saveRevision(eq("GLOBAL"), any(SaveAgentModelConfigRequest.class), any(SecurityUser.class)))
                .thenReturn(saved);

        String saveResp = mvc.perform(put("/admin/ai-agent-models/GLOBAL")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validSaveJson("sk-never-echo-key")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.revision").value(3))
                .andReturn().getResponse().getContentAsString();
        assertThat(saveResp).doesNotContain("sk-never-echo-key", "ciphertext", "nonce", "fingerprint");

        // 409 conflict envelope
        when(service.saveRevision(eq("COACH"), any(SaveAgentModelConfigRequest.class), any(SecurityUser.class)))
                .thenThrow(new BusinessException(409, "配置已被其他管理员修改，请刷新"));
        mvc.perform(put("/admin/ai-agent-models/COACH")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validSaveJson("sk-never-echo-key")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("配置已被其他管理员修改，请刷新"));

        // Test connection 200 OK and 429 rate limit
        AgentModelTestResult testResult = new AgentModelTestResult(
                true, "OK", "OK", "OK", 320L, "deepseek-chat", "连接可用，工具调用已通过");
        when(service.testConnection(eq("GLOBAL"), any(TestAgentModelRequest.class), any(SecurityUser.class)))
                .thenReturn(testResult)
                .thenThrow(new BusinessException(429, "模型连接测试过于频繁，请稍后重试"));

        mvc.perform(post("/admin/ai-agent-models/GLOBAL/test")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validTestJson("sk-never-echo-key")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.chat").value("OK"))
                .andExpect(jsonPath("$.data.toolCall").value("OK"));

        mvc.perform(post("/admin/ai-agent-models/GLOBAL/test")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validTestJson("sk-never-echo-key")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.message").value("模型连接测试过于频繁，请稍后重试"));

        // Revisions endpoint
        when(service.revisions("GLOBAL", 1, 20)).thenReturn(new AgentModelRevisionPageResponse(
                List.of(new AgentModelRevisionItem(3, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1",
                        "deepseek-reasoner", true, true, List.of("modelName"), "更新", "admin",
                        "2026-11-24T22:00:00+08:00")),
                1L, 1, 20));
        mvc.perform(get("/admin/ai-agent-models/GLOBAL/revisions?page=1&pageSize=20")
                        .with(authentication(adminAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items[0].revision").value(3));

        verify(service).revisions("GLOBAL", 1, 20);
    }

    @Test
    void requestDtosRedactApiKeyInToString() {
        SaveAgentModelConfigRequest saveReq = new SaveAgentModelConfigRequest(
                0, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-super-secret-value", true, "note");
        TestAgentModelRequest testReq = new TestAgentModelRequest(
                "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1", "deepseek-chat",
                AgentModelApiKeyAction.REPLACE, "sk-super-secret-value");

        assertThat(saveReq.toString()).doesNotContain("sk-super-secret-value").contains("[REDACTED]");
        assertThat(testReq.toString()).doesNotContain("sk-super-secret-value").contains("[REDACTED]");
    }

    @Test
    void homeChatScopeEndpointsEnforceAdminRoleAndDelegateToService() throws Exception {
        // Anonymous requests -> 401
        mvc.perform(put("/admin/ai-agent-models/HOME_CHAT")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validSaveJson("sk-home-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(post("/admin/ai-agent-models/HOME_CHAT/test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validTestJson("sk-home-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(get("/admin/ai-agent-models/HOME_CHAT/revisions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        for (String role : List.of("STUDENT", "COACH", "SCHOOL")) {
            Authentication auth = authFor(role);
            mvc.perform(put("/admin/ai-agent-models/HOME_CHAT")
                            .with(authentication(auth))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validSaveJson("sk-home-secret")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            mvc.perform(post("/admin/ai-agent-models/HOME_CHAT/test")
                            .with(authentication(auth))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validTestJson("sk-home-secret")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));

            mvc.perform(get("/admin/ai-agent-models/HOME_CHAT/revisions").with(authentication(auth)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(403));
        }
        verifyNoInteractions(service);

        Authentication adminAuth = authFor("ADMIN");
        when(service.saveRevision(eq("HOME_CHAT"), any(SaveAgentModelConfigRequest.class), any(SecurityUser.class)))
                .thenReturn(new ScopeConfigView(1, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1",
                        "deepseek-chat", true, true, "admin", "2026-12-20T22:00:00+08:00", "首页独立配置"));

        mvc.perform(put("/admin/ai-agent-models/HOME_CHAT")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validSaveJson("sk-home-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.revision").value(1));

        when(service.testConnection(eq("HOME_CHAT"), any(TestAgentModelRequest.class), any(SecurityUser.class)))
                .thenReturn(new AgentModelTestResult(true, "OK", "OK", "OK", 110L, "deepseek-chat", "连接可用"));
        mvc.perform(post("/admin/ai-agent-models/HOME_CHAT/test")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validTestJson("sk-home-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.toolCall").value("OK"));
        verify(service).testConnection(eq("HOME_CHAT"), any(TestAgentModelRequest.class), any(SecurityUser.class));

        when(service.revisions("HOME_CHAT", 1, 20)).thenReturn(new AgentModelRevisionPageResponse(
                List.of(new AgentModelRevisionItem(1, "OPENAI_COMPATIBLE", "https://api.deepseek.com/v1",
                        "deepseek-chat", true, true, List.of("modelName"), "首页首版", "admin", "2026-12-20T22:00:00+08:00")),
                1L, 1, 20));
        mvc.perform(get("/admin/ai-agent-models/HOME_CHAT/revisions")
                        .with(authentication(adminAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items[0].revision").value(1));
        verify(service).revisions("HOME_CHAT", 1, 20);
    }

    private static Authentication authFor(String role) {
        SecurityUser user = new SecurityUser(10L, role.toLowerCase(), "", role, null, true);
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    private static String validSaveJson(String apiKey) {
        return """
                {
                  "expectedRevision": 2,
                  "providerType": "OPENAI_COMPATIBLE",
                  "baseUrl": "https://api.deepseek.com/v1",
                  "modelName": "deepseek-reasoner",
                  "apiKeyAction": "REPLACE",
                  "apiKey": "%s",
                  "useConfig": true,
                  "changeNote": "更新"
                }
                """.formatted(apiKey);
    }

    private static String validTestJson(String apiKey) {
        return """
                {
                  "providerType": "OPENAI_COMPATIBLE",
                  "baseUrl": "https://api.deepseek.com/v1",
                  "modelName": "deepseek-chat",
                  "apiKeyAction": "REPLACE",
                  "apiKey": "%s"
                }
                """.formatted(apiKey);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableMethodSecurity
    @EnableWebMvc
    @Import({SecurityConfig.class, GlobalExceptionHandler.class})
    static class TestConfig {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        JwtAuthFilter jwtAuthFilter(ObjectMapper objectMapper) {
            return new JwtAuthFilter(
                    mock(JwtUtils.class),
                    objectMapper,
                    mock(SysUserMapper.class),
                    mock(SysSchoolMapper.class));
        }

        @Bean
        AgentModelConfigService agentModelConfigService() {
            return mock(AgentModelConfigService.class);
        }

        @Bean
        AgentModelConfigController agentModelConfigController(AgentModelConfigService service) {
            return new AgentModelConfigController(service);
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }
}
