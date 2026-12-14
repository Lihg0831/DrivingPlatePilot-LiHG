package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 不变式 §13.1 + SPEC-06 T6-9：<strong>八类已删除的旧编排类在所有正常与降级路径上的调用次数都是 0，
 * 且已彻底从 classpath 与生产字节码中移除</strong>。
 *
 * <ol>
 *   <li><b>零生产字节码引用</b>（{@link #graphRuntimeProductionBytecodeNeverReferencesTheLegacyClasses}）：
 *       直接扫 {@code target/classes} 里 {@code com/jiakao/ydt/agent/graph/**} 的 class 常量池。</li>
 *   <li><b>已从 classpath 彻底移除</b>（{@link #allDegradeExitsAvoidLegacyPlannerExecutorAndReplanner}）：
 *       对全部 8 个已退役类断言 {@link Class#forName} 抛出 {@link ClassNotFoundException}，
 *       并完整跑通正常路径与 9 条降级出口。</li>
 * </ol>
 */
class NoLegacyOrchestrationOnDegradeTest {

    /** SPEC-06 T6-9 已删除的八个旧编排类（内部名形式；用于校验字节码常量池与 ClassNotFoundException）。 */
    private static final List<String> LEGACY_NAMES = List.of(
            "com.jiakao.ydt.agent.planner.DrivingAgentPlanner",
            "com.jiakao.ydt.agent.executor.DrivingAgentExecutor",
            "com.jiakao.ydt.agent.replanner.DrivingAgentReplanner",
            "com.jiakao.ydt.agent.role.planner.RoleAgentPlanner",
            "com.jiakao.ydt.agent.role.executor.RoleAgentExecutor",
            "com.jiakao.ydt.agent.role.replanner.RoleAgentReplanner",
            "com.jiakao.ydt.agent.role.service.RoleAgentExecutionBoundary",
            "com.jiakao.ydt.agent.role.service.RoleAgentNarrativeService");

    /** 图链路生产代码所在的包前缀。 */
    private static final String GRAPH_PACKAGE = "com.jiakao.ydt.agent.graph";

    /** 扫描结果里必须出现的已知生产类（相对生产输出目录；防止扫错树、P37）。 */
    private static final String PRODUCTION_PROOF_CLASS =
            GRAPH_PACKAGE.replace('.', '/') + "/runtime/AgentGraphBuilder.class";

    @Test
    void allDegradeExitsAvoidLegacyPlannerExecutorAndReplanner() {
        assertAllLegacyClassesRemovedFromClasspath();

        SoftAssertions softly = new SoftAssertions();
        runNormalPath(softly);
        runRoundsGuardrail(softly);
        runLlmCallGuardrail(softly);
        runTokenGuardrail(softly);
        runExpertProviderFailure(softly);
        runFinalAuthorProviderFailure(softly);
        runBudgetExhaustion(softly);
        runRoutingFailure(softly);
        runLockedAuthorReRequest(softly);
        softly.assertAll();

        assertAllLegacyClassesRemovedFromClasspath();
    }

    /**
     * 结构证据：图链路的<strong>生产</strong> class 文件里不出现这六类的名字。
     *
     * <p>从生产输出目录（{@code target/classes}，由 {@link AgentGraphBuilder} 自身的 code source
     * 定位）出发，而不是 classpath 上的 {@code getResource}——后者在 surefire 下会先命中
     * {@code target/test-classes}，导致被扫的压根不是生产字节码（P37）。</p>
     */
    @Test
    void graphRuntimeProductionBytecodeNeverReferencesTheLegacyClasses() throws IOException {
        List<String> internalNames = LEGACY_NAMES.stream().map(name -> name.replace('.', '/')).toList();
        // 生产证明类自身的 code source 就是生产输出目录（target/classes）；测试类不在那个目录里。
        Path classesRoot = productionClassesRoot();
        List<Path> classFiles = productionGraphClasses(classesRoot);
        Path proofClass = classesRoot.resolve(PRODUCTION_PROOF_CLASS);

        List<String> scanned = new ArrayList<>();
        List<String> offenders = new ArrayList<>();
        for (Path classFile : classFiles) {
            String relative = classesRoot.relativize(classFile).toString().replace('\\', '/');
            scanned.add(relative);
            String bytecode = new String(Files.readAllBytes(classFile), StandardCharsets.ISO_8859_1);
            for (String legacyName : internalNames) {
                if (bytecode.contains(legacyName)) {
                    offenders.add(relative + " -> " + legacyName);
                }
            }
        }

        assertThat(classesRoot)
                .as("测试必须真的在扫生产输出目录（target/classes），而不是 target/test-classes")
                .isDirectory();
        assertThat(proofClass)
                .as("生产证明类必须存在于被扫的树里：%s", PRODUCTION_PROOF_CLASS)
                .isRegularFile();
        assertThat(scanned)
                .as("必须扫到图链路的已知生产类，否则这条断言毫无意义（P37 修正）")
                .isNotEmpty()
                .contains(PRODUCTION_PROOF_CLASS);
        assertThat(offenders)
                .as("图链路生产 class 的常量池里不得出现旧编排类名")
                .isEmpty();
    }

    // ------------------------------------------------------------------
    // Task 11：两个旧入口也不得再指向已退役的旧编排
    // ------------------------------------------------------------------

    /**
     * 结构证据（Task 11）：<strong>生产入口本身</strong>的 class 常量池里不出现这六类的名字。
     *
     * <p>图链路无引用只证明"图不会回退"；这一条进一步证明"入口也不可能再驱动旧编排"——
     * 学生入口与角色运行时都只构造服务端请求并调用统一的
     * {@code AgentGraphExecutionService}，因此 §13.1 的零调用在正常与降级路径上都是结构性的，
     * 而不是靠运行时观察。</p>
     */
    @Test
    void legacyEntrancesNeverReferenceTheRetiredOrchestrationBytecode() throws IOException {
        List<String> internalNames = LEGACY_NAMES.stream().map(name -> name.replace('.', '/')).toList();
        Path classesRoot = productionClassesRoot();
        List<String> entrances = List.of(
                "com/jiakao/ydt/agent/service/DrivingAdviceAgentService.class",
                "com/jiakao/ydt/agent/role/service/RoleAgentRuntime.class",
                "com/jiakao/ydt/agent/graph/runtime/AgentGraphExecutionService.class");

        List<String> offenders = new ArrayList<>();
        for (String entrance : entrances) {
            Path classFile = classesRoot.resolve(entrance);
            assertThat(classFile)
                    .as("生产入口类必须存在于被扫的生产输出目录里：%s", entrance)
                    .isRegularFile();
            String bytecode = new String(Files.readAllBytes(classFile), StandardCharsets.ISO_8859_1);
            for (String legacyName : internalNames) {
                if (bytecode.contains(legacyName)) {
                    offenders.add(entrance + " -> " + legacyName);
                }
            }
        }
        assertThat(offenders)
                .as("两个旧入口与统一执行服务的常量池里不得出现已退役的六类旧编排")
                .isEmpty();
    }

    // ------------------------------------------------------------------
    // degrade exits (each must end as an explicit DEGRADED result)
    // ------------------------------------------------------------------

    private static void runNormalPath(SoftAssertions softly) {
        AgentGraphResult result = routedRegistry(8, 8, 60000L)
                .run(DegradeTestHarness.GRAPH_ID, DegradeTestHarness.student(42L), "正常路径");
        softly.assertThat(result.status())
                .as("正常路径不是降级")
                .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        softly.assertThat(result.delivery()).isNotBlank();
        softly.assertThat(result.orchestration().guardrailTripped())
                .as("正常路径的 guardrailTripped 必须为空串")
                .isEmpty();
    }

    private static void runRoundsGuardrail(SoftAssertions softly) {
        assertDegraded(softly, "maxRounds", DegradeTestHarness.registry(1, 8, 60000L, routed()), "轮次护栏");
    }

    private static void runLlmCallGuardrail(SoftAssertions softly) {
        assertDegraded(softly, "maxLlmCalls", routedRegistry(8, 1, 60000L), "模型调用护栏");
    }

    private static void runTokenGuardrail(SoftAssertions softly) {
        assertDegraded(softly, "maxTotalTokens", routedRegistry(8, 8, 5L), "token 护栏");
    }

    private static void runExpertProviderFailure(SoftAssertions softly) {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .failExpert(new IllegalStateException("provider exploded: password=secret123"));
        assertDegraded(softly, "provider", DegradeTestHarness.registry(8, 8, 60000L, model),
                "专家 provider 失败");
    }

    private static void runFinalAuthorProviderFailure(SoftAssertions softly) {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .failExpert(new IllegalStateException("author exploded: 13800138000"));
        assertDegraded(softly, "provider", DegradeTestHarness.registry(8, 8, 60000L, model),
                "final author provider 失败");
    }

    private static void runBudgetExhaustion(SoftAssertions softly) {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model)
                .withDeadline(java.time.Duration.ofMillis(1));
        assertDegraded(softly, "maxDeadline", registry, "运行预算耗尽");
    }

    private static void runRoutingFailure(SoftAssertions softly) {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("not-json", "still-not-json", "{\"agent\":\"unknown_expert\"}");
        assertDegraded(softly, "routing", DegradeTestHarness.registry(8, 8, 60000L, model),
                "Supervisor 三次非法路由");
    }

    /** 作者已交付之后图仍中止（锁定作者被再次请求）：§13.1 的组合规则必须保留原文。 */
    private static void runLockedAuthorReRequest(SoftAssertions softly) {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"t9_author\"}")
                .expert(AUTHOR_TEXT);
        AgentGraphResult result = DegradeTestHarness.registry(8, 8, 60000L, model)
                .run(DegradeTestHarness.GRAPH_ID, DegradeTestHarness.student(42L), "锁定作者再次被请求");

        softly.assertThat(result.status())
                .as("锁定作者被再次请求：图中止，但仍是显式 DEGRADED")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        softly.assertThat(result.delivery())
                .as("§13.1：已产出的交付物必须保留在组合交付物里")
                .contains(AUTHOR_TEXT);
    }

    /**
     * @param expectedKind 期望出现在 {@code guardrailTripped} 里的失败类型：三条 §12.1 护栏用护栏名，
     *                     其余出口用 {@code provider}/{@code routing}/{@code maxDeadline}——
     *                     §12.2 要求每条降级出口都非空
     */
    private static void assertDegraded(SoftAssertions softly, String expectedKind,
                                       AgentGraphRegistry registry, String label) {
        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), label);
        softly.assertThat(result.status())
                .as("%s：必须正常返回显式 DEGRADED 结果", label)
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        softly.assertThat(result.delivery())
                .as("%s：降级交付物非空、带标注并写明原因", label)
                .isNotBlank()
                .contains(AgentGraphResult.DEGRADE_LABEL)
                .contains("以下为降级输出");
        softly.assertThat(result.orchestration().degraded())
                .as("%s：orchestration.degraded 为真", label)
                .isTrue();
        softly.assertThat(result.orchestration().degradedReason())
                .as("%s：降级原因非空", label)
                .isNotBlank();
        softly.assertThat(result.orchestration().guardrailTripped())
                .as("%s：§12.2 要求每条降级出口的 guardrailTripped 都非空", label)
                .isEqualTo(expectedKind);
        softly.assertThat(result.trajectory())
                .as("%s：轨迹里必须有 guardrail 或 finalize 事件", label)
                .anySatisfy(event -> softly.assertThat(event.event())
                        .isIn(AgentTrajectoryEvent.GUARDRAIL, AgentTrajectoryEvent.FINALIZE));
        softly.assertThat(result.delivery())
                .as("%s：降级文案不得回显 provider 异常里的敏感值", label)
                .doesNotContain("secret123")
                .doesNotContain("13800138000");
        softly.assertThat(result.orchestration().degradedReason())
                .as("%s：降级原因不得回显 provider 异常里的敏感值", label)
                .doesNotContain("secret123")
                .doesNotContain("13800138000");
    }

    static final String AUTHOR_TEXT = "占位交付物：仅用于验证编排。";

    private static DegradeTestHarness.ScriptedChatModel routed() {
        return new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert(AUTHOR_TEXT);
    }

    private static AgentGraphRegistry routedRegistry(int maxRounds, int maxLlmCalls, long maxTotalTokens) {
        return DegradeTestHarness.registry(maxRounds, maxLlmCalls, maxTotalTokens, routed());
    }

    // ------------------------------------------------------------------
    // production class tree helpers
    // ------------------------------------------------------------------

    /** 图链路生产 class 的根目录（{@code target/classes}），由生产类自身的 code source 定位。 */
    static Path productionClassesRoot() {
        try {
            java.net.URL location = AgentGraphBuilder.class.getProtectionDomain()
                    .getCodeSource().getLocation();
            return Paths.get(location.toURI());
        }
        catch (java.net.URISyntaxException ex) {
            throw new IllegalStateException("无法定位生产输出目录", ex);
        }
    }

    private static List<Path> productionGraphClasses(Path classesRoot) throws IOException {
        Path graphRoot = classesRoot.resolve(GRAPH_PACKAGE.replace('.', '/'));
        if (!Files.isDirectory(graphRoot)) {
            throw new IllegalStateException("生产输出目录里找不到图链路包: " + graphRoot);
        }
        try (Stream<Path> paths = Files.walk(graphRoot)) {
            return paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList();
        }
    }

    private static void assertAllLegacyClassesRemovedFromClasspath() {
        ClassLoader loader = NoLegacyOrchestrationOnDegradeTest.class.getClassLoader();
        for (String name : LEGACY_NAMES) {
            assertThatThrownBy(() -> Class.forName(name, false, loader))
                    .as("已退役旧编排类必须从 classpath 彻底移除: %s", name)
                    .isInstanceOf(ClassNotFoundException.class);
        }
    }
}
