package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.agent.role.model.RoleAgentRecommendation;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Builds the public result entirely from bounded, scope-filtered facts.
 * Model prose is deliberately outside this class so it cannot create a
 * priority, recommendation, identity, or action.
 */
@Service
public class RoleAgentResultAssembler {

    private static final int MAX_PRIORITIES = 50;
    private static final String HIGH = "HIGH";
    private static final String MEDIUM = "MEDIUM";
    private static final String LOW = "LOW";
    private static final String ROUTINE_FOLLOW_UP = "保持常规观察并按周期复核";
    /**
     * 严重度排序权重（§5-W1：截断前必须按 HIGH → MEDIUM → LOW 降序，同级保持原顺序）。
     *
     * <p>显式权重 + 显式序号是为了让「稳定」不依赖 {@code List.sort} 的实现细节：
     * 比较器在权重相同时回落到收集序号，因此同一严重度的条目永远保持事实包的原始读取顺序。</p>
     */
    private static final Map<String, Integer> PRIORITY_RANK = Map.of(HIGH, 0, MEDIUM, 1, LOW, 2);
    private static final int MAX_RECOMMENDATIONS = 10;
    private static final int MAX_CAVEATS = 10;
    private static final int MAX_TEXT = 512;
    private static final int MAX_EVIDENCE = 256;
    private static final String ADMIN_CAVEAT = "管理员结果仅保留平台聚合事实，不含个人明细。";
    private static final Set<String> SAFE_AGGREGATE_CATEGORIES = Set.of(
            "school_onboarding", "coach_onboarding", "student_onboarding", "student_enrollment",
            "school_count", "coach_count",
            "user_count", "enrollment_status", "appointment_status", "exam_status",
            "training_subject", "question_count", "student_without_school",
            "student_without_coach", "stale_enrollment", "stale_enrollment_total", "stale_threshold_days",
            "rag_index_status", "ai_degraded",
            "ai_request_status", "报名状态",
            // 2026-09-19（线上 runs 279/283）：服务端自己算出来的**派生聚合**必须留在白名单里。
            // 类别名不在白名单时会被静默改写成「聚合事项」——{@code count} 还在（数字仍可核验），
            // 但报告与页面再也看不到"报名总数 / AI 调用总量 / 失败率 / 降级率"这几个指标本身，
            // 用户看到的是 50 条一模一样的「聚合事项」。这些行由
            // {@code RoleAgentFactMapper} 的 {@code ENROLLMENT_TOTAL_AGGREGATE_SQL} 与
            // {@code AI_GOVERNANCE_DERIVED_AGGREGATE_SQL} 产出，与其它聚合行同样只来自服务端 SQL。
            "enrollment_total", "ai_request_total", "ai_failure_total", "ai_degraded_total",
            "ai_failure_rate", "ai_degraded_rate",
            // 2026-09-19（线上 runs 305/325）：平台治理报告要写「报名环节共处理80人
            // （待审核30人、已通过35人、已拒绝15人），审批通过率43.8%」——这个比率是模型
            // 自己拿 35/80 算的，而事实门禁按 BigDecimal 精确归一（43.8 != 43.75），
            // 四舍五入过的数永远不可能命中，于是 run 305 以「第4行的数字 43.8 不在服务端
            // 事实中」、run 325 以「第8行的数字 56.25」降级。服务端本来就能权威地算出这两个
            // 比率（MySQL 实测 43.75% / 56.25%），它们由 {@code RoleAgentFactMapper} 的
            // {@code ENROLLMENT_APPROVAL_AGGREGATE_SQL} 产出，必须与 enrollment_total 一样
            // 留在白名单里，否则类别名被改写成「聚合事项」，报告与页面再也看不到这两个指标本身。
            "enrollment_approval_rate", "enrollment_non_approved_rate",
            // 2026-09-19（本次线上验证 runs 327/329）：模型抄对 43.75%/56.25% 之后，紧接着又写
            // 「Pending 占比37.5%」「待审与驳回合计45人」——同一族的派生数，同样必须留在白名单里，
            // 否则类别名被改写成「聚合事项」（见 ENROLLMENT_COMPOSITION_AGGREGATE_SQL）。
            "enrollment_non_approved_total", "enrollment_pending_rate", "enrollment_rejected_rate");
    private static final Set<String> SAFE_AGGREGATE_VALUES = Set.of(
            "active", "inactive", "pending", "approved", "rejected", "cancelled",
            "completed", "submitted", "passed", "failed", "missing", "all", "normal",
            "degraded", "success", "succeeded", "ready", "indexed", "running", "timeout",
            "error", "partial", "student", "coach", "school", "admin", "enabled", "disabled",
            "open", "closed",
            // 失败桶的中文标签：交付物的状态词门禁只认**事实 value 派生出的**状态词
            // （{@code RoleAgentNarrativeVerifier#deliveryStatusTokens}），而 AI 治理专家卡的系统提示词
            // 逐字要求输出「失败率」，最终作者必然照写。事实里没有"失败"标签时，即使失败率数值本身
            // 已经可核验，整句仍会以「第N行的状态词 失败 未被服务端事实支持」降级——
            // 于是这个服务端自己算出来的指标永远无法出现在报告里。
            "失败");

    /**
     * 服务端派生的<strong>比率字面量</strong>（{@code 4.56%} / {@code 58.25%}）。
     *
     * <p>比率是唯一装不进 {@code AggregateRow.count}（{@code long}）的派生指标，只能装在
     * {@code value} 里；而 {@link #safeAggregateValue} 原本把一切非状态词改写成「异常状态」，
     * 数值<strong>连同数字一起</strong>从事实集里消失（线上 run 283 的 4.68%、run 279 的 4.74%
     * 就是这样既"算得出"又"引不得"）。</p>
     *
     * <p>判据刻意收窄到"1–3 位整数 + 最多 2 位小数 + 一个百分号"：它不可能是姓名、手机号、
     * 身份证、邮箱或任意文本（{@code 13800138000} 这类手机号形状不匹配，仍照旧落成「异常状态」），
     * 因此白名单的闭集语义没有被放宽，只是补上了服务端自己产出的那一种数值形状。</p>
     */
    private static final Pattern RATE_LITERAL = Pattern.compile("\\d{1,3}(?:\\.\\d{1,2})?%");

