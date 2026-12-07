package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Deterministically dispatches a fixed analysis type to a scope-bound mapper method. */
@Component
public class RoleAgentFactReader {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /**
     * 数据覆盖说明。
     *
     * <p><b>用户 2026-09-20：数据告警里不得出现真实的数据库表名。</b>旧文案是
     * 「理论数据仅覆盖 {@code biz_mock_exam} 和 {@code biz_wrong_book}；当前没有独立的细粒度刷题日志，
     * 模拟考试次数不等于全部刷题次数。」——两个真实表名直出给用户（既是看不懂的专业词汇，
     * 也是可被用来探测库表的线索），并且用「仅覆盖…」「没有…」的缺口框架表述。</p>
     *
     * <p>现在改成<strong>中性事实陈述</strong>（Spec §4.1：允许中性事实，禁止拒绝式措辞）：
     * 说清数据来自哪里，并保留「模拟考试次数 ≠ 全部刷题次数」这条真实的口径提醒。</p>
     */
    private static final String THEORY_COVERAGE_CAVEAT = readableCaveat(
            "理论练习数据来自模拟考试记录和错题本记录；模拟考试次数不等于全部刷题次数。");
    private static final String THEORY_EMPTY_CAVEAT =
            "当前时间范围内没有可用的理论练习记录，未填充虚构的分数或次数。";
    private static final String ROW_LIMIT_CAVEAT = RoleAgentFactBundle.PERSON_ROW_LIMIT_CAVEAT;

    /**
     * 校级理论汇总的四个类别（覆盖学员数 / 练习次数 / 平均分 / 通过率）。
     *
     * <p>它们由 {@code RoleAgentFactMapper#selectSchoolOperationsPulse} 在 SQL 里直接算出，
     * 是驾校报告"整校口径"的那几个数。学员进度风险专家的提示词要求输出其中每一项，因此它们必须
     * 随该专家唯一会调用的工具（{@code SCHOOL_STUDENT_THEORY}）一起交给模型——否则模型只能拿
     * 学员级行自己汇总，而汇总出来的数与服务端真值按 {@code BigDecimal} 精确比较必然不等
     * （线上 runs 292–299：88.86 vs 88.31、57.14 vs 57.69%、32 vs 6）。</p>
     */
    private static final List<String> SCHOOL_THEORY_AGGREGATE_CATEGORIES = List.of(
            "school_theory_practice_student_count",
            "school_theory_practice_attempt_total",
            "school_theory_average_score",
            "school_theory_pass_rate");

    private final RoleAgentFactMapper mapper;
    private final Clock clock;
    private final int staleEnrollmentDays;

    @Autowired
    public RoleAgentFactReader(RoleAgentFactMapper mapper,
                               ObjectProvider<com.jiakao.ydt.config.AiAgentProperties> aiAgentPropertiesProvider) {
        this(mapper, Clock.system(BUSINESS_ZONE),
                aiAgentPropertiesProvider == null ? null : aiAgentPropertiesProvider.getIfAvailable());
    }

    public RoleAgentFactReader(RoleAgentFactMapper mapper,
                               com.jiakao.ydt.config.AiAgentProperties aiAgentProperties) {
        this(mapper, Clock.system(BUSINESS_ZONE), aiAgentProperties);
    }

    public RoleAgentFactReader(RoleAgentFactMapper mapper) {
        this(mapper, Clock.system(BUSINESS_ZONE), null);
    }

    public RoleAgentFactReader(RoleAgentFactMapper mapper, Clock clock) {
        this(mapper, clock, null);
    }

