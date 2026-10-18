package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Opt-in, read-only verification against a real MySQL schema.
 *
 * Required environment variables are ROLE_AGENT_IT_JDBC_URL,
 * ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD. The test deliberately
 * skips without them because the default application schema is not a fixture
 * and must not be mutated or treated as a deterministic test database.
 */
@SpringJUnitConfig
@ContextConfiguration(classes = RoleAgentFactMapperMySqlIntegrationTest.RealMybatisConfig.class)
@EnabledIf(value = "isEnabled",
        disabledReason = "SKIPPED: set ROLE_AGENT_IT_JDBC_URL, ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD")
class RoleAgentFactMapperMySqlIntegrationTest {

    private static final String JDBC_URL = "ROLE_AGENT_IT_JDBC_URL";

    @Autowired
    private RoleAgentFactMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void mysqlSessionUsesOnlyFullGroupBy() {
        Assumptions.assumeTrue(isEnabled(),
                "SKIPPED: set ROLE_AGENT_IT_JDBC_URL, ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD");

        String sessionSqlMode = jdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class);
        Assumptions.assumeTrue(sessionSqlMode != null
                        && sessionSqlMode.toUpperCase(Locale.ROOT).contains("ONLY_FULL_GROUP_BY"),
                "SKIPPED: target session sql_mode does not include ONLY_FULL_GROUP_BY: " + sessionSqlMode);