    /**
     * 聚合<strong>类别内部键</strong> → 用户可读中文。
     *
     * <p><b>用户 2026-09-20：所有数据库字段和英文字段全部口语化。</b>白名单
     * （{@link #SAFE_AGGREGATE_CATEGORIES}）保证"只有已知类别可以出现"，但它保留的是内部键名，
     * 于是用户最先读到的那条常规跟进项会写成
     * {@code 建议：关注student_enrollment：ACTIVE，按常规节奏跟进周期复核}、
     * 证据写成 {@code 聚合类别 student_enrollment：ACTIVE，数量 7}。</p>
     *
     * <p><strong>本映射是一层纯展示映射，白名单判定一字未动</strong>：先照旧过
     * {@link #safeAggregateCategory(String)}（不在白名单 →「聚合事项」），再查这张表；
     * 未命中的键原样透出（不吞掉事实、不改数量）。</p>
     */
    private static final Map<String, String> AGGREGATE_CATEGORY_LABELS = Map.ofEntries(
            Map.entry("school_onboarding", "驾校入驻"),
            Map.entry("coach_onboarding", "教练入驻"),
            Map.entry("student_onboarding", "学员入驻"),
            Map.entry("student_enrollment", "学员报名"),
            Map.entry("school_count", "驾校数量"),
            Map.entry("coach_count", "教练数量"),
            Map.entry("user_count", "用户数量"),
            Map.entry("enrollment_status", "报名状态"),
            Map.entry("appointment_status", "预约状态"),
            Map.entry("exam_status", "考试状态"),
            Map.entry("training_subject", "培训科目"),
            Map.entry("question_count", "题目数量"),
            Map.entry("student_without_school", "未绑定驾校学员"),
            Map.entry("student_without_coach", "未绑定教练学员"),
            Map.entry("stale_enrollment", "长期未更新报名"),
            Map.entry("stale_enrollment_total", "长期未更新报名总数"),
            Map.entry("stale_threshold_days", "滞留判定阈值天数"),
            Map.entry("rag_index_status", "知识库索引状态"),
            Map.entry("ai_degraded", "AI 降级"),
            Map.entry("ai_request_status", "AI 请求状态"),
            Map.entry("enrollment_total", "报名总数"),
            Map.entry("ai_request_total", "AI 调用总量"),
            Map.entry("ai_failure_total", "AI 失败总量"),
            Map.entry("ai_degraded_total", "AI 降级总量"),
            Map.entry("ai_failure_rate", "AI 失败率"),
            Map.entry("ai_degraded_rate", "AI 降级率"),
            Map.entry("enrollment_approval_rate", "报名审批通过率"),
            Map.entry("enrollment_non_approved_rate", "报名未通过率"),
            Map.entry("enrollment_non_approved_total", "报名未通过总量"),
            Map.entry("enrollment_pending_rate", "报名待审核率"),
            Map.entry("enrollment_rejected_rate", "报名驳回率"));

    /**
     * 聚合<strong>值</strong>（状态词 / 科目 / 范围词）→ 用户可读中文。
     *
     * <p>取值刻意与事实门禁自己的授权口径对齐（{@code RoleAgentNarrativeVerifier#addStatusLabels}
     * 与 {@code STATUS_WORDS}）：门禁只对<strong>固定的一组中文状态词</strong>做核验
     * （{@code 待处理/已提交/已批准/已完成/正常/异常/未通过/失败}）。服务端如果对同一个值印出
     * "另一套说法"，就会出现"服务端自己印的字自己过不了门禁"的自相矛盾。因此选择规则是：</p>
     * <ul>
     *   <li>该值在门禁里授权的说法<strong>落在那组被核验的词里</strong> → 用门禁授权的说法
     *       （{@code PENDING→待处理}、{@code APPROVED→已批准}、{@code ACTIVE→正常}…）；</li>
     *   <li>不落在那组词里 → 用最自然的中文（「停用」「缺失」「超时」…）：门禁对它
     *       既无授权也无要求，因此不产生违规，也就不需要为它放宽门禁；</li>
     *   <li>{@code REJECTED} 必须<strong>带类别</strong>：门禁只对考试类授权「未通过」，
     *       报名侧驳回是「已拒绝」——与门禁的 {@code addRejectedLabels} 同一口径。</li>
     * </ul>
     *
     * <p>比率字面量（{@code 43.75%}）刻意<strong>不进这张表</strong>：它是数字事实本身，
     * 换成中文会让最终作者再也引不得（门禁按字面数字核验）。</p>
     */
    private static final Map<String, String> AGGREGATE_VALUE_LABELS = Map.ofEntries(
            Map.entry("ACTIVE", "正常"),
            Map.entry("NORMAL", "正常"),
            Map.entry("INACTIVE", "停用"),
            Map.entry("DISABLED", "已停用"),
            Map.entry("CLOSED", "关闭"),
            Map.entry("OPEN", "开放"),
            Map.entry("ENABLED", "已启用"),
            Map.entry("PENDING", "待处理"),
            Map.entry("RUNNING", "运行中"),
            Map.entry("SUBMITTED", "已提交"),
            Map.entry("APPROVED", "已批准"),
            Map.entry("CANCELLED", "已取消"),
            Map.entry("COMPLETED", "已完成"),
            Map.entry("SUCCESS", "成功"),
            Map.entry("SUCCEEDED", "成功"),
            Map.entry("PASSED", "已通过"),
            Map.entry("FAILED", "未通过"),
            Map.entry("ERROR", "异常"),
            Map.entry("TIMEOUT", "超时"),
            Map.entry("DEGRADED", "已降级"),
            Map.entry("MISSING", "缺失"),
            Map.entry("PARTIAL", "部分完成"),
            Map.entry("READY", "就绪"),
            Map.entry("INDEXED", "已建立索引"),
            Map.entry("ALL", "全部"),
            Map.entry("STUDENT", "学员"),
            Map.entry("COACH", "教练"),
            Map.entry("SCHOOL", "驾校"),
            Map.entry("ADMIN", "管理员"),
            Map.entry("SUBJECT1", "科目一"),
            Map.entry("SUBJECT2", "科目二"),
            Map.entry("SUBJECT3", "科目三"),
            Map.entry("SUBJECT4", "科目四"),
            // 值本身就是中文（SAFE_AGGREGATE_VALUES 里刻意保留的失败桶标签）。
            Map.entry("失败", "失败"));

    /** 考试类状态的类别写法（{@code REJECTED} 在这两类里是「未通过」，不是「已拒绝」）。 */
    private static final Set<String> EXAM_STATUS_CATEGORY_KEYS =
            Set.of("exam_status", "latestexamstatus");

    private final RoleAgentSituationAssembler situationAssembler;

    @Autowired
    public RoleAgentResultAssembler(RoleAgentSituationAssembler situationAssembler) {
        this.situationAssembler = Objects.requireNonNull(
                situationAssembler, "situationAssembler");
    }

    /** Compatibility constructor for direct unit-test construction. */
    public RoleAgentResultAssembler() {
        this(new RoleAgentSituationAssembler());
    }

