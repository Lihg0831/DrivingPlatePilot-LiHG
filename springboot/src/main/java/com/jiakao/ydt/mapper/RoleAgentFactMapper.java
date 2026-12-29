package com.jiakao.ydt.mapper;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.AggregateRow;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.CoachLoadRow;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.CoachStudentRiskRow;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.TheoryPracticeRow;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.CoachReviewRow;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/** Read-only, explicit projections used only by fixed role-Agent fact Tools. */
@Mapper
public interface RoleAgentFactMapper {

    /**
     * AI 运行统计的<strong>冻结窗口</strong>：上界是"本次运行开始时"的截止点
     * （{@code #{aiRunCutoffAt}}），而不是会随时间前移的 {@code CURRENT_TIMESTAMP}。
     *
     * <p><b>为什么必须是截止点（2026-09-20，线上 runs 353/357 实测）</b>：{@code biz_ai_agent_run}
     * 是<em>自我引用且 append-only</em> 的表——每一次角色 Agent 运行都会插一行、并在结束时改状态。
     * 同一次运行里这张表被读两次：</p>
     * <ol>
     *   <li>运行<strong>开始</strong>时预读进事实集（{@code AgentGraphExecutionService#readRoleFacts}）
     *       —— 事实门禁唯一认可的那份"服务端事实"；</li>
     *   <li>运行<strong>中途</strong>由 {@code ADMIN_AI_GOVERNANCE} / {@code ADMIN_FACTS} 工具再读一次
     *       —— 模型照抄进报告的数字。</li>
     * </ol>
     *
     * <p>两次读取之间窗口上界会前移，于是"运行开始时还不在窗口里 / 还是 RUNNING"的行在第二次读取
     * 时变成"在窗口里且已终态"。实测 run 353（同批次的 run 351/352/354 与它同秒启动）：
     * 冻结事实 {@code ai_request_total = 344}，而 00:34 的工具输出是 345——多出来的正是 run 352
     * （00:33:58 结束）。事实门禁是精确匹配、没有容差，报告因此以「数字 345 不在服务端事实中」降级。
     * 上界固定为截止点之后，两次读取看到的是同一批行。</p>
     *
     * <p>注意 {@code id < 本次runId} 这类"排除自己的行"的写法<strong>不足以</strong>冻结统计：
     * run 352 的 id 本来就小于 353，它只是在 353 运行<em>期间</em>才结束。</p>
     */
    String AI_RUN_FROZEN_WINDOW_SQL =
            "started_at >= #{from} AND started_at < #{aiRunCutoffAt}";

    /**
     * 冻结的<strong>终态</strong>判据：只有"在本次运行开始之前就已经结束"的调用才计入终态统计。
     *
     * <p>{@code completed_at} 在终态写入时一次写死（{@code AiAgentRunService.complete/fail}，
     * 与 {@code status} 同一条 {@code UPDATE}），因此这个集合在整条运行期间<em>恒定</em>：
     * 运行中途结束的调用 {@code completed_at >= 截止点} 被排除，运行开始前就结束的调用不可能再变。
     * 运行自己的行 {@code completed_at} 为 NULL（整条运行期间都是 {@code RUNNING}），也因此被排除。</p>
     */
    String AI_RUN_TERMINAL_FROZEN_SQL =
            AI_RUN_FROZEN_WINDOW_SQL + " AND completed_at IS NOT NULL AND completed_at < #{aiRunCutoffAt}";

    /**
     * 冻结的"<strong>当时状态</strong>"：运行开始后才结束的调用，在统计里永远是当时的
     * {@code RUNNING}；运行开始前就结束的调用给出它已定型的终态。
     *
     * <p>状态分桶若直接用当前 {@code status}，运行中途结束的兄弟运行会把计数从 {@code RUNNING}
     * 搬到 {@code SUCCEEDED}，两次读取的分桶结果照样对不上——那只是把漂移换了个地方。</p>
     */
    String AI_RUN_AS_OF_STATUS_SQL =
            "CASE WHEN completed_at IS NULL OR completed_at >= #{aiRunCutoffAt} "
                    + "THEN 'RUNNING' ELSE status END";

    /** 同上的降级分桶版本：运行开始后才有结局的调用固定为当时的 {@code NORMAL}（尚未降级）。 */
    String AI_RUN_AS_OF_DEGRADED_SQL =
            "CASE WHEN completed_at IS NULL OR completed_at >= #{aiRunCutoffAt} THEN 'NORMAL' "
                    + "WHEN degraded THEN 'DEGRADED' ELSE 'NORMAL' END";