    public RoleAgentFactReader(RoleAgentFactMapper mapper, Clock clock,
                               com.jiakao.ydt.config.AiAgentProperties aiAgentProperties) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.staleEnrollmentDays = aiAgentProperties == null
                || aiAgentProperties.getRoleAgents() == null
                || aiAgentProperties.getRoleAgents().getDataQuality() == null
                ? com.jiakao.ydt.config.AiAgentProperties.RoleAgents.DataQuality.DEFAULT_STALE_ENROLLMENT_DAYS
                : aiAgentProperties.getRoleAgents().getDataQuality().validatedStaleEnrollmentDays();
    }

    public RoleAgentFactBundle read(AgentScope scope, RoleAgentAnalysisType type, int periodDays) {
        return read(scope, type, periodDays, LocalDateTime.now(clock));
    }

    /**
     * 同上，并带上<strong>本次运行的 AI 运行统计截止点</strong>。
     *
     * @param aiRunCutoffAt 服务端在本次运行开始时捕获一次的截止点；{@code biz_ai_agent_run} 上的
     *                      每一个计数（状态分桶 / 降级分桶 / 总量 / 失败 / 降级 / 两个比率）都以它
     *                      为上界，因此"运行开始预读的冻结事实"与"运行中途的工具输出"看到的是
     *                      同一批行（见 {@code RoleAgentFactMapper#AI_RUN_FROZEN_WINDOW_SQL}）。
     *                      没有运行上下文的嵌入式调用（只存在于测试）取"当前时刻"，等价于修复前
     *                      的活动窗口语义。
     */
    public RoleAgentFactBundle read(AgentScope scope, RoleAgentAnalysisType type, int periodDays,
                                    LocalDateTime aiRunCutoffAt) {
        if (type == null) {
            validate(scope, null, periodDays);
        }
        return read(type.toolName(), scope, type, periodDays, false, aiRunCutoffAt);
    }

    private RoleAgentFactBundle readLegacy(AgentScope scope, RoleAgentAnalysisType type, int periodDays,
                                           LocalDateTime aiRunCutoffAt) {
        validate(scope, type, periodDays);
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime from = now.minusDays(periodDays);
        return switch (type) {
            case STUDENT_RISK_REVIEW -> studentRisks(type,
                    mapper.selectCoachStudentRisk(scope.schoolId(), scope.coachId(), from), now);
            // 用户 2026-09-20：不用关心时间，只根据当下这份数据 —— 教学计划的四个学员子查询已改为
            // 「截至当前的最新值」，±14 天窗口（连同 periodDays 派生的 planningDays、面向未来的 until）
            // 一并删除。from/until 仅为签名兼容保留，参数值不再影响结果，因此两个入参都传 now。
            case TEACHING_PLAN -> studentRisks(type, mapper.selectCoachTeachingPlan(
                    scope.schoolId(), scope.coachId(), now, now), now);
            case EXAM_READINESS -> studentRisks(type,
                    mapper.selectCoachExamReadiness(scope.schoolId(), scope.coachId(), from), now);
            case OPERATIONS_PULSE -> aggregates(type,
                    mapper.selectSchoolOperationsPulse(scope.schoolId(), from), now);
            case COACH_LOAD_REVIEW -> coachLoads(type,
                    mapper.selectSchoolCoachLoad(scope.schoolId(), from), now);
            case STUDENT_PROGRESS_RISK -> studentRisks(type,
                    mapper.selectSchoolStudentProgressRisk(scope.schoolId(), from), now);
            case PLATFORM_PULSE -> aggregates(type,
                    mapper.selectPlatformPulse(from, aiRunCutoffAt), now);
            case DATA_QUALITY_REVIEW -> aggregates(type,
                    withStaleThreshold(mapper.selectDataQuality(now.minusDays(staleEnrollmentDays)), now), now);
            case AI_GOVERNANCE_REVIEW -> aggregates(type,
                    mapper.selectAiGovernance(from, aiRunCutoffAt), now);
        };
    }

    public RoleAgentFactBundle read(String toolName, AgentScope scope,
                                    RoleAgentAnalysisType type, int periodDays, boolean retry) {
        return read(toolName, scope, type, periodDays, retry, LocalDateTime.now(clock));
    }

    public RoleAgentFactBundle read(String toolName, AgentScope scope,
                                    RoleAgentAnalysisType type, int periodDays, boolean retry,
                                    LocalDateTime aiRunCutoffAt) {
        validateToolScope(toolName, scope, type, periodDays, retry);
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime from = now.minusDays(periodDays);
        return switch (toolName) {
            case "COACH_THEORY_STATS" -> theory(type,
                    mapper.selectCoachTheoryPractice(scope.schoolId(), scope.coachId(), from), now);
            case "COACH_THEORY_WEAKNESS" -> theory(type,
                    mapper.selectCoachTheoryWeakness(scope.schoolId(), scope.coachId(), from), now, true);
            case "COACH_READINESS" -> studentRisks(type,
                    mapper.selectCoachExamReadiness(scope.schoolId(), scope.coachId(), from), now);
            case "SCHOOL_COACH_REVIEWS" -> reviews(type,
                    mapper.selectSchoolCoachReviews(scope.schoolId(), from), now);
            // 2026-09-19（线上 runs 292–299：驾校角色 0/12 成功）：SCHOOL_STUDENT_THEORY 是
            // 「学员进度风险专家」**唯一**会调用的工具，而它的提示词恰好要求输出
            // 「练习人次 / 平均分 / 通过率 / 进度落后人群规模」——四个指标全是校级汇总。
            // 这四个数只由 SCHOOL_FACTS 产出，而该卡片（以及每一条真实 step 列表）从不调用
            // SCHOOL_FACTS：run 298 的 tool 轨迹里这个工具的结果逐字是 `"aggregates":[]`。
            // 于是模型只能拿学员级理论行自己算（线上实测 88.86 / 57.14 / 64.3 / 32），
            // 而事实门禁按 BigDecimal 精确匹配、服务端真值是 88.31 / 57.69% / 6 / 26，
            // 算得再"接近"也不可能命中——报告必然降级。因此把这个工具的结果补上同一条 SQL
            // 算出的四行校级汇总：值与 SCHOOL_FACTS 逐字一致，专家也能逐字引用。
            case "SCHOOL_STUDENT_THEORY" -> theory(type,
                    mapper.selectSchoolTheoryPractice(scope.schoolId(), from), now, false,
                    schoolTheoryAggregates(scope.schoolId(), from));
            case "SCHOOL_ENROLLMENT_FUNNEL" -> aggregates(type,
                    mapper.selectSchoolEnrollmentStatus(scope.schoolId(), from), now);
            case "SCHOOL_COACH_LOAD" -> coachLoads(type,
                    mapper.selectSchoolCoachLoad(scope.schoolId(), from), now);
            case "ADMIN_ONBOARDING" -> aggregates(type, mapper.selectAdminOnboarding(from), now);
            case "ADMIN_ENROLLMENT" -> aggregates(type, mapper.selectAdminEnrollment(from), now);
            case "ADMIN_DATA_QUALITY" -> aggregates(type,
                    withStaleThreshold(mapper.selectAdminDataQuality(now.minusDays(staleEnrollmentDays)), now), now);
            case "ADMIN_AI_GOVERNANCE" -> aggregates(type,
                    mapper.selectAdminAiGovernance(from, aiRunCutoffAt), now);
            case "COACH_FACTS", "SCHOOL_FACTS", "ADMIN_FACTS" ->
                    readLegacyFact(toolName, scope, type, periodDays, aiRunCutoffAt);
            default -> throw new BusinessException("未知角色 Agent Tool");
        };
    }

    private RoleAgentFactBundle studentRisks(RoleAgentAnalysisType type,
                                             List<RoleAgentFactRows.CoachStudentRiskRow> rows, LocalDateTime now) {
        List<RoleAgentFactRows.CoachStudentRiskRow> candidateRows = type == RoleAgentAnalysisType.TEACHING_PLAN
                ? nonNullStudentRiskRows(rows)
                : excludeFutureStudentRiskRows(rows, now);
        BoundedRows<RoleAgentFactRows.CoachStudentRiskRow> bounded =
                boundPersonRows(candidateRows);
        return new RoleAgentFactBundle(type, bounded.rows(), List.of(), List.of(),
                bounded.truncated() ? List.of(ROW_LIMIT_CAVEAT) : List.of(), now);
    }

    private RoleAgentFactBundle coachLoads(RoleAgentAnalysisType type,
                                           List<RoleAgentFactRows.CoachLoadRow> rows, LocalDateTime now) {
        BoundedRows<RoleAgentFactRows.CoachLoadRow> bounded = boundPersonRows(rows);
        return new RoleAgentFactBundle(type, List.of(), bounded.rows(), List.of(),
                bounded.truncated() ? List.of(ROW_LIMIT_CAVEAT) : List.of(), now);
    }

    private List<RoleAgentFactRows.AggregateRow> withStaleThreshold(
            List<RoleAgentFactRows.AggregateRow> rows, LocalDateTime now) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<RoleAgentFactRows.AggregateRow> enriched = new ArrayList<>(rows.size() + 1);
        enriched.addAll(rows);
        enriched.add(new RoleAgentFactRows.AggregateRow(
                "stale_threshold_days", String.valueOf(staleEnrollmentDays), (long) staleEnrollmentDays, now));
        return enriched;
    }

    private RoleAgentFactBundle aggregates(RoleAgentAnalysisType type,
                                           List<RoleAgentFactRows.AggregateRow> rows, LocalDateTime now) {
        List<RoleAgentFactRows.AggregateRow> safeRows = rows == null ? List.of() : rows;
        return new RoleAgentFactBundle(type, List.of(), List.of(), safeRows, List.of(), now);
    }

    private RoleAgentFactBundle theory(RoleAgentAnalysisType type,
                                       List<RoleAgentFactRows.TheoryPracticeRow> rows, LocalDateTime now) {
        return theory(type, rows, now, false, List.of());
    }

    private RoleAgentFactBundle theory(RoleAgentAnalysisType type,
                                       List<RoleAgentFactRows.TheoryPracticeRow> rows,
                                       LocalDateTime now, boolean weaknessOnly) {
        return theory(type, rows, now, weaknessOnly, List.of());
    }

    /**
     * @param aggregates 与这批理论行<strong>同源</strong>的服务端校级汇总（可为空）。
     *                   它进的是同一个事实包，因此会随工具结果原样序列化给模型。
     */
    private RoleAgentFactBundle theory(RoleAgentAnalysisType type,
                                       List<RoleAgentFactRows.TheoryPracticeRow> rows,
                                       LocalDateTime now, boolean weaknessOnly,
                                       List<RoleAgentFactRows.AggregateRow> aggregates) {
        List<RoleAgentFactRows.TheoryPracticeRow> candidateRows = excludeFutureTheoryRows(rows, now);
        if (weaknessOnly) {
            candidateRows = candidateRows.stream()
                    .filter(this::isWeakness)
                    .toList();
        }
        BoundedRows<RoleAgentFactRows.TheoryPracticeRow> bounded = boundPersonRows(candidateRows);
        List<String> caveats = new ArrayList<>();
        caveats.add(THEORY_COVERAGE_CAVEAT);
        if (bounded.truncated()) {
            caveats.add(ROW_LIMIT_CAVEAT);
        }
        if (bounded.rows().isEmpty()) {
            caveats.add(THEORY_EMPTY_CAVEAT);
        }
        return new RoleAgentFactBundle(type, List.of(), List.of(), aggregates,
                bounded.rows(), List.of(), caveats, now);
    }

    /**
     * 校级理论汇总（见 {@link #SCHOOL_THEORY_AGGREGATE_CATEGORIES}）。
     *
     * <p>刻意复用 {@code selectSchoolOperationsPulse}——与 {@code SCHOOL_FACTS} 读的是<em>同一条
     * SQL</em>，因此两条路径给出的一定是同一个服务端值，而不是"看起来一样"的第二份算法
     * （第二份算法一旦与主算法漂移，报告引用的数就又变成"模型编的数"了）。只保留那四个类别：
     * 报名 / 预约 / 考试 / 教练聚合各有专门工具，不该借道混进本工具的视野。</p>
     */
    private List<RoleAgentFactRows.AggregateRow> schoolTheoryAggregates(Long schoolId, LocalDateTime from) {
        List<RoleAgentFactRows.AggregateRow> rows = mapper.selectSchoolOperationsPulse(schoolId, from);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream()
                .filter(Objects::nonNull)
                .filter(row -> SCHOOL_THEORY_AGGREGATE_CATEGORIES.contains(row.category()))
                .toList();
    }

    private boolean isWeakness(RoleAgentFactRows.TheoryPracticeRow row) {
        BigDecimal threshold = BigDecimal.valueOf(RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD);
        return row.averageScore() != null && row.averageScore().compareTo(threshold) < 0
                || row.latestScore() != null && row.latestScore() < RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD
                || row.wrongQuestionCount() > 0
                || row.passRate() != null && row.passRate().compareTo(BigDecimal.valueOf(100)) < 0;
    }

    private RoleAgentFactBundle reviews(RoleAgentAnalysisType type,
                                        List<RoleAgentFactRows.CoachReviewRow> rows, LocalDateTime now) {
        BoundedRows<RoleAgentFactRows.CoachReviewRow> bounded = boundPersonRows(rows);
        return new RoleAgentFactBundle(type, List.of(), List.of(), List.of(), List.of(),
                bounded.rows(), bounded.truncated() ? List.of(ROW_LIMIT_CAVEAT) : List.of(), now);
    }

    private List<RoleAgentFactRows.CoachStudentRiskRow> excludeFutureStudentRiskRows(
            List<RoleAgentFactRows.CoachStudentRiskRow> rows, LocalDateTime now) {
        return nonNullStudentRiskRows(rows).stream()
                .filter(row -> row.lastAppointmentAt() == null
                        || !row.lastAppointmentAt().isAfter(now))
                .filter(row -> row.lastTrainingDate() == null
                        || !row.lastTrainingDate().isAfter(now.toLocalDate()))
                .toList();
    }

    private List<RoleAgentFactRows.CoachStudentRiskRow> nonNullStudentRiskRows(
            List<RoleAgentFactRows.CoachStudentRiskRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream()
                .filter(Objects::nonNull)
                .toList();
    }

    private List<RoleAgentFactRows.TheoryPracticeRow> excludeFutureTheoryRows(
            List<RoleAgentFactRows.TheoryPracticeRow> rows, LocalDateTime now) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream()
                .filter(Objects::nonNull)
                .filter(row -> row.lastPracticeAt() == null || !row.lastPracticeAt().isAfter(now))
                .toList();
    }

    private RoleAgentFactBundle readLegacyFact(String toolName, AgentScope scope,
                                               RoleAgentAnalysisType type, int periodDays,
                                               LocalDateTime aiRunCutoffAt) {
        if (!type.toolName().equals(toolName)) {
            throw new BusinessException("角色 Agent Tool 与分析类型不匹配");
        }
        return readLegacy(scope, type, periodDays, aiRunCutoffAt);
    }

    private <T> BoundedRows<T> boundPersonRows(List<T> rows) {
        List<T> safeRows = rows == null ? List.of() : rows;
        if (safeRows.size() <= RoleAgentFactBundle.MAX_PERSON_ROWS) {
            return new BoundedRows<>(List.copyOf(safeRows), false);
        }
        return new BoundedRows<>(List.copyOf(safeRows.subList(0, RoleAgentFactBundle.MAX_PERSON_ROWS)), true);
    }

    private record BoundedRows<T>(List<T> rows, boolean truncated) {
    }

    private void validateToolScope(String toolName, AgentScope scope, RoleAgentAnalysisType type,
                                   int periodDays, boolean retry) {
        if (toolName == null || toolName.isBlank()) {
            throw new BusinessException("角色 Agent Tool 不可为空");
        }
        if (type == null) {
            throw new BusinessException("角色 Agent 分析类型不可为空");
        }
        boolean legacy = toolName.equals("COACH_FACTS") || toolName.equals("SCHOOL_FACTS")
                || toolName.equals("ADMIN_FACTS");
        RoleAgentType owner = legacy ? null : RoleAgentAnalysisType.ownerOf(toolName);
        if (owner == null && !legacy) {
            throw new BusinessException("未知角色 Agent Tool");
        }
        validate(scope, type, periodDays);
        if (owner != null && (scope.agentType() != owner || !type.fixedToolNames().contains(toolName))) {
            throw new BusinessException("角色 Agent Tool 与范围或分析类型不匹配");
        }
        if (retry && owner == null) {
            throw new BusinessException("legacy fact Tool 不支持 retry");
        }
    }

    private void validate(AgentScope scope, RoleAgentAnalysisType type, int periodDays) {
        if (scope == null || type == null || scope.agentType() != type.roleAgentType()) {
            throw new BusinessException("角色 Agent 分析范围不匹配");
        }
        if (periodDays < 1 || periodDays > 365) {
            throw new BusinessException("periodDays 必须在 1 到 365 之间");
        }
        if (scope.agentType() == RoleAgentType.COACH_TEACHING
                && (scope.schoolId() == null || scope.coachId() == null)) {
            throw new BusinessException("角色 Agent 范围不可用");
        }
        if (scope.agentType() == RoleAgentType.SCHOOL_OPERATION && scope.schoolId() == null) {
            throw new BusinessException("角色 Agent 范围不可用");
        }
        if (scope.agentType() == RoleAgentType.ADMIN_GOVERNANCE
                && (scope.schoolId() != null || scope.coachId() != null)) {
            throw new BusinessException("管理员角色 Agent 只能使用聚合范围");
        }
    }

    /**
     * 数据覆盖说明的<strong>防御性清理</strong>：用户可见告警里不得出现 {@code biz_*} / {@code sys_*}
     * 真实表名（用户 2026-09-20：数据库字段名一律口语化）。文案本身已经写中文数据源名，
     * 这一层是防回归兜底——以后有人在文案里补一句「来自 {@code biz_xxx}」，用户也读不到表名。
     *
     * <p>规则本体只有一份：{@link RoleAgentSensitiveDataPolicy#readableTableNames(String)}
     * （由 {@code AgentGraphResultAssembler#readableIdentifiers} 与这里共同调用）。
     * 此前本方法是那份正则的**第二份拷贝** —— 两处一旦漂移，同一张表会在交付物与告警里
     * 读出两种说法，因此收敛到共享实现而不是继续各写一份。</p>
     */
    private static String readableCaveat(String text) {
        return RoleAgentSensitiveDataPolicy.readableTableNames(text);
    }
}