    /**
     * Merges the bounded snapshots returned by the initial plan and its one
     * retry. The fact bundle constructor applies the final row limits.
     */
    public RoleAgentFactBundle merge(
            RoleAgentAnalysisType type,
            List<RoleAgentFactBundle> bundles) {
        if (type == null) {
            throw new IllegalArgumentException("分析类型不能为空");
        }
        Map<PersonKey, RoleAgentFactRows.CoachStudentRiskRow> studentRiskMap = new LinkedHashMap<>();
        Map<PersonKey, RoleAgentFactRows.CoachLoadRow> coachLoadMap = new LinkedHashMap<>();
        List<RoleAgentFactRows.AggregateRow> aggregates = new ArrayList<>();
        Map<TheoryKey, RoleAgentFactRows.TheoryPracticeRow> theory = new LinkedHashMap<>();
        Map<ReviewKey, RoleAgentFactRows.CoachReviewRow> reviews = new LinkedHashMap<>();
        LinkedHashSet<String> caveats = new LinkedHashSet<>();
        LocalDateTime dataAsOf = null;

        if (bundles != null) {
            for (RoleAgentFactBundle bundle : bundles) {
                if (bundle == null) {
                    continue;
                }
                if (bundle.analysisType() != type) {
                    throw new IllegalArgumentException("事实分析类型不一致");
                }
                dataAsOf = latest(dataAsOf, bundle.dataAsOf());
                for (String caveat : bundle.caveats()) {
                    if (caveat != null) {
                        String safeCaveat = type.roleAgentType() == RoleAgentType.ADMIN_GOVERNANCE
                                ? safeAdminCaveat(caveat) : caveat;
                        if (safeCaveat != null && !safeCaveat.isBlank()) {
                            caveats.add(safeCaveat);
                        }
                    }
                }
                if (type.roleAgentType() == RoleAgentType.ADMIN_GOVERNANCE) {
                    addSafeAdminAggregates(aggregates, bundle.aggregates());
                    continue;
                }
                addNonNull(aggregates, bundle.aggregates());
                for (RoleAgentFactRows.CoachStudentRiskRow row : bundle.studentRisks()) {
                    if (row != null) {
                        PersonKey key = new PersonKey(row.studentId(), row.displayName());
                        RoleAgentFactRows.CoachStudentRiskRow previous = studentRiskMap.get(key);
                        if (previous == null || isLater(row.dataAsOf(), previous.dataAsOf())) {
                            studentRiskMap.put(key, row);
                        }
                    }
                }
                for (RoleAgentFactRows.CoachLoadRow row : bundle.coachLoads()) {
                    if (row != null) {
                        PersonKey key = new PersonKey(row.coachId(), row.displayName());
                        RoleAgentFactRows.CoachLoadRow previous = coachLoadMap.get(key);
                        if (previous == null || isLater(row.dataAsOf(), previous.dataAsOf())) {
                            coachLoadMap.put(key, row);
                        }
                    }
                }
                for (RoleAgentFactRows.TheoryPracticeRow row : bundle.theoryPractice()) {
                    if (row == null) {
                        continue;
                    }
                    TheoryKey key = new TheoryKey(row.studentId(), row.displayName(), row.subject());
                    RoleAgentFactRows.TheoryPracticeRow previous = theory.get(key);
                    if (previous == null || isLater(row.dataAsOf(), previous.dataAsOf())) {
                        theory.put(key, row);
                    }
                }
                for (RoleAgentFactRows.CoachReviewRow row : bundle.coachReviews()) {
                    if (row != null) {
                        reviews.putIfAbsent(
                                new ReviewKey(row.coachId(), row.displayName(), row.dataAsOf()), row);
                    }
                }
            }
        }
        RoleAgentFactBundle merged = new RoleAgentFactBundle(
                type,
                List.copyOf(studentRiskMap.values()),
                List.copyOf(coachLoadMap.values()),
                aggregates,
                List.copyOf(theory.values()),
                List.copyOf(reviews.values()),
                List.copyOf(caveats),
                dataAsOf);
        List<String> distinctCaveats = new ArrayList<>(new LinkedHashSet<>(merged.caveats()));
        if (distinctCaveats.size() == merged.caveats().size()) {
            return merged;
        }
        return new RoleAgentFactBundle(
                merged.analysisType(), merged.studentRisks(), merged.coachLoads(),
                merged.aggregates(), merged.theoryPractice(), merged.coachReviews(),
                distinctCaveats, merged.dataAsOf());
    }

    public RoleAgentAnalysisResponse assemble(
            long runId,
            AgentScope scope,
            RoleAgentAnalysisType type,
            RoleAgentFactBundle facts,
            List<AiAgentToolTrace> steps) {
        if (scope == null || type == null || facts == null) {
            throw new IllegalArgumentException("角色 Agent 结果输入不能为空");
        }
        if (scope.agentType() != type.roleAgentType()) {
            throw new IllegalArgumentException("角色范围与分析类型不一致");
        }
        if (facts.analysisType() != type) {
            throw new IllegalArgumentException("事实分析类型与分析类型不一致");
        }
        if (hasNoUsableFacts(scope, facts)) {
            RoleAgentSituation situation = situationAssembler.assemble(scope, type, facts, List.of());
            return response(runId, scope, type, "NO_DATA", false,
                    "当前范围暂无可分析数据", List.of(), List.of(), facts.caveats(),
                    List.of(), steps, facts.dataAsOf(), situation, facts);
        }

        List<RoleAgentPriority> priorities = calculatePriorities(scope, type, facts);
        // 摘要必须与严重度一致：健康状态下的 LOW「常规跟进」不是「需要优先关注」的事项，
        // 否则 2026-09-20 的产品变更会把每一份正常报告都描述成需要优先处理。
        String summary = hasThresholdPriority(priorities)
                ? bound(priorities.size() + "项分析事项需要优先关注", MAX_TEXT)
                : bound(priorities.size() + "项常规跟进事项，未发现达到阈值的优先事项", MAX_TEXT);
        RoleAgentSituation situation = situationAssembler.assemble(scope, type, facts, priorities);
        return response(runId, scope, type, "ANALYZED", false, summary,
                priorities, recommendations(priorities), facts.caveats(), List.of(), steps,
                facts.dataAsOf(), situation, facts);
    }

    /** Returns a response with a bounded model summary and explicit degradation state. */
    public RoleAgentAnalysisResponse withNarrative(
            RoleAgentAnalysisResponse base,
            String summary,
            boolean degraded,
            String caveat) {
        return withNarrative(base, summary, degraded, caveat, base == null ? List.of() : base.sources());
    }

    public RoleAgentAnalysisResponse withNarrative(
            RoleAgentAnalysisResponse base,
            String summary,
            boolean degraded,
            String caveat,
            List<AiSource> sources) {
        if (base == null) {
            throw new IllegalArgumentException("基础结果不能为空");
        }
        boolean admin = isAdminResponse(base);
        List<String> caveats = new ArrayList<>(publicCaveats(
                base.agentType(), base.dataCaveats()));
        if (caveat != null && !caveat.isBlank() && caveats.size() < MAX_CAVEATS) {
            String bounded = safeText(caveat, MAX_TEXT);
            if (admin) {
                bounded = safeAdminCaveat(bounded);
            }
            if (!bounded.isBlank() && !caveats.contains(bounded)) {
                caveats.add(bounded);
            }
        }
        String state = degraded && ("ANALYZED".equals(base.resultState())
                || "NO_DATA".equals(base.resultState())) ? "PARTIAL" : base.resultState();
        return new RoleAgentAnalysisResponse(
                base.runId(), base.agentType(), base.analysisType(), state,
                base.degraded() || degraded, base.scopeLabel(), base.generatedAt(),
                safeText(summary == null || summary.isBlank() ? base.summary() : summary, MAX_TEXT),
                base.priorities(), base.recommendations(), base.actions(),
                publicCaveats(base.agentType(), caveats),
                sources == null ? base.sources() : List.copyOf(sources), base.steps(), base.situation(),
                base.facts(), base.coverage(), base.warnings(), base.delivery(),
                // 兼容投影重建记录时保留图编排摘要（设计 §8.3）：它不是这一步的输入，但丢掉它
                // 会让"叙事降级"顺带清空编排信息。
                base.orchestration(),
                base.dashboard());
    }

    private RoleAgentAnalysisResponse response(
            long runId,
            AgentScope scope,
            RoleAgentAnalysisType type,
            String resultState,
            boolean degraded,
            String summary,
            List<RoleAgentPriority> priorities,
            List<RoleAgentRecommendation> recommendations,
            List<String> caveats,
            List<AiSource> sources,
            List<AiAgentToolTrace> steps,
            LocalDateTime generatedAt,
            RoleAgentSituation situation,
            RoleAgentFactBundle facts) {
        RoleAgentPublicFacts publicFacts = publicFacts(type, facts);
        return new RoleAgentAnalysisResponse(
                runId,
                scope.agentType().agentType(),
                type.name(),
                resultState,
                degraded,
                safeText(scope.scopeLabel(), MAX_TEXT),
                generatedAt == null ? LocalDateTime.now() : generatedAt,
                safeText(summary, MAX_TEXT),
                priorities == null ? List.of() : priorities.stream().limit(MAX_PRIORITIES).toList(),
                recommendations == null ? List.of() : recommendations.stream().limit(MAX_RECOMMENDATIONS).toList(),
                null,
                publicCaveats(type, caveats),
                sources == null ? List.of() : List.copyOf(sources),
                steps == null ? List.of() : List.copyOf(steps), situation,
                publicFacts, coverage(publicFacts, facts.dataAsOf()),
                publicCaveats(type, facts.caveats()));
    }

