package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RoleAgentScopeSqlContractTest {

    @Test
    void allFactQueriesUseExplicitSafeProjectionsAndBoundedResults() {
        List<Method> methods = List.of(RoleAgentFactMapper.class.getDeclaredMethods());

        assertThat(methods).hasSize(18);
        for (Method method : methods) {
            Select select = method.getAnnotation(Select.class);
            assertThat(select).as(method.getName()).isNotNull();
            String sql = String.join(" ", select.value()).toLowerCase();
            assertThat(sql).doesNotContain("select *", "contact_phone", "contact_email", "id_card", "password");
        }
    }

    @Test
    void personQueriesBindTheirRequiredScopeAndAdminQueriesStayAggregateOnly() throws Exception {
        String coachRisk = sql("selectCoachStudentRisk").toLowerCase();
        assertThat(coachRisk).contains("s.school_id = #{schoolid}", "s.coach_id = #{coachid}",
                "limit " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1));

        String schoolRisk = sql("selectSchoolStudentProgressRisk").toLowerCase();
        assertThat(schoolRisk).contains("s.school_id = #{schoolid}",
                        "limit " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1))
                .doesNotContain("#{coachid}");

        for (String method : List.of("selectPlatformPulse", "selectDataQuality", "selectAiGovernance")) {
            String sql = sql(method).toLowerCase();
            assertThat(sql).doesNotContain("join sys_user", "displayname", "nickname", "username");
        }
    }

    /**
     * <b>用户 2026-09-20：不用关心时间，只根据当下这份数据。</b>
     *
     * <p>本用例的前身 {@code planningAndLatestFieldsUseBoundedWindowAndChronologicalTieBreaks}
     * 锁定的是教学计划的半开规划窗口 ({@code a.appointment_time >= #{from}} 且
     * {@code < #{until}})。产品决策改变后，预约事实改为「<em>截至当前的最新一条</em>」：
     * 去掉下界，只保留显式上界 {@code a.appointment_time < CURRENT_TIMESTAMP}。</p>
     */
    @Test
    void planningAndLatestFieldsUseBoundedReadsAndChronologicalTieBreaks() throws Exception {
        String plan = sql("selectCoachTeachingPlan").toLowerCase();
        assertThat(plan)
                // 用户 2026-09-20：不用关心时间，只根据当下这份数据。
                .contains("a.appointment_time < current_timestamp")
                .doesNotContain("a.appointment_time >= #{from}", "a.appointment_time < #{until}");

        String risk = sql("selectCoachStudentRisk").toLowerCase();
        assertThat(risk).contains("order by m.create_time desc, m.id desc", "order by er.exam_date desc, er.id desc")
                .doesNotContain("max(m.score)", "max(er.status)");
    }

    /**
     * <b>用户 2026-09-20：不用关心时间，只根据当下这份数据。</b>
     *
     * <p>训练科目此前取的是「{@code DATE(#{from})} 往前 14 天」这一窗口内的最新一条
     * （下界 {@code t.training_date >= DATE_SUB(DATE(#{from}), INTERVAL 14 DAY)}）；
     * 现在取「截至今天的最新一条」：下界被去掉，显式上界 {@code t.training_date <= CURRENT_DATE} 保留。
     * 归属与科目过滤（{@code t.coach_id = #{coachid}}、{@code subject_type IN (...)}）不变 ——
     * 它们决定「取哪条训练记录」，不是时间窗。</p>
     */
    @Test
    void teachingPlanProjectsTheScopedChronologicalLatestTrainingSubject() throws Exception {
        assertThat(RoleAgentFactRows.CoachStudentRiskRow.class.getRecordComponents())
                .extracting(component -> component.getName())
                .contains("latestTrainingSubject");

        String plan = sql("selectCoachTeachingPlan").toLowerCase();
        assertThat(plan)
                .contains("select t.training_date", "select t.subject_type",
                        "t.school_id = #{schoolid}", "t.coach_id = #{coachid}",
                        // 用户 2026-09-20：不用关心时间，只根据当下这份数据。
                        "t.training_date <= current_date",
                        "t.subject_type in ('subject2', 'subject3')",
                        "order by t.training_date desc, t.id desc limit 1")
                .doesNotContain("max(t.subject_type)",
                        "t.training_date >= date(#{from})",
                        "t.training_date >= date_sub(date(#{from}), interval 14 day)");
        assertThat(occurrences(plan, "order by t.training_date desc, t.id desc limit 1")).isEqualTo(2);
        assertThat(occurrences(plan, "t.training_date <= current_date")).isEqualTo(2);

        for (String method : List.of("selectCoachStudentRisk", "selectCoachExamReadiness",
                "selectSchoolStudentProgressRisk")) {
            assertThat(sql(method).toLowerCase()).contains("null as latesttrainingsubject");
        }
    }

    @Test
    void aggregateQueriesCoverRequiredCategoriesWithoutPersonalJoins() throws Exception {
        String operations = sql("selectSchoolOperationsPulse").toLowerCase();
        assertThat(operations).contains("training_subject", "appointment_status", "exam_status");
        String platform = sql("selectPlatformPulse").toLowerCase();
        assertThat(platform).contains("user_count", "training_subject", "question_count");
        String governance = sql("selectAiGovernance").toLowerCase();
        assertThat(governance).contains("rag_index_status", "ai_degraded", "ai_request_status");
    }

    @Test
    void newFactQueriesBindCoachAndSchoolScopesAndKeepAdminQueriesAggregateOnly() throws Exception {
        for (String method : List.of("selectCoachTheoryPractice", "selectCoachTheoryWeakness")) {
            String sql = sql(method).toLowerCase();
            assertThat(sql).contains("s.school_id = #{schoolid}", "s.coach_id = #{coachid}", "m.subject in (1, 4)")
                    .contains("limit " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1));
        }
        for (String method : List.of("selectSchoolTheoryPractice", "selectSchoolCoachReviews",
                "selectSchoolEnrollmentStatus")) {
            assertThat(sql(method).toLowerCase()).contains("school_id = #{schoolid}");
        }
        for (String method : List.of("selectAdminOnboarding", "selectAdminEnrollment",
                "selectAdminDataQuality", "selectAdminAiGovernance")) {
            String sql = sql(method).toLowerCase();
            assertThat(sql).doesNotContain("displayname", "nickname", "username", "phone", "email", "applicant")
                    .contains("count(");
        }
    }

    @Test
    void personProjectionsCarryStableInternalKeysWithoutChangingPublicFields() throws Exception {
        for (String method : List.of("selectCoachStudentRisk", "selectCoachTeachingPlan",
                "selectCoachExamReadiness", "selectSchoolStudentProgressRisk",
                "selectCoachTheoryPractice", "selectCoachTheoryWeakness", "selectSchoolTheoryPractice")) {
            assertThat(sql(method).replaceAll("\\s+", " ").toLowerCase()).as(method)
                    .contains("select s.id as studentid");
        }
        for (String method : List.of("selectSchoolCoachLoad", "selectSchoolCoachReviews")) {
            assertThat(sql(method).replaceAll("\\s+", " ").toLowerCase()).as(method)
                    .contains("select c.id as coachid");
        }
        assertThat(RoleAgentFactRows.TheoryPracticeRow.class.getRecordComponents())
                .extracting(component -> component.getName())
                .contains("studentId");
        assertThat(RoleAgentFactRows.CoachReviewRow.class.getRecordComponents())
                .extracting(component -> component.getName())
                .contains("coachId");
    }

    @Test
    void adminOnboardingUsesColumnsThatExistOnCoachAndStudentTables() throws Exception {
        String onboarding = sql("selectAdminOnboarding").toLowerCase();

        assertThat(onboarding)
                .contains("from sys_school", "from sys_coach", "from sys_student")
                .doesNotContain("from sys_coach group by status", "from sys_student group by status")
                .contains("case when school_id is null");
    }

    @Test
    void adminOnboardingUsesTheRequestedCreateTimeWindowForEveryOnboardingTable() throws Exception {
        String onboarding = sql("selectAdminOnboarding")
                .replaceAll("\\s+", " ")
                .toLowerCase();

        assertThat(onboarding)
                .contains("from sys_school where create_time >= #{from}",
                        "from sys_coach where create_time >= #{from}",
                        "from sys_student where create_time >= #{from}");
        assertThat(occurrences(onboarding, "create_time >= #{from}")).isEqualTo(3);
    }

    @Test
    void adminOnboardingGroupsByTheExactProjectedStateExpression() throws Exception {
        String onboarding = sql("selectAdminOnboarding")
                .replaceAll("\\s+", " ")
                .toLowerCase();
        String stateExpression = "case when school_id is null then 'pending' else 'active' end";

        assertThat(onboarding)
                .contains(stateExpression + " as value")
                .contains("from sys_coach where create_time >= #{from} and create_time < current_timestamp group by " + stateExpression)
                .contains("from sys_student where create_time >= #{from} and create_time < current_timestamp group by " + stateExpression)
                .doesNotContain("group by school_id is null");
        assertThat(occurrences(onboarding, "group by " + stateExpression)).isEqualTo(2);
    }

    @Test
    void schoolCoachReviewsSeparateOverallAndRecentWindows() throws Exception {
        String reviews = sql("selectSchoolCoachReviews")
                .replaceAll("\\s+", " ")
                .toLowerCase();
        String overallWindow = "r.create_time >= #{from}";
        String recentWindow = "r.create_time >= greatest(#{from}, current_timestamp - interval 30 day)";

        assertThat(reviews)
                .contains("left join biz_review r", "count(r.id) as reviewcount",
                        "avg(r.coach_stars) as averagecoachstars",
                        "avg(case when " + recentWindow + " then r.coach_stars end) as recentaveragecoachstars",
                        "limit " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1))
                .doesNotContain("avg(case when r.create_time >= #{from} then");
        assertThat(occurrences(reviews, overallWindow)).isEqualTo(1);
        assertThat(occurrences(reviews, recentWindow)).isEqualTo(1);
    }

    @Test
    void schoolCoachLoadSeparatesFutureAppointmentsFromHistoricalTrainingWindow() throws Exception {
        String load = sql("selectSchoolCoachLoad")
                .replaceAll("\\s+", " ")
                .toLowerCase();

        assertThat(load)
                .contains("a.appointment_time >= current_timestamp")
                .contains("t.training_date >= date(#{from})")
                .contains("t.training_date <= current_date");
    }

    @Test
    void dataQualityStaleRecordsStillCarryAnExplicitDatabaseNowUpperBound() throws Exception {
        String quality = sql("selectDataQuality")
                .replaceAll("\\s+", " ")
                .toLowerCase();

        assertThat(quality).contains(
                "from biz_enrollment where create_time < #{from} and create_time < current_timestamp");
    }

    @Test
    void adminDataQualityStaleRecordsStillCarryAnExplicitDatabaseNowUpperBound() throws Exception {
        String quality = sql("selectAdminDataQuality")
                .replaceAll("\\s+", " ")
                .toLowerCase();

        assertThat(quality).contains(
                "from biz_enrollment where create_time < #{from} and create_time < current_timestamp");
    }

    @Test
    void theoryQueriesUseTheCentralizedThresholdAndPersonRowLimit() throws Exception {
        String weakness = sql("selectCoachTheoryWeakness").toLowerCase();
        String threshold = String.valueOf(RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD);

        assertThat(weakness)
                .contains("having avg(m.score) < " + threshold)
                .contains("left join (", "wrong_question_count", "group by wb.user_id, wq.subject")
                .doesNotContain("where wb.user_id = s.user_id and wq.subject = m.subject")
                .contains("limit " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1));
        for (String method : List.of("selectCoachTheoryPractice", "selectCoachTheoryWeakness",
                "selectSchoolTheoryPractice")) {
            assertThat(sql(method).toLowerCase())
                    .contains("limit " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1))
                    .contains("m.subject in (1, 4)");
        }
    }

    @Test
    void everyFactQueryFetchesOneExtraRowForReaderLimitCaveats() throws Exception {
        for (String method : List.of("selectCoachStudentRisk", "selectCoachTeachingPlan",
                "selectCoachExamReadiness", "selectSchoolCoachLoad", "selectSchoolStudentProgressRisk",
                "selectCoachTheoryPractice", "selectCoachTheoryWeakness", "selectSchoolTheoryPractice",
                "selectSchoolCoachReviews")) {
            assertThat(sql(method).toLowerCase())
                    .contains("limit " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1));
        }
        // 驾校运营脉搏在"多取一行"之外还多取**派生计数**（教练总数 / 在岗带教数 / 零负载数）
        // 与**校级理论汇总**（覆盖学员数 / 练习次数 / 平均分 / 通过率）：
        // 它们由事实行派生、是驾校报告最常引用的数字，必须与原始聚合行一起返回
        //（否则模型只能自己算，而事实门禁不认"算出来的数"——线上 runs 171/183/277/281 都是这样降级的）。
        assertThat(sql("selectSchoolOperationsPulse").toLowerCase())
                .contains("limit " + (RoleAgentFactBundle.MAX_AGGREGATE_ROWS + 1 + 3 + 4))
                .contains("coach_count", "coach_with_students", "coach_without_students",
                        "school_theory_practice_student_count", "school_theory_practice_attempt_total",
                        "school_theory_average_score", "school_theory_pass_rate");
        // 数据质量同理多取一行：{@code stale_enrollment} 的**总数**（各状态之和），
        // 平台治理报告引用的正是这个派生总数（线上 run 193 的「80条报名记录滞留」）。
        assertThat(sql("selectDataQuality").toLowerCase())
                .contains("limit " + (RoleAgentFactBundle.MAX_AGGREGATE_ROWS + 1 + 1))
                .contains("stale_enrollment_total");
        // 2026-09-19：管理员侧的三条派生聚合此前只加在**旧查询**上（selectDataQuality），
        // 而 PLATFORM_PULSE 真正读的是 selectAdminDataQuality / selectAdminEnrollment —— 于是
        // 「共处理80人」（报名总数）与 AI 总量/比率在报告里仍然是模型自己算出来的数字
        //（线上 runs 279/283 分别以「数字 100」「数字 80」降级）。
        assertThat(sql("selectAdminDataQuality").toLowerCase())
                .contains("limit " + (RoleAgentFactBundle.MAX_AGGREGATE_ROWS + 1 + 1))
                .contains("stale_enrollment_total");
        assertThat(sql("selectAdminEnrollment").toLowerCase())
                // 2026-09-19（线上 runs 305/325）：报名侧从 1 行派生事实（enrollment_total）
                // 增至 3 行（总数 + 审批通过率 + 未通过占比），因此 LIMIT 由
                // MAX_AGGREGATE_ROWS + 1 + 1 改为 + 3 —— 主动改这里，而不是让它把新行挤掉。
                .contains("limit " + (RoleAgentFactBundle.MAX_AGGREGATE_ROWS + 1 + 3))
                .contains("enrollment_total", "enrollment_approval_rate",
                        "enrollment_non_approved_rate");
        assertThat(sql("selectPlatformPulse").toLowerCase())
                // 2026-09-19（本次线上验证 runs 327/329）：平台总览的报名派生事实再增 3 行
                // （未通过总数 / 待审占比 / 驳回占比），LIMIT 由 +11 改为 +14 —— 同样主动改这里，
                // 而不是让它把新行挤掉。
                .contains("limit " + (RoleAgentFactBundle.MAX_AGGREGATE_ROWS + 1 + 14))
                .contains("enrollment_total",
                        "enrollment_approval_rate", "enrollment_non_approved_rate",
                        "enrollment_non_approved_total",
                        "enrollment_pending_rate", "enrollment_rejected_rate",
                        // 平台治理报告必须能引用「AI 治理检查」的观察（作者卡的系统提示词逐字要求），
                        // 因此 AI 状态分桶也必须进入平台总览的事实集，否则
                        // 「RAG索引状态为SUCCEEDED」会以「状态词 succeeded 未被服务端事实支持」降级
                        //（run 293 实测）。
                        "rag_index_status", "ai_request_status", "ai_degraded",
                        "ai_request_total", "ai_failure_total",
                        "ai_degraded_total", "ai_failure_rate", "ai_degraded_rate");
        assertThat(sql("selectAdminAiGovernance").toLowerCase())
                .contains("limit " + (RoleAgentFactBundle.MAX_AGGREGATE_ROWS + 1 + 5))
                .contains("ai_request_total", "ai_failure_total", "ai_degraded_total",
                        "ai_failure_rate", "ai_degraded_rate");
        for (String method : List.of("selectAiGovernance",
                "selectSchoolEnrollmentStatus", "selectAdminOnboarding")) {
            assertThat(sql(method).toLowerCase())
                    .contains("limit " + (RoleAgentFactBundle.MAX_AGGREGATE_ROWS + 1));
        }
    }

    /**
     * 派生比率必须把**模型自然写出的那个数**原样交给它：{@code ROUND(..., 2)} 之后再拼上 {@code %}，
     * 因此事实行里装的就是 {@code 4.56%} / {@code 57.69%} 这种字面量。
     *
     * <p>为什么要断言到 SQL 这一层：比率是唯一无法装进 {@code count}（{@code long}）的派生指标，
     * 它只能装在 {@code value} 里。一旦某次重构把它改成"{@code count} 里的整数百分比"或漏掉百分号，
     * 事实门禁（按 {@code BigDecimal} 归一数字、{@code 4.56% == 4.56}）与报告正文就会对不上，
     * 而这种回归不会在其它任何测试里显形。</p>
     */
    @Test
    void derivedRateAggregatesEmitTheExactPercentLiteralTheModelWrites() throws Exception {
        assertThat(sql("selectSchoolOperationsPulse").replaceAll("\\s+", " ").toLowerCase())
                .contains("concat(round(avg(case when m.score >=")
                .contains("end) * 100, 2), '%') as value")
                // 平均分刻意用 CONCAT(..., '') 而非 CAST(... AS CHAR)：CAST 的结果带连接
                // 排序规则，与列值同列 UNION 时 MySQL 报 1271（本机 8.0.46 实测）。
                .contains("concat(round(avg(m.score), 2), '') as value")
                .doesNotContain("cast(round(avg(m.score), 2) as char)");
        for (String method : List.of("selectPlatformPulse", "selectAdminAiGovernance")) {
            assertThat(sql(method).replaceAll("\\s+", " ").toLowerCase()).as(method)
                    .contains("concat(round(sum(case when status = 'failed' then 1 else 0 end) "
                            + "/ count(*) * 100, 2), '%') as value")
                    .contains("concat(round(sum(case when degraded = 1 then 1 else 0 end) "
                            + "/ count(*) * 100, 2), '%') as value");
        }
        // 失败桶的中文标签（交付物的状态词门禁只认事实 value 派生出的状态词，
        // 而 AI 治理报告的正文必然写「失败率」）。
        assertThat(sql("selectPlatformPulse").toLowerCase()).contains("'失败'");
        // 报名审批比率：与 ai_failure_rate 逐字同形的两位小数 + 百分号字面量
        //（线上 runs 305/325 被拒的正是模型自己算的 43.8 与 56.25）。
        for (String method : List.of("selectPlatformPulse", "selectAdminEnrollment")) {
            assertThat(sql(method).replaceAll("\\s+", " ").toLowerCase()).as(method)
                    .contains("concat(round(sum(case when status = 'approved' then 1 else 0 end) "
                            + "/ count(*) * 100, 2), '%') as value")
                    .contains("concat(round(sum(case when status <> 'approved' then 1 else 0 end) "
                            + "/ count(*) * 100, 2), '%') as value")
                    .contains("'enrollment_approval_rate' as category",
                            "'enrollment_non_approved_rate' as category");
        }
        // 同族的两个分桶占比与未通过总数（runs 327/329 被拒的 37.5 / 18.75 / 45）。
        assertThat(sql("selectPlatformPulse").replaceAll("\\s+", " ").toLowerCase())
                .contains("concat(round(sum(case when status = 'pending' then 1 else 0 end) "
                        + "/ count(*) * 100, 2), '%') as value")
                .contains("concat(round(sum(case when status = 'rejected' then 1 else 0 end) "
                        + "/ count(*) * 100, 2), '%') as value")
                .contains("'enrollment_pending_rate' as category",
                        "'enrollment_rejected_rate' as category")
                .contains("count(case when status <> 'approved' then 1 end) as count");
    }

    @Test
    void theoryWrongBookWindowsUseTheLastWrongTimeColumn() throws Exception {
        for (String method : List.of("selectCoachTheoryPractice", "selectCoachTheoryWeakness",
                "selectSchoolTheoryPractice")) {
            String theorySql = sql(method).replaceAll("\\s+", " ").toLowerCase();
            assertThat(theorySql)
                    .contains("wb.update_time >= #{from}")
                    .doesNotContain("wb.create_time >= #{from}");
        }

        String weakness = sql("selectCoachTheoryWeakness")
                .replaceAll("\\s+", " ")
                .toLowerCase();
        assertThat(weakness)
                .contains("left join (select wb.user_id, wq.subject, count(*) as wrong_question_count "
                        + "from biz_wrong_book wb join biz_question wq on wq.id = wb.question_id "
                        + "where wb.update_time >= #{from} and wb.update_time < current_timestamp group by wb.user_id, wq.subject)");
    }

    @Test
    void coachTheoryWeaknessAggregatesJoinedWrongCountsForOnlyFullGroupBy() throws Exception {
        String weakness = sql("selectCoachTheoryWeakness")
                .replaceAll("\\s+", " ")
                .toLowerCase();
        String threshold = String.valueOf(RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD);
        String aggregatedWrongCount = "max(coalesce(wrongcounts.wrong_question_count, 0))";

        assertThat(weakness)
                .contains(aggregatedWrongCount + " as wrongquestioncount")
                .contains("having avg(m.score) < " + threshold)
                .contains("or sum(case when m.score < " + threshold + " then 1 else 0 end) > 0")
                .contains("or " + aggregatedWrongCount + " > 0")
                .doesNotContain("or wrongquestioncount > 0");
    }

    @Test
    void everyFactProjectionRejectsSensitiveColumnsAndInternalIdentifiers() {
        for (Method method : RoleAgentFactMapper.class.getDeclaredMethods()) {
            Select select = method.getAnnotation(Select.class);
            String sql = String.join(" ", select.value()).toLowerCase();
            assertThat(sql).doesNotContain("password", "token", "id_card", "contact_phone", "contact_email",
                    "phone", "email", "remark", "applicant_name");
        }
    }

    /**
     * 历史窗口的上界只能是"数据库的现在"——<strong>除了 AI 运行统计</strong>。
     *
     * <p><b>2026-09-20 主动修改（线上 runs 353/357 的实测降级）</b>：{@code biz_ai_agent_run} 是
     * append-only 且被本表自己的运行持续写入，因此 {@code started_at < CURRENT_TIMESTAMP} 是一个
     * <em>会随时间前移</em>的上界：同一次运行里，"运行开始读事实"与"运行中途读工具输出"两次查询
     * 之间，兄弟运行的行会从"本秒之后"变成"在窗口内"、从 {@code RUNNING} 变成终态。
     * 实测 run 353：冻结事实 {@code ai_request_total = 344}，工具输出 345（并发批次里的 run 352
     * 在 00:33:58 结束），报告以「数字 345 不在服务端事实中」降级。AI 运行统计因此改用
     * <strong>本次运行开始时捕获的截止点</strong>（见
     * {@link #aiRunCountersAreFrozenAtTheRunStartCutoffInsteadOfTheLiveNow()}），
     * 本用例不再对它断言 {@code CURRENT_TIMESTAMP} 口径。</p>
     */
    @Test
    void everyHistoricalWindowExcludesRowsAfterTheDatabaseNow() throws Exception {
        for (String method : List.of(
                "selectCoachStudentRisk", "selectCoachExamReadiness", "selectSchoolOperationsPulse",
                "selectSchoolStudentProgressRisk", "selectPlatformPulse", "selectAiGovernance",
                "selectCoachTheoryPractice", "selectCoachTheoryWeakness", "selectSchoolTheoryPractice",
                "selectSchoolCoachReviews", "selectSchoolEnrollmentStatus", "selectAdminOnboarding",
                "selectAdminDataQuality",
                "selectAdminEnrollment", "selectAdminAiGovernance",
                // 用户 2026-09-20：不用关心时间，只根据当下这份数据 —— 教学计划的四个学员子查询现在
                // **没有下界**，所以下面这些配对断言对它恒为 no-op；本方法在这里的作用是把
                // 「该查询同样排除数据库的现在之后的行」这条性质也纳入这条不变量的覆盖，
                // 「无下界读取也必须有显式上界」的那一半则由
                // {@link #teachingPlanKeepsAnExplicitUpperBoundForEveryReadThatLostItsLowerBound} 顶上。
                "selectCoachTeachingPlan")) {
            String normalized = sql(method).replaceAll("\\s+", " ").toLowerCase();
            assertThat(normalized).as(method).contains("current_timestamp");
            assertWindowHasMatchingUpperBound(normalized, "create_time >= #{from}",
                    "create_time < current_timestamp");
            assertWindowHasMatchingUpperBound(normalized, "appointment_time >= #{from}",
                    "appointment_time < current_timestamp");
            assertWindowHasMatchingUpperBound(normalized, "training_date >= date(#{from})",
                    "training_date <= current_date");
            assertWindowHasMatchingUpperBound(normalized, "exam_date >= date(#{from})",
                    "exam_date <= current_date");
            assertWindowHasMatchingUpperBound(normalized, "update_time >= #{from}",
                    "update_time < current_timestamp");
        }
    }

    /**
     * <strong>本次修复的主合同</strong>（线上 runs 353/357）：报告引用的每一个 AI 运行计数
     * （状态分桶 / 降级分桶 / 总量 / 失败 / 降级 / 两个比率）都必须冻结在<em>本次运行开始时</em>，
     * 否则运行中途的写入会把工具输出推高，而事实门禁只认运行开始时那份冻结事实集。
     *
     * <p>三条断言，每条都对应一个真实漂移来源：</p>
     * <ol>
     *   <li><b>窗口上界是运行截止点，不是 {@code CURRENT_TIMESTAMP}</b>：后者是"数据库的现在"，
     *       两次读取之间会前移，于是"本秒之后才插入的行"在第二次读取时进入窗口；</li>
     *   <li><b>终态统计只认"运行开始前就已经结束"的调用</b>（{@code completed_at < 截止点}）：
     *       并发批次里的兄弟运行会在本次运行中途从 {@code RUNNING} 变成终态，
     *       只用 {@code id < 本次runId} 挡不住它（实测 run 352 的 id 就小于 353）；</li>
     *   <li><b>状态分桶按"运行开始时的状态"取值</b>：运行开始后才结束的调用在统计里永远是当时的
     *       {@code RUNNING}，降级分桶同理固定为 {@code NORMAL}；</li>
     * </ol>
     *
     * <p>并附一条配对断言：这些计数<strong>没有</strong>被顺手清零——五个派生行与两个分桶仍在
     * 同一个查询里被 {@code COUNT(*)} 数出来。</p>
     */
    @Test
    void aiRunCountersAreFrozenAtTheRunStartCutoffInsteadOfTheLiveNow() throws Exception {
        String frozenWindow = "started_at >= #{from} and started_at < #{airuncutoffat}";
        String terminalFrozen = frozenWindow + " and completed_at is not null and completed_at < #{airuncutoffat}";
        String asOf = "completed_at is null or completed_at >= #{airuncutoffat}";
        String asOfStatus = "case when " + asOf + " then 'running' else status end";
        String asOfDegraded = "case when " + asOf + " then 'normal' when degraded then 'degraded' else 'normal' end";

        for (String method : List.of("selectPlatformPulse", "selectAiGovernance", "selectAdminAiGovernance")) {
            String normalized = sql(method).replaceAll("\\s+", " ").toLowerCase();
            List<String> aiRunReads = aiRunReads(normalized);
            assertThat(aiRunReads).as(method).isNotEmpty();
            for (String read : aiRunReads) {
                assertThat(read).as(method + " 的每一次 biz_ai_agent_run 读取都必须冻结窗口上界")
                        .contains("from biz_ai_agent_run where " + frozenWindow)
                        .doesNotContain("started_at < current_timestamp");
                // 排除本次运行自己的行与运行开始之后插入的行：它不是终态统计的一部分（截止点之后才结束），
                // 也不在分桶的窗口内（started_at >= 截止点）。
                assertThat(read).as(method + " 的每一次读取都必须冻结终态或按当时状态取值")
                        .containsAnyOf(
                                "where " + terminalFrozen,
                                "then 'running' else status end",
                                "then 'normal' when degraded");
            }
            assertThat(normalized).as(method)
                    .contains("'ai_request_status' as category, " + asOfStatus + " as value")
                    .contains("'ai_degraded' as category, " + asOfDegraded + " as value")
                    .contains("group by " + asOfStatus)
                    .contains("group by " + asOfDegraded);
        }

        // 配对断言：冻结的是"取值口径"，不是"把计数清零"——五个派生聚合与两个分桶仍然在场并被数。
        for (String method : List.of("selectPlatformPulse", "selectAdminAiGovernance")) {
            String normalized = sql(method).replaceAll("\\s+", " ").toLowerCase();
            assertThat(normalized).as(method)
                    .contains("ai_request_total", "ai_failure_total", "ai_degraded_total",
                            "ai_failure_rate", "ai_degraded_rate")
                    .contains("'ai_request_total' as category, 'all' as value, count(*) as count")
                    .contains("'ai_failure_total' as category, '失败' as value, count(*) as count")
                    .contains("'ai_degraded_total' as category, 'degraded' as value, count(*) as count")
                    .contains("'ai_request_status' as category,", "'ai_degraded' as category,");
        }
        assertThat(sql("selectAiGovernance").replaceAll("\\s+", " ").toLowerCase())
                .contains("'ai_request_status' as category,", "'ai_degraded' as category,")
                .contains("count(*) as count");
    }

    /** 每个 {@code from biz_ai_agent_run} 之后、到下一个 {@code UNION ALL}/{@code LIMIT} 之前的谓词片段。 */
    private List<String> aiRunReads(String normalizedSql) {
        List<String> reads = new java.util.ArrayList<>();
        int at = normalizedSql.indexOf("from biz_ai_agent_run");
        while (at >= 0) {
            int end = normalizedSql.length();
            int union = normalizedSql.indexOf("union all", at);
            if (union >= 0) {
                end = union;
            }
            int limit = normalizedSql.indexOf("limit", at);
            if (limit >= 0 && limit < end) {
                end = limit;
            }
            reads.add(normalizedSql.substring(at, end).trim());
            at = normalizedSql.indexOf("from biz_ai_agent_run", at + 1);
        }
        return reads;
    }

    /**
     * <b>用户 2026-09-20：不用关心时间，只根据当下这份数据。</b>
     *
     * <p>本用例的前身 {@code teachingPlanKeepsItsExplicitHalfOpenUntilWindowForFuturePlanning}
     * 把「面向未来的 {@code #{from}..#{until}} 规划窗口」当成合同来锁定，并显式禁止了
     * 「没有下界的 now 相对读取」这种写法。产品决策改变的正是这个前提：教学计划改为
     * 「截至当前的最新值」——四个学员子查询<strong>没有任何下界</strong>，只保留显式上界
     * （{@code < CURRENT_TIMESTAMP} / {@code <= CURRENT_DATE}），因此断言连同测试名一起改掉。</p>
     *
     * <p>「没有下界」在这里逐字断言为 SQL 里不再出现 {@code #{from}} / {@code #{until}} /
     * {@code DATE_SUB} / {@code INTERVAL}。<b>前三条只保护参数化的下界写法，是可以绕过去的</b>：
     * 一个写死的 {@code t.training_date >= CURRENT_DATE - INTERVAL 14 DAY} 既不含 {@code #{from}}
     * 也不含 {@code DATE_SUB}；{@code INTERVAL} 那一条正是为它补的 —— 与 {@code DATE_SUB} 一起
     * 覆盖"14 天硬编码偏移"这一族。写死的字面日期（{@code >= '2026-01-01'}）不在本用例能覆盖的形状里，
     * 这里不声称能拦住它。</p>
     */
    @Test
    void teachingPlanReadsTheLatestFactsAsOfNowInsteadOfAFuturePlanningWindow() throws Exception {
        String plan = sql("selectCoachTeachingPlan").replaceAll("\\s+", " ").toLowerCase();

        assertThat(plan)
                // 用户 2026-09-20：不用关心时间，只根据当下这份数据。
                .contains("a.appointment_time < current_timestamp",
                        "m.create_time < current_timestamp",
                        "t.training_date <= current_date",
                        "er.exam_date <= current_date")
                .doesNotContain("a.appointment_time >= #{from}", "a.appointment_time < #{until}",
                        "er.exam_date >= date(#{from})", "er.exam_date < date(#{until})",
                        "t.training_date >= date(#{from})",
                        "t.training_date >= date_sub(date(#{from}), interval 14 day)",
                        "m.create_time >= #{from}",
                        "m.create_time >= date_sub(#{from}, interval 14 day)");
        assertThat(occurrences(plan, "#{from}")).as("去掉下界后 from 不应再出现在教学计划 SQL 里").isZero();
        assertThat(occurrences(plan, "#{until}")).as("去掉下界后 until 不应再出现在教学计划 SQL 里").isZero();
        assertThat(occurrences(plan, "date_sub")).as("14 天硬编码偏移必须一并消失").isZero();
        assertThat(occurrences(plan, "interval"))
                .as("字面量形式的下界（CURRENT_DATE - INTERVAL 14 DAY）与 DATE_SUB 同族，必须一并消失")
                .isZero();
    }

    /**
     * 「有界读取」不变量的另一半：<strong>没有下界</strong>的读取同样必须带显式上界。
     *
     * <p>用户 2026-09-20：教学计划的四个学员子查询去掉了时间下界（不用关心时间），于是
     * {@link #assertWindowHasMatchingUpperBound} 那种「只在有下界时才检查上界」的配对覆盖不到它们。
     * 这条按次数直接断言上界存在，让「每一次读取都有显式上界」这条安全属性仍有测试。</p>
     */
    @Test
    void teachingPlanKeepsAnExplicitUpperBoundForEveryReadThatLostItsLowerBound() throws Exception {
        String plan = sql("selectCoachTeachingPlan").replaceAll("\\s+", " ").toLowerCase();

        // 用户 2026-09-20：不用关心时间，只根据当下这份数据 ——
        // 下界全去掉之后，这里补的正是「无下界读取也必须有显式上界」的那一半覆盖。
        assertHasExplicitUpperBound(plan, "a.appointment_time < current_timestamp", 1);
        assertHasExplicitUpperBound(plan, "m.create_time < current_timestamp", 1);
        assertHasExplicitUpperBound(plan, "t.training_date <= current_date", 2);
        assertHasExplicitUpperBound(plan, "er.exam_date <= current_date", 1);
    }

    /**
     * 越权与容量回归保护：本任务改写了教学计划的四个学员子查询，<strong>读取范围一行都没动</strong>。
     *
     * <p>{@code s.school_id + s.coach_id} 是跨租户边界，{@code LIMIT MAX_PERSON_ROWS + 1} 是容量上界；
     * 子查询里的归属过滤（{@code t.coach_id = #{coachid}}）决定「取哪条训练记录」，与时间下界是两件事。</p>
     */
    @Test
    void teachingPlanKeepsItsSchoolAndCoachScopeAndPersonRowLimit() throws Exception {
        String plan = sql("selectCoachTeachingPlan").replaceAll("\\s+", " ").toLowerCase();

        assertThat(plan)
                .contains("s.school_id = #{schoolid}", "s.coach_id = #{coachid}",
                        "limit " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1));
        assertThat(occurrences(plan, "t.school_id = #{schoolid}")).isEqualTo(2);
        assertThat(occurrences(plan, "t.coach_id = #{coachid}")).isEqualTo(2);
    }

    private String sql(String methodName) throws Exception {
        Method method = java.util.Arrays.stream(RoleAgentFactMapper.class.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals(methodName))
                .findFirst()
                .orElseThrow();
        return String.join(" ", method.getAnnotation(Select.class).value());
    }

    private int occurrences(String text, String needle) {
        return (text.length() - text.replace(needle, "").length()) / needle.length();
    }

    private int count(String text, String needle) {
        return occurrences(text, needle);
    }

    private void assertWindowHasMatchingUpperBound(String sql, String lowerBound, String upperBound) {
        int lowerCount = count(sql, lowerBound);
        if (lowerCount > 0) {
            assertThat(count(sql, upperBound)).isEqualTo(lowerCount);
        }
    }

    /**
     * 有界读取不变量在「无下界」一侧的覆盖：按次数断言显式上界存在。
     *
     * <p>用户 2026-09-20：教学计划的四个学员子查询不再有下界（不用关心时间），
     * 因此配对式的 {@link #assertWindowHasMatchingUpperBound} 对它们恒为 no-op，
     * 必须有这条独立的断言顶上，否则「每次读取都有上界」这条安全属性就失去测试。</p>
     */
    private void assertHasExplicitUpperBound(String sql, String upperBound, int expectedOccurrences) {
        assertThat(count(sql, upperBound)).as(upperBound).isEqualTo(expectedOccurrences);
    }
}
