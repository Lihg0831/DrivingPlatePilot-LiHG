package com.jiakao.ydt.agent.modelconfig;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OpenAiChatService;
import com.jiakao.ydt.service.QuestionQueryService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
 * T1-9 black-box showcase & acceptance integration test across full Spring Boot wiring:
 * <ol>
 *   <li>Four-role ({@code STUDENT}, {@code COACH}, {@code SCHOOL}, {@code ADMIN}) dynamic model override
 *       management via {@code /admin/ai-agent-models}, {@link AgentModelResolver}, JDK {@link HttpServer}
 *       OpenAI-Compatible chat + tool-calling round-trip, and {@link AgentGraphExecutionService} run pinning;</li>
 *   <li>Public chat / RAG isolation ({@link OpenAiChatService} via {@code /ai/chat} unaffected by DB model config);</li>
 *   <li>Rollout switch {@code ai.agent.model.config-enabled=false} clean ENV fallback with zero DB reads;</li>
 *   <li>Zero plaintext key echo across admin APIs, {@code /ai/agent-runs/{id}} ({@code ADMIN}-only audit),
 *       persisted records, trajectories, and captured application logs.</li>
 * </ol>
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        classes = YdtApplication.class,
        properties = {
                "spring.flyway.enabled=false",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789",
                "spring.ai.dashscope.api-key=test-only-dashscope-key",
                "ai.agent.model.config-enabled=true",
                "ai.agent.model.master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                "ai.agent.model.key-version=1",
                "ai.agent.model.allow-http=true",
                "ai.agent.model.allow-private-addresses=true",
                "ai.agent.model.allowed-hosts[0]=127.0.0.1",
                "ai.agent.model.allowed-hosts[1]=dashscope.aliyuncs.com",
                "ai.agent.model.provider=DASHSCOPE_NATIVE",
                "ai.agent.model.base-url=https://dashscope.aliyuncs.com",
                "ai.agent.model.api-key=sk-env-fallback-showcase",
                "ai.agent.model.model=qwen-plus",
                "ai.agent.enabled=true",
                "ai.agent.graph.deterministic-facts-enabled=false",
                "ai.chat.agent-enabled=false",
                "ai.agent.role-agents.enabled=true",
                "ai.agent.role-agents.coach-enabled=true",
                "ai.agent.role-agents.school-enabled=true",
                "ai.agent.role-agents.admin-enabled=true",
                "ai.rate-limit.admin-model-test-requests-per-window=30",
                "ai.finops.tiering.enabled=false",
                "dashscope.chat.api-key=sk-public-chat-env-secret",
                "dashscope.chat.chat-model=qwen-public-fixed",
                "dashscope.chat.max-retries=0"
        }
)
class AgentModelShowcaseIntegrationTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String GLOBAL_KEY = "sk-global-showcase-secret-001";
    private static final String COACH_KEY = "sk-coach-showcase-secret-002";
    private static final String ENV_KEY = "sk-env-fallback-showcase";
    private static final String PUBLIC_CHAT_KEY = "sk-public-chat-env-secret";

    private static HttpServer server;
    private static String serverOrigin;
    private static final List<RecordedUpstreamCall> upstreamCalls = Collections.synchronizedList(new ArrayList<>());

    @BeforeAll
    static void startMockProviderServer() throws IOException {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(
                new MybatisConfiguration(), "agent-model-showcase");
        assistant.setCurrentNamespace(AgentModelShowcaseIntegrationTest.class.getName());
        for (Class<?> entity : List.of(
                BizAiAgentRun.class,
                BizMockExam.class,
                BizWrongBook.class,
                SysCoach.class,
                SysSchool.class,
                SysUser.class,
                SysAgentModelConfig.class)) {
            TableInfoHelper.initTableInfo(assistant, entity);
        }

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/global/v1/chat/completions", exchange -> handleOpenAiCompat(exchange, "GLOBAL"));
        server.createContext("/coach/v1/chat/completions", exchange -> handleOpenAiCompat(exchange, "COACH"));
        server.createContext("/public-chat/v1/chat/completions", AgentModelShowcaseIntegrationTest::handlePublicChat);
        server.start();
        serverOrigin = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopMockProviderServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @DynamicPropertySource
    static void registerDynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("dashscope.chat.base-url", () -> serverOrigin + "/public-chat/v1");
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private AgentModelConfigProperties modelConfigProperties;

    @Autowired
    private AgentModelResolver modelResolver;

    @Autowired
    private AgentModelClientCache modelClientCache;

    @Autowired
    private AgentGraphExecutionService executionService;

    @Autowired
    private OpenAiProperties openAiProperties;

    @MockBean
    private DataSource dataSource;

    @MockBean
    private SysAgentModelConfigMapper sysAgentModelConfigMapper;

    @MockBean
    private BizAiAgentRunMapper bizAiAgentRunMapper;

    @MockBean
    private SysUserMapper sysUserMapper;

    @MockBean
    private SysCoachMapper sysCoachMapper;

    @MockBean
    private SysSchoolMapper sysSchoolMapper;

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

    private MockMvc mvc;
    private InMemoryConfigStore configStore;
    private InMemoryRunStore runStore;

    @BeforeEach
    void setUp() throws Exception {
        upstreamCalls.clear();
        modelClientCache.evictAll();
        modelConfigProperties.setConfigEnabled(true);

        Connection mockConn = mock(Connection.class);
        when(mockConn.getAutoCommit()).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(mockConn);

        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();

        configStore = new InMemoryConfigStore();
        configStore.wire(sysAgentModelConfigMapper);

        runStore = new InMemoryRunStore();
        runStore.wire(bizAiAgentRunMapper);

        stubUserAndFacts();
    }

    @Test
    void fourRoleDynamicOverridePublicChatIsolationAndZeroSecretEchoShowcase(CapturedOutput output) throws Exception {
        Authentication adminAuth = authFor(adminUser());
        Authentication studentAuth = authFor(studentUser());

        // 1. Admin configures GLOBAL + COACH full override + ADMIN model-only override (inherits GLOBAL url & key)
        String globalSaveBody = mvc.perform(put("/admin/ai-agent-models/GLOBAL")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 0,
                                  "providerType": "OPENAI_COMPATIBLE",
                                  "baseUrl": "%s/global/v1",
                                  "modelName": "global-showcase-model",
                                  "apiKeyAction": "REPLACE",
                                  "apiKey": "%s",
                                  "useConfig": true,
                                  "changeNote": "全局默认切换为 OpenAI 兼容网关"
                                }
                                """.formatted(serverOrigin, GLOBAL_KEY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andExpect(jsonPath("$.data.apiKeyConfigured").value(true))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(globalSaveBody);

        String coachSaveBody = mvc.perform(put("/admin/ai-agent-models/COACH")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 0,
                                  "providerType": "OPENAI_COMPATIBLE",
                                  "baseUrl": "%s/coach/v1",
                                  "modelName": "coach-override-model",
                                  "apiKeyAction": "REPLACE",
                                  "apiKey": "%s",
                                  "useConfig": true,
                                  "changeNote": "教练独立网关与模型"
                                }
                                """.formatted(serverOrigin, COACH_KEY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(coachSaveBody);

        String adminOverrideBody = mvc.perform(put("/admin/ai-agent-models/ADMIN")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 0,
                                  "providerType": null,
                                  "baseUrl": null,
                                  "modelName": "admin-override-model",
                                  "apiKeyAction": "CLEAR",
                                  "apiKey": null,
                                  "useConfig": true,
                                  "changeNote": "管理员仅覆盖模型名并继承全局网关与密钥"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(adminOverrideBody);

        // Verify overview response reflects GLOBAL/ROLE inheritance & zero secret echo
        String overviewBody = mvc.perform(get("/admin/ai-agent-models").with(authentication(adminAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.roles.STUDENT.source").value("GLOBAL"))
                .andExpect(jsonPath("$.data.roles.STUDENT.effectiveModelName").value("global-showcase-model"))
                .andExpect(jsonPath("$.data.roles.COACH.source").value("ROLE"))
                .andExpect(jsonPath("$.data.roles.COACH.effectiveModelName").value("coach-override-model"))
                .andExpect(jsonPath("$.data.roles.SCHOOL.source").value("GLOBAL"))
                .andExpect(jsonPath("$.data.roles.SCHOOL.effectiveModelName").value("global-showcase-model"))
                .andExpect(jsonPath("$.data.roles.ADMIN.source").value("ROLE"))
                .andExpect(jsonPath("$.data.roles.ADMIN.effectiveModelName").value("admin-override-model"))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(overviewBody);

        // 2. Test connection endpoint verifies chat + ping_probe tool call round-trip (COACH KEEP & ADMIN inherited CLEAR)
        String testBody = mvc.perform(post("/admin/ai-agent-models/COACH/test")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "providerType": "OPENAI_COMPATIBLE",
                                  "baseUrl": "%s/coach/v1",
                                  "modelName": "coach-override-model",
                                  "apiKeyAction": "KEEP",
                                  "apiKey": null
                                }
                                """.formatted(serverOrigin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.success").value(true))
                .andExpect(jsonPath("$.data.chat").value("OK"))
                .andExpect(jsonPath("$.data.toolCall").value("OK"))
                .andExpect(jsonPath("$.data.model").value("coach-override-model"))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(testBody);

        String adminInheritedTestBody = mvc.perform(post("/admin/ai-agent-models/ADMIN/test")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "providerType": null,
                                  "baseUrl": null,
                                  "modelName": "admin-override-model",
                                  "apiKeyAction": "CLEAR",
                                  "apiKey": null
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.success").value(true))
                .andExpect(jsonPath("$.data.chat").value("OK"))
                .andExpect(jsonPath("$.data.toolCall").value("OK"))
                .andExpect(jsonPath("$.data.model").value("admin-override-model"))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(adminInheritedTestBody);

        // 3. Execute all 4 role graphs end-to-end through AgentGraphExecutionService -> OpenAiChatModel -> HttpServer
        AgentGraphExecutionService.Execution studentExec = executionService.executeSync(
                studentUser(),
                AgentGraphRequest.forStudent("STUDY_PLAN", "科目一交通标志练习建议", 30, 1, 3));
        AgentGraphExecutionService.Execution coachExec = executionService.executeSync(
                coachUser(),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "教学重点", 30));
        AgentGraphExecutionService.Execution schoolExec = executionService.executeSync(
                schoolUser(),
                AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION", "OPERATIONS_PULSE", "教练负载", 30));
        AgentGraphExecutionService.Execution adminExec = executionService.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "平台治理", 30));

        assertThat(studentExec.graphResult().status())
                .as("studentExec factConstraint=%s", studentExec.assembly().factConstraint())
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(coachExec.graphResult().status())
                .as("coachExec factConstraint=%s", coachExec.assembly().factConstraint())
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(schoolExec.graphResult().status())
                .as("schoolExec factConstraint=%s", schoolExec.assembly().factConstraint())
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(adminExec.graphResult().status())
                .as("adminExec factConstraint=%s", adminExec.assembly().factConstraint())
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);

        assertThat(studentExec.graphResult().trajectory()).extracting(AgentTrajectoryEvent::event)
                .contains(AgentTrajectoryEvent.TOOL);
        assertThat(coachExec.graphResult().trajectory()).extracting(AgentTrajectoryEvent::event)
                .contains(AgentTrajectoryEvent.TOOL);
        assertThat(schoolExec.graphResult().trajectory()).extracting(AgentTrajectoryEvent::event)
                .contains(AgentTrajectoryEvent.TOOL);
        assertThat(adminExec.graphResult().trajectory()).extracting(AgentTrajectoryEvent::event)
                .contains(AgentTrajectoryEvent.TOOL);

        // Verify upstream routing & Bearer keys per role model
        assertThat(upstreamCalls)
                .anySatisfy(c -> {
                    assertThat(c.endpoint()).isEqualTo("GLOBAL");
                    assertThat(c.model()).isEqualTo("global-showcase-model");
                    assertThat(c.authHeader()).isEqualTo("Bearer " + GLOBAL_KEY);
                })
                .anySatisfy(c -> {
                    assertThat(c.endpoint()).isEqualTo("COACH");
                    assertThat(c.model()).isEqualTo("coach-override-model");
                    assertThat(c.authHeader()).isEqualTo("Bearer " + COACH_KEY);
                })
                .anySatisfy(c -> {
                    assertThat(c.endpoint()).isEqualTo("GLOBAL");
                    assertThat(c.model()).isEqualTo("admin-override-model");
                    assertThat(c.authHeader()).isEqualTo("Bearer " + GLOBAL_KEY);
                });

        // 4. Verify persisted run pin metadata & ADMIN-only modelAudit exposure via /ai/agent-runs/{id}
        BizAiAgentRun studentRun = runStore.require(studentExec.runId());
        assertThat(studentRun.getModelScopeCode()).isEqualTo("STUDENT");
        assertThat(studentRun.getModelGlobalRevision()).isEqualTo(1);
        assertThat(studentRun.getModelRoleRevision()).isNull();
        assertThat(studentRun.getModelName()).isEqualTo("global-showcase-model");
        assertThat(studentRun.getModelConfigSource()).isEqualTo("GLOBAL");

        BizAiAgentRun coachRun = runStore.require(coachExec.runId());
        assertThat(coachRun.getModelScopeCode()).isEqualTo("COACH");
        assertThat(coachRun.getModelGlobalRevision()).isEqualTo(1);
        assertThat(coachRun.getModelRoleRevision()).isEqualTo(1);
        assertThat(coachRun.getModelName()).isEqualTo("coach-override-model");
        assertThat(coachRun.getModelConfigSource()).isEqualTo("ROLE");

        String studentRunDetail = mvc.perform(get("/ai/agent-runs/" + studentExec.runId())
                        .with(authentication(studentAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.modelName").doesNotExist())
                .andExpect(jsonPath("$.data.modelAudit").doesNotExist())
                .andExpect(jsonPath("$.data.graphId").doesNotExist())
                .andExpect(jsonPath("$.data.orchestration").doesNotExist())
                .andExpect(jsonPath("$.data.trajectory").isEmpty())
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(studentRunDetail);

        String adminRunDetail = mvc.perform(get("/ai/agent-runs/" + adminExec.runId())
                        .with(authentication(adminAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.modelName").value("admin-override-model"))
                .andExpect(jsonPath("$.data.modelAudit.scopeCode").value("ADMIN"))
                .andExpect(jsonPath("$.data.modelAudit.globalRevision").value(1))
                .andExpect(jsonPath("$.data.modelAudit.roleRevision").value(1))
                .andExpect(jsonPath("$.data.modelAudit.configSource").value("ROLE"))
                .andExpect(jsonPath("$.data.modelAudit.baseUrl").value(serverOrigin + "/global/v1"))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(adminRunDetail);

        // 5. Public Chat + RAG isolation: unaffected by sys_agent_model_config overrides
        int callsBeforePublicChat = upstreamCalls.size();
        String chatResponse = mvc.perform(post("/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "turnId": "showcase-turn-1",
                                  "message": "科目一黄灯亮时如何通行",
                                  "subject": 1
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.model").value("qwen-public-fixed"))
                .andExpect(jsonPath("$.data.reply").value("黄灯亮起时，已越过停止线的车辆可以继续通行。"))
                .andExpect(jsonPath("$.data.sources[0].chapter").value("交通信号灯"))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(chatResponse);
        assertThat(openAiProperties.getChatModel()).isEqualTo("qwen-public-fixed");
        assertThat(upstreamCalls.subList(callsBeforePublicChat, upstreamCalls.size()))
                .singleElement()
                .satisfies(c -> {
                    assertThat(c.endpoint()).isEqualTo("PUBLIC_CHAT");
                    assertThat(c.model()).isEqualTo("qwen-public-fixed");
                    assertThat(c.authHeader()).isEqualTo("Bearer " + PUBLIC_CHAT_KEY);
                });

        // 6. Zero plaintext key echo across persisted rows & captured Spring Boot logs
        for (BizAiAgentRun run : runStore.all()) {
            assertNoSecretsInText(run.toString());
            assertNoSecretsInText(String.valueOf(run.getRequestJson()));
            assertNoSecretsInText(String.valueOf(run.getResultJson()));
            assertNoSecretsInText(String.valueOf(run.getTrajectoryJson()));
        }
        assertNoSecretsInText(output.getAll());
    }

    @Test
    void rolloutSwitchDisabledFallsBackToEnvWithoutReadingDbAndStillAllowsAdminSave() throws Exception {
        Authentication adminAuth = authFor(adminUser());

        // Turn master switch OFF
        modelConfigProperties.setConfigEnabled(false);
        reset(sysAgentModelConfigMapper);
        configStore.wire(sysAgentModelConfigMapper);

        // Even with switch OFF, all 4 roles resolve strictly from ENV without reading sys_agent_model_config
        for (String role : List.of("STUDENT", "COACH", "SCHOOL", "ADMIN")) {
            ResolvedAgentModelConfig resolved = modelResolver.resolve(role);
            assertThat(resolved.source()).isEqualTo(AgentModelConfigSource.ENV);
            assertThat(resolved.provider()).isEqualTo(AgentModelProvider.DASHSCOPE_NATIVE);
            assertThat(resolved.baseUrl()).isEqualTo("https://dashscope.aliyuncs.com");
            assertThat(resolved.modelName()).isEqualTo("qwen-plus");
            assertThat(resolved.apiKey()).isEqualTo(ENV_KEY);
            assertThat(resolved.globalRevision()).isNull();
            assertThat(resolved.roleRevision()).isNull();
        }
        verify(sysAgentModelConfigMapper, never()).selectLatestByScope(anyString());
        verify(sysAgentModelConfigMapper, never()).selectByScopeAndRevision(anyString(), anyInt());

        // Admin UI can still inspect overview (enabled=false) and pre-save DB revisions while switch is OFF (SPEC-01 §15)
        mvc.perform(get("/admin/ai-agent-models").with(authentication(adminAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.environmentFallback.modelName").value("qwen-plus"));

        String saveWhileOff = mvc.perform(put("/admin/ai-agent-models/GLOBAL")
                        .with(authentication(adminAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 0,
                                  "providerType": "OPENAI_COMPATIBLE",
                                  "baseUrl": "%s/global/v1",
                                  "modelName": "staged-while-off",
                                  "apiKeyAction": "REPLACE",
                                  "apiKey": "%s",
                                  "useConfig": true,
                                  "changeNote": "灰度前预保存"
                                }
                                """.formatted(serverOrigin, GLOBAL_KEY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andReturn().getResponse().getContentAsString();
        assertNoSecretsInText(saveWhileOff);

        // Resolver still ignores the newly saved DB revision while switch is OFF
        reset(sysAgentModelConfigMapper);
        configStore.wire(sysAgentModelConfigMapper);
        ResolvedAgentModelConfig afterSaveStillEnv = modelResolver.resolve("COACH");
        assertThat(afterSaveStillEnv.source()).isEqualTo(AgentModelConfigSource.ENV);
        assertThat(afterSaveStillEnv.modelName()).isEqualTo("qwen-plus");
        verify(sysAgentModelConfigMapper, never()).selectLatestByScope(anyString());
    }

    private void stubUserAndFacts() {
        SysUser adminEntity = new SysUser();
        adminEntity.setId(1L);
        adminEntity.setUsername("admin");
        adminEntity.setNickname("平台管理员");
        when(sysUserMapper.selectById(1L)).thenReturn(adminEntity);

        SysCoach coach = new SysCoach();
        coach.setId(77L);
        coach.setUserId(101L);
        coach.setSchoolId(11L);
        when(sysCoachMapper.selectOne(any())).thenReturn(coach);

        SysSchool school = new SysSchool();
        school.setId(11L);
        school.setUserId(201L);
        school.setStatus(1);
        when(sysSchoolMapper.selectById(11L)).thenReturn(school);

        LocalDateTime now = LocalDateTime.now();
        BizMockExam exam = new BizMockExam();
        exam.setId(1L);
        exam.setUserId(501L);
        exam.setSubject(1);
        exam.setScore(88);
        exam.setCreateTime(now.minusDays(1));
        when(bizMockExamMapper.selectList(any())).thenReturn(List.of(exam));

        BizWrongBook wrong = new BizWrongBook();
        wrong.setId(1L);
        wrong.setUserId(501L);
        wrong.setQuestionId(11L);
        wrong.setWrongTimes(2);
        wrong.setLastWrongAt(now.minusDays(1));
        when(bizWrongBookMapper.selectList(any())).thenReturn(List.of(wrong));

        BizQuestion q = new BizQuestion();
        q.setId(11L);
        q.setSubject(1);
        q.setChapter("交通标志");
        q.setQType(1);
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(11L, q));

        RagSearchItem ragItem = new RagSearchItem(
                "question:11", 11L, 1, 1, "交通信号灯",
                "黄灯亮时，已越过停止线的车辆可以继续通行。", Map.of(), 0.95f);
        when(ragSearchService.search(any(RagSearchRequest.class)))
                .thenReturn(new RagSearchResponse("黄灯", 1, 3, List.of(ragItem)));

        when(aiRoleContextService.resolveProfile(any()))
                .thenReturn(new AiRoleContextService.RoleContext("STUDENT", true, "学员档案可用", false, "本人"));

        LocalDateTime asOf = LocalDateTime.of(2026, 12, 6, 10, 0);
        when(roleAgentFactMapper.selectCoachTeachingPlan(anyLong(), anyLong(), any(), any()))
                .thenReturn(List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        2L, "学员甲", 2, null, null, "SUBJECT1", 55, "PENDING", true, asOf)));
        when(roleAgentFactMapper.selectCoachTheoryPractice(anyLong(), anyLong(), any()))
                .thenReturn(List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        2L, "学员甲", 1, 6, new BigDecimal("58.0"), 55,
                        new BigDecimal("50.0"), 5, asOf, asOf)));
        when(roleAgentFactMapper.selectCoachTheoryWeakness(anyLong(), anyLong(), any()))
                .thenReturn(List.of());
        when(roleAgentFactMapper.selectCoachExamReadiness(anyLong(), anyLong(), any()))
                .thenReturn(List.of());

        when(roleAgentFactMapper.selectSchoolCoachLoad(anyLong(), any()))
                .thenReturn(List.of(new RoleAgentFactRows.CoachLoadRow(
                        77L, "教练张", 10L, 2L, 5L, asOf)));
        when(roleAgentFactMapper.selectSchoolOperationsPulse(anyLong(), any()))
                .thenReturn(List.of(new RoleAgentFactRows.AggregateRow(
                        "school_theory_practice_student_count", "在学理论学员", 12L, asOf)));
        when(roleAgentFactMapper.selectSchoolCoachReviews(anyLong(), any()))
                .thenReturn(List.of());
        when(roleAgentFactMapper.selectSchoolStudentProgressRisk(anyLong(), any()))
                .thenReturn(List.of());
        when(roleAgentFactMapper.selectSchoolTheoryPractice(anyLong(), any()))
                .thenReturn(List.of());
        when(roleAgentFactMapper.selectSchoolEnrollmentStatus(anyLong(), any()))
                .thenReturn(List.of());

        List<RoleAgentFactRows.AggregateRow> adminFacts = List.of(
                new RoleAgentFactRows.AggregateRow("ai_request_total", "AI调用总量", 100L, asOf));
        when(roleAgentFactMapper.selectPlatformPulse(any(), any())).thenReturn(adminFacts);
        when(roleAgentFactMapper.selectAdminOnboarding(any())).thenReturn(List.of());
        when(roleAgentFactMapper.selectAdminEnrollment(any())).thenReturn(List.of());
        when(roleAgentFactMapper.selectAdminDataQuality(any())).thenReturn(List.of());
        when(roleAgentFactMapper.selectAdminAiGovernance(any(), any())).thenReturn(adminFacts);
    }

    private static void handleOpenAiCompat(HttpExchange exchange, String endpoint) throws IOException {
        String authHeader = exchange.getRequestHeaders().getFirst("Authorization");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonNode root = OBJECT_MAPPER.readTree(body);
        String model = root.path("model").asText();
        upstreamCalls.add(new RecordedUpstreamCall(endpoint, model, authHeader));

        String expectedAuth = "COACH".equals(endpoint) ? "Bearer " + COACH_KEY : "Bearer " + GLOBAL_KEY;
        if (!expectedAuth.equals(authHeader)) {
            writeJson(exchange, 401, "{\"error\":{\"message\":\"invalid api key\"}}");
            return;
        }

        String messagesJson = root.path("messages").toString();

        // 1. AgentConnectionProbe ping_probe handling
        if (root.has("tools") && root.path("tools").toString().contains("ping_probe")) {
            if (!messagesJson.contains("\"role\":\"tool\"")) {
                writeJson(exchange, 200, toolCallJson(model, "call_ping_1", "ping_probe"));
                return;
            }
            writeJson(exchange, 200, stopJson(model, "pong"));
            return;
        }
        if (!root.has("tools")
                && !messagesJson.contains("Allowed targets:")
                && !messagesJson.contains("兼容格式化器")
                && (messagesJson.contains("连接测试") || messagesJson.contains("OK"))) {
            writeJson(exchange, 200, stopJson(model, "OK"));
            return;
        }

        // 2. Compatibility formatter
        if (messagesJson.contains("兼容格式化器")) {
            writeJson(exchange, 200, stopJson(model, "{}"));
            return;
        }

        // 3. Supervisor routing
        if (messagesJson.contains("Allowed targets:")) {
            if (messagesJson.contains("final author is locked")) {
                writeJson(exchange, 200, stopJson(model, "{\"agent\":\"FINISH\"}"));
                return;
            }
            String target = resolveSupervisorTarget(messagesJson);
            writeJson(exchange, 200, stopJson(model, "{\"agent\":\"" + target + "\"}"));
            return;
        }

        // 4. Expert tool round-trip
        if (root.has("tools") && root.path("tools").isArray() && !root.path("tools").isEmpty()) {
            String toolsStr = root.path("tools").toString();
            if (!messagesJson.contains("\"role\":\"tool\"")) {
                String toolName = pickToolName(toolsStr);
                writeJson(exchange, 200, toolCallJson(model, "call_showcase_1", toolName));
                return;
            }
            writeJson(exchange, 200, stopJson(model, expertDigest(toolsStr)));
            return;
        }

        // 5. Final author delivery aligned with RoleAgentNarrativeVerifier
        writeJson(exchange, 200, stopJson(model, authorDelivery(messagesJson)));
    }

    private static String resolveSupervisorTarget(String messagesJson) {
        if (messagesJson.contains("student_supervisor") || messagesJson.contains("学员理论学习 Agent")) {
            return messagesJson.contains("已检索交通标志题库证据") ? "study_plan_author" : "knowledge_expert";
        }
        if (messagesJson.contains("coach_supervisor") || messagesJson.contains("教练教学 Agent")) {
            return messagesJson.contains("学员甲：最近模拟成绩 55") ? "teaching_plan_author" : "coach_roster_expert";
        }
        if (messagesJson.contains("school_supervisor") || messagesJson.contains("驾校运营 Agent")) {
            return messagesJson.contains("教练张：学员 10 名") ? "operations_author" : "school_load_expert";
        }
        return messagesJson.contains("AI调用总量 100") ? "governance_author" : "ai_governance_expert";
    }

    private static String pickToolName(String toolsStr) {
        if (toolsStr.contains("KNOWLEDGE_SEARCH")) {
            return "KNOWLEDGE_SEARCH";
        }
        if (toolsStr.contains("COACH_FACTS")) {
            return "COACH_FACTS";
        }
        if (toolsStr.contains("SCHOOL_COACH_LOAD")) {
            return "SCHOOL_COACH_LOAD";
        }
        return "ADMIN_AI_GOVERNANCE";
    }

    private static String expertDigest(String toolsStr) {
        if (toolsStr.contains("KNOWLEDGE_SEARCH")) {
            return "已检索交通标志题库证据。";
        }
        if (toolsStr.contains("COACH_FACTS")) {
            return "学员甲：最近模拟成绩 55，平均分 58.0。";
        }
        if (toolsStr.contains("SCHOOL_COACH_LOAD")) {
            return "教练张：学员 10 名，待办 2 项。";
        }
        return "AI调用总量 100。";
    }

    private static String authorDelivery(String messagesJson) {
        if (messagesJson.contains("学员理论练习计划的最终作者")) {
            return """
                    ## 每日题量
                    本人：最近模拟成绩 88。
                    ## 复习频次
                    复习频次按常规节奏复练，保持中等档位，继续观察后续成绩变化。
                    ## 错题类型分布
                    错题集中在交通标志与单选题两类，按错题本的既有题型逐类复练。
                    ## 薄弱章节分布
                    薄弱章节以交通标志为主。
                    ## 针对性练习动作
                    动作：复练交通标志类题目。目标：交通标志最多。完成标准：同类型题能连续两次做对。
                    ## 每日练习建议
                    第一阶段：常规复练交通标志。第二阶段：常规复练单选题。第三阶段：观察成绩变化。
                    ## 下一步行动
                    1. 核对交通标志错题记录。
                    2. 复练同类型题目并观察记录。
                    """;
        }
        if (messagesJson.contains("教练教学计划的最终作者")) {
            return """
                    ## 本期教学重点
                    学员甲：最近模拟成绩 55，平均分 58.0。
                    ## 按优先级排序的学员分组建议
                    学员甲：需人工复核训练节奏，最近模拟成绩 55。
                    ## 每个重点对应的训练动作
                    针对学员甲，核对模拟成绩 55 并复练。
                    ## 复习节奏
                    按常规节奏复练并观察后续变化。
                    """;
        }
        if (messagesJson.contains("驾校运营报告的最终作者")) {
            return """
                    ## 运营结论
                    在学理论学员 12 名。
                    ## 优先级问题清单
                    证据来源：驾校运营事实；建议动作：复核在学理论学员 12 名相关培训与排班记录。
                    ## 数据覆盖范围
                    本次分析范围内覆盖本驾校在学理论学员 12 名记录。
                    """;
        }
        return """
                ## 治理结论
                平台 AI调用总量 100。
                ## 风险分级
                当前 AI调用总量 100 处于观察范围，建议持续观察。
                ## 证据来源
                结论依据服务端统计 AI调用总量 100。
                ## 建议处置
                核对并观察后续 AI调用总量 100 变化并留档。
                ## 数据覆盖范围
                本次分析范围内覆盖平台聚合 AI 治理指标。
                ## AI 治理检查中与本次编排自身相关的观察
                本次编排依据服务端事实记录 AI调用总量 100。
                """;
    }

    private static void handlePublicChat(HttpExchange exchange) throws IOException {
        String authHeader = exchange.getRequestHeaders().getFirst("Authorization");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonNode root = OBJECT_MAPPER.readTree(body);
        String model = root.path("model").asText();
        upstreamCalls.add(new RecordedUpstreamCall("PUBLIC_CHAT", model, authHeader));

        writeJson(exchange, 200, stopJson(model, "黄灯亮起时，已越过停止线的车辆可以继续通行。"));
    }

    private static void assertNoSecretsInText(String text) {
        assertThat(text).doesNotContain(
                GLOBAL_KEY,
                COACH_KEY,
                ENV_KEY,
                PUBLIC_CHAT_KEY,
                "ciphertext",
                "apiKeyCiphertext",
                "apiKeyNonce",
                "apiKeyFingerprint");
    }

    private static String stopJson(String model, String content) {
        try {
            String escapedContent = OBJECT_MAPPER.writeValueAsString(content);
            return """
                    {
                      "id": "chatcmpl-showcase",
                      "object": "chat.completion",
                      "created": 1700000000,
                      "model": "%s",
                      "choices": [{
                        "index": 0,
                        "message": {"role": "assistant", "content": %s},
                        "finish_reason": "stop"
                      }],
                      "usage": {"prompt_tokens": 12, "completion_tokens": 8, "total_tokens": 20}
                    }
                    """.formatted(model, escapedContent);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String toolCallJson(String model, String callId, String toolName) {
        return """
                {
                  "id": "chatcmpl-tool",
                  "object": "chat.completion",
                  "created": 1700000000,
                  "model": "%s",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": null,
                      "tool_calls": [{
                        "id": "%s",
                        "type": "function",
                        "function": {"name": "%s", "arguments": "{}"}
                      }]
                    },
                    "finish_reason": "tool_calls"
                  }],
                  "usage": {"prompt_tokens": 14, "completion_tokens": 6, "total_tokens": 20}
                }
                """.formatted(model, callId, toolName);
    }

    private static void writeJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static Authentication authFor(SecurityUser user) {
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    private static SecurityUser adminUser() {
        return new SecurityUser(1L, "admin", "", "ADMIN", null, true);
    }

    private static SecurityUser coachUser() {
        return new SecurityUser(101L, "coach_101", "", "COACH", 11L, true);
    }

    private static SecurityUser schoolUser() {
        return new SecurityUser(201L, "school_001", "", "SCHOOL", 11L, true);
    }

    private static SecurityUser studentUser() {
        return new SecurityUser(501L, "student_501", "", "STUDENT", 11L, true);
    }

    private record RecordedUpstreamCall(String endpoint, String model, String authHeader) {
    }

    private static final class InMemoryConfigStore {
        private final Map<String, List<SysAgentModelConfig>> byScope = new ConcurrentHashMap<>();
        private final AtomicLong ids = new AtomicLong(1);

        void wire(SysAgentModelConfigMapper mapper) {
            when(mapper.insert(any(SysAgentModelConfig.class))).thenAnswer(inv -> {
                SysAgentModelConfig row = inv.getArgument(0);
                row.setId(ids.getAndIncrement());
                if (row.getCreateTime() == null) {
                    row.setCreateTime(LocalDateTime.now());
                }
                byScope.computeIfAbsent(row.getScopeCode(), ignored -> new ArrayList<>()).add(row);
                return 1;
            });
            when(mapper.selectLatestByScope(anyString())).thenAnswer(inv ->
                    byScope.getOrDefault(inv.getArgument(0, String.class), List.of()).stream()
                            .max(Comparator.comparingInt(SysAgentModelConfig::getRevision))
                            .orElse(null));
            when(mapper.selectByScopeAndRevision(anyString(), anyInt())).thenAnswer(inv -> {
                String scope = inv.getArgument(0);
                int rev = inv.getArgument(1);
                return byScope.getOrDefault(scope, List.of()).stream()
                        .filter(r -> r.getRevision() == rev)
                        .findFirst()
                        .orElse(null);
            });
            when(mapper.selectRevisionsByScope(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
                String scope = inv.getArgument(0);
                int offset = inv.getArgument(1);
                int limit = inv.getArgument(2);
                return byScope.getOrDefault(scope, List.of()).stream()
                        .sorted(Comparator.comparingInt(SysAgentModelConfig::getRevision).reversed())
                        .skip(offset)
                        .limit(limit)
                        .toList();
            });
            when(mapper.countByScope(anyString())).thenAnswer(inv ->
                    (long) byScope.getOrDefault(inv.getArgument(0, String.class), List.of()).size());
        }
    }

    private static final class InMemoryRunStore {
        private final Map<Long, BizAiAgentRun> rows = new ConcurrentHashMap<>();
        private final AtomicLong ids = new AtomicLong(1000L);

        void wire(BizAiAgentRunMapper mapper) {
            when(mapper.insert(any())).thenAnswer(inv -> {
                BizAiAgentRun row = inv.getArgument(0);
                long id = ids.incrementAndGet();
                row.setId(id);
                rows.put(id, row);
                return 1;
            });
            when(mapper.selectOne(any())).thenAnswer(inv -> {
                Wrapper<BizAiAgentRun> wrapper = inv.getArgument(0);
                Object bound = boundValue(wrapper, "id");
                if (!(bound instanceof Long id)) {
                    return null;
                }
                BizAiAgentRun row = rows.get(id);
                return row != null && matches(wrapper, row) ? row : null;
            });
            when(mapper.update(any(), any())).thenAnswer(inv -> {
                BizAiAgentRun patch = inv.getArgument(0);
                Wrapper<BizAiAgentRun> wrapper = inv.getArgument(1);
                Object bound = boundValue(wrapper, "id");
                if (!(bound instanceof Long id)) {
                    return 0;
                }
                BizAiAgentRun row = rows.get(id);
                if (row == null || !matches(wrapper, row)) {
                    return 0;
                }
                if (patch.getGraphId() != null) row.setGraphId(patch.getGraphId());
                if (patch.getStatus() != null) row.setStatus(patch.getStatus());
                if (patch.getDegraded() != null) row.setDegraded(patch.getDegraded());
                if (patch.getResultJson() != null) row.setResultJson(patch.getResultJson());
                if (patch.getToolTraceJson() != null) row.setToolTraceJson(patch.getToolTraceJson());
                if (patch.getTrajectoryJson() != null) row.setTrajectoryJson(patch.getTrajectoryJson());
                if (patch.getSummary() != null) row.setSummary(patch.getSummary());
                if (patch.getErrorType() != null) row.setErrorType(patch.getErrorType());
                if (patch.getErrorMessage() != null) row.setErrorMessage(patch.getErrorMessage());
                if (patch.getCompletedAt() != null) row.setCompletedAt(patch.getCompletedAt());
                if (patch.getDurationMs() != null) row.setDurationMs(patch.getDurationMs());
                if (patch.getUpdateTime() != null) row.setUpdateTime(patch.getUpdateTime());
                return 1;
            });
            when(mapper.selectPage(any(), any())).thenAnswer(inv -> {
                Page<BizAiAgentRun> page = inv.getArgument(0);
                page.setTotal(0);
                page.setRecords(List.of());
                return page;
            });
        }

        BizAiAgentRun require(long id) {
            BizAiAgentRun row = rows.get(id);
            assertThat(row).isNotNull();
            return row;
        }

        List<BizAiAgentRun> all() {
            return List.copyOf(rows.values());
        }

        private static boolean matches(Wrapper<BizAiAgentRun> wrapper, BizAiAgentRun row) {
            return matchCol(wrapper, "user_id", row.getUserId())
                    && matchCol(wrapper, "role_code", row.getRoleCode())
                    && matchCol(wrapper, "agent_type", row.getAgentType())
                    && matchCol(wrapper, "status", row.getStatus());
        }

        private static boolean matchCol(Wrapper<BizAiAgentRun> wrapper, String col, Object val) {
            Object bound = boundValue(wrapper, col);
            return bound == null || bound.equals(val);
        }

        private static Object boundValue(Wrapper<BizAiAgentRun> wrapper, String column) {
            if (!(wrapper instanceof AbstractWrapper<?, ?, ?> conditional)) {
                return null;
            }
            Matcher matcher = Pattern.compile(
                            "(?:^|[\\s(])" + column + "\\s*=\\s*#\\{([^}]+)}")
                    .matcher(conditional.getSqlSegment());
            if (!matcher.find()) {
                return null;
            }
            String placeholder = matcher.group(1);
            int sep = placeholder.lastIndexOf('.');
            String key = sep < 0 ? placeholder : placeholder.substring(sep + 1);
            return conditional.getParamNameValuePairs().get(key);
        }
    }
}
