package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleAgentFactReaderTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-08-20T00:00:00Z");
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    /** 本次运行的 AI 运行统计截止点（服务端在运行开始时捕获一次，两个读取点共用）。 */
    private static final LocalDateTime RUN_CUTOFF = LocalDateTime.of(2026, 8, 20, 8, 0);

    private RoleAgentFactMapper mapper;
    private RoleAgentFactReader reader;

    @BeforeEach
    void setUp() {
        mapper = mock(RoleAgentFactMapper.class);
        reader = new RoleAgentFactReader(mapper, Clock.fixed(FIXED_INSTANT, BUSINESS_ZONE));
    }

    @Test
    void coachRiskReadsOnlyWithTheResolvedSchoolAndCoachScope() {
        RoleAgentFactRows.CoachStudentRiskRow row = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员甲", 2, null, null, "SUBJECT2", 82, "SUBMITTED", true, LocalDateTime.now());
        when(mapper.selectCoachStudentRisk(any(), any(), any())).thenReturn(List.of(row));
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");

        RoleAgentFactBundle result = reader.read(scope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30);

        assertThat(result.studentRisks()).containsExactly(row);
        verify(mapper).selectCoachStudentRisk(11L, 31L, LocalDateTime.of(2026, 7, 21, 8, 0));
        verify(mapper, never()).selectSchoolOperationsPulse(any(), any());
        verify(mapper, never()).selectPlatformPulse(any(), any());
    }

    @Test
    void schoolLoadReadsOnlyWithTheResolvedSchoolScope() {
        RoleAgentFactRows.CoachLoadRow row = new RoleAgentFactRows.CoachLoadRow(
                "教练甲", 12, 3, 8, LocalDateTime.now());
        when(mapper.selectSchoolCoachLoad(any(), any())).thenReturn(List.of(row));
        AgentScope scope = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 21L, null, "本驾校教练与报名学员");

        RoleAgentFactBundle result = reader.read(scope, RoleAgentAnalysisType.COACH_LOAD_REVIEW, 14);

        assertThat(result.coachLoads()).containsExactly(row);
        verify(mapper).selectSchoolCoachLoad(21L, LocalDateTime.of(2026, 8, 6, 8, 0));
        verify(mapper, never()).selectCoachStudentRisk(any(), any(), any());
        verify(mapper, never()).selectPlatformPulse(any(), any());
    }

    /**
     * <b>用户 2026-09-20：不用关心时间，只根据当下这份数据。</b>
     *
     * <p>本用例的前身 {@code teachingPlanUsesTheExactShanghaiLocalFourteenDayHalfOpenWindow}
     * 锁定的是「以 now 为中心的 ±14 天活动窗口」（{@code from = now}、{@code until = now + 14d}）。
     * 产品决策改变后，教学计划的四个学员子查询改为「截至当前的最新值」，时间参数不再参与查询 ——
     * 读取器连这个面向未来的 {@code until} 都不再构造（{@code from}/{@code until} 只是签名兼容保留）。</p>
     */
    @Test
    void teachingPlanReadsTheLatestFactsAsOfNowWithoutAFuturePlanningWindow() {
        when(mapper.selectCoachTeachingPlan(any(), any(), any(), any())).thenReturn(List.of());
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");

        reader.read(scope, RoleAgentAnalysisType.TEACHING_PLAN, 14);

        // 用户 2026-09-20：不用关心时间，只根据当下这份数据 —— 不再构造任何面向未来的窗口边界。
        verify(mapper).selectCoachTeachingPlan(11L, 31L,
                LocalDateTime.of(2026, 8, 20, 8, 0), LocalDateTime.of(2026, 8, 20, 8, 0));
    }

    /**
     * 读取器对教学计划事实<strong>不做任何时间过滤</strong>：{@code from} 只是签名兼容保留，
     * 时间条件全在 SQL 里（{@code <= CURRENT_DATE} 这类显式上界）。本用例断言的正是
     * "投影原样透出" —— 一行带未来预约时间的事实行也必须原样留在事实包里。
     *
     * <p>用例名此前是 {@code teachingPlanKeepsFutureAppointmentsInsteadOfApplyingHistoricalRiskFiltering}：
     * 名字里的 "historical risk filtering"（±14 天下界筛选）在产品决定后已经从 SQL <b>与读取器里整体删除</b>，
     * 名字却还留着那条不存在的规则，因此改名（用例体一字未动）。</p>
     */
    @Test
    void teachingPlanReturnsTheMapperRowsUnchangedWithoutAnyTimeFiltering() {
        LocalDateTime now = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.CoachStudentRiskRow futureAppointment =
                new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 2, now.plusDays(2), now.toLocalDate().minusDays(1),
                        "SUBJECT2", null, "PENDING", true, now);
        when(mapper.selectCoachTeachingPlan(any(), any(), any(), any()))
                .thenReturn(List.of(futureAppointment));
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");

        RoleAgentFactBundle result = reader.read(scope, RoleAgentAnalysisType.TEACHING_PLAN, 14);

        assertThat(result.studentRisks()).containsExactly(futureAppointment);
    }

    /**
     * 同一件事的 {@code periodDays} 一侧：{@code 7} 与 {@code 365} 不再产生<em>不同</em>的读取。
     *
     * <p>本用例的前身
     * {@code teachingPlanUsesTheExactShanghaiLocalSevenDayHalfOpenWindowAndCapsLongPeriodsAtFourteenDays}
     * 锁定的「{@code <= 7} 天取 7 天、否则取 14 天」窗口规则随产品决策（用户 2026-09-20：
     * 不用关心时间，只根据当下这份数据）一起消失，因此改成断言「两次调用的入参逐字相同」。</p>
     */
    @Test
    void teachingPlanIgnoresPeriodDaysBecauseTheTimeWindowIsGone() {
        when(mapper.selectCoachTeachingPlan(any(), any(), any(), any())).thenReturn(List.of());
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");

        reader.read(scope, RoleAgentAnalysisType.TEACHING_PLAN, 7);
        reader.read(scope, RoleAgentAnalysisType.TEACHING_PLAN, 365);

        // 用户 2026-09-20：不用关心时间，只根据当下这份数据。
        // 若 periodDays 再次影响教学计划的读取，这两次调用就不会都命中的同一组入参。
        verify(mapper, times(2)).selectCoachTeachingPlan(11L, 31L,
                LocalDateTime.of(2026, 8, 20, 8, 0), LocalDateTime.of(2026, 8, 20, 8, 0));
    }

    @Test
    void fixedInstantIsConvertedToShanghaiLocalTimeForFactDataAsOf() {
        when(mapper.selectCoachTeachingPlan(any(), any(), any(), any())).thenReturn(List.of());
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");

        RoleAgentFactBundle result = reader.read(scope, RoleAgentAnalysisType.TEACHING_PLAN, 7);

        assertThat(result.dataAsOf()).isEqualTo(LocalDateTime.of(2026, 8, 20, 8, 0));
    }

    @Test
    void defaultConstructorUsesShanghaiBusinessClockInsteadOfUtc() throws IllegalAccessException, NoSuchFieldException {
        RoleAgentFactReader defaultReader = new RoleAgentFactReader(mapper);
        Field clockField = RoleAgentFactReader.class.getDeclaredField("clock");
        clockField.setAccessible(true);

        Clock defaultClock = (Clock) clockField.get(defaultReader);

        assertThat(defaultClock.getZone()).isEqualTo(BUSINESS_ZONE);
    }

    @Test
    void adminUsesOnlyAggregateReaderMethods() {
        RoleAgentFactRows.AggregateRow row = new RoleAgentFactRows.AggregateRow(
                "Agent运行", "SUCCEEDED", 4, LocalDateTime.now());
        when(mapper.selectAiGovernance(any(), any())).thenReturn(List.of(row));
        AgentScope scope = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");

        RoleAgentFactBundle result = reader.read(scope, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, 90, RUN_CUTOFF);

        assertThat(result.aggregates()).containsExactly(row);
        verify(mapper).selectAiGovernance(LocalDateTime.of(2026, 5, 22, 8, 0), RUN_CUTOFF);
        verify(mapper, never()).selectCoachStudentRisk(any(), any(), any());
        verify(mapper, never()).selectSchoolStudentProgressRisk(any(), any());
    }

    /**
     * <strong>2026-09-20（线上 runs 353/357）</strong>：AI 运行计数由 {@code biz_ai_agent_run}
     * 自身承载，而这张表在本次运行期间仍在被写（并发批次里的兄弟运行会中途结束、新行会中途插入），
     * 因此"运行开始时读到的冻结事实"与"运行中途读到的工具输出"必须使用<em>同一个</em>截止点。
     *
     * <p>本用例打在读取器这一层：服务端在运行开始时捕获的那一个截止点，必须原样出现在三个
     * AI 运行查询的入参里——包括 {@code ADMIN_AI_GOVERNANCE}（模型运行中途调用的工具）与
     * {@code ADMIN_FACTS}/{@code selectPlatformPulse}（运行开始前预读进事实集的路径）。</p>
     */
    @Test
    void adminAiRunReadsUseTheExactRunStartCutoffCapturedByTheServer() {
        LocalDateTime cutoff = LocalDateTime.of(2026, 8, 20, 8, 0);
        when(mapper.selectAdminAiGovernance(any(), any())).thenReturn(List.of());
        when(mapper.selectPlatformPulse(any(), any())).thenReturn(List.of());
        when(mapper.selectAiGovernance(any(), any())).thenReturn(List.of());
        AgentScope scope = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）");

        reader.read("ADMIN_AI_GOVERNANCE", scope,
                RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, 30, false, cutoff);
        reader.read(scope, RoleAgentAnalysisType.PLATFORM_PULSE, 30, cutoff);
        reader.read(scope, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, 30, cutoff);

        verify(mapper).selectAdminAiGovernance(LocalDateTime.of(2026, 7, 21, 8, 0), cutoff);
        verify(mapper).selectPlatformPulse(LocalDateTime.of(2026, 7, 21, 8, 0), cutoff);
        verify(mapper).selectAiGovernance(LocalDateTime.of(2026, 7, 21, 8, 0), cutoff);
    }

    @Test
    void refusesRoleOrScopeMismatchesBeforeQueryingAnyFacts() {
        AgentScope schoolScope = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 21L, null, "本驾校教练与报名学员");

        assertThatThrownBy(() -> reader.read(schoolScope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30))
                .hasMessageContaining("范围");
        assertThatThrownBy(() -> reader.read(schoolScope, RoleAgentAnalysisType.OPERATIONS_PULSE, 0))
                .hasMessageContaining("periodDays");
        verify(mapper, never()).selectSchoolOperationsPulse(any(), any());
    }

    @Test
    void compatibilityReadRejectsNullAnalysisTypeWithTheExistingControlledError() {
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "本人名下且同校的报名学员");

        assertThatThrownBy(() -> reader.read(scope, null, 30))
                .isInstanceOf(BusinessException.class)
                .hasMessage("角色 Agent 分析范围不匹配");
        verify(mapper, never()).selectCoachStudentRisk(any(), any(), any());
    }

    @Test
    void refusesAnAdminScopeThatCarriesOrganizationIds() {
        AgentScope forged = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, 99L, null, "平台聚合数据（不含个人明细）");

        assertThatThrownBy(() -> reader.read(forged, RoleAgentAnalysisType.PLATFORM_PULSE, 30))
                .hasMessageContaining("聚合");
        verify(mapper, never()).selectPlatformPulse(any(), any());
    }

    @Test
    void theoryPracticeRowsExposeOnlyBoundedSubjectOneAndFourFacts() {
        RoleAgentFactRows.TheoryPracticeRow row = new RoleAgentFactRows.TheoryPracticeRow(
                "张13800138000", 1, 6, new BigDecimal("82.5"), 88,
                new BigDecimal("66.666"), 3, null, LocalDateTime.now());

        assertThat(row.displayName()).doesNotContain("13800138000");
        assertThat(row.subject()).isEqualTo(1);
        assertThat(row.attempts()).isEqualTo(6);
        assertThat(row.averageScore()).isEqualTo(new BigDecimal("82.5"));
        assertThat(row.wrongQuestionCount()).isEqualTo(3);
    }

    @Test
    void theoryPracticeRowsRejectSubjectsOutsideSubjectOneAndFour() {
        assertThatThrownBy(() -> new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 2, 1, BigDecimal.ONE, 1, BigDecimal.ONE, 0, null, LocalDateTime.now()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void canonicalBundleIncludesTheoryAndReviewRowsAndKeepsLegacyConstructor() {
        RoleAgentFactRows.TheoryPracticeRow theory = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 4, 2, new BigDecimal("90"), 90, new BigDecimal("100"), 0, null, null);
        RoleAgentFactRows.CoachReviewRow review = new RoleAgentFactRows.CoachReviewRow(
                "教练甲", 3, new BigDecimal("4.5"), new BigDecimal("5.0"), null);

        RoleAgentFactBundle bundle = new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(), List.of(theory), List.of(review), List.of(), null);
        RoleAgentFactBundle legacy = new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(), List.of("旧调用"), null);

        assertThat(bundle.isEmpty()).isFalse();
        assertThat(bundle.theoryPractice()).containsExactly(theory);
        assertThat(bundle.coachReviews()).containsExactly(review);
        assertThat(legacy.theoryPractice()).isEmpty();
        assertThat(legacy.coachReviews()).isEmpty();
    }

    @Test
    void fixedToolReaderDispatchesCoachTheoryFacts() {
        RoleAgentFactRows.TheoryPracticeRow row = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 4, 6, new BigDecimal("82.5"), 88, new BigDecimal("66.6"), 3, null, null);
        when(mapper.selectCoachTheoryPractice(any(), any(), any())).thenReturn(List.of(row));
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围");

        RoleAgentFactBundle result = reader.read("COACH_THEORY_STATS", scope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, false);

        assertThat(result.theoryPractice()).containsExactly(row);
        verify(mapper).selectCoachTheoryPractice(11L, 31L, LocalDateTime.of(2026, 7, 21, 8, 0));
    }

    /**
     * <strong>用户 2026-09-20：数据告警里不得出现真实的数据库表名。</strong>
     *
     * <p>覆盖说明过去直出 {@code biz_mock_exam} / {@code biz_wrong_book}，用户读到的是两个表名
     * （既是看不懂的专业词汇，也是可被用来探测库表的线索）。现在文案改成中文数据源名的中性事实陈述，
     * 并额外套一层 {@code readableCaveat} 的等价清理防回归。</p>
     */
    @Test
    void theoryCoverageCaveatNeverExposesRealTableNames() {
        RoleAgentFactRows.TheoryPracticeRow row = new RoleAgentFactRows.TheoryPracticeRow(
                "学员甲", 4, 6, new BigDecimal("82.5"), 88, new BigDecimal("66.6"), 3, null, null);
        when(mapper.selectCoachTheoryPractice(any(), any(), any())).thenReturn(List.of(row));
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围");

        RoleAgentFactBundle result = reader.read("COACH_THEORY_STATS", scope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, false);

        assertThat(result.caveats())
                .as("caveats=%s", result.caveats())
                .isNotEmpty()
                .anySatisfy(caveat -> assertThat(caveat)
                        .contains("模拟考试记录")
                        .contains("错题本记录"))
                .allSatisfy(caveat -> assertThat(caveat)
                        .as("用户可见告警里不得出现 biz_ / sys_ 真实表名")
                        .doesNotContain("biz_")
                        .doesNotContain("sys_"));
    }

    @Test
    void factReaderExcludesFutureDatedTheoryRowsBeforeBuildingTheBundle() {
        LocalDateTime now = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactRows.TheoryPracticeRow current = new RoleAgentFactRows.TheoryPracticeRow(
                "同名学员", 1, 2, new BigDecimal("82"), 82,
                new BigDecimal("100"), 0, now.minusHours(1), now);
        RoleAgentFactRows.TheoryPracticeRow future = new RoleAgentFactRows.TheoryPracticeRow(
                "未来学员", 1, 9, new BigDecimal("95"), 95,
                new BigDecimal("100"), 0, now.plusDays(1), now);
        when(mapper.selectCoachTheoryPractice(any(), any(), any())).thenReturn(List.of(current, future));
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围");

        RoleAgentFactBundle result = reader.read("COACH_THEORY_STATS", scope,
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, false);

        assertThat(result.theoryPractice()).containsExactly(current);
    }

    /**
     * <strong>2026-09-19 线上 runs 292–299（驾校角色，0/12 成功）</strong>：
     * 「学员进度风险专家」只声明白名单 {@code SCHOOL_STUDENT_THEORY}，而它的提示词要求输出
     * 「练习人次 / 平均分 / 通过率 / 进度落后人群规模」——四个指标全是<em>校级</em>汇总。
     * 此前该工具的事实包里 {@code aggregates} 恒为空（run 298 的工具轨迹逐字可见
     * {@code "aggregates":[]}），校级汇总只存在于专家**从不调用**的 {@code SCHOOL_FACTS} 里，
     * 于是模型只能拿学员级理论行自己算（线上实测 88.86 / 57.14 / 64.3 / 32），
     * 而事实门禁按 {@code BigDecimal} 精确匹配，永远命不中服务端真值 88.31 / 57.69% / 6 / 26，
     * 报告必然降级。
     *
     * <p>本测试打在<em>读取器</em>这一层（而不是手工拼事实包的验证器层）：缺陷不在门禁会不会接受
     * 88.31（那是 {@code RoleAgentNarrativeVerifierTest#acceptsServerDerivedSchoolTheoryAggregates}
     * 已经证明的），而在这四行<strong>有没有被真的装进模型看得到的那个事实包</strong>。</p>
     */
    @Test
    void schoolStudentTheoryCarriesTheServerComputedSchoolTheoryAggregates() {
        RoleAgentFactRows.TheoryPracticeRow row = theoryRow();
        when(mapper.selectSchoolTheoryPractice(any(), any())).thenReturn(List.of(row));
        when(mapper.selectSchoolOperationsPulse(any(), any())).thenReturn(schoolPulseRows());
        AgentScope scope = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 21L, null, "本驾校教练与报名学员");

        RoleAgentFactBundle result = reader.read("SCHOOL_STUDENT_THEORY", scope,
                RoleAgentAnalysisType.OPERATIONS_PULSE, 365, false);

        assertThat(result.aggregates())
                .as("校级理论汇总必须随学员进度风险专家唯一会调用的工具一起返回")
                .extracting(RoleAgentFactRows.AggregateRow::category)
                .containsExactly("school_theory_practice_student_count",
                        "school_theory_practice_attempt_total",
                        "school_theory_average_score", "school_theory_pass_rate");
        assertThat(result.aggregates())
                .as("只借道这四行，其余聚合（报名/预约/考试/教练）不得混进该工具的视野")
                .extracting(RoleAgentFactRows.AggregateRow::category)
                .doesNotContain("enrollment_status", "coach_count");
        assertThat(result.theoryPractice()).containsExactly(row);
        verify(mapper).selectSchoolTheoryPractice(21L, LocalDateTime.of(2025, 8, 20, 8, 0));
        verify(mapper).selectSchoolOperationsPulse(21L, LocalDateTime.of(2025, 8, 20, 8, 0));
    }

    /**
     * 同一件事的<strong>模型可见性</strong>证据：图链路把角色工具的结果
     * {@code RoleAgentFactBundle} 直接序列化成文本交给模型
     * （{@code GraphToolCallbackFactory.dispatch} → {@code redact} = 序列化 + 脱敏，中间不再有别的投影）。
     * 因此这里按完全相同的两步构造"模型收到的那段文本"，并断言四个服务端数字逐字在里面。
     */
    @Test
    void schoolStudentTheoryPayloadHandsTheExactServerNumbersToTheModel() throws Exception {
        when(mapper.selectSchoolTheoryPractice(any(), any())).thenReturn(List.of(theoryRow()));
        when(mapper.selectSchoolOperationsPulse(any(), any())).thenReturn(schoolPulseRows());
        AgentScope scope = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 21L, null, "本驾校教练与报名学员");

        RoleAgentFactBundle result = reader.read("SCHOOL_STUDENT_THEORY", scope,
                RoleAgentAnalysisType.OPERATIONS_PULSE, 365, false);
        String modelVisible = RoleAgentSensitiveDataPolicy.redactModelText(
                new ObjectMapper().findAndRegisterModules().writeValueAsString(result));

        assertThat(modelVisible)
                .contains("school_theory_practice_student_count", "\"value\":\"ALL\",\"count\":6")
                .contains("school_theory_practice_attempt_total", "\"count\":26")
                .contains("school_theory_average_score", "88.31")
                .contains("school_theory_pass_rate", "57.69%");
        assertThat(modelVisible)
                .as("学员级行的 94.3333 不是校级平均分：模型必须能读到 88.31，而不是只能自己算")
                .contains("\"aggregates\":[{\"category\":\"school_theory_practice_student_count\"");
    }

    private static RoleAgentFactRows.TheoryPracticeRow theoryRow() {
        return new RoleAgentFactRows.TheoryPracticeRow(
                "花航玲", 1, 3, new BigDecimal("94.3333"), 93,
                new BigDecimal("66.6667"), 0, LocalDateTime.of(2026, 8, 19, 10, 0),
                LocalDateTime.of(2026, 8, 20, 8, 0));
    }

    /** {@code selectSchoolOperationsPulse} 的真实形状：无关聚合 + 四行校级理论汇总。 */
    private static List<RoleAgentFactRows.AggregateRow> schoolPulseRows() {
        LocalDateTime asOf = LocalDateTime.of(2026, 8, 20, 8, 0);
        return List.of(
                new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 6L, asOf),
                new RoleAgentFactRows.AggregateRow("coach_count", "all", 5L, asOf),
                new RoleAgentFactRows.AggregateRow(
                        "school_theory_practice_student_count", "ALL", 6L, asOf),
                new RoleAgentFactRows.AggregateRow(
                        "school_theory_practice_attempt_total", "ALL", 26L, asOf),
                new RoleAgentFactRows.AggregateRow("school_theory_average_score", "88.31", 26L, asOf),
                new RoleAgentFactRows.AggregateRow("school_theory_pass_rate", "57.69%", 26L, asOf));
    }

    @Test
    void stableInternalIdsRemainInFactRowsButAreNotSerializedForPublicOrModelUse() throws Exception {
        RoleAgentFactRows.TheoryPracticeRow row = new RoleAgentFactRows.TheoryPracticeRow(
                501L, "同名学员", 1, 2, new BigDecimal("82"), 82,
                new BigDecimal("100"), 0, null, LocalDateTime.of(2026, 8, 20, 8, 0));

        assertThat(row.studentId()).isEqualTo(501L);
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(row);

        assertThat(json).doesNotContain("studentId", "501");
    }
}