    /** Converts one server-owned fact snapshot into the public, role-scoped DTO. */
    private RoleAgentPublicFacts publicFacts(
            RoleAgentAnalysisType type,
            RoleAgentFactBundle facts) {
        if (type.roleAgentType() == RoleAgentType.ADMIN_GOVERNANCE) {
            return new RoleAgentPublicFacts(
                    List.of(), List.of(),
                    facts.aggregates().stream().filter(Objects::nonNull)
                            .map(this::publicAdminAggregate).toList(),
                    List.of(), List.of());
        }
        return new RoleAgentPublicFacts(
                facts.studentRisks().stream().filter(Objects::nonNull)
                        .map(this::publicStudentRisk).toList(),
                facts.coachLoads().stream().filter(Objects::nonNull)
                        .map(this::publicCoachLoad).toList(),
                facts.aggregates().stream().filter(Objects::nonNull)
                        .map(this::publicAggregate).toList(),
                facts.theoryPractice().stream().filter(Objects::nonNull)
                        .map(this::publicTheoryPractice).toList(),
                facts.coachReviews().stream().filter(Objects::nonNull)
                        .map(this::publicCoachReview).toList());
    }

    private RoleAgentPublicFacts.StudentRisk publicStudentRisk(
            RoleAgentFactRows.CoachStudentRiskRow row) {
        return new RoleAgentPublicFacts.StudentRisk(
                safeText(row.displayName(), 128), row.learningStage(), row.lastAppointmentAt(),
                row.lastTrainingDate(), safeText(row.latestTrainingSubject(), 64),
                row.latestMockScore(), safeText(row.latestExamStatus(), 64),
                row.coachAssigned(), row.dataAsOf());
    }

    private RoleAgentPublicFacts.CoachLoad publicCoachLoad(
            RoleAgentFactRows.CoachLoadRow row) {
        return new RoleAgentPublicFacts.CoachLoad(
                safeText(row.displayName(), 128), row.studentCount(),
                row.upcomingAppointmentCount(), row.trainingCount(), row.dataAsOf());
    }

    private RoleAgentPublicFacts.Aggregate publicAggregate(
            RoleAgentFactRows.AggregateRow row) {
        String category = safeText(row.category(), 64);
        String value = safeText(row.value(), 128);
        return new RoleAgentPublicFacts.Aggregate(category, value, row.count(), row.dataAsOf());
    }

    private RoleAgentPublicFacts.Aggregate publicAdminAggregate(
            RoleAgentFactRows.AggregateRow row) {
        return new RoleAgentPublicFacts.Aggregate(
                safeAggregateCategory(row.category()), safeAggregateValue(row.value()),
                row.count(), row.dataAsOf());
    }

    private RoleAgentPublicFacts.TheoryPractice publicTheoryPractice(
            RoleAgentFactRows.TheoryPracticeRow row) {
        return new RoleAgentPublicFacts.TheoryPractice(
                safeText(row.displayName(), 128), row.subject(), row.attempts(), row.averageScore(),
                row.latestScore(), row.passRate(), row.wrongQuestionCount(),
                row.lastPracticeAt(), row.dataAsOf());
    }

    private RoleAgentPublicFacts.CoachReview publicCoachReview(
            RoleAgentFactRows.CoachReviewRow row) {
        return new RoleAgentPublicFacts.CoachReview(
                safeText(row.displayName(), 128), row.reviewCount(), row.averageCoachStars(),
                row.recentAverageCoachStars(), row.dataAsOf());
    }

    private RoleAgentCoverage coverage(
            RoleAgentPublicFacts facts,
            LocalDateTime dataAsOf) {
        int subjectOneRows = (int) facts.theoryPractice().stream()
                .filter(row -> row.subject() == 1).count();
        int subjectFourRows = (int) facts.theoryPractice().stream()
                .filter(row -> row.subject() == 4).count();
        return new RoleAgentCoverage(
                facts.studentRisks().size(), facts.coachLoads().size(), facts.aggregates().size(),
                facts.theoryPractice().size(), facts.coachReviews().size(),
                subjectOneRows, subjectFourRows, dataAsOf);
    }

    private boolean hasNoUsableFacts(AgentScope scope, RoleAgentFactBundle facts) {
        return scope.agentType() == RoleAgentType.ADMIN_GOVERNANCE
                ? facts.aggregates().isEmpty()
                : facts.isEmpty();
    }

