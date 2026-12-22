package com.jiakao.ydt.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.controller.AiChatController;
import com.jiakao.ydt.service.OpenAiChatService;
import com.jiakao.ydt.security.JwtAuthFilter;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig
@WebAppConfiguration
@ContextConfiguration(classes = SecurityConfigAiStreamTest.TestConfig.class)
class SecurityConfigAiStreamTest {

    @org.springframework.beans.factory.annotation.Autowired
    private WebApplicationContext context;
    @org.springframework.beans.factory.annotation.Autowired
    private OpenAiChatService openAi;

    @Test
    void anonymousStreamUsesControllerRouteThroughTheRealSecurityChain() throws Exception {
        when(openAi.streamResult(any(), any(), any())).thenReturn(
                new com.jiakao.ydt.dto.AiChatStreamResult(
                        new com.jiakao.ydt.dto.AiChatResponse("回答", "test"), true));
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        var result = mvc.perform(post("/api/ai/chat/stream").contextPath("/api")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"turnId\":\"turn-1\",\"message\":\"你好\"}"))
                .andExpect(status().isOk())
                .andReturn();
        org.mockito.Mockito.verify(openAi, org.mockito.Mockito.timeout(2000))
                .streamResult(any(), any(), any());
    }

    @Test
    void agentRunsRemainProtectedForAnonymousRequests() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        var result = mvc.perform(get("/ai/agent-runs/query"))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("reached");
    }

    @Test
    void anonymousInitialSuggestionsEndpointIsPermittedThroughRealSecurityChain() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        var result = mvc.perform(get("/api/ai/chat/suggestions/initial").contextPath("/api"))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("\"code\":0");
        assertThat(body).contains("\"roleCode\":\"GUEST\"");
        assertThat(body).contains("\"suggestions\"");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @org.springframework.web.servlet.config.annotation.EnableWebMvc
    @Import(SecurityConfig.class)
    static class TestConfig {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
        @Bean JwtAuthFilter jwtAuthFilter() {
            return new JwtAuthFilter(mock(com.jiakao.ydt.security.JwtUtils.class), new ObjectMapper(),
                    mock(com.jiakao.ydt.mapper.SysUserMapper.class),
                    mock(com.jiakao.ydt.mapper.SysSchoolMapper.class));
        }
        @Bean AiRequestGuard aiRequestGuard() { return mock(AiRequestGuard.class); }
        @Bean OpenAiChatService openAiChatService() { return mock(OpenAiChatService.class); }
        @Bean AiChatController aiChatController(OpenAiChatService openAi, AiRequestGuard guard) {
            return new AiChatController(openAi, guard);
        }
        @Bean ProtectedTestController protectedTestController() { return new ProtectedTestController(); }
        @Bean org.springframework.security.web.FilterChainProxy springSecurityFilterChain(
                SecurityFilterChain chain) { return new org.springframework.security.web.FilterChainProxy(chain); }
    }

    @RestController
    static class ProtectedTestController {
        @GetMapping("/ai/agent-runs/query")
        String protectedRoute() { return "reached"; }
    }
}