    /**
     * AI 治理的<strong>派生聚合</strong>（总量 / 失败 / 降级 / 两个比率），由
     * {@code selectAiGovernance}/{@code selectPlatformPulse}/{@code selectAdminAiGovernance} 共用。
     *
     * <p><b>为什么必须存在</b>（2026-09-19 线上 runs 279/283）：管理员报告的正文天然要写
     * 「AI 服务调用 274 次，失败率 4.74%（13/274），降级率 56.93%（156/274）」——总量是模型把
     * {@code ai_request_status} 的各状态分桶自己加出来的，两个比率是它自己算的两位小数。
     * 这些数服务端<em>本来就能权威地算出来</em>，却从未作为事实暴露，于是每一句都必然以
     * 「第N行的数字 X 不在服务端事实中」降级（run 279 的数字 100 就是这么来的）。</p>
     *
     * <p><b>为什么比率装在 {@code value} 而不是 {@code count}</b>：{@code AggregateRow.count} 是
     * {@code long}，装不下 2 位小数；而事实门禁的数字口径按 {@code BigDecimal} 归一
     * （{@code 4.56% == 4.56}），所以 {@code CONCAT(ROUND(..., 2), '%')} 得到的字面量正是模型
     * 会照抄的那个数。{@code count} 装的是该比率的<strong>样本量</strong>（分母），
     * 与总量行同源、不是编造的占位值。</p>
     *
     * <p><b>为什么 {@code ai_failure_total} 的 value 是中文"失败"</b>：交付物的状态词门禁只认
     * 事实 value 派生出的状态词（{@code RoleAgentNarrativeVerifier#deliveryStatusTokens}），
     * 而 AI 治理专家卡的系统提示词逐字要求输出「失败率」。事实里没有"失败"这个标签时，
     * 引用服务端失败率的句子会以「状态词 失败 未被服务端事实支持」降级——与数字是否可核验无关。</p>
     *
     * <p><b>为什么统计口径是"本次运行开始时已结束的调用"</b>（{@link #AI_RUN_TERMINAL_FROZEN_SQL}）：
     * 事实门禁只认运行开始时读到的那份事实集，而 AI 治理专家在一次运行<em>中途</em>才调用
     * {@code ADMIN_AI_GOVERNANCE}。2026-09-19 曾用 {@code status <> 'RUNNING'} 排除"运行中的这一行"
     * （run 295：模型读到 289、事实集里是 288），但那只挡住了<em>自己</em>：同批次的兄弟运行
     * （id 更小、启动更早、却在本次运行期间结束）照样会把 {@code ai_request_total} 推高一名
     * （runs 353/357 实测，344 → 345、348 → 349）。因此改为按截止点冻结，
     * 见 {@link #AI_RUN_FROZEN_WINDOW_SQL}。</p>
     *
     * <p><b>为什么这个常量连状态分桶一起给</b>：平台治理报告的证据来源必须包含「AI 治理检查」
     * （{@code governance_author} 的系统提示词逐字要求"AI 治理检查"中与本次编排自身相关的观察），
     * 而 PLATFORM_PULSE 的事实集只由 ADMIN_FACTS/ADMIN_ONBOARDING/ADMIN_ENROLLMENT/ADMIN_DATA_QUALITY
     * 组成——模型从 {@code ADMIN_AI_GOVERNANCE} 工具读到的 {@code SUCCEEDED}/{@code FAILED}/
     * {@code DEGRADED}/{@code RUNNING} 与 {@code rag_index_status} 全都不在校验用事实集里，
     * 报告写「RAG索引状态为SUCCEEDED」就会以「第4行的状态词 succeeded 未被服务端事实支持」降级
     * （run 293 实测）。因此这一组 AI 事实同时挂到 {@code selectAdminAiGovernance}（AI 工具）与
     * {@code selectPlatformPulse}（平台总览）上，两处的行文本逐字一致。
     */
    String AI_GOVERNANCE_STATUS_AGGREGATE_SQL = """
            UNION ALL
            SELECT 'rag_index_status' AS category, status AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_ai_rag_index_state GROUP BY status
            UNION ALL
            SELECT 'ai_request_status' AS category, """ + " " + AI_RUN_AS_OF_STATUS_SQL + " " + """
             AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_FROZEN_WINDOW_SQL + " " + """
             GROUP BY """ + " " + AI_RUN_AS_OF_STATUS_SQL + " " + """
            UNION ALL
            SELECT 'ai_degraded' AS category, """ + " " + AI_RUN_AS_OF_DEGRADED_SQL + " " + """
             AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_FROZEN_WINDOW_SQL + " " + """
             GROUP BY """ + " " + AI_RUN_AS_OF_DEGRADED_SQL + " " + """
            """;

