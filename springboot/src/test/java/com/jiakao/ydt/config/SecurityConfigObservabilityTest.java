package com.jiakao.ydt.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.observability.ApiEnvelopeMetricsFilter;
import com.jiakao.ydt.observability.TraceContextFilter;
import com.jiakao.ydt.observability.TraceMdcSupport;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SecurityConfigObservabilityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void corsExposesTraceIdHeaderAlongsideAuthorization() {
        SecurityConfig config = new SecurityConfig(mock(JwtAuthFilter.class), MAPPER, "http://localhost:5173");
        CorsConfiguration cors = config.corsConfigurationSource()
                .getCorsConfiguration(new MockHttpServletRequest("GET", "/schools/public/list"));
        assertThat(cors).isNotNull();
        assertThat(cors.getExposedHeaders()).containsExactlyInAnyOrder("Authorization", "X-Trace-Id");
    }

    @SpringJUnitConfig
    @WebAppConfiguration
    @ContextConfiguration(classes = BaseSecurityTestConfig.class)
    static class DefaultAdminOnlyObservabilitySecurityTest {
        @Autowired
        private WebApplicationContext context;
        @Autowired
        private FilterChainProxy securityChain;

        private MockMvc mvc() {
            return MockMvcBuilders.webAppContextSetup(context)
                    .addFilters(new TraceContextFilter(), securityChain)
                    .build();
        }

        @Test
        void anonymousHealthAndInfoAllowedWhilePrometheusAndOpenApiRequireAdmin() throws Exception {
            mvc().perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(header().exists(TraceMdcSupport.TRACE_ID_HEADER));
            mvc().perform(get("/actuator/info"))
                    .andExpect(status().isOk());

            assertRejectedWithCode(mvc().perform(get("/actuator/prometheus")).andReturn(), 401);
            assertRejectedWithCode(mvc().perform(get("/v3/api-docs")).andReturn(), 401);
            assertRejectedWithCode(mvc().perform(get("/v3/api-docs.yaml")).andReturn(), 401);
            assertRejectedWithCode(mvc().perform(get("/swagger-ui/index.html")).andReturn(), 401);
            assertRejectedWithCode(mvc().perform(get("/swagger-ui.html")).andReturn(), 401);
        }

        @Test
        @WithMockUser(roles = "STUDENT")
        void studentCannotAccessPrometheusOrOpenApi() throws Exception {
            assertRejectedWithCode(mvc().perform(get("/actuator/prometheus")).andReturn(), 403);
            assertRejectedWithCode(mvc().perform(get("/v3/api-docs/01-public-auth")).andReturn(), 403);
            assertRejectedWithCode(mvc().perform(get("/v3/api-docs.yaml")).andReturn(), 403);
            assertRejectedWithCode(mvc().perform(get("/swagger-ui/index.html")).andReturn(), 403);
        }

        @Test
        @WithMockUser(roles = "ADMIN")
        void adminCanAccessPrometheusAndOpenApi() throws Exception {
            mvc().perform(get("/actuator/prometheus")).andExpect(status().isOk());
            mvc().perform(get("/v3/api-docs")).andExpect(status().isOk());
            mvc().perform(get("/v3/api-docs.yaml")).andExpect(status().isOk());
            mvc().perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
            mvc().perform(get("/swagger-ui.html")).andExpect(status().isOk());
        }
    }

    @SpringJUnitConfig
    @WebAppConfiguration
    @ContextConfiguration(classes = BaseSecurityTestConfig.class)
    @TestPropertySource(properties = {
            "app.observability.prometheus-public=true",
            "app.observability.openapi-public=true",
            "springdoc.api-docs.enabled=true"
    })
    static class PublicSwitchEnabledTest {
        @Autowired
        private WebApplicationContext context;

        @Test
        void anonymousCanAccessPrometheusAndOpenApiWhenPublicSwitchesEnabled() throws Exception {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk());
            mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
            mvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isOk());
            mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        }
    }

    @SpringJUnitConfig
    @WebAppConfiguration
    @ContextConfiguration(classes = BaseSecurityTestConfig.class)
    @TestPropertySource(properties = {
            "app.observability.openapi-public=true",
            "springdoc.api-docs.enabled=false"
    })
    static class DisabledSpringdocIsNeverPublicTest {
        @Autowired
        private WebApplicationContext context;

        @Test
        void openApiRemainsAdminProtectedWhenSpringdocDisabledEvenIfPublicFlagTrue() throws Exception {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            assertRejectedWithCode(mvc.perform(get("/v3/api-docs")).andReturn(), 401);
        }
    }

    private static void assertRejectedWithCode(MvcResult result, int expectedCode) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode json = MAPPER.readTree(result.getResponse().getContentAsString());
        assertThat(json.path("code").asInt(-1)).isEqualTo(expectedCode);
        assertThat(result.getRequest().getAttribute(ApiEnvelopeMetricsFilter.ATTR_R_CODE)).isEqualTo(expectedCode);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class BaseSecurityTestConfig {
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
        StubEndpointsController stubEndpointsController() {
            return new StubEndpointsController();
        }

        @Bean
        FilterChainProxy springSecurityFilterChain(SecurityFilterChain chain) {
            return new FilterChainProxy(chain);
        }
    }

    @RestController
    static class StubEndpointsController {
        @GetMapping("/actuator/health")
        String health() { return "UP"; }

        @GetMapping("/actuator/info")
        String info() { return "INFO"; }

        @GetMapping("/actuator/prometheus")
        String prometheus() { return "# HELP ydt_api_responses_total\n"; }

        @GetMapping("/v3/api-docs")
        String apiDocs() { return "{}"; }

        @GetMapping("/v3/api-docs.yaml")
        String apiDocsYaml() { return "openapi: 3.0.1\n"; }

        @GetMapping("/v3/api-docs/01-public-auth")
        String apiDocsGroup() { return "{}"; }

        @GetMapping("/swagger-ui/index.html")
        String swaggerIndex() { return "<html></html>"; }

        @GetMapping("/swagger-ui.html")
        String swaggerHtml() { return "<html></html>"; }
    }
}
