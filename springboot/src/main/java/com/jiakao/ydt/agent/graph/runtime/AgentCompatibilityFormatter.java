package com.jiakao.ydt.agent.graph.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentRecommendation;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.dto.AiSource;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 兼容格式化（设计 §10.1.5 / §10.1.6）：把<b>已通过事实门禁</b>的交付物，连同服务端事实、
 * 覆盖、来源、轨迹摘要、角色与分析类型，一次性交给模型，换回<b>只含叙事字段</b>的 JSON。
 *
 * <p><b>输入边界</b>由 {@link FormatterInput} 的组件固定：清洗后的 {@code delivery}、
 * 服务端 {@code facts}/{@code coverage}/{@code sources}、轨迹摘要、角色与分析类型。
 * 记录本身没有别的组件，所以"格式化器能看到的输入"是结构性受限的，而不是靠纪律。</p>
 *
 * <p><b>只写叙事字段</b>：{@code summary}/{@code priorities[]}/{@code recommendations[]}/
 * {@code actions[]}/{@code situation}/{@code warnings[]}。{@code facts}/{@code coverage}/
 * {@code sources}/{@code steps} 与学生统计由服务端直接填充；模型即使输出同名键也一律忽略
 * （{@link AgentGraphResultAssembler#attachDelivery} 只从服务端基线取值）。</p>
 *
 * <p><b>逐字段校验</b>（§10.1.5）：事实约束只作用于<em>字段值</em>，绝不把序列化后的 JSON 信封
 * 整体送进校验——否则 {@code summary}、{@code priorities} 这些<b>字段名</b>本身会被判为不安全。
 * 任一字段失败只让该字段整体降级（记进 {@link Narrative#degradedFields()}），
 * 不影响已通过的交付物与其他字段。</p>
 *
 * <p><b>字段值的校验口径</b>：既有 {@code isSafe}（词表 + 状态词 + 动作词 + 数字白名单，
 * 不传 {@code deterministicSummary}）与新的抽取式 {@code isSafeDelivery}（数字/人名必须命中事实）
 * <em>同时</em>成立。这里刻意<em>不</em>调用带 {@code facts} 的旧 {@code isSafe}：
 * 它的"一个人名全篇只能出现一次"与"同一分句只能有一个数字"正是 §10.1.4 对 delivery 路径
 * 取消的旧规则，而它对"同一人出现在多张事实表"直接判为歧义——抽取式门禁在事实绑定上更严格，
 * 且不会把合法的长报告或跨表主体判死。</p>
 *
 * <p><b>只调用一次</b>：{@link #format} 里只有一个模型调用点，调用方（结果装配器）每个成功交付物
 * 只调用 {@code format} 一次。</p>
 */
public final class AgentCompatibilityFormatter {

    /** 字段名（与 §10.1.5 的六个叙事字段逐字一致）。 */
    public static final String SUMMARY = "summary";
    public static final String PRIORITIES = "priorities";
    public static final String RECOMMENDATIONS = "recommendations";
    public static final String ACTIONS = "actions";
    public static final String SITUATION = "situation";
    public static final String WARNINGS = "warnings";

    /** §10.1.5 允许模型产出的全部叙事字段（顺序即校验顺序，也是降级集合的顺序）。 */
    public static final List<String> NARRATIVE_FIELDS = List.of(
            SUMMARY, PRIORITIES, RECOMMENDATIONS, ACTIONS, SITUATION, WARNINGS);

    /**
     * 优先级等级是服务端闭集（与 {@code RoleAgentResultAssembler} 的 HIGH/MEDIUM/LOW 一致）：
     * 它是"从事实算出来的等级"，不是模型可以发明的自由文本。
     */
    private static final Set<String> PRIORITY_LEVELS = Set.of("high", "medium", "low");

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_PROMPT_FACTS = 12_000;
    private static final int MAX_PROMPT_DELIVERY = 8_000;
    private static final int MAX_PROMPT_SUMMARY = 512;

    /** 兼容格式化模型的唯一缝：prompt -> 原文回复。 */
    @FunctionalInterface
    public interface NarrativeModel {
        String complete(String prompt);
    }

    private final RoleAgentNarrativeVerifier verifier;
    private final NarrativeModel modelCaller;

    public AgentCompatibilityFormatter(NarrativeModel modelCaller) {
        this(new RoleAgentNarrativeVerifier(), modelCaller);
    }

    public AgentCompatibilityFormatter(RoleAgentNarrativeVerifier verifier, NarrativeModel modelCaller) {
        this.verifier = verifier == null ? new RoleAgentNarrativeVerifier() : verifier;
        this.modelCaller = Objects.requireNonNull(modelCaller, "modelCaller");
    }

    /**
     * 生产缝：一次格式化调用必须走唯一的 {@link TracedChatModel} 入口，因此它和其他模型调用一样
     * 计入 {@code llmCallCount}/{@code maxTotalTokens} 护栏与轨迹。
     */
    public static AgentCompatibilityFormatter forChatModel(TracedChatModel chatModel, AgentModelCallScope scope) {
        Objects.requireNonNull(chatModel, "chatModel");
        Objects.requireNonNull(scope, "scope");
        return new AgentCompatibilityFormatter(prompt -> {
            ChatResponse response = chatModel.call(new Prompt(prompt), scope);
            if (response == null || response.getResult() == null
                    || response.getResult().getOutput() == null) {
                return "";
            }
            String text = response.getResult().getOutput().getText();
            return text == null ? "" : text;
        });
    }

    /**
     * 格式化的输入边界（结构性）：清洗后的交付物 + 服务端事实/覆盖/来源 + 轨迹摘要 + 角色/分析类型。
     */
    public record FormatterInput(
            String graphId,
            String roleCode,
            String analysisType,
            String delivery,
            RoleAgentFactBundle facts,
            RoleAgentCoverage coverage,
            List<AiSource> sources,
            String trajectorySummary) {

        public FormatterInput {
            sources = List.copyOf(sources == null ? List.of() : sources);
        }
    }

    /**
     * 兼容格式化的结果：只有叙事字段。
     *
     * @param degradedFields 未通过事实/词表校验、已整体降级的字段名（空集表示全部通过）
     * @param failureReason  整次格式化失败的原因（脱敏后的一句话；空串表示没失败）
     */
    public record Narrative(
            String summary,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> actions,
            RoleAgentSituation situation,
            List<String> warnings,
            Set<String> degradedFields,
            String failureReason) {

        public Narrative {
            summary = summary == null ? "" : summary;
            priorities = List.copyOf(priorities == null ? List.of() : priorities);
            recommendations = List.copyOf(recommendations == null ? List.of() : recommendations);
            actions = List.copyOf(actions == null ? List.of() : actions);
            warnings = List.copyOf(warnings == null ? List.of() : warnings);
            degradedFields = Set.copyOf(degradedFields == null ? Set.of() : degradedFields);
            failureReason = failureReason == null ? "" : failureReason;
        }

        /** 没有任何可用叙事字段（格式化完全没跑起来）。 */
        public static Narrative empty() {
            return new Narrative("", List.of(), List.of(), List.of(), null, List.of(),
                    Set.of(), "");
        }

        /** 整次格式化失败：交付物与事实必须由调用方原样保留。 */
        public static Narrative failure(String reason) {
            return new Narrative("", List.of(), List.of(), List.of(), null, List.of(),
                    Set.of(), RoleAgentSensitiveDataPolicy.redactModelText(reason));
        }

        public boolean failed() {
            return !failureReason.isBlank();
        }

        /** 任一字段降级或整次失败。 */
        public boolean degraded() {
            return failed() || !degradedFields.isEmpty();
        }
    }

    /**
     * 执行<strong>一次</strong>兼容格式化调用，并逐字段校验返回值。
     *
     * @throws NullPointerException 输入为 {@code null}（不是失败，是调用方缺陷）
     */
    public Narrative format(FormatterInput input) {
        Objects.requireNonNull(input, "input");
        String prompt = prompt(input);
        String reply;
        try {
            reply = modelCaller.complete(prompt);
        }
        catch (RuntimeException failure) {
            // §12.2：兼容格式化失败是显式降级出口，绝不把异常抛成 500。
            // Minor 5：降级原因与轨迹必须能说清是哪一类失败，所以保留脱敏后的异常信息
            //（Narrative.failure 内部会再脱敏一次）。
            return Narrative.failure("兼容格式化模型调用失败：" + failure.getClass().getSimpleName()
                    + (failure.getMessage() == null ? "" : ": " + failure.getMessage()));
        }
        if (reply == null || reply.isBlank()) {
            return Narrative.failure("兼容格式化未返回内容");
        }
        JsonNode root = parse(reply);
        if (root == null || !root.isObject()) {
            return Narrative.failure("兼容格式化输出不是 JSON 对象");
        }
        return validate(root, input);
    }

    // ------------------------------------------------------------------
    // per-field validation (设计 §10.1.5)
    // ------------------------------------------------------------------

    private Narrative validate(JsonNode root, FormatterInput input) {
        Set<String> allowed = allowedTokens(input.facts());
        Set<String> degraded = new LinkedHashSet<>();
        // §10.1 要求 JSON 结构校验（Minor 4）：模型多写的键与服务端自有字段不能"悄悄丢掉"，
        // 它们被记进 degradedFields，于是降级在响应告警里可见，而不是无声无息。
        structureViolations(root, degraded);

        String summary = fieldValue(SUMMARY, text(root, SUMMARY), allowed, input, degraded);
        List<RoleAgentPriority> priorities = priorities(root.path(PRIORITIES), allowed, input, degraded);
        List<RoleAgentRecommendation> recommendations =
                recommendations(root.path(RECOMMENDATIONS), allowed, input, degraded);
        List<String> actions = strings(ACTIONS, root.path(ACTIONS), allowed, input, degraded);
        RoleAgentSituation situation = situation(root.path(SITUATION), allowed, input, degraded);
        List<String> warnings = strings(WARNINGS, root.path(WARNINGS), allowed, input, degraded);

        return new Narrative(summary, priorities, recommendations, actions, situation,
                warnings, degraded, "");
    }

    /**
     * 结构校验：未知/服务端自有的顶层键、以及六个叙事字段的类型不符，都记进 {@code degradedFields}。
     *
     * <p><b>缺失或显式 {@code null} 都不算违规</b>（Minor 2）：模型写 {@code "situation": null}
     * 与干脆不写这个键是同一件事——服务端基线会补上它，用户不该因此读到一条多余告警。
     * 只有"写了非 null 却写错类型"才被记录。</p>
     */
    private static void structureViolations(JsonNode root, Set<String> degraded) {
        Iterator<String> fieldNames = root.fieldNames();
        while (fieldNames.hasNext()) {
            String field = fieldNames.next();
            if (!NARRATIVE_FIELDS.contains(field) && !root.path(field).isNull()) {
                degraded.add(field);
            }
        }
        if (present(root, SUMMARY) && !root.path(SUMMARY).isTextual()) {
            degraded.add(SUMMARY);
        }
        for (String arrayField : List.of(PRIORITIES, RECOMMENDATIONS, ACTIONS, WARNINGS)) {
            if (present(root, arrayField) && !root.path(arrayField).isArray()) {
                degraded.add(arrayField);
            }
        }
        if (present(root, SITUATION) && !root.path(SITUATION).isObject()) {
            degraded.add(SITUATION);
        }
    }

    /** 键存在<em>且</em>值不是显式 {@code null}；显式 null 按"模型没给这个字段"处理。 */
    private static boolean present(JsonNode root, String field) {
        return root.has(field) && !root.path(field).isNull();
    }

    private String fieldValue(String field, String value, Set<String> allowed,
                              FormatterInput input, Set<String> degraded) {
        if (value == null || value.isBlank()) {
            return "";
        }
        if (!accepted(value, allowed, input)) {
            degraded.add(field);
            return "";
        }
        return value;
    }

    /** 一次字段通过的充要条件：既有词表规则 + 抽取式事实绑定（两者都必须成立）。 */
    private boolean accepted(String value, Set<String> allowed, FormatterInput input) {
        return verifier.isSafe(value, allowed, null)
                && verifier.isSafeDelivery(value, input.facts(),
                        RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY);
    }

    private List<RoleAgentPriority> priorities(JsonNode node, Set<String> allowed,
                                               FormatterInput input, Set<String> degraded) {
        if (!node.isArray() || node.isEmpty()) {
            return List.of();
        }
        List<RoleAgentPriority> parsed = new ArrayList<>();
        for (JsonNode element : node) {
            // D1（线上 runs 421/422/423）：模型曾把 priorities 写成字符串数组
            //（run 422 轨迹 seq=4 原文就是 ["补全学员风险行…"]）。旧实现按对象读四个字段，
            // 在 TextNode 上全部取空 ⇒ 拼接后的文本是空串 ⇒ acceptedElement("") 放行
            // ⇒ 产出 N 个全空 RoleAgentPriority；而"非空"又让装配器的服务端回落被跳过。
            // 形状不对就是"这个字段整体不可用"，必须 fail-closed。
            if (!element.isObject()) {
                degraded.add(PRIORITIES);
                return List.of();
            }
            List<String> evidence = stringValues(element.path("evidence"));
            String displayName = text(element, "displayName");
            String priority = text(element, "priority");
            String recommendation = text(element, "recommendation");
            // 空壳对象（四个字段全空）没有任何可展示的内容：整字段降级，交给服务端事实补位。
            if (isBlank(displayName) && isBlank(priority) && isBlank(recommendation) && evidence.isEmpty()) {
                degraded.add(PRIORITIES);
                return List.of();
            }
            // 硬性不变量：拼接后的文本为空白时，acceptedElement 不得被当作通过。
            // 上面那条空壳检查已经拦住了 priorities 的这个形状，这里显式短路是为了
            // 让"空白永远不放行"由这一层自己保证，而不是依赖另一条分支或 concat 的行为。
            List<String> joined = concat(displayName, priority, recommendation, evidence);
            if (isBlank(joined) || !acceptedElement(joined, allowed, input)) {
                degraded.add(PRIORITIES);
                return List.of();
            }
            parsed.add(new RoleAgentPriority(displayName, priority, evidence, null, recommendation));
        }
        return List.copyOf(parsed);
    }

    private List<RoleAgentRecommendation> recommendations(JsonNode node, Set<String> allowed,
                                                          FormatterInput input, Set<String> degraded) {
        if (!node.isArray() || node.isEmpty()) {
            return List.of();
        }
        List<RoleAgentRecommendation> parsed = new ArrayList<>();
        for (JsonNode element : node) {
            // 与 priorities 同构（设计 §5-W1）：非对象元素、或全空白的元素都让整字段降级。
            if (!element.isObject()) {
                degraded.add(RECOMMENDATIONS);
                return List.of();
            }
            String priority = text(element, "priority");
            String text = text(element, "text");
            if (isBlank(priority) && isBlank(text)) {
                degraded.add(RECOMMENDATIONS);
                return List.of();
            }
            List<String> joined = concat(priority, text, "", List.of());
            if (isBlank(joined) || !acceptedElement(joined, allowed, input)) {
                degraded.add(RECOMMENDATIONS);
                return List.of();
            }
            parsed.add(new RoleAgentRecommendation(priority, text));
        }
        return List.copyOf(parsed);
    }

    private List<String> strings(String field, JsonNode node, Set<String> allowed,
                                 FormatterInput input, Set<String> degraded) {
        if (!node.isArray() || node.isEmpty()) {
            return List.of();
        }
        List<String> values = stringValues(node);
        if (!acceptedAll(values, allowed, input)) {
            degraded.add(field);
            return List.of();
        }
        return List.copyOf(values);
    }

    /**
     * {@code situation} 的叙事文本值（status 是 {@link RoleAgentSituation} 自己的闭集，
     * 由记录归一，不是模型自由文本）。
     *
     * <p><strong>全空白的 {@code situation} 必须整体拒绝</strong>（与 {@code priorities}/
     * {@code recommendations} 同一条 D1 口径）：{@code acceptedElement} 对全空白列表是放行的
     * （{@code joined.length() == 0} 直接通过），因此单靠它会把 {@code {"situation":{"status":"ATTENTION"}}
     * 变成 {@code RoleAgentSituation("ATTENTION","","",[],[])} 这样的空壳。而装配器
     * {@code AgentGraphResultAssembler:892-893} 的回落判据是 <em>null</em>（不是空列表），
     * 空壳因此会被留下并<strong>顶掉服务端算好的 situation</strong> —— 与 priorities 的
     * "非空壳屏蔽回落"是同一个失效模式。</p>
     */
    private RoleAgentSituation situation(JsonNode node, Set<String> allowed,
                                         FormatterInput input, Set<String> degraded) {
        if (!node.isObject() || node.isEmpty()) {
            return null;
        }
        String status = text(node, "status");
        String headline = text(node, "headline");
        String detail = text(node, "detail");
        List<String> signals = stringValues(node.path("signals"));
        List<String> nextActions = stringValues(node.path("nextActions"));
        List<String> narrative = new ArrayList<>();
        narrative.add(headline);
        narrative.add(detail);
        narrative.addAll(signals);
        narrative.addAll(nextActions);
        // 只剩 status（闭集枚举，不是内容）的 situation 没有任何可展示的叙事：
        // 整体降级并返回 null，让服务端基线接手。isBlank(narrative) 同时就是
        // "拼成一句后为空白"的判据（两者都只看有没有非空白值），因此这里一次判完。
        if (isBlank(narrative) || !acceptedElement(narrative, allowed, input)) {
            degraded.add(SITUATION);
            return null;
        }
        return new RoleAgentSituation(status, headline, detail, signals, nextActions);
    }

    private boolean acceptedAll(List<String> values, Set<String> allowed, FormatterInput input) {
        for (String value : values) {
            if (value == null || value.isBlank()) {
                continue;
            }
            if (!accepted(value, allowed, input)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 复合叙事字段（{@code priorities[]} 元素、{@code recommendations[]} 元素、{@code situation}）
     * 的校验：每个值单独通过，<strong>并且</strong>把这些值当作一句话再通过一次。
     *
     * <p>后者是必须的：一个优先事项的 {@code displayName} 与它的 {@code evidence} 分属两个 JSON 字段，
     * 只看单值就无法发现"学员甲 + 75"这种跨事实行重组（75 属于学员乙）。
     * 拼成一句后 §10.1.4 的"同一句内同一人名只能绑定一组事实"才真正生效。</p>
     */
    private boolean acceptedElement(List<String> values, Set<String> allowed, FormatterInput input) {
        if (!acceptedAll(values, allowed, input)) {
            return false;
        }
        StringBuilder joined = new StringBuilder();
        for (String value : values) {
            if (value == null || value.isBlank()) {
                continue;
            }
            if (joined.length() > 0) {
                joined.append(' ');
            }
            joined.append(value);
        }
        return joined.length() == 0 || accepted(joined.toString(), allowed, input);
    }

    private static List<String> concat(String first, String second, String third, List<String> rest) {
        List<String> values = new ArrayList<>();
        values.add(first);
        values.add(second);
        values.add(third);
        values.addAll(rest);
        return values;
    }

    /** 复合叙事字段的"什么都没有写"判据：拼接后为空白即等价于空值列表。 */
    private static boolean isBlank(List<String> values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 服务端事实集预置的允许 token + 服务端闭集的优先级等级。 */
    private Set<String> allowedTokens(RoleAgentFactBundle facts) {
        Set<String> allowed = new LinkedHashSet<>(verifier.deliveryAllowedTokens(facts));
        allowed.addAll(PRIORITY_LEVELS);
        return allowed;
    }

    private static JsonNode parse(String reply) {
        String trimmed = reply.trim();
        if (trimmed.startsWith("```")) {
            int firstBreak = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstBreak > 0 && lastFence > firstBreak) {
                trimmed = trimmed.substring(firstBreak + 1, lastFence).trim();
            }
        }
        try {
            return MAPPER.readTree(trimmed);
        }
        catch (Exception failure) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : "";
    }

    private static List<String> stringValues(JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode element : node) {
            if (element.isTextual() && !element.asText().isBlank()) {
                values.add(element.asText());
            }
        }
        return values;
    }

    // ------------------------------------------------------------------
    // prompt (设计 §10.1 的输入边界)
    // ------------------------------------------------------------------

    /**
     * {@code priorities}/{@code recommendations} 的<strong>元素形状契约</strong>（设计 §3-D1 的产出侧根因）。
     *
     * <p>原提示词只列了字段名，从未说明元素是对象 —— 于是模型把 {@code priorities} 写成字符串数组
     * （线上 run 422 轨迹 {@code seq=4}），解析端再把它读成 N 个空壳。契约与接收端的严格口径配对：
     * 形状不对时接收端整字段降级并回落服务端事实，提示词则负责说清"该长什么样"，
     * 并明确"确定不了就别输出这个字段"，让服务端基线补位。</p>
     */
    private static final String ELEMENT_SHAPE_CONTRACT = """
            priorities 是对象数组，元素形状：{"displayName":"优先项名称","priority":"HIGH|MEDIUM|LOW","evidence":["证据字符串"],"recommendation":"建议字符串"}；displayName 与 recommendation 不得为空。
            recommendations 是对象数组，元素形状：{"priority":"HIGH|MEDIUM|LOW","text":"建议文本"}；text 不得为空。
            无法确定具体优先项时不要输出 priorities 字段（服务端会用自有事实补位），不要输出空对象或空数组元素。""";

    private String prompt(FormatterInput input) {
        return "你是图链路的兼容格式化器。只输出一个 JSON 对象，字段仅限 "
                + String.join("、", NARRATIVE_FIELDS) + "。"
                + "facts、coverage、sources、steps 与学生统计由服务端填充，禁止输出。\n"
                + ELEMENT_SHAPE_CONTRACT + "\n"
                + "角色：" + orEmpty(input.roleCode()) + "\n"
                + "分析类型：" + orEmpty(input.analysisType()) + "\n"
                + "图：" + orEmpty(input.graphId()) + "\n"
                + "已清洗交付物（Markdown；只能引用其中的姓名、数字与状态）：\n"
                + bound(input.delivery(), MAX_PROMPT_DELIVERY) + "\n"
                + "服务端事实 trusted_role_data：\n" + factsDigest(input.facts()) + "\n"
                + "服务端覆盖：" + coverageDigest(input.coverage()) + "\n"
                + "服务端来源：" + sourcesDigest(input.sources()) + "\n"
                + "轨迹摘要：" + bound(input.trajectorySummary(), MAX_PROMPT_SUMMARY) + "\n"
                + "不得新增姓名、数字或状态；不得提出写入类业务动作。";
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String bounds(String value) {
        return bound(RoleAgentSensitiveDataPolicy.redactModelText(value == null ? "" : value),
                MAX_PROMPT_FACTS);
    }

    private static String factsDigest(RoleAgentFactBundle facts) {
        if (facts == null || facts.isEmpty()) {
            return "（无）";
        }
        StringBuilder digest = new StringBuilder();
        for (RoleAgentFactRows.CoachStudentRiskRow row : facts.studentRisks()) {
            if (row != null) {
                digest.append("student|").append(join(row.displayName(), row.learningStage(),
                        row.latestTrainingSubject(), row.latestMockScore(), row.latestExamStatus(),
                        row.coachAssigned())).append('\n');
            }
        }
        for (RoleAgentFactRows.CoachLoadRow row : facts.coachLoads()) {
            if (row != null) {
                digest.append("coach|").append(join(row.displayName(), row.studentCount(),
                        row.upcomingAppointmentCount(), row.trainingCount())).append('\n');
            }
        }
        for (RoleAgentFactRows.AggregateRow row : facts.aggregates()) {
            if (row != null) {
                digest.append("aggregate|").append(join(row.category(), row.value(), row.count()))
                        .append('\n');
            }
        }
        for (RoleAgentFactRows.TheoryPracticeRow row : facts.theoryPractice()) {
            if (row != null) {
                digest.append("theoryPractice|").append(join(row.displayName(), row.subject(),
                        row.attempts(), row.averageScore(), row.latestScore(), row.passRate(),
                        row.wrongQuestionCount())).append('\n');
            }
        }
        for (RoleAgentFactRows.CoachReviewRow row : facts.coachReviews()) {
            if (row != null) {
                digest.append("coachReviews|").append(join(row.displayName(), row.reviewCount(),
                        row.averageCoachStars(), row.recentAverageCoachStars())).append('\n');
            }
        }
        for (String caveat : facts.caveats()) {
            digest.append("caveat|").append(caveat).append('\n');
        }
        return bounds(digest.toString());
    }

    private static String coverageDigest(RoleAgentCoverage coverage) {
        if (coverage == null) {
            return "（无）";
        }
        return "studentRiskRows=" + coverage.studentRiskRows()
                + "|coachLoadRows=" + coverage.coachLoadRows()
                + "|aggregateRows=" + coverage.aggregateRows()
                + "|theoryPracticeRows=" + coverage.theoryPracticeRows()
                + "|coachReviewRows=" + coverage.coachReviewRows()
                + "|subjectOneRows=" + coverage.subjectOneRows()
                + "|subjectFourRows=" + coverage.subjectFourRows();
    }

    private static String sourcesDigest(List<AiSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return "（无）";
        }
        StringBuilder digest = new StringBuilder();
        for (AiSource source : sources) {
            if (source == null) {
                continue;
            }
            if (digest.length() > 0) {
                digest.append("；");
            }
            digest.append(source.id()).append('/').append(source.chapter());
        }
        return bound(RoleAgentSensitiveDataPolicy.redactModelText(digest.toString()), MAX_PROMPT_SUMMARY);
    }

    private static String join(Object... values) {
        StringBuilder joined = new StringBuilder();
        for (Object value : values) {
            if (joined.length() > 0) {
                joined.append('|');
            }
            joined.append(value == null ? "" : value);
        }
        return joined.toString();
    }

    private static String bound(String value, int maxCodePoints) {
        String normalized = value == null ? "" : value;
        return normalized.codePointCount(0, normalized.length()) <= maxCodePoints
                ? normalized
                : normalized.substring(0, normalized.offsetByCodePoints(0, maxCodePoints));
    }
}