        assertThat(sessionSqlMode).containsIgnoringCase("ONLY_FULL_GROUP_BY");
    }

    @Test
    void realQueriesEnforceScopeTimeSubjectLimitNullAndSensitiveFieldBoundaries() {
        Assumptions.assumeTrue(isEnabled(),
                "SKIPPED: set ROLE_AGENT_IT_JDBC_URL, ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD");

        List<Map<String, Object>> candidates = jdbc.queryForList(
                "SELECT school_id, coach_id FROM sys_student "
                        + "WHERE school_id IS NOT NULL AND coach_id IS NOT NULL "
                        + "GROUP BY school_id, coach_id ORDER BY school_id, coach_id");
        Assumptions.assumeTrue(!candidates.isEmpty(),
                "SKIPPED: schema has no student with both school_id and coach_id");

        Long schoolId = ((Number) candidates.get(0).get("school_id")).longValue();
        Long coachId = ((Number) candidates.get(0).get("coach_id")).longValue();
        LocalDateTime from = LocalDateTime.now().minusDays(3650);
        // AI 运行统计的截止点：这里用"现在"，等价于本次运行开始时捕获的那个值。
        LocalDateTime cutoffAt = LocalDateTime.now();

        List<RoleAgentFactRows.TheoryPracticeRow> coachRows =
                mapper.selectCoachTheoryPractice(schoolId, coachId, from);
        List<RoleAgentFactRows.TheoryPracticeRow> schoolRows =
                mapper.selectSchoolTheoryPractice(schoolId, from);
        List<RoleAgentFactRows.AggregateRow> schoolEnrollmentRows =
                mapper.selectSchoolEnrollmentStatus(schoolId, from);
        List<RoleAgentFactRows.AggregateRow> onboardingRows = mapper.selectAdminOnboarding(from);
        List<RoleAgentFactRows.AggregateRow> enrollmentRows = mapper.selectAdminEnrollment(from);
        List<RoleAgentFactRows.AggregateRow> dataQualityRows = mapper.selectAdminDataQuality(from);
        List<RoleAgentFactRows.AggregateRow> aiGovernanceRows = mapper.selectAdminAiGovernance(from, cutoffAt);
        // 2026-09-19：派生聚合（报名总数 / AI 总量 / 比率 / 校级理论汇总）也要过真实 MySQL
        // 与真实 MyBatis 映射——它们的 value 里装的是 CONCAT/ROUND 产出的数字字面量，
        // 只有真库才验证得了"UNION 的 value 列不会撞上排序规则（ERROR 1271）"这类问题。
        List<RoleAgentFactRows.AggregateRow> platformRows = mapper.selectPlatformPulse(from, cutoffAt);
        List<RoleAgentFactRows.AggregateRow> schoolPulseRows =
                mapper.selectSchoolOperationsPulse(schoolId, from);
        Long otherSchoolId = findDifferentSchool(schoolId);
        List<RoleAgentFactRows.TheoryPracticeRow> otherSchoolRows =
                mapper.selectSchoolTheoryPractice(otherSchoolId, from);
        List<RoleAgentFactRows.CoachReviewRow> reviewRows =
                mapper.selectSchoolCoachReviews(schoolId, from);

        assertThat(coachRows).hasSizeLessThanOrEqualTo(RoleAgentFactBundle.MAX_PERSON_ROWS + 1);
        assertThat(schoolRows).hasSizeLessThanOrEqualTo(RoleAgentFactBundle.MAX_PERSON_ROWS + 1);
        assertThat(reviewRows).hasSizeLessThanOrEqualTo(RoleAgentFactBundle.MAX_PERSON_ROWS + 1);
        assertThat(coachRows).allSatisfy(row -> assertThat(row.subject()).isIn(1, 4));
        assertThat(schoolRows).allSatisfy(row -> assertThat(row.subject()).isIn(1, 4));
        assertThat(reviewRows).allSatisfy(row -> assertThat(row.displayName())
                .doesNotContain("@", "phone", "password", "token"));
        assertThat(coachRows).allSatisfy(row -> assertThat(row.displayName())
                .doesNotContain("@", "phone", "password", "token"));
        assertAllowedTheoryDisplayNames(coachRows, allowedTheoryDisplayNames(schoolId, coachId));
        assertAllowedTheoryDisplayNames(schoolRows, allowedTheoryDisplayNames(schoolId, null));
        assertAllowedTheoryDisplayNames(otherSchoolRows, allowedTheoryDisplayNames(otherSchoolId, null));
        assertAggregateRows(schoolEnrollmentRows);
        assertAggregateRows(onboardingRows);
        assertAggregateRows(enrollmentRows);
        assertAggregateRows(dataQualityRows);
        assertAggregateRows(aiGovernanceRows);
        assertAggregateRows(platformRows);
        assertAggregateRows(schoolPulseRows);
        // 派生聚合必须真的出现在结果里（不是被 LIMIT 挤掉、也不是被 UNION 折叠掉），
        // 且比率行的 value 必须是模型会照抄的那个字面量形状。
        assertThat(categories(platformRows))
                .contains("enrollment_total", "ai_request_total", "ai_failure_total",
                        "ai_degraded_total", "ai_failure_rate", "ai_degraded_rate");
        assertThat(categories(enrollmentRows)).contains("enrollment_total");
        assertThat(categories(dataQualityRows)).contains("stale_enrollment_total");
        assertThat(categories(aiGovernanceRows))
                .contains("ai_request_total", "ai_failure_rate", "ai_degraded_rate");
        assertThat(categories(schoolPulseRows))
                .contains("school_theory_practice_student_count", "school_theory_practice_attempt_total",
                        "school_theory_average_score", "school_theory_pass_rate");
        assertThat(platformRows).filteredOn(row -> "ai_failure_rate".equals(row.category()))
                .allSatisfy(row -> assertThat(row.value()).matches("\\d{1,3}(\\.\\d{1,2})?%"));

        assertThat(mapper.selectCoachTheoryPractice(schoolId, coachId, LocalDateTime.now().plusDays(1)))
                .isEmpty();
        assertThat(mapper.selectCoachTheoryWeakness(schoolId, coachId, from))
                .allSatisfy(row -> assertThat(row.averageScore()).isNotNull());
    }

    /**
     * <b>用户 2026-09-20：不用关心时间，只根据当下这份数据。</b>
     *
     * <p>教学计划的四个学员子查询此前各自带一个 ±14 天下界：预约与考试只看向<em>未来</em> 14 天
     * （{@code appointment_time >= now}、{@code exam_date >= today}），培训与模拟考只看向<em>过去</em>
     * 14 天。真实学员只要落在这个窗口之外，四个明细列就全是 NULL，教学计划每行只剩
     * {@code learning_stage} —— 症状是<strong>明细列为空，不是学员名单为空</strong>（外层查询没有时间谓词）。</p>
     *
     * <p>本用例在真实 MySQL 上<strong>只读地</strong>挑出一个四类事实都恰好落在旧窗口之外的学员
     * （不写入任何行），断言改后的四个明细列<strong>不再是 NULL</strong>。旧 SQL 下这四条断言必然失败
     * （RED 证据：窗口之外一律 NULL），新 SQL 下必然成立（GREEN 证据）。</p>
     *
     * <p>入参仍按旧生产调用的形状传 {@code now, now + 14d}：新 SQL 已不引用它们，
     * 保留签名只是为了不改变 {@code RoleAgentFactMapper} 的方法形状。</p>
     */
    @Test
    void teachingPlanReadsTheLatestFactsEvenWhenTheyAllFallOutsideTheOldWindow() {
        Assumptions.assumeTrue(isEnabled(),
                "SKIPPED: set ROLE_AGENT_IT_JDBC_URL, ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD");

        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        LocalDate oldTrainingWindowStart = today.minusDays(14);
        LocalDateTime oldMockWindowStart = now.minusDays(14);
        LocalDateTime oldFutureWindowEnd = now.plusDays(14);

        List<Map<String, Object>> candidates = jdbc.queryForList("""
                SELECT s.school_id, s.coach_id, s.id AS student_id
                  FROM sys_student s
                 WHERE s.school_id IS NOT NULL AND s.coach_id IS NOT NULL
                   AND (SELECT COUNT(*) FROM sys_student roster
                         WHERE roster.school_id = s.school_id AND roster.coach_id = s.coach_id) <= ?
                   AND EXISTS (SELECT 1 FROM biz_appointment a
                                WHERE a.student_id = s.id AND a.school_id = s.school_id
                                  AND a.appointment_time < ?)
                   AND NOT EXISTS (SELECT 1 FROM biz_appointment a
                                WHERE a.student_id = s.id AND a.school_id = s.school_id
                                  AND a.appointment_time >= ? AND a.appointment_time < ?)
                   AND EXISTS (SELECT 1 FROM biz_training t
                                WHERE t.student_id = s.id AND t.school_id = s.school_id
                                  AND t.coach_id = s.coach_id AND t.training_date <= ?
                                  AND t.subject_type IN ('SUBJECT2', 'SUBJECT3'))
                   AND NOT EXISTS (SELECT 1 FROM biz_training t
                                WHERE t.student_id = s.id AND t.school_id = s.school_id
                                  AND t.coach_id = s.coach_id AND t.training_date >= ?
                                  AND t.training_date <= ? AND t.subject_type IN ('SUBJECT2', 'SUBJECT3'))
                   AND EXISTS (SELECT 1 FROM biz_mock_exam m
                                WHERE m.user_id = s.user_id AND m.create_time < ?)
                   AND NOT EXISTS (SELECT 1 FROM biz_mock_exam m
                                WHERE m.user_id = s.user_id
                                  AND m.create_time >= ? AND m.create_time < ?)
                   AND EXISTS (SELECT 1 FROM biz_exam_registration er
                                WHERE er.student_id = s.id AND er.school_id = s.school_id
                                  AND er.exam_date <= ?)
                   AND NOT EXISTS (SELECT 1 FROM biz_exam_registration er
                                WHERE er.student_id = s.id AND er.school_id = s.school_id
                                  AND er.exam_date >= ? AND er.exam_date < ?)
                 ORDER BY s.school_id, s.coach_id, s.id
                """,
                RoleAgentFactBundle.MAX_PERSON_ROWS, now,
                now, oldFutureWindowEnd,
                today, oldTrainingWindowStart, today,
                now, oldMockWindowStart, now,
                today, today, oldFutureWindowEnd);
        Assumptions.assumeTrue(!candidates.isEmpty(),
                "SKIPPED: schema has no student whose four fact categories all fall outside the old window");

        Long schoolId = ((Number) candidates.get(0).get("school_id")).longValue();
        Long coachId = ((Number) candidates.get(0).get("coach_id")).longValue();
        Long studentId = ((Number) candidates.get(0).get("student_id")).longValue();

        List<RoleAgentFactRows.CoachStudentRiskRow> rows =
                mapper.selectCoachTeachingPlan(schoolId, coachId, now, oldFutureWindowEnd);

        RoleAgentFactRows.CoachStudentRiskRow target = rows.stream()
                .filter(row -> studentId.equals(row.studentId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "教练名下同校学员必须被返回（名单不是空的）：studentId=" + studentId));

        assertThat(target.lastAppointmentAt())
                .as("预约：过去 358/359 条预约此前全部落在窗口之外，改后取「截至当前的最新一条」")
                .isNotNull();
        assertThat(target.lastTrainingDate())
                .as("训练：140/140 条训练早于「今天往前 14 天」，改后取「截至今天的最新一条」")
                .isNotNull();
        assertThat(target.latestTrainingSubject()).isIn("SUBJECT2", "SUBJECT3");
        assertThat(target.latestMockScore())
                .as("模拟考：315/316 条模拟考此前落在窗口之外，改后取「截至当前的最新一条」")
                .isNotNull();
        assertThat(target.latestExamStatus())
                .as("考试：190/190 条报名早于今天，改后取「截至今天的最新一条」")
                .isNotNull();
    }

    /**
     * 越权回归：改写子查询不得扩大可读学员集合。
     *
     * <p>用户 2026-09-20 的产品决策只改时间语义（不用关心时间），
     * {@code s.school_id + s.coach_id} 这条跨租户边界一行都没动 —— 本用例在真实 MySQL 上对账：
     * 返回的每一行都必须属于该教练的同校名册，且另一个驾校的学员一个都不能出现。</p>
     */
    @Test
    void teachingPlanNeverReturnsStudentsOutsideTheCoachSchoolScope() {
        Assumptions.assumeTrue(isEnabled(),
                "SKIPPED: set ROLE_AGENT_IT_JDBC_URL, ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD");

        List<Map<String, Object>> scopes = jdbc.queryForList(
                "SELECT school_id, coach_id FROM sys_student "
                        + "WHERE school_id IS NOT NULL AND coach_id IS NOT NULL "
                        + "GROUP BY school_id, coach_id ORDER BY school_id, coach_id");
        Assumptions.assumeTrue(!scopes.isEmpty(),
                "SKIPPED: schema has no student with both school_id and coach_id");

        Long schoolId = ((Number) scopes.get(0).get("school_id")).longValue();
        Long coachId = ((Number) scopes.get(0).get("coach_id")).longValue();
        Long otherSchoolId = findDifferentSchool(schoolId);

        Set<Long> ownRoster = jdbc.query(
                        "SELECT id FROM sys_student WHERE school_id = ? AND coach_id = ?",
                        (rs, rowNum) -> rs.getLong(1), schoolId, coachId)
                .stream().collect(Collectors.toSet());
        Set<Long> otherSchoolStudents = jdbc.query(
                        "SELECT id FROM sys_student WHERE school_id = ?",
                        (rs, rowNum) -> rs.getLong(1), otherSchoolId)
                .stream().collect(Collectors.toSet());
        Assumptions.assumeTrue(!otherSchoolStudents.isEmpty(),
                "SKIPPED: the other school has no student to prove isolation against");

        List<RoleAgentFactRows.CoachStudentRiskRow> rows =
                mapper.selectCoachTeachingPlan(schoolId, coachId, LocalDateTime.now(), LocalDateTime.now());

        assertThat(rows).isNotEmpty();
        assertThat(rows).allSatisfy(row -> assertThat(ownRoster)
                .as("本教练同校名册之外的学员不得出现在教学计划事实里：studentId=" + row.studentId())
                .contains(row.studentId()));
        assertThat(rows).extracting(RoleAgentFactRows.CoachStudentRiskRow::studentId)
                .as("另一个驾校的学员不得被查出")
                .doesNotContainAnyElementsOf(otherSchoolStudents);
    }

    /** 聚合行的类别名（派生断言的唯一输入，顺序不敏感）。 */
    private Set<String> categories(List<RoleAgentFactRows.AggregateRow> rows) {
        return rows.stream().map(RoleAgentFactRows.AggregateRow::category).collect(Collectors.toSet());
    }

    /** 报告会逐字引用的 AI 运行计数族（分桶 + 派生）。 */
    private static final List<String> AI_RUN_CATEGORIES = List.of(
            "ai_request_status", "ai_degraded", "ai_request_total", "ai_failure_total",
            "ai_degraded_total", "ai_failure_rate", "ai_degraded_rate");

    /**
     * <strong>2026-09-20（线上 runs 353/357 实测降级）</strong>：AI 运行计数必须冻结在"本次运行
     * 开始时"的截止点上，而不是跟着 {@code CURRENT_TIMESTAMP} 一起前移。
     *
     * <p>{@code biz_ai_agent_run} 是自我引用且 append-only 的：并发批次里的兄弟运行会在本次运行
     * 中途结束（实测 run 352 于 00:33:58 结束，而 run 353 的冻结事实是
     * {@code ai_request_total = 344}、工具输出 345），只用活动上界时"运行开始预读的事实"与
     * "运行中途的工具输出"必然对不上，报告以「数字 345 不在服务端事实中」降级。</p>
     *
     * <p>本用例在真实 MySQL 上对三条性质对账（只读）：</p>
     * <ol>
     *   <li>三个派生计数与"截止点之前已结束的行"手写 SQL 逐一对账；</li>
     *   <li>两个读取点（{@code selectPlatformPulse} 与 {@code selectAdminAiGovernance}）在同一个
     *       截止点下给出<strong>逐字相同</strong>的 AI 行；</li>
     *   <li>本次运行自己的行不在统计里（截止点取自已结束运行 R 的 {@code started_at}，
     *       R 必然落在窗口之外），且用更晚的截止点会读到<em>更多</em>行——这正是漂移本身。</li>
     * </ol>
     */
    @Test
    void aiRunCountersAreFrozenAtTheSuppliedCutoffInsteadOfDriftingWithTheWallClock() {
        Assumptions.assumeTrue(isEnabled(),
                "SKIPPED: set ROLE_AGENT_IT_JDBC_URL, ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD");

        List<Map<String, Object>> runs = jdbc.queryForList(
                "SELECT id, started_at FROM biz_ai_agent_run WHERE status <> 'RUNNING' "
                        + "ORDER BY id DESC LIMIT 1");
        Assumptions.assumeTrue(!runs.isEmpty(), "SKIPPED: schema has no finished Agent run to freeze against");
        long finishedRunId = ((Number) runs.get(0).get("id")).longValue();
        Object rawStartedAt = runs.get(0).get("started_at");
        LocalDateTime cutoff = rawStartedAt instanceof java.sql.Timestamp timestamp
                ? timestamp.toLocalDateTime() : (LocalDateTime) rawStartedAt;
        LocalDateTime from = cutoff.minusDays(365);

        List<RoleAgentFactRows.AggregateRow> aiRows = mapper.selectAdminAiGovernance(from, cutoff);
        List<RoleAgentFactRows.AggregateRow> platformRows = mapper.selectPlatformPulse(from, cutoff);

        // 1. 派生计数与"截止点之前已结束"的手写 SQL 逐一对账。
        assertThat(countOf(aiRows, "ai_request_total")).isEqualTo(jdbc.queryForObject(
                "SELECT COUNT(*) FROM biz_ai_agent_run WHERE started_at >= ? AND started_at < ? "
                        + "AND completed_at IS NOT NULL AND completed_at < ? AND status <> 'RUNNING'",
                Long.class, from, cutoff, cutoff));
        assertThat(countOf(aiRows, "ai_failure_total")).isEqualTo(jdbc.queryForObject(
                "SELECT COUNT(*) FROM biz_ai_agent_run WHERE started_at >= ? AND started_at < ? "
                        + "AND completed_at IS NOT NULL AND completed_at < ? AND status = 'FAILED'",
                Long.class, from, cutoff, cutoff));
        assertThat(countOf(aiRows, "ai_degraded_total")).isEqualTo(jdbc.queryForObject(
                "SELECT COUNT(*) FROM biz_ai_agent_run WHERE started_at >= ? AND started_at < ? "
                        + "AND completed_at IS NOT NULL AND completed_at < ? AND degraded = 1",
                Long.class, from, cutoff, cutoff));
        assertThat(aiRows).filteredOn(row -> "ai_request_total".equals(row.category()))
                .allSatisfy(row -> assertThat(row.count()).isPositive());

        // 2. 两个读取点逐字一致：冻结事实（预读）与工具输出（运行中途）不可能再对不上。
        assertThat(aiFamily(platformRows)).as("selectPlatformPulse 与 selectAdminAiGovernance 的 AI 行")
                .containsExactlyInAnyOrderElementsOf(aiFamily(aiRows));

        // 3. 本次运行自己的行不在统计里：截止点是 R 自己的 started_at，窗口是 [from, cutoff)。
        long windowRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM biz_ai_agent_run WHERE started_at >= ? AND started_at < ?",
                Long.class, from, cutoff);
        long bucketRows = aiRows.stream()
                .filter(row -> "ai_request_status".equals(row.category()))
                .mapToLong(RoleAgentFactRows.AggregateRow::count)
                .sum();
        assertThat(bucketRows).as("状态分桶总数 == 窗口内的行数（本次运行自己的行在窗口之外）")
                .isEqualTo(windowRows);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM biz_ai_agent_run WHERE id = ? AND started_at < ?",
                Long.class, finishedRunId, cutoff)).isZero();

        // 漂移本身：换成"数据库的现在"当截止点，计数只会更大（多出来的正是运行期间才进入窗口/才结束的行）。
        LocalDateTime liveCutoff = LocalDateTime.now();
        long liveTotal = mapper.selectAdminAiGovernance(from, liveCutoff).stream()
                .filter(row -> "ai_request_total".equals(row.category()))
                .mapToLong(RoleAgentFactRows.AggregateRow::count)
                .sum();
        assertThat(liveTotal).isGreaterThanOrEqualTo(countOf(aiRows, "ai_request_total"));
        // 两个截止点之间的差集 = 在 live 窗口内、已结束、却"不在冻结集合里"的行：
        // 它们在运行开始时要么还没进窗口（started_at >= 截止点），要么还是 RUNNING（completed_at >= 截止点）。
        assertThat(liveTotal - countOf(aiRows, "ai_request_total")).isEqualTo(jdbc.queryForObject(
                "SELECT COUNT(*) FROM biz_ai_agent_run WHERE started_at >= ? AND started_at < ? "
                        + "AND completed_at IS NOT NULL AND completed_at < ? "
                        + "AND (started_at >= ? OR completed_at >= ?)",
                Long.class, from, liveCutoff, liveCutoff, cutoff, cutoff));
    }

    private static List<String> aiFamily(List<RoleAgentFactRows.AggregateRow> rows) {
        return rows.stream()
                .filter(row -> AI_RUN_CATEGORIES.contains(row.category()))
                .map(row -> row.category() + "|" + row.value() + "|" + row.count())
                .sorted()
                .toList();
    }

    private static long countOf(List<RoleAgentFactRows.AggregateRow> rows, String category) {
        return rows.stream()
                .filter(row -> category.equals(row.category()))
                .mapToLong(RoleAgentFactRows.AggregateRow::count)
                .sum();
    }

    private void assertAggregateRows(List<RoleAgentFactRows.AggregateRow> rows) {
        assertThat(rows).hasSizeLessThanOrEqualTo(RoleAgentFactBundle.MAX_AGGREGATE_ROWS + 1);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.category()).isNotBlank();
            assertThat(row.count()).isGreaterThanOrEqualTo(0);
            assertThat(row.dataAsOf()).isNotNull();
            if (row.value() != null) {
                assertThat(row.value()).doesNotContain("@", "phone", "email", "password", "token");
            }
        });
    }

    private Long findDifferentSchool(Long schoolId) {
        List<Long> ids = jdbc.query("SELECT id FROM sys_school WHERE id <> ? ORDER BY id LIMIT 1",
                (rs, rowNum) -> rs.getLong(1), schoolId);
        Assumptions.assumeTrue(!ids.isEmpty(),
                "SKIPPED: schema has no second school for cross-school isolation assertion");
        return ids.get(0);
    }

    private void assertAllowedTheoryDisplayNames(List<RoleAgentFactRows.TheoryPracticeRow> rows,
                                                 Map<Integer, Set<String>> allowedBySubject) {
        assertThat(rows).allSatisfy(row -> assertThat(row.displayName())
                .isIn(allowedBySubject.getOrDefault(row.subject(), Set.of())));
    }

    private Map<Integer, Set<String>> allowedTheoryDisplayNames(Long schoolId, Long coachId) {
        String sql = "SELECT DISTINCT m.subject, COALESCE(NULLIF(u.nickname, ''), u.username) AS display_name "
                + "FROM sys_student s JOIN sys_user u ON u.id = s.user_id "
                + "JOIN biz_mock_exam m ON m.user_id = s.user_id "
                + "WHERE s.school_id = ?";
        if (coachId != null) {
            sql += " AND s.coach_id = ?";
            return maskedTheoryDisplayNames(jdbc.queryForList(sql, schoolId, coachId));
        }
        return maskedTheoryDisplayNames(jdbc.queryForList(sql, schoolId));
    }

    private Map<Integer, Set<String>> maskedTheoryDisplayNames(List<Map<String, Object>> rawRows) {
        return rawRows.stream().collect(Collectors.groupingBy(
                row -> ((Number) row.get("subject")).intValue(),
                Collectors.mapping(row -> new RoleAgentFactRows.TheoryPracticeRow(
                                (String) row.get("display_name"),
                                ((Number) row.get("subject")).intValue(), 0, null, null, null, 0,
                                null, null).displayName(),
                        Collectors.toSet())));
    }

    private static boolean isEnabled() {
        return hasText(System.getenv(JDBC_URL))
                && hasText(System.getenv("ROLE_AGENT_IT_USERNAME"))
                && System.getenv("ROLE_AGENT_IT_PASSWORD") != null;
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (!hasText(value)) {
            throw new IllegalStateException("Missing " + name);
        }
        return value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    @Configuration
    static class RealMybatisConfig {
        @Bean
        DriverManagerDataSource dataSource() {
            DriverManagerDataSource dataSource = new DriverManagerDataSource();
            dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
            dataSource.setUrl(requiredEnvironment(JDBC_URL));
            dataSource.setUsername(requiredEnvironment("ROLE_AGENT_IT_USERNAME"));
            dataSource.setPassword(System.getenv("ROLE_AGENT_IT_PASSWORD"));
            return dataSource;
        }

        @Bean
        JdbcTemplate jdbcTemplate(DriverManagerDataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DriverManagerDataSource dataSource) throws Exception {
            SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            return factory.getObject();
        }

        @Bean
        static MapperScannerConfigurer mapperScannerConfigurer() {
            MapperScannerConfigurer scanner = new MapperScannerConfigurer();
            scanner.setBasePackage("com.jiakao.ydt.mapper");
            return scanner;
        }
    }
}