    /**
     * 服务端优先项：所有条目都只由已读取的事实行派生（禁止虚构），<strong>任何作用域</strong>下都产出条目。
     *
     * <p>2026-09-20 产品决定（spec §3-D1 后半 + §5-W1）：健康状态不再返回空列表——每一行事实
     * 各自有一个 LOW 兜底，语义是「常规跟进」，而不是「风险」。事实包为空时 {@link #assemble}
     * 会在调用本方法之前走 NO_DATA 出口，因此「事实包为空 ⇒ 零优先项」的语义没有改变。</p>
     *
     * <p>管理员作用域同样适用（用户 2026-09-20 决定 + 评审 R11）：管理员没有个人对象，但
     * <strong>聚合行本身就是对象</strong>（{@code displayName} 取 {@link #displayAggregateName}，
     * 即服务端自己产出的类别名 + 值），因此锚定聚合行的常规跟进项是真实、可核验的，
     * 既不暴露个人明细也不虚构实体。</p>
     *
     * <p>返回前按严重度降序排序（同级保持原顺序），因此 {@link #response} 里的
     * {@code limit(MAX_PRIORITIES)} 丢掉的一定是最低价值的条目。</p>
     */
    private List<RoleAgentPriority> calculatePriorities(
            AgentScope scope,
            RoleAgentAnalysisType type,
            RoleAgentFactBundle facts) {
        List<PriorityEntry> entries = new ArrayList<>();
        // 全收集过程共用一个序号：同级条目的相对顺序因此**就是**事实包的读取顺序
        // （学员 → 教练负载 → 理论 → 教练评价 → 聚合），而不是各集合各自从 0 开始的序号。
        int[] sequence = {0};
        if (scope.agentType() != RoleAgentType.ADMIN_GOVERNANCE) {
            for (RoleAgentFactRows.CoachStudentRiskRow row : facts.studentRisks()) {
                String level = studentPriority(row);
                // R15：护栏只负责「补一条中性正面事实」，**绝不删除条目**——
                // 未绑定教练是真实的 HIGH，删掉它比证据里带一句缺失陈述更糟。
                List<String> evidence = withNeutralLead(studentEvidence(row), neutralLeadFor(row));
                entries.add(new PriorityEntry(next(sequence), level, new RoleAgentPriority(
                        safeName(row.displayName()), level, evidence,
                        row.dataAsOf() == null ? facts.dataAsOf() : row.dataAsOf(),
                        recommendation(level, type))));
            }
            for (RoleAgentFactRows.CoachLoadRow row : facts.coachLoads()) {
                String level = loadPriority(row);
                entries.add(new PriorityEntry(next(sequence), level, new RoleAgentPriority(
                        safeName(row.displayName()), level, loadEvidence(row),
                        row.dataAsOf() == null ? facts.dataAsOf() : row.dataAsOf(),
                        recommendation(level, type))));
            }

            for (RoleAgentFactRows.TheoryPracticeRow row : facts.theoryPractice()) {
                String level = theoryPriority(row);
                // 理论行同样只补正面事实、不删条目（R15）。引导句里的练习次数**必须**取自该行，
                // 不能写死——把可能不成立的数字当事实陈述正是本项目禁止的（Finding 5）。
                List<String> evidence = withNeutralLead(theoryEvidence(row), "练习次数 " + row.attempts());
                entries.add(new PriorityEntry(next(sequence), level, new RoleAgentPriority(
                        safeName(row.displayName()) + " / 科目" + row.subject(),
                        level,
                        evidence,
                        row.dataAsOf() == null ? facts.dataAsOf() : row.dataAsOf(),
                        theoryRecommendation(level))));
            }

            for (RoleAgentFactRows.CoachReviewRow row : facts.coachReviews()) {
                if (row.recentAverageCoachStars() == null
                        || row.recentAverageCoachStars().compareTo(java.math.BigDecimal.valueOf(4)) >= 0) {
                    continue;
                }
                entries.add(new PriorityEntry(next(sequence), MEDIUM, new RoleAgentPriority(
                        safeName(row.displayName()), MEDIUM,
                        List.of(safeText("近期教练评分 " + row.recentAverageCoachStars() + "，低于4.0", MAX_EVIDENCE)),
                        row.dataAsOf() == null ? facts.dataAsOf() : row.dataAsOf(),
                        "人工复核近期教练评价并跟进改进")));
            }
        }
        for (RoleAgentFactRows.AggregateRow row : facts.aggregates()) {
            if (row == null || row.count() <= 0 || !isAggregateIssue(row, type)) {
                continue;
            }
            String level = aggregatePriority(row, type);
            entries.add(new PriorityEntry(next(sequence), level, new RoleAgentPriority(
                    displayAggregateName(row), level, List.of(aggregateEvidence(row)),
                    row.dataAsOf() == null ? facts.dataAsOf() : row.dataAsOf(),
                    recommendation(level, type))));
        }
        // 兜底（spec §5-W1「总是产出构造性条目」）：一条达到阈值的条目都没有时补一条常规跟进项。
        // 只在「零条目」时补，因此它永远不会挤占 MAX_PRIORITIES、也不会顶掉真正的 HIGH/MEDIUM。
        // 锚点优先取聚合行（R11：聚合行就是管理员的对象）；事实包非空但**没有聚合行**时
        // （Finding 4，例如只有未达阈值的教练评价的驾校分析），退回到一条真实的人员事实行，
        // 否则这种形态会 ANALYZED + 零优先项。
        if (entries.isEmpty()) {
            RoleAgentFactRows.AggregateRow aggregateAnchor = routineFollowUpAnchor(facts);
            if (aggregateAnchor != null) {
                entries.add(new PriorityEntry(next(sequence), LOW,
                        routineFollowUpPriority(aggregateAnchor, facts)));
            } else {
                RoleAgentPriority rowAnchor = routineFollowUpPriorityFromRows(facts);
                if (rowAnchor != null) {
                    entries.add(new PriorityEntry(next(sequence), LOW, rowAnchor));
                }
            }
        }
        return entries.stream()
                .sorted()
                .map(PriorityEntry::priority)
                .limit(MAX_PRIORITIES)
                .toList();
    }

    /**
     * 取当前收集序号并前进一格。
     *
     * <p>用单元素数组而不是 {@code AtomicInteger}：这是纯粹的<strong>方法内局部</strong>计数器，
     * 不需要原子性（本方法每次调用都新建一个），数组只是为了让 {@code int} 能跨调用点共享。</p>
     */
    private static int next(int[] sequence) {
        return sequence[0]++;
    }

    /** 是否存在跨过阈值的条目（MEDIUM 及以上）；全是 LOW 时为 false。 */
    private boolean hasThresholdPriority(List<RoleAgentPriority> priorities) {
        return priorities.stream()
                .anyMatch(priority -> rankOf(priority.priority()) < rankOf(LOW));
    }

    /**
     * 常规跟进项的聚合锚点：<strong>计数最大</strong>的那条聚合事实（并列取先读到的那条，稳定）。
     *
     * <p>刻意<strong>不过滤 {@code count == 0}</strong>：零计数本身是一条真实、可报告的事实
     * （「0 名学员未绑定驾校」），而不是「没有事实」。{@code RoleAgentFactMapper.selectAdminDataQuality}
     * 就会无条件产出 {@code COUNT(*) = 0} 的行，若在这里过滤，DATA_QUALITY_REVIEW 在数据健康时
     * 会退回零优先项——正是本任务要修的那种状态。</p>
     *
     * <p>「事实包为空 → 零优先项」并不是靠这里返回 {@code null} 保证的，而是靠
     * {@code assemble} 里按作用域判定的 NO_DATA 出口（管理员看聚合行、其它作用域看整个事实包）。
     * 本方法只在没有聚合行时返回 {@code null}，随后由
     * {@link #routineFollowUpPriorityFromRows} 用人员事实行补位（Finding 4）。</p>
     */
    private RoleAgentFactRows.AggregateRow routineFollowUpAnchor(RoleAgentFactBundle facts) {
        RoleAgentFactRows.AggregateRow anchor = null;
        for (RoleAgentFactRows.AggregateRow row : facts.aggregates()) {
            if (row == null || "stale_threshold_days".equalsIgnoreCase(normalize(row.category()))) {
                continue;
            }
            if (anchor == null || row.count() > anchor.count()) {
                anchor = row;
            }
        }
        return anchor;
    }

    /**
     * 锚定一条真实聚合行的常规跟进项：对象就是这条聚合行本身（类别名与值都由服务端产出，
     * 且已过 {@code safeAggregateCategory/safeAggregateValue} 白名单），证据是该行的真实数量，
     * 建议里也点名该对象——不存在「没有对象的标签」。
     */
    private RoleAgentPriority routineFollowUpPriority(
            RoleAgentFactRows.AggregateRow row, RoleAgentFactBundle facts) {
        // 用户 2026-09-20：对象名走中文展示映射（白名单判定不变），
        // 于是建议读作「关注学员报名：正常，按常规节奏跟进周期复核」而不是「关注student_enrollment：ACTIVE…」。
        String name = displayAggregateName(row);
        return new RoleAgentPriority(
                name, LOW, List.of(aggregateEvidence(row)),
                // 与其它条目一致：该行自己没有时间戳时回落到整个事实包的截止点。
                row.dataAsOf() == null ? facts.dataAsOf() : row.dataAsOf(),
                followUpRecommendation(name));
    }

