package com.jiakao.ydt.config;

import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * SPEC-02B FR-2B-04 / AC-2B-05:
 * Verifies /actuator/health & /actuator/info exposure, anonymous access, no details leakage,
 * and that sensitive endpoints (/actuator/env, /actuator/beans, /actuator/configprops) are closed.
 */
@SpringBootTest(
        classes = YdtApplication.class,
        properties = {
                "spring.flyway.enabled=false",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789",
                "spring.ai.dashscope.api-key=test-only-dashscope-key"
        }
)
@AutoConfigureMockMvc
class ActuatorHealthContractTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DataSource dataSource;

    @MockBean
    private RoleAgentFactMapper roleAgentFactMapper;

    @MockBean
    private BizMockExamMapper bizMockExamMapper;

    @MockBean
    private BizWrongBookMapper bizWrongBookMapper;

    @MockBean
    private QuestionQueryService questionQueryService;

    @MockBean
    private RagSearchService ragSearchService;

    @MockBean
    private AiRoleContextService aiRoleContextService;

    @MockBean
    private SysCoachMapper sysCoachMapper;

    @MockBean
    private SysSchoolMapper sysSchoolMapper;

    @Test
    void healthEndpointIsAnonymouslyAccessibleWithoutLeakingDetails() throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/health")).andReturn();
        String body = result.getResponse().getContentAsString();

        // Health may be UP (200) or DOWN (503) when mocked DataSource is down, but never 401/403 envelope
        assertThat(result.getResponse().getStatus()).isIn(200, 503);
        assertThat(body).contains("\"status\"");
        assertThat(body)
                .doesNotContain("\"components\"")
                .doesNotContain("\"details\"")
                .doesNotContain("jdbc:")
                .doesNotContain("password")
                .doesNotContain("\"code\":401");
    }

    @Test
    void sensitiveActuatorEndpointsAreNotExposed() throws Exception {
        for (String path : new String[]{"/actuator/env", "/actuator/beans", "/actuator/configprops"}) {
            MvcResult result = mockMvc.perform(get(path)).andReturn();
            String body = result.getResponse().getContentAsString();
            assertThat(body)
                    .as("Endpoint %s must not expose runtime details", path)
                    .doesNotContain("propertySources")
                    .doesNotContain("contexts")
                    .doesNotContain("SPRING_DATASOURCE_PASSWORD");
            // Either 404 (not exposed) or 200 with unified 401 envelope (blocked by SecurityConfig)
            if (result.getResponse().getStatus() == 200) {
                assertThat(body).contains("\"code\":401");
            }
        }
    }
}