    /** 上面那段 AI 状态分桶的派生部分：总量 / 失败 / 降级 / 两个比率。 */
    String AI_GOVERNANCE_DERIVED_AGGREGATE_SQL = """
            UNION ALL
            SELECT 'ai_request_total' AS category, 'ALL' AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_TERMINAL_FROZEN_SQL + " " + """
            UNION ALL
            SELECT 'ai_failure_total' AS category, '失败' AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_TERMINAL_FROZEN_SQL + " " + """
               AND status = 'FAILED'
            UNION ALL
            SELECT 'ai_degraded_total' AS category, 'DEGRADED' AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_TERMINAL_FROZEN_SQL + " " + """
               AND degraded = 1
            UNION ALL
            SELECT 'ai_failure_rate' AS category,
                   CONCAT(ROUND(SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END)
                                / COUNT(*) * 100, 2), '%') AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_TERMINAL_FROZEN_SQL + " " + """
            UNION ALL
            SELECT 'ai_degraded_rate' AS category,
                   CONCAT(ROUND(SUM(CASE WHEN degraded = 1 THEN 1 ELSE 0 END)
                                / COUNT(*) * 100, 2), '%') AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_TERMINAL_FROZEN_SQL + " " + """
            """;

    /**
     * 报名<strong>派生总数</strong>（各状态之和）：平台治理报告写「报名环节共处理 80 人
     * （待审核30人、已通过35人、已拒绝15人）」，其中的 80 由模型自己相加（线上 run 283 以
     * 「第4行的数字 80 不在服务端事实中」降级）。{@code selectPlatformPulse}（ADMIN_FACTS）
     * 与 {@code selectAdminEnrollment}（ADMIN_ENROLLMENT）都在 PLATFORM_PULSE 的事实集里，
     * 两处都带上它，模型无论从哪份工具输出读到报名分桶都能拿到总数。
     */
    String ENROLLMENT_TOTAL_AGGREGATE_SQL = """
            UNION ALL
            SELECT 'enrollment_total' AS category, 'ALL' AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
            """;

    /**
     * 报名<strong>派生比率</strong>：审批通过率与它的互补率（未通过占比）。
     *
     * <p><b>为什么必须存在</b>（2026-09-19 线上 runs 305/325）：平台治理报告的正文天然要写
     * 「报名环节共处理80人（待审核30人、已通过35人、已拒绝15人），审批通过率43.8%」与
     * 「待审30人、驳回15人合计占报名总量56.25%」——两个比率都是模型自己算的
     * （{@code 35/80}、{@code 45/80}）。事实门禁按 {@code BigDecimal} 归一且<strong>没有容差</strong>
     * （{@code 43.8 != 43.75}），于是四舍五入过的数永远不可能命中：run 305 以
     * 「第4行的数字 43.8 不在服务端事实中」、run 325 以「第8行的数字 56.25 不在服务端事实中」
     * 降级。服务端本来就能权威地算出这两个数（MySQL 实测 80 条报名记录 / APPROVED 35），
     * 因此必须把<em>模型会照抄的那个字面量</em>作为事实交出去。</p>
     *
     * <p><b>为什么分母是<em>全部</em>报名记录而不是只有终态</b>：报告的口径（也是模型自己写的
     * 那个式子）是 {@code 35/80}——{@code PENDING} 也计入分母。若只算终态，通过率会变成
     * {@code 35/50 = 70.00%}，与模型照着 {@code enrollment_total}(80) 与
     * {@code enrollment_status}(APPROVED 35) 两个事实写出来的数不一致，门禁照样拒绝。
     * MySQL 实测（窗口 365 天）：APPROVED 35 / PENDING 30 / REJECTED 15 / 合计 80 →
     * {@code 43.75%} 与 {@code 56.25%}，与 {@code count} 里的分母 80 同源。
     * 这两个分桶本身已经是事实行（{@code enrollment_status} 与 {@code enrollment_total}），
     * 因此比率的分子分母都各自可逐字引用。</p>
     *
     * <p><b>精度沿用 {@code ai_failure_rate} 的口径</b>：{@code CONCAT(ROUND(..., 2), '%')}
     * ——两位小数 + 百分号，{@code 43.75%} 就是模型照抄的那个字面量，{@code count} 装分母
     * （与 {@code AI_GOVERNANCE_DERIVED_AGGREGATE_SQL} 逐字同形）。</p>
     */
    String ENROLLMENT_APPROVAL_AGGREGATE_SQL = """
            UNION ALL
            SELECT 'enrollment_approval_rate' AS category,
                   CONCAT(ROUND(SUM(CASE WHEN status = 'APPROVED' THEN 1 ELSE 0 END)
                                / COUNT(*) * 100, 2), '%') AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
            UNION ALL
            SELECT 'enrollment_non_approved_rate' AS category,
                   CONCAT(ROUND(SUM(CASE WHEN status <> 'APPROVED' THEN 1 ELSE 0 END)
                                / COUNT(*) * 100, 2), '%') AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
            """;

    /**
     * 报名<strong>分桶占比与未通过总数</strong>：把"报名结构"整族数都交给模型。
     *
     * <p><b>为什么还需要这一组</b>（2026-09-19 本次线上验证 runs 327/329）：审批通过率与补率
     * 作为事实交出去之后，模型<em>确实</em>逐字抄对了 {@code 43.75%} 与 {@code 56.25%}
     * （两条 run 的降级原因都不再是这两个数），但报告紧接着又写了同一族的其它派生数：
     * run 327「Pending 占比37.5%（30/80），Rejected 占比18.75%（15/80）」→
     * 「第4行的数字 37.5 不在服务端事实中」；run 329「待审与驳回合计45人（占比56.25%）」→
     * 「第4行的数字 45 不在服务端事实中」。这三个数与两个比率同源同口径
     * （MySQL 实测：30/80 = 37.50%、15/80 = 18.75%、30+15 = 45），因此一并作为事实给出。</p>
     *
     * <p><b>为什么只挂在 {@code selectPlatformPulse}（ADMIN_FACTS）上，不像
     * {@code enrollment_total} 那样两处都挂</b>：合并事实集有硬上限
     * （{@code RoleAgentFactBundle.MAX_AGGREGATE_ROWS} = 50）且它是在<em>合并之后</em>截断的，
     * 超限时被丢掉的是排在最后的 ADMIN_DATA_QUALITY 行（数据质量结论就没了）。
     * 实测 PLATFORM_PULSE 合并后为 45 行（含本次已加的两个比率），再加 3 行 = 48；
     * 若两处都加则 51 行，会截掉数据质量事实。ADMIN_FACTS 是本分析类型的
     * {@code factToolName}（平台运营总览，报告正文引用的就是它），因此把整族数集中在它上面。</p>
     */
    String ENROLLMENT_COMPOSITION_AGGREGATE_SQL = """
            UNION ALL
            SELECT 'enrollment_non_approved_total' AS category, 'ALL' AS value,
                   COUNT(CASE WHEN status <> 'APPROVED' THEN 1 END) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
            UNION ALL
            SELECT 'enrollment_pending_rate' AS category,
                   CONCAT(ROUND(SUM(CASE WHEN status = 'PENDING' THEN 1 ELSE 0 END)
                                / COUNT(*) * 100, 2), '%') AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
            UNION ALL
            SELECT 'enrollment_rejected_rate' AS category,
                   CONCAT(ROUND(SUM(CASE WHEN status = 'REJECTED' THEN 1 ELSE 0 END)
                                / COUNT(*) * 100, 2), '%') AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
            """;

    /**
     * 过期报名<strong>派生总数</strong>：与 {@code selectDataQuality} 里同名的那一行逐字同义，
     * 但补在管理员链路真正读取的 {@code selectAdminDataQuality} 上——此前那次修复只加在旧查询上，
     * PLATFORM_PULSE / DATA_QUALITY_REVIEW 因此都拿不到这个总数。
     */
    String STALE_ENROLLMENT_TOTAL_AGGREGATE_SQL = """
            UNION ALL
            SELECT 'stale_enrollment_total' AS category, 'all' AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time < #{from} AND create_time < CURRENT_TIMESTAMP
            """;

    @Select("""
            SELECT s.id AS studentId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   s.learning_stage AS learningStage,
                   (SELECT MAX(a.appointment_time) FROM biz_appointment a
                     WHERE a.student_id = s.id AND a.school_id = #{schoolId}
                       AND a.appointment_time >= #{from}
                       AND a.appointment_time < CURRENT_TIMESTAMP) AS lastAppointmentAt,
                   (SELECT MAX(t.training_date) FROM biz_training t
                     WHERE t.student_id = s.id AND t.school_id = #{schoolId}
                       AND t.training_date >= DATE(#{from})
                       AND t.training_date <= CURRENT_DATE) AS lastTrainingDate,
                   NULL AS latestTrainingSubject,
                    (SELECT m.score FROM biz_mock_exam m
                     WHERE m.user_id = s.user_id AND m.create_time >= #{from}
                        AND m.create_time < CURRENT_TIMESTAMP
                     ORDER BY m.create_time DESC, m.id DESC LIMIT 1) AS latestMockScore,
                   (SELECT er.status FROM biz_exam_registration er
                     WHERE er.student_id = s.id AND er.school_id = #{schoolId}
                       AND er.exam_date >= DATE(#{from})
                       AND er.exam_date <= CURRENT_DATE
                     ORDER BY er.exam_date DESC, er.id DESC LIMIT 1) AS latestExamStatus,
                   s.coach_id IS NOT NULL AS coachAssigned,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s
              JOIN sys_user u ON u.id = s.user_id
             WHERE s.school_id = #{schoolId} AND s.coach_id = #{coachId}
          ORDER BY lastTrainingDate ASC, lastAppointmentAt ASC
             LIMIT 101
            """)
    List<CoachStudentRiskRow> selectCoachStudentRisk(
            @Param("schoolId") Long schoolId, @Param("coachId") Long coachId, @Param("from") LocalDateTime from);

    /**
     * 教学计划用的学员事实：<strong>截至当前的最新一条</strong>。
     *
     * <p><b>用户 2026-09-20：不用关心时间，只根据当下这份数据。</b>四个学员子查询此前各自带一个
     * ±14 天下界（预约/考试只看向未来 14 天、培训/模拟考只看向过去 14 天），真实学员一旦落在窗口之外，
     * 每一个明细列都是 NULL，教学计划每行只剩 {@code learning_stage} —— 这就是「空谈」的来源。
     * 症状是<strong>明细列为空，不是学员名单为空</strong>：外层查询本来就没有时间谓词，
     * 该教练同校的每个学员都会被返回。现在四个子查询都去掉下界、只保留<strong>显式上界</strong>
     * （{@code < CURRENT_TIMESTAMP} / {@code <= CURRENT_DATE}），「最新」因此意为「截至当前的最新已知值」。</p>
     *
     * <p>有界读取这条安全属性不变：没有任何一次读取是没有上界的（见
     * {@code RoleAgentScopeSqlContractTest#teachingPlanKeepsAnExplicitUpperBoundForEveryReadThatLostItsLowerBound}）。
     * 跨租户边界与容量上界也不变：仍是 {@code s.school_id} + {@code s.coach_id} 与 {@code LIMIT MAX_PERSON_ROWS + 1}。</p>
     *
     * <p>产品裁定：教学计划因此不再包含未来预约/未来考试的可见性。受影响字段的名字都是
     * {@code last*}/{@code latest*}，语义本就是「最近已知」，所以不新增 {@code upcoming*} 字段补齐这一点。</p>
     *
     * <p>{@code from}/{@code until} <strong>已不再被本查询引用</strong>（14 天偏移量随下界一起从 SQL 移除），
     * 保留它们只是为了不改变既有的 {@code @Param} 方法形状；参数值不再影响结果。</p>
     */
    @Select("""
            SELECT s.id AS studentId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   s.learning_stage AS learningStage,
                   (SELECT MAX(a.appointment_time) FROM biz_appointment a
                     WHERE a.student_id = s.id AND a.school_id = #{schoolId}
                       AND a.appointment_time < CURRENT_TIMESTAMP) AS lastAppointmentAt,
                   (SELECT t.training_date FROM biz_training t
                     WHERE t.student_id = s.id AND t.school_id = #{schoolId}
                       AND t.coach_id = #{coachId}
                       AND t.training_date <= CURRENT_DATE
                       AND t.subject_type IN ('SUBJECT2', 'SUBJECT3')
                     ORDER BY t.training_date DESC, t.id DESC LIMIT 1) AS lastTrainingDate,
                   (SELECT t.subject_type FROM biz_training t
                     WHERE t.student_id = s.id AND t.school_id = #{schoolId}
                       AND t.coach_id = #{coachId}
                       AND t.training_date <= CURRENT_DATE
                       AND t.subject_type IN ('SUBJECT2', 'SUBJECT3')
                     ORDER BY t.training_date DESC, t.id DESC LIMIT 1) AS latestTrainingSubject,
                   (SELECT m.score FROM biz_mock_exam m
                     WHERE m.user_id = s.user_id
                       AND m.create_time < CURRENT_TIMESTAMP
                     ORDER BY m.create_time DESC, m.id DESC LIMIT 1) AS latestMockScore,
                   (SELECT er.status FROM biz_exam_registration er
                     WHERE er.student_id = s.id AND er.school_id = #{schoolId}
                       AND er.exam_date <= CURRENT_DATE
                     ORDER BY er.exam_date DESC, er.id DESC LIMIT 1) AS latestExamStatus,
                   TRUE AS coachAssigned,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s
              JOIN sys_user u ON u.id = s.user_id
             WHERE s.school_id = #{schoolId} AND s.coach_id = #{coachId}
          ORDER BY lastAppointmentAt ASC, lastTrainingDate ASC
             LIMIT 101
            """)
    List<CoachStudentRiskRow> selectCoachTeachingPlan(
            @Param("schoolId") Long schoolId, @Param("coachId") Long coachId,
            @Param("from") LocalDateTime from, @Param("until") LocalDateTime until);

    @Select("""
            SELECT s.id AS studentId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   s.learning_stage AS learningStage,
                   (SELECT MAX(a.appointment_time) FROM biz_appointment a
                     WHERE a.student_id = s.id AND a.school_id = #{schoolId}
                       AND a.appointment_time >= #{from}
                       AND a.appointment_time < CURRENT_TIMESTAMP) AS lastAppointmentAt,
                   (SELECT MAX(t.training_date) FROM biz_training t
                     WHERE t.student_id = s.id AND t.school_id = #{schoolId}
                       AND t.training_date >= DATE(#{from})
                       AND t.training_date <= CURRENT_DATE) AS lastTrainingDate,
                   NULL AS latestTrainingSubject,
                   (SELECT m.score FROM biz_mock_exam m
                     WHERE m.user_id = s.user_id AND m.create_time >= #{from}
                        AND m.create_time < CURRENT_TIMESTAMP
                     ORDER BY m.create_time DESC, m.id DESC LIMIT 1) AS latestMockScore,
                   (SELECT er.status FROM biz_exam_registration er
                     WHERE er.student_id = s.id AND er.school_id = #{schoolId}
                       AND er.exam_date >= DATE(#{from})
                       AND er.exam_date <= CURRENT_DATE
                     ORDER BY er.exam_date DESC, er.id DESC LIMIT 1) AS latestExamStatus,
                   TRUE AS coachAssigned,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s
              JOIN sys_user u ON u.id = s.user_id
             WHERE s.school_id = #{schoolId} AND s.coach_id = #{coachId}
          ORDER BY latestMockScore ASC, lastTrainingDate ASC
             LIMIT 101
            """)
    List<CoachStudentRiskRow> selectCoachExamReadiness(
            @Param("schoolId") Long schoolId, @Param("coachId") Long coachId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT 'enrollment_status' AS category, e.status AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment e
             WHERE e.school_id = #{schoolId} AND e.create_time >= #{from}
               AND e.create_time < CURRENT_TIMESTAMP
          GROUP BY e.status
            UNION ALL
            SELECT 'appointment_status' AS category, a.status AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_appointment a
             WHERE a.school_id = #{schoolId} AND a.appointment_time >= #{from}
               AND a.appointment_time < CURRENT_TIMESTAMP
          GROUP BY a.status
            UNION ALL
            SELECT 'exam_status' AS category, er.status AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_exam_registration er
             WHERE er.school_id = #{schoolId} AND er.exam_date >= DATE(#{from})
               AND er.exam_date <= CURRENT_DATE
          GROUP BY er.status
            UNION ALL
            SELECT 'training_subject' AS category, t.subject_type AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_training t
             WHERE t.school_id = #{schoolId} AND t.training_date >= DATE(#{from})
               AND t.training_date <= CURRENT_DATE
          GROUP BY t.subject_type
            UNION ALL
            SELECT 'coach_count' AS category, 'all' AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_coach c
             WHERE c.school_id = #{schoolId}
            UNION ALL
            SELECT 'coach_with_students' AS category, 'assigned' AS value, COUNT(DISTINCT c.id) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_coach c
              JOIN sys_student s ON s.school_id = c.school_id AND s.coach_id = c.id
             WHERE c.school_id = #{schoolId}
            UNION ALL
            SELECT 'coach_without_students' AS category, 'unassigned' AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_coach c
             WHERE c.school_id = #{schoolId}
               AND NOT EXISTS (SELECT 1 FROM sys_student s
                                WHERE s.school_id = c.school_id AND s.coach_id = c.id)
            UNION ALL
            SELECT 'school_theory_practice_student_count' AS category, 'ALL' AS value,
                   COUNT(DISTINCT s.id) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s
              JOIN biz_mock_exam m ON m.user_id = s.user_id
             WHERE s.school_id = #{schoolId} AND m.subject IN (1, 4)
               AND m.create_time >= #{from} AND m.create_time < CURRENT_TIMESTAMP
            UNION ALL
            SELECT 'school_theory_practice_attempt_total' AS category, 'ALL' AS value,
                   COUNT(m.id) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s
              JOIN biz_mock_exam m ON m.user_id = s.user_id
             WHERE s.school_id = #{schoolId} AND m.subject IN (1, 4)
               AND m.create_time >= #{from} AND m.create_time < CURRENT_TIMESTAMP
            UNION ALL
            /* 平均分用 CONCAT(..., '') 产出字符串，而不是 CAST(... AS CHAR)：CAST 的结果带**连接**
               排序规则（utf8mb4_0900_ai_ci），与 biz_enrollment.status 等列（utf8mb4_unicode_ci）
               在同一 UNION 的 value 列相遇时，MySQL 8 直接报
               ERROR 1271 Illegal mix of collations（本机 8.0.46 实测）；CONCAT 带字面量参数是
               可强制转换的，因此不会与列值冲突。*/
            SELECT 'school_theory_average_score' AS category,
                   CONCAT(ROUND(AVG(m.score), 2), '') AS value, COUNT(m.id) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s
              JOIN biz_mock_exam m ON m.user_id = s.user_id
             WHERE s.school_id = #{schoolId} AND m.subject IN (1, 4)
               AND m.create_time >= #{from} AND m.create_time < CURRENT_TIMESTAMP
            UNION ALL
            SELECT 'school_theory_pass_rate' AS category,
                   CONCAT(ROUND(AVG(CASE WHEN m.score >= """ + " " + RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD + " " + """
                   THEN 1.0 ELSE 0.0 END) * 100, 2), '%') AS value, COUNT(m.id) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s
              JOIN biz_mock_exam m ON m.user_id = s.user_id
             WHERE s.school_id = #{schoolId} AND m.subject IN (1, 4)
               AND m.create_time >= #{from} AND m.create_time < CURRENT_TIMESTAMP
             ORDER BY category, value
             LIMIT 58
            """)
    List<AggregateRow> selectSchoolOperationsPulse(@Param("schoolId") Long schoolId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT c.id AS coachId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   COUNT(DISTINCT s.id) AS studentCount,
                   (SELECT COUNT(*) FROM biz_appointment a
                     WHERE a.school_id = #{schoolId} AND a.coach_id = c.id
                       AND a.appointment_time >= CURRENT_TIMESTAMP) AS upcomingAppointmentCount,
                   (SELECT COUNT(*) FROM biz_training t
                     WHERE t.school_id = #{schoolId} AND t.coach_id = c.id
                       AND t.training_date >= DATE(#{from})
                       AND t.training_date <= CURRENT_DATE) AS trainingCount,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_coach c
              JOIN sys_user u ON u.id = c.user_id
         LEFT JOIN sys_student s ON s.school_id = #{schoolId} AND s.coach_id = c.id
             WHERE c.school_id = #{schoolId}
          GROUP BY c.id, u.nickname, u.username
          ORDER BY studentCount DESC, upcomingAppointmentCount DESC
             LIMIT 101
            """)
    List<CoachLoadRow> selectSchoolCoachLoad(@Param("schoolId") Long schoolId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT s.id AS studentId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   s.learning_stage AS learningStage,
                   (SELECT MAX(a.appointment_time) FROM biz_appointment a
                     WHERE a.student_id = s.id AND a.school_id = #{schoolId}
                       AND a.appointment_time >= #{from}
                       AND a.appointment_time < CURRENT_TIMESTAMP) AS lastAppointmentAt,
                   (SELECT MAX(t.training_date) FROM biz_training t
                     WHERE t.student_id = s.id AND t.school_id = #{schoolId}
                       AND t.training_date >= DATE(#{from})
                       AND t.training_date <= CURRENT_DATE) AS lastTrainingDate,
                   NULL AS latestTrainingSubject,
                   (SELECT m.score FROM biz_mock_exam m
                     WHERE m.user_id = s.user_id AND m.create_time >= #{from}
                       AND m.create_time < CURRENT_TIMESTAMP
                     ORDER BY m.create_time DESC, m.id DESC LIMIT 1) AS latestMockScore,
                   (SELECT er.status FROM biz_exam_registration er
                     WHERE er.student_id = s.id AND er.school_id = #{schoolId}
                       AND er.exam_date >= DATE(#{from})
                       AND er.exam_date <= CURRENT_DATE
                     ORDER BY er.exam_date DESC, er.id DESC LIMIT 1) AS latestExamStatus,
                   s.coach_id IS NOT NULL AS coachAssigned,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s
              JOIN sys_user u ON u.id = s.user_id
             WHERE s.school_id = #{schoolId}
          ORDER BY lastTrainingDate ASC, lastAppointmentAt ASC
             LIMIT 101
            """)
    List<CoachStudentRiskRow> selectSchoolStudentProgressRisk(@Param("schoolId") Long schoolId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT 'school_count' AS category, 'ALL' AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_school
            UNION ALL
            SELECT 'user_count' AS category, role_code AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_user GROUP BY role_code
            UNION ALL
            SELECT 'enrollment_status' AS category, status AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP GROUP BY status
            UNION ALL
            SELECT 'appointment_status' AS category, status AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_appointment
             WHERE appointment_time >= #{from} AND appointment_time < CURRENT_TIMESTAMP GROUP BY status
            UNION ALL
            SELECT 'exam_status' AS category, status AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_exam_registration
             WHERE exam_date >= DATE(#{from}) AND exam_date <= CURRENT_DATE GROUP BY status
            UNION ALL
            SELECT 'training_subject' AS category, subject_type AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_training
             WHERE training_date >= DATE(#{from}) AND training_date <= CURRENT_DATE GROUP BY subject_type
            UNION ALL
            SELECT 'question_count' AS category, 'ALL' AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_question
            """ + ENROLLMENT_TOTAL_AGGREGATE_SQL + ENROLLMENT_APPROVAL_AGGREGATE_SQL
            + ENROLLMENT_COMPOSITION_AGGREGATE_SQL
            + AI_GOVERNANCE_STATUS_AGGREGATE_SQL
            + AI_GOVERNANCE_DERIVED_AGGREGATE_SQL + """
             ORDER BY category, value
             LIMIT 65
            """)
    List<AggregateRow> selectPlatformPulse(@Param("from") LocalDateTime from,
                                           @Param("aiRunCutoffAt") LocalDateTime aiRunCutoffAt);

    @Select("""
            SELECT 'student_without_school' AS category, 'MISSING' AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student WHERE school_id IS NULL
            UNION ALL
            SELECT 'student_without_coach' AS category, 'MISSING' AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student WHERE school_id IS NOT NULL AND coach_id IS NULL
            UNION ALL
            SELECT 'stale_enrollment' AS category, status AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time < #{from} AND create_time < CURRENT_TIMESTAMP
          GROUP BY status
            UNION ALL
            SELECT 'stale_enrollment_total' AS category, 'all' AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment
             WHERE create_time < #{from} AND create_time < CURRENT_TIMESTAMP
             ORDER BY category, value
             LIMIT 52
            """)
    List<AggregateRow> selectDataQuality(@Param("from") LocalDateTime from);

    @Select("""
            SELECT 'question_count' AS category, 'ALL' AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_question
            UNION ALL
            SELECT 'rag_index_status' AS category, status AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_ai_rag_index_state GROUP BY status
            UNION ALL
            SELECT 'ai_degraded' AS category, """ + " " + AI_RUN_AS_OF_DEGRADED_SQL + " " + """
             AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_FROZEN_WINDOW_SQL + " " + """
             GROUP BY """ + " " + AI_RUN_AS_OF_DEGRADED_SQL + " " + """
            UNION ALL
            SELECT 'ai_request_status' AS category, """ + " " + AI_RUN_AS_OF_STATUS_SQL + " " + """
             AS value, COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_FROZEN_WINDOW_SQL + " " + """
             GROUP BY """ + " " + AI_RUN_AS_OF_STATUS_SQL + " " + """
             ORDER BY category, value
             LIMIT 51
            """)
    List<AggregateRow> selectAiGovernance(@Param("from") LocalDateTime from,
                                          @Param("aiRunCutoffAt") LocalDateTime aiRunCutoffAt);

    @Select("""
            SELECT s.id AS studentId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   m.subject AS subject, COUNT(m.id) AS attempts, AVG(m.score) AS averageScore,
                   (SELECT m2.score FROM biz_mock_exam m2
                     WHERE m2.user_id = s.user_id AND m2.subject = m.subject
                       AND m2.create_time >= #{from}
                       AND m2.create_time < CURRENT_TIMESTAMP
                     ORDER BY m2.create_time DESC, m2.id DESC LIMIT 1) AS latestScore,
                   AVG(CASE WHEN m.score >= """ + " " + RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD + """
                   THEN 1.0 ELSE 0.0 END) * 100 AS passRate,
                   (SELECT COUNT(*) FROM biz_wrong_book wb JOIN biz_question wq ON wq.id = wb.question_id
                     WHERE wb.user_id = s.user_id AND wq.subject = m.subject
                       AND wb.update_time >= #{from}
                       AND wb.update_time < CURRENT_TIMESTAMP) AS wrongQuestionCount,
                   MAX(m.create_time) AS lastPracticeAt, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s JOIN sys_user u ON u.id = s.user_id
              JOIN biz_mock_exam m ON m.user_id = s.user_id
             WHERE s.school_id = #{schoolId} AND s.coach_id = #{coachId}
               AND m.subject IN (1, 4) AND m.create_time >= #{from}
               AND m.create_time < CURRENT_TIMESTAMP
          GROUP BY s.id, u.nickname, u.username, m.subject
          ORDER BY s.id, m.subject
            """ + " LIMIT " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1))
    List<TheoryPracticeRow> selectCoachTheoryPractice(
            @Param("schoolId") Long schoolId, @Param("coachId") Long coachId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT s.id AS studentId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   m.subject AS subject, COUNT(m.id) AS attempts, AVG(m.score) AS averageScore,
                   (SELECT m2.score FROM biz_mock_exam m2 WHERE m2.user_id = s.user_id
                     AND m2.subject = m.subject AND m2.create_time >= #{from}
                     AND m2.create_time < CURRENT_TIMESTAMP
                     ORDER BY m2.create_time DESC, m2.id DESC LIMIT 1) AS latestScore,
                   AVG(CASE WHEN m.score >= """ + " " + RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD + """
                   THEN 1.0 ELSE 0.0 END) * 100 AS passRate,
                   MAX(COALESCE(wrongCounts.wrong_question_count, 0)) AS wrongQuestionCount,
                   MAX(m.create_time) AS lastPracticeAt, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s JOIN sys_user u ON u.id = s.user_id
              JOIN biz_mock_exam m ON m.user_id = s.user_id
         LEFT JOIN (SELECT wb.user_id, wq.subject, COUNT(*) AS wrong_question_count
                      FROM biz_wrong_book wb JOIN biz_question wq ON wq.id = wb.question_id
                      WHERE wb.update_time >= #{from}
                        AND wb.update_time < CURRENT_TIMESTAMP
                  GROUP BY wb.user_id, wq.subject) wrongCounts
                    ON wrongCounts.user_id = s.user_id AND wrongCounts.subject = m.subject
             WHERE s.school_id = #{schoolId} AND s.coach_id = #{coachId}
               AND m.subject IN (1, 4) AND m.create_time >= #{from}
               AND m.create_time < CURRENT_TIMESTAMP
          GROUP BY s.id, u.nickname, u.username, m.subject
          HAVING AVG(m.score) < """ + " " + RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD + " " + """
                   OR SUM(CASE WHEN m.score < """ + " " + RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD + " " + """
                   THEN 1 ELSE 0 END) > 0 OR MAX(COALESCE(wrongCounts.wrong_question_count, 0)) > 0
          ORDER BY averageScore ASC, lastPracticeAt ASC
            """ + " LIMIT " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1))
    List<TheoryPracticeRow> selectCoachTheoryWeakness(
            @Param("schoolId") Long schoolId, @Param("coachId") Long coachId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT s.id AS studentId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   m.subject AS subject, COUNT(m.id) AS attempts, AVG(m.score) AS averageScore,
                   (SELECT m2.score FROM biz_mock_exam m2 WHERE m2.user_id = s.user_id
                     AND m2.subject = m.subject AND m2.create_time >= #{from}
                     AND m2.create_time < CURRENT_TIMESTAMP
                     ORDER BY m2.create_time DESC, m2.id DESC LIMIT 1) AS latestScore,
                   AVG(CASE WHEN m.score >= """ + " " + RoleAgentFactRows.THEORY_WEAKNESS_SCORE_THRESHOLD + """
                   THEN 1.0 ELSE 0.0 END) * 100 AS passRate,
                   (SELECT COUNT(*) FROM biz_wrong_book wb JOIN biz_question wq ON wq.id = wb.question_id
                     WHERE wb.user_id = s.user_id AND wq.subject = m.subject
                        AND wb.update_time >= #{from}
                        AND wb.update_time < CURRENT_TIMESTAMP) AS wrongQuestionCount,
                   MAX(m.create_time) AS lastPracticeAt, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student s JOIN sys_user u ON u.id = s.user_id
              JOIN biz_mock_exam m ON m.user_id = s.user_id
             WHERE s.school_id = #{schoolId} AND m.subject IN (1, 4)
                AND m.create_time >= #{from}
                AND m.create_time < CURRENT_TIMESTAMP
          GROUP BY s.id, u.nickname, u.username, m.subject
          ORDER BY s.id, m.subject
            """ + " LIMIT " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1))
    List<TheoryPracticeRow> selectSchoolTheoryPractice(
            @Param("schoolId") Long schoolId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT c.id AS coachId,
                   COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
                   COUNT(r.id) AS reviewCount, AVG(r.coach_stars) AS averageCoachStars,
                   AVG(CASE WHEN r.create_time >= GREATEST(#{from}, CURRENT_TIMESTAMP - INTERVAL 30 DAY)
                              THEN r.coach_stars END) AS recentAverageCoachStars,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_coach c JOIN sys_user u ON u.id = c.user_id
              LEFT JOIN biz_review r ON r.coach_id = c.id AND r.school_id = #{schoolId}
                                      AND r.hidden = 0
                                      AND r.create_time >= #{from}
                                      AND r.create_time < CURRENT_TIMESTAMP
             WHERE c.school_id = #{schoolId}
          GROUP BY c.id, u.nickname, u.username
          ORDER BY averageCoachStars DESC, reviewCount DESC
            """ + " LIMIT " + (RoleAgentFactBundle.MAX_PERSON_ROWS + 1))
    List<CoachReviewRow> selectSchoolCoachReviews(
            @Param("schoolId") Long schoolId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT 'enrollment_status' AS category, e.status AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf
              FROM biz_enrollment e
             WHERE e.school_id = #{schoolId} AND e.create_time >= #{from}
               AND e.create_time < CURRENT_TIMESTAMP
          GROUP BY e.status LIMIT 51
            """)
    List<AggregateRow> selectSchoolEnrollmentStatus(
            @Param("schoolId") Long schoolId, @Param("from") LocalDateTime from);

    @Select("""
            SELECT 'school_onboarding' AS category,
                   CASE WHEN status = 1 THEN 'ACTIVE' ELSE 'DISABLED' END AS value,
                   COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf FROM sys_school
              WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
           GROUP BY CASE WHEN status = 1 THEN 'ACTIVE' ELSE 'DISABLED' END
            UNION ALL
            SELECT 'coach_onboarding' AS category,
                   CASE WHEN school_id IS NULL THEN 'PENDING' ELSE 'ACTIVE' END AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_coach
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
          GROUP BY CASE WHEN school_id IS NULL THEN 'PENDING' ELSE 'ACTIVE' END
            UNION ALL
            SELECT 'student_onboarding' AS category,
                   CASE WHEN school_id IS NULL THEN 'PENDING' ELSE 'ACTIVE' END AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf
              FROM sys_student
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP
          GROUP BY CASE WHEN school_id IS NULL THEN 'PENDING' ELSE 'ACTIVE' END
             ORDER BY category, value
             LIMIT 51
            """)
    List<AggregateRow> selectAdminOnboarding(@Param("from") LocalDateTime from);

    @Select("""
            SELECT 'enrollment_status' AS category, status AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf FROM biz_enrollment
             WHERE create_time >= #{from} AND create_time < CURRENT_TIMESTAMP GROUP BY status
            """ + ENROLLMENT_TOTAL_AGGREGATE_SQL + ENROLLMENT_APPROVAL_AGGREGATE_SQL + """
             ORDER BY category, value
             LIMIT 54
            """)
    List<AggregateRow> selectAdminEnrollment(@Param("from") LocalDateTime from);

    @Select("""
            SELECT 'student_without_school' AS category, 'MISSING' AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf FROM sys_student WHERE school_id IS NULL
            UNION ALL
            SELECT 'student_without_coach' AS category, 'MISSING' AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf FROM sys_student WHERE school_id IS NOT NULL AND coach_id IS NULL
            UNION ALL
            SELECT 'stale_enrollment' AS category, status AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf FROM biz_enrollment
             WHERE create_time < #{from} AND create_time < CURRENT_TIMESTAMP
          GROUP BY status
            """ + STALE_ENROLLMENT_TOTAL_AGGREGATE_SQL + """
             ORDER BY category, value
             LIMIT 52
            """)
    List<AggregateRow> selectAdminDataQuality(@Param("from") LocalDateTime from);

    @Select("""
            SELECT 'rag_index_status' AS category, status AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf FROM sys_ai_rag_index_state GROUP BY status
            UNION ALL
            SELECT 'ai_request_status' AS category, """ + " " + AI_RUN_AS_OF_STATUS_SQL + " " + """
             AS value, COUNT(*) AS count,
                   CURRENT_TIMESTAMP AS dataAsOf FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_FROZEN_WINDOW_SQL + " " + """
             GROUP BY """ + " " + AI_RUN_AS_OF_STATUS_SQL + " " + """
            UNION ALL
            SELECT 'ai_degraded' AS category, """ + " " + AI_RUN_AS_OF_DEGRADED_SQL + " " + """
             AS value,
                   COUNT(*) AS count, CURRENT_TIMESTAMP AS dataAsOf FROM biz_ai_agent_run
             WHERE """ + " " + AI_RUN_FROZEN_WINDOW_SQL + " " + """
             GROUP BY """ + " " + AI_RUN_AS_OF_DEGRADED_SQL + " " + """
            """ + AI_GOVERNANCE_DERIVED_AGGREGATE_SQL + """
             ORDER BY category, value
             LIMIT 56
            """)
    List<AggregateRow> selectAdminAiGovernance(@Param("from") LocalDateTime from,
                                               @Param("aiRunCutoffAt") LocalDateTime aiRunCutoffAt);
}