    /**
     * 没有任何聚合行可锚定时的兜底（Finding 4）：按固定优先级
     * {@code coachReviews → theoryPractice → coachLoads → studentRisks} 取第一条**真实存在**的事实行
     * 作为对象，证据只用该行自己的正面事实（不虚构、不新增字段、不加 SQL）。
     *
     * <p>典型可达形态：驾校分析的教练评价全部 {@code recentAverageCoachStars >= 4.0}
     * （阈值循环因此不产出条目），而同批报名/理论/负载投影都是空的。这正是下面四档里
     * <strong>第一档</strong>为什么要存在：只要存在任何一条教练评价行，其它三档就不可能被走到——
     * 未达阈值的理论/负载/学员行在上面的按行循环里各自都会产出条目。</p>
     *
     * @return 不存在任何人员事实行时返回 {@code null}；那种情况只可能是空事实包，
     *         而空事实包（管理员看聚合行、其它作用域看整个事实包）在 {@code assemble} 里
     *         已经走 NO_DATA 出口，不会到达这里
     */
    private RoleAgentPriority routineFollowUpPriorityFromRows(RoleAgentFactBundle facts) {
        if (!facts.coachReviews().isEmpty()) {
            RoleAgentFactRows.CoachReviewRow row = facts.coachReviews().get(0);
            // 与其它证据路径同一条纪律：一律过 safeText / MAX_EVIDENCE。这里两个取值都是数值
            // （有界 BigDecimal 星级 + 有界计数），超长在实际数据上不可达 —— 这一层是补齐一致性，
            // 不是修一个已经发生的越界（此前本路径是全仓库唯一不过 safeText 的证据路径）。
            List<String> evidence = new ArrayList<>();
            if (row.recentAverageCoachStars() != null) {
                evidence.add(safeText("近期教练评分 " + row.recentAverageCoachStars(), MAX_EVIDENCE));
            } else if (row.averageCoachStars() != null) {
                evidence.add(safeText("平均教练评分 " + row.averageCoachStars(), MAX_EVIDENCE));
            }
            evidence.add(safeText("累计评价 " + row.reviewCount() + " 条", MAX_EVIDENCE));
            return routineFollowUpPriority(safeName(row.displayName()), evidence, row.dataAsOf(), facts);
        }
        if (!facts.theoryPractice().isEmpty()) {
            RoleAgentFactRows.TheoryPracticeRow row = facts.theoryPractice().get(0);
            return routineFollowUpPriority(
                    safeName(row.displayName()) + " / 科目" + row.subject(),
                    withNeutralLead(theoryEvidence(row), "练习次数 " + row.attempts()),
                    row.dataAsOf(), facts);
        }
        if (!facts.coachLoads().isEmpty()) {
            RoleAgentFactRows.CoachLoadRow row = facts.coachLoads().get(0);
            return routineFollowUpPriority(
                    safeName(row.displayName()), loadEvidence(row), row.dataAsOf(), facts);
        }
        if (!facts.studentRisks().isEmpty()) {
            RoleAgentFactRows.CoachStudentRiskRow row = facts.studentRisks().get(0);
            return routineFollowUpPriority(
                    safeName(row.displayName()),
                    withNeutralLead(studentEvidence(row), neutralLeadFor(row)),
                    row.dataAsOf(), facts);
        }
        return null;
    }

    /** 人员事实行的常规跟进项：对象是该行的展示名，证据只取该行自己的正面事实。 */
    private RoleAgentPriority routineFollowUpPriority(
            String displayName, List<String> evidence, LocalDateTime dataAsOf,
            RoleAgentFactBundle facts) {
        return new RoleAgentPriority(
                displayName, LOW, evidence,
                dataAsOf == null ? facts.dataAsOf() : dataAsOf,
                followUpRecommendation(displayName));
    }

    private String followUpRecommendation(String name) {
        return safeText("关注" + name + "，按常规节奏跟进周期复核", MAX_TEXT);
    }

    /**
     * R12/R15 护栏：证据**不得只由缺失陈述组成**，但这一条绝不能删除条目（R15）——
     * 未绑定教练是真实的高优先级条件，删掉它比多一句中性事实更糟。
     *
     * <p>因此这里只做一件事：整条证据全是缺失/空时，在最前面补一条调用方给出的中性事实
     * （例如「学习阶段未标注」），使条目至少有一条可读的事实依据。严重度在调用本方法之前
     * 就已经判定完毕，所以档位分布不受影响。</p>
     */
    private List<String> withNeutralLead(List<String> evidence, String neutralLead) {
        if (!absenceOnly(evidence)) {
            return evidence;
        }
        List<String> withLead = new ArrayList<>();
        withLead.add(neutralLead);
        withLead.addAll(evidence);
        return withLead.stream().map(text -> safeText(text, MAX_EVIDENCE)).limit(6).toList();
    }

    /** 证据条目是否属于「没有 / 未绑定」这类缺失陈述。 */
    private boolean isAbsenceStatement(String evidence) {
        String text = evidence == null ? "" : evidence.trim();
        return text.isEmpty() || text.contains("缺失") || text.contains("未绑定");
    }

    /** 学员行证据整条为缺失陈述时使用的中性引导句（只陈述「有没有标注」，不编造阶段或科目）。 */
    private String neutralLeadFor(RoleAgentFactRows.CoachStudentRiskRow row) {
        return row.learningStage() == null ? "学习阶段未标注" : "当前学习阶段 " + row.learningStage();
    }

    private boolean absenceOnly(List<String> evidence) {
        if (evidence == null || evidence.isEmpty()) {
            return true;
        }
        return evidence.stream().allMatch(this::isAbsenceStatement);
    }

    /**
     * 严重的降序排序键：先按权重（HIGH → MEDIUM → LOW），权重相同时按事实包的读取序号回落。
     *
     * <p>序号是收集顺序本身，所以「同级保持原有顺序」不依赖 {@code List.sort} 是否稳定，
     * 也不依赖任何跨调用的可变状态。</p>
     */
    private record PriorityEntry(int sequence, int rank, RoleAgentPriority priority)
            implements Comparable<PriorityEntry> {

        private PriorityEntry(int sequence, String level, RoleAgentPriority priority) {
            this(sequence, rankOf(level), priority);
        }

        @Override
        public int compareTo(PriorityEntry other) {
            return rank != other.rank ? Integer.compare(rank, other.rank)
                    : Integer.compare(sequence, other.sequence);
        }
    }

    private static int rankOf(String level) {
        return PRIORITY_RANK.getOrDefault(
                level == null ? "" : level.toUpperCase(Locale.ROOT), PRIORITY_RANK.get(LOW));
    }

    /** 学员级别闭集恒为 HIGH/MEDIUM/LOW（§5-W1：不再返回 null，LOW 表示常规跟进）。 */
    private String studentPriority(RoleAgentFactRows.CoachStudentRiskRow row) {
        if (!row.coachAssigned() || row.latestMockScore() != null && row.latestMockScore() < 60) {
            return HIGH;
        }
        if (row.latestMockScore() != null && row.latestMockScore() < 80
                || row.lastAppointmentAt() == null || row.lastTrainingDate() == null) {
            return MEDIUM;
        }
        return LOW;
    }

    private String loadPriority(RoleAgentFactRows.CoachLoadRow row) {
        if (row.studentCount() >= 50 || row.upcomingAppointmentCount() >= 20) {
            return HIGH;
        }
        if (row.studentCount() >= 30 || row.upcomingAppointmentCount() >= 10
                || row.trainingCount() == 0 && row.studentCount() > 0) {
            return MEDIUM;
        }
        // 负载正常的教练同样保留一条「常规跟进」，而不是从优先项里消失。
        return LOW;
    }

    private String aggregatePriority(RoleAgentFactRows.AggregateRow row, RoleAgentAnalysisType type) {
        if (type.roleAgentType() == RoleAgentType.ADMIN_GOVERNANCE) {
            // 管理员作用域的**阈值判据**保持原样（只有真正达到阈值的异常类别才进阈值路径）；
            // 健康状态的管理员报告由 calculatePriorities 末尾的聚合锚定兜底补一条 LOW（R11）。
            return row.count() >= 20 ? HIGH : MEDIUM;
        }
        long count = row.count();
        if (count >= 100) {
            return "HIGH";
        }
        if (count >= 20) {
            return "MEDIUM";
        }
        return "LOW";
    }

    private boolean isAggregateIssue(
            RoleAgentFactRows.AggregateRow row,
            RoleAgentAnalysisType type) {
        String category = normalize(row.category());
        String value = normalize(row.value());
        if (type == RoleAgentAnalysisType.PLATFORM_PULSE) {
            return isDataQualityCategory(category) && !value.isBlank()
                    || isAiGovernanceIssue(category, value);
        }
        if (type == RoleAgentAnalysisType.DATA_QUALITY_REVIEW) {
            return isDataQualityCategory(category);
        }
        if (type == RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW) {
            return isAiGovernanceIssue(category, value);
        }
        return isOperationalAggregateIssue(category, value);
    }

    private boolean isOperationalAggregateIssue(String category, String value) {
        return (category.equals("enrollment_status") || category.equals("报名状态"))
                && Set.of("pending", "failed", "error", "missing", "degraded", "timeout")
                .contains(value);
    }

    private boolean isDataQualityCategory(String category) {
        return Set.of("student_without_school", "student_without_coach", "stale_enrollment")
                .contains(category);
    }

    private boolean isAiGovernanceIssue(String category, String value) {
        if (!(category.equals("rag_index_status")
                || category.equals("ai_degraded")
                || category.equals("ai_request_status"))) {
            return false;
        }
        return switch (category) {
            case "ai_degraded" -> !Set.of("normal", "success", "succeeded").contains(value);
            default -> !Set.of("success", "succeeded", "ready", "indexed", "normal", "completed")
                    .contains(value);
        };
    }

    private String theoryPriority(RoleAgentFactRows.TheoryPracticeRow row) {
        boolean high = row.latestScore() != null && row.latestScore() < 60
                || row.passRate() != null
                && row.passRate().compareTo(java.math.BigDecimal.valueOf(60)) < 0;
        if (high) {
            return "HIGH";
        }
        boolean medium = row.latestScore() != null && row.latestScore() >= 60 && row.latestScore() < 80
                || row.wrongQuestionCount() > 0;
        // 未达阈值的理论记录同样保留一条常规跟进项。
        return medium ? "MEDIUM" : "LOW";
    }

    private List<String> theoryEvidence(RoleAgentFactRows.TheoryPracticeRow row) {
        List<String> evidence = new ArrayList<>();
        if (row.latestScore() != null) {
            evidence.add("最新理论成绩 " + row.latestScore());
            if (row.latestScore() < 60) {
                evidence.add("最新成绩低于60");
            } else if (row.latestScore() < 80) {
                evidence.add("最新成绩处于60-79");
            }
        }
        if (row.passRate() != null && row.passRate().compareTo(java.math.BigDecimal.valueOf(60)) < 0) {
            evidence.add("通过率低于60%");
        }
        if (row.wrongQuestionCount() > 0) {
            evidence.add("存在错题 " + row.wrongQuestionCount() + " 条");
        }
        return evidence.stream().map(value -> safeText(value, MAX_EVIDENCE)).limit(6).toList();
    }

    private String theoryRecommendation(String level) {
        return switch (level) {
            case HIGH -> "优先安排对应科目理论复习并核对错题";
            case MEDIUM -> "安排对应科目理论复习并复盘错题";
            // LOW 的理论记录没有错题可复盘，建议回到通用常规跟进（§4.1 禁止缺口式措辞）。
            default -> ROUTINE_FOLLOW_UP;
        };
    }

    /**
     * 学员行的证据：先铺开正面事实，再补缺失陈述（R12 要求证据不能只有缺失陈述）。
     *
     * <p>包子可见是为了让测试能对**未截断**的证据断言脱敏结果——列表尾部的条目会被
     * {@link #MAX_EVIDENCE} 之外的 6 条上限截掉，只看最终的优先项会漏检。</p>
     */
    List<String> studentEvidence(RoleAgentFactRows.CoachStudentRiskRow row) {
        List<String> evidence = new ArrayList<>();
        if (!row.coachAssigned()) {
            evidence.add("未绑定教练");
        }
        // 正面事实优先铺开（R12）：这些是「确实读到了什么」，与缺失陈述相对。
        if (row.learningStage() != null) {
            evidence.add("当前学习阶段 " + row.learningStage());
        }
        if (row.latestTrainingSubject() != null && !row.latestTrainingSubject().isBlank()) {
            evidence.add("最近训练科目 " + safeText(row.latestTrainingSubject(), 64));
        }
        if (row.latestMockScore() != null) {
            evidence.add("模拟考试成绩 " + row.latestMockScore());
            if (row.latestMockScore() < 60) {
                evidence.add("模拟考试成绩低于60");
            } else if (row.latestMockScore() < 80) {
                evidence.add("模拟考试成绩低于80");
            }
        }
        if (row.lastAppointmentAt() == null) {
            evidence.add("最近预约记录缺失");
        }
        if (row.lastTrainingDate() == null) {
            evidence.add("最近培训记录缺失");
        }
        if (row.latestExamStatus() != null && !row.latestExamStatus().isBlank()) {
            // 用户 2026-09-20：状态枚举同样只以中文进入用户可见证据
            //（「报考状态 SUBMITTED」→「报考状态 已提交」）。先脱敏再映射：
            // 被脱敏成 [已隐藏] 的值不会被映射吞掉。
            evidence.add("报考状态 " + displayStatusValue(safeText(row.latestExamStatus(), 64)));
        }
        return evidence.stream().map(text -> safeText(text, MAX_EVIDENCE)).limit(6).toList();
    }

    private List<String> loadEvidence(RoleAgentFactRows.CoachLoadRow row) {
        return List.of(
                safeText("名下学员数 " + row.studentCount(), MAX_EVIDENCE),
                safeText("未来预约数 " + row.upcomingAppointmentCount(), MAX_EVIDENCE),
                safeText("培训次数 " + row.trainingCount(), MAX_EVIDENCE));
    }

    private String aggregateEvidence(RoleAgentFactRows.AggregateRow row) {
        return safeText("聚合类别 " + displayAggregateName(row) + "，数量 " + row.count(), MAX_EVIDENCE);
    }

    /**
     * 聚合行 → 用户可读的对象名（类别名：值）。
     *
     * <p>安全链一字未动：{@link #safeAggregateCategory(String)}（白名单，未命中 →「聚合事项」）→
     * {@link #safeAggregateValue(String)}（值白名单/比率字面量）→ <strong>再</strong>套展示映射
     * {@link #AGGREGATE_CATEGORY_LABELS}/{@link #AGGREGATE_VALUE_LABELS}。</p>
     */
    private String displayAggregateName(RoleAgentFactRows.AggregateRow row) {
        String category = displayAggregateCategory(safeAggregateCategory(row.category()));
        String value = displayAggregateValue(row.category(), safeAggregateValue(row.value()));
        return safeText(value.isBlank() ? category : category + "：" + value, MAX_TEXT);
    }

    /** 类别展示名：白名单**之后**的纯展示映射；未命中的键原样透出。 */
    private String displayAggregateCategory(String safeCategory) {
        return AGGREGATE_CATEGORY_LABELS.getOrDefault(safeCategory, safeCategory);
    }

    /**
     * 值展示名：白名单**之后**的纯展示映射；{@code REJECTED} 按类别区分（考试「未通过」／
     * 其它「已拒绝」），比率字面量与未命中值原样透出。
     */
    private String displayAggregateValue(String category, String safeValue) {
        if (safeValue == null || safeValue.isBlank()) {
            return safeValue == null ? "" : safeValue;
        }
        String normalized = safeValue.toUpperCase(Locale.ROOT);
        if ("REJECTED".equals(normalized)) {
            return isExamStatusCategory(category) ? "未通过" : "已拒绝";
        }
        return AGGREGATE_VALUE_LABELS.getOrDefault(normalized, safeValue);
    }

    /** 人员事实行里的状态枚举（如 {@code latestExamStatus}）同样只以中文出现。 */
    private String displayStatusValue(String safeValue) {
        if (safeValue == null || safeValue.isBlank()) {
            return safeValue == null ? "" : safeValue;
        }
        String normalized = safeValue.toUpperCase(Locale.ROOT);
        if ("REJECTED".equals(normalized)) {
            // 学员风险行读到的状态字段是**考试**状态（与 deliveryStatusTokens 同一口径）。
            return "未通过";
        }
        return AGGREGATE_VALUE_LABELS.getOrDefault(normalized, safeValue);
    }

    private static boolean isExamStatusCategory(String category) {
        return category != null
                && EXAM_STATUS_CATEGORY_KEYS.contains(category.trim().toLowerCase(Locale.ROOT));
    }

    private void addSafeAdminAggregates(
            List<RoleAgentFactRows.AggregateRow> target,
            List<RoleAgentFactRows.AggregateRow> rows) {
        if (rows == null) {
            return;
        }
        for (RoleAgentFactRows.AggregateRow row : rows) {
            if (row != null) {
                target.add(new RoleAgentFactRows.AggregateRow(
                        safeAggregateCategory(row.category()),
                        safeAggregateValue(row.value()),
                        row.count(), row.dataAsOf()));
            }
        }
    }

    private String safeAggregateCategory(String value) {
        String category = safeText(value, 64);
        if (category.isBlank()) {
            return "聚合事项";
        }
        String normalized = category.toLowerCase(Locale.ROOT);
        return SAFE_AGGREGATE_CATEGORIES.contains(normalized) || "报名状态".equals(category)
                ? category : "聚合事项";
    }

    private String safeAggregateValue(String value) {
        String safe = safeText(value, 128);
        if (safe.isBlank()) {
            return "";
        }
        String normalized = safe.toLowerCase(Locale.ROOT);
        if (SAFE_AGGREGATE_VALUES.contains(normalized)) {
            return safe.toUpperCase(Locale.ROOT);
        }
        if (normalized.matches("subject[1-4]")) {
            return normalized.toUpperCase(Locale.ROOT);
        }
        // 服务端派生的比率字面量原样保留（见 RATE_LITERAL）：改写成「异常状态」会把数值本身
        // 从事实集里删掉，使服务端自己算出的失败率/降级率永远无法被报告引用。
        if (RATE_LITERAL.matcher(safe).matches()) {
            return safe;
        }
        return "异常状态";
    }

    private String safeAdminCaveat(String caveat) {
        String safe = safeText(caveat, MAX_TEXT);
        if (safe.isBlank()) {
            return null;
        }
        if (safe.matches("聚合事实超过安全上限，(?:已截取，)?仅保留前\\d+条(?:，省略类别：[^\\r\\n]+（共\\d+条）)?。")) {
            return safe;
        }
        return ADMIN_CAVEAT;
    }

    private List<String> publicCaveats(
            RoleAgentAnalysisType type,
            List<String> caveats) {
        return publicCaveats(type.roleAgentType().agentType(), caveats);
    }

    private List<String> publicCaveats(
            String agentType,
            List<String> caveats) {
        if (!RoleAgentType.ADMIN_GOVERNANCE.agentType().equals(agentType)) {
            return capStrings(caveats, MAX_CAVEATS);
        }
        LinkedHashSet<String> safe = new LinkedHashSet<>();
        if (caveats != null) {
            for (String caveat : caveats) {
                String safeCaveat = safeAdminCaveat(caveat);
                if (safeCaveat != null && !safeCaveat.isBlank()) {
                    safe.add(safeCaveat);
                }
                if (safe.size() == MAX_CAVEATS) {
                    break;
                }
            }
        }
        return List.copyOf(safe);
    }

    private boolean isAdminResponse(RoleAgentAnalysisResponse response) {
        return RoleAgentType.ADMIN_GOVERNANCE.agentType().equals(response.agentType());
    }

    private List<RoleAgentRecommendation> recommendations(List<RoleAgentPriority> priorities) {
        return priorities.stream()
                .limit(MAX_RECOMMENDATIONS)
                .map(priority -> new RoleAgentRecommendation(
                        priority.priority(), bound(priority.recommendation(), MAX_TEXT)))
                .toList();
    }

    private String recommendation(String level, RoleAgentAnalysisType type) {
        if (type.roleAgentType() == RoleAgentType.ADMIN_GOVERNANCE) {
            return "人工复核异常类别及数据来源";
        }
        return switch (level == null ? LOW : level.toUpperCase(Locale.ROOT)) {
            case HIGH -> "人工优先核查相关事实与近期安排";
            case MEDIUM -> "安排一次人工跟进并补充数据";
            // LOW 是「常规跟进」，不是缺口说明（§4.1 禁止拒绝式措辞）。
            default -> ROUTINE_FOLLOW_UP;
        };
    }

    private List<String> capStrings(List<String> values, int maxItems) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(value -> safeText(value, MAX_TEXT))
                .distinct()
                .limit(maxItems)
                .toList();
    }

    private String safeName(String value) {
        String safe = safeText(value, 128);
        return safe.isBlank() ? "未命名对象" : safe;
    }

    private String safeText(String value, int maxCodePoints) {
        return bound(RoleAgentSensitiveDataPolicy.redactModelText(value), maxCodePoints);
    }

    private String normalize(String value) {
        return safeText(value, MAX_TEXT).toLowerCase(Locale.ROOT);
    }

    private String bound(String value, int maxCodePoints) {
        if (value == null) {
            return "";
        }
        String normalized = value.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        int count = normalized.codePointCount(0, normalized.length());
        return count <= maxCodePoints
                ? normalized
                : normalized.substring(0, normalized.offsetByCodePoints(0, maxCodePoints));
    }

    private <T> void addNonNull(List<T> target, List<T> source) {
        if (source != null) {
            source.stream().filter(Objects::nonNull).forEach(target::add);
        }
    }

    private LocalDateTime latest(LocalDateTime current, LocalDateTime candidate) {
        if (current == null) {
            return candidate;
        }
        if (candidate == null) {
            return current;
        }
        return candidate.isAfter(current) ? candidate : current;
    }

    private boolean isLater(LocalDateTime candidate, LocalDateTime current) {
        return current == null && candidate != null
                || candidate != null && current != null && candidate.isAfter(current);
    }

    private record TheoryKey(Long stableId, String displayName, Integer subject) {
        private TheoryKey {
            // Legacy fixtures fall back to displayName; real rows key solely by ID.
            displayName = stableId == null ? displayName : null;
        }
    }

    private record PersonKey(Long stableId, String displayName) {
        private PersonKey {
            displayName = stableId == null ? displayName : null;
        }
    }

    private record ReviewKey(Long stableId, String displayName, LocalDateTime dataAsOf) {
        private ReviewKey {
            displayName = stableId == null ? displayName : null;
        }
    }
}
