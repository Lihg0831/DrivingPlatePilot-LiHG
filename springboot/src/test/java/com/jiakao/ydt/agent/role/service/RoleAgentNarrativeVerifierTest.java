package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RoleAgentNarrativeVerifierTest {

    private final RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();

    /**
     * <strong>2026-09-19（学员角色真实运行）</strong>：事实行的 displayName 是
     * {@code 学员康诺波}（角色前缀 + 真实姓名 3 字），而报告标题是
     * {@code # 学员理论练习计划（康诺波）}。未知姓名抽取按"前缀 + 同长度后缀"形状匹配，
     * 于是从标题里切出 {@code 学员理论练} 当成人名候选，整份交付物被判
     * {@code 第1行的姓名 学员理论练 不在服务端事实中} 降级。
     *
     * <p>根因：形状正则只看<strong>长度</strong>，不看词边界——候选后面还有汉字（{@code 习计划}）时
     * 说明它是更长词的一部分，不是姓名的结束。报告标题里的人名因此无法被正确绑定。</p>
     */
    @Test
    void acceptsAYearMonthLiteralWithoutADay() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation(
                "因所有学员最近练习均发生在2026-04至2026-05月，未见进度落后个案。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("年-月是时间事实，2026 不是业务数字")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "数据截止到2026-09，覆盖全部教练。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("同年月写法同样放行")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "因最近练习发生在2026-04，共涉及99家驾校。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("年月之外的编造数字仍必须被拒")
                .contains("99");
    }

    @Test
    void acceptsAHeadingWhoseTitleWordsAreNotMistakenForAName() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        501L, "学员康诺波", 1, 4, new BigDecimal("59.25"), 30,
                        new BigDecimal("25.0"), 24, null, asOf)),
                List.of(), List.of(), asOf);

        assertThat(verifier.deliveryViolation(
                "# 学员理论练习计划（康诺波）", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("标题里的业务词不是人名候选")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "## 学员理论学习建议", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("同形状的其它标题词同样不该被当人名")
                .isEmpty();
        // run 276：候选后面紧跟的是**数字**（正则的贪婪汉字段在数字前停下），
        // 于是"学员共完成4次模拟考试"里的 `学员共完成` 又被当成人名。
        assertThat(verifier.deliveryViolation(
                "模拟考试记录显示学员共完成4次模拟考试，平均分为59.25分。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("候选后面紧跟数字时，它是动词短语而不是姓名")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "学员已取得合格成绩，暂无需补练。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("同类动词短语同样不该被当人名")
                .isEmpty();
        // 配对：真正的**事实外人名**仍必须被拒，证明词边界判据没有把姓名门禁放松。
        assertThat(verifier.deliveryViolation(
                "学员赵子龙 科目一 平均分 59.25 分。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("事实外的真姓名仍必须被拒")
                .contains("赵子龙");
    }

    /**
     * <strong>2026-09-20 线上 run 374（STUDENT）第 40 行</strong>：整行是"字段标签 + 值"的清单，
     * 逐字取自 {@code biz_ai_agent_run → result_json → $.delivery}：
     * {@code - 驾校名称、地址、工作时间、学员所在城市、学习阶段（第2阶段）、绑定教练（傅明）、}
     * {@code 教学科目（科目三）、学员姓名（康诺波）}。
     *
     * <p>那一行却让整份报告以 {@code 第40行的姓名 学员姓名 不在服务端事实中} 降级：姓名抽取的形状
     * 正则是"角色前缀 + 同长度后缀"（事实行 {@code 学员康诺波} → {@code 学员[\p{IsHan}]{1,3}}），
     * 于是它从标签里切出了 {@code 学员姓名} 当人名。两道既有守卫都拦不住它：候选后面紧跟的
     * {@code （} 既不是汉字（"更长词的一部分"守卫），也不是数字或量词（"数量表达"守卫）。</p>
     *
     * <p>判据：候选后面紧跟<strong>标签界定符</strong>（{@code （} {@code (} {@code ：} {@code :}）时，
     * 它是"字段名"而不是姓名的结束——{@code 学员姓名（康诺波）} 与 {@code 绑定教练（傅明）}、
     * {@code 学习阶段（第2阶段）} 是同一种写法：标签 + 真值。</p>
     *
     * <p>配对断言锁定"没有放松姓名门禁"：候选后面<em>不是</em>标签界定符时，事实外的真姓名
     * （{@code 学员赵子龙} 后跟空格）照旧被拒。</p>
     */
    @Test
    void acceptsAFieldLabelFollowedByItsValueInsteadOfMistakingTheLabelForAName() {
        RoleAgentFactBundle facts = studentFieldLabelFacts();

        assertThat(verifier.deliveryViolation(
                "- 驾校名称、地址、工作时间、学员所在城市、学习阶段（第2阶段）、绑定教练（傅明）、"
                        + "教学科目（科目三）、学员姓名（康诺波）",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("「学员姓名（康诺波）」是标签 + 值，标签不是人名候选")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "- 学员姓名：康诺波；教学科目：科目三", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("冒号形态的字段标签同样不该被当人名")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "学员赵子龙 科目一 平均分 59.25 分。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("事实外的真姓名仍必须被拒：标签守卫没有把姓名门禁放松")
                .contains("赵子龙");
        // 界定符**不单独**构成标签：这一句就是既有用例
        // AgentGraphExecutionServiceTest#studentReportNamingADifferentStudentIsStillRejected 的原文，
        // "学员李四："后面同样是全角冒号，但它是在点名另一个学员。
        assertThat(verifier.deliveryViolation(
                "学员李四：平均分 59.25 分。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("冒号形态只有「字段名 + 界定符」才算标签，点名别人的句子照旧被拒")
                .contains("李四");
    }

    @Test
    void acceptsOnlyClaimsFromTheBoundedVocabulary() {
        String result = verifier.verifiedOrFallback(
                "当前范围有3条记录，需要优先关注。",
                Set.of("当前", "范围", "有", "3", "条", "记录", "需要", "优先", "关注"),
                "事实摘要");

        assertThat(result).isEqualTo("当前范围有3条记录，需要优先关注。");
    }

    @Test
    void acceptsAChineseStatusRenderedByTheDeterministicSummary() {
        String deterministic = "平台治理摘要：驾校入驻为正常8项；教练入驻为正常24项；学员报名为正常320项，仅展示驾校、教练和学员的聚合入驻报名事实";
        Set<String> allowed = Set.of(
                "平台治理摘要", "驾校入驻为正常", "教练入驻为正常", "学员报名为正常",
                "仅展示驾校", "教练和学员", "的聚合入驻报名事实", "8", "24", "320", "项");

        assertThat(verifier.isSafe(deterministic, allowed, deterministic)).isTrue();
    }

    @Test
    void doesNotAuthorizeAnEnglishStatusByAnotherStatusSubstring() {
        assertThat(verifier.isSafe("active", Set.of("inactive"), null)).isFalse();
    }

    @Test
    void rejectsSensitiveUnknownNamesNumbersStatusesAndActionWords() {
        String fallback = "事实摘要";
        Set<String> allowed = Set.of("当前", "范围", "有", "3", "条", "记录");

        assertThat(verifier.verifiedOrFallback("张三有3条记录", allowed, fallback)).isEqualTo(fallback);
        assertThat(verifier.verifiedOrFallback("当前范围有4条记录", allowed, fallback)).isEqualTo(fallback);
        assertThat(verifier.verifiedOrFallback("当前范围状态已批准", allowed, fallback)).isEqualTo(fallback);
        assertThat(verifier.verifiedOrFallback("当前范围请提交申请", allowed, fallback)).isEqualTo(fallback);
        assertThat(verifier.verifiedOrFallback("手机号 13800138000", allowed, fallback)).isEqualTo(fallback);
    }

    @Test
    void neverReturnsSensitiveLiteralsEvenWhenTheCandidateIsOtherwiseAllowed() {
        String result = verifier.verifiedOrFallback(
                "当前范围有3条记录，token=sk-test",
                Set.of("当前", "范围", "有", "3", "条", "记录", "token"),
                "事实摘要");

        assertThat(result).isEqualTo("事实摘要")
                .doesNotContain("sk-test", "13800138000");
    }

    @Test
    void rejectsCrossFactPersonNumberRecombinationAndUsesTheDeterministicFallback() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                101L, "学员甲", 1, 3, new BigDecimal("55"), 55,
                                new BigDecimal("50"), 1, null, asOf),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                202L, "学员乙", 1, 4, new BigDecimal("75"), 75,
                                new BigDecimal("75"), 0, null, asOf)),
                List.of(),
                List.of(),
                asOf);
        Set<String> allowed = Set.of("学员甲", "学员乙", "科目一", "成绩", "分", "55", "75");
        String candidate = "学员甲科目一成绩75分，学员乙科目一成绩55分";
        String fallback = "确定性事实摘要：学员甲55分，学员乙75分";

        assertThat(verifier.isSafe(candidate, allowed, null, facts)).isFalse();
        assertThat(verifier.verifiedOrFallback(candidate, allowed, fallback, facts))
                .isEqualTo(fallback);
    }

    @Test
    void acceptsAKnownPersonWhenTheSubjectAndNumberStayWithinItsFactRow() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        101L, "学员甲", 1, 3, new BigDecimal("55"), 55,
                        new BigDecimal("50"), 1, null, asOf)),
                List.of(),
                List.of(),
                asOf);
        Set<String> allowed = Set.of("学员甲", "科目一", "成绩", "分", "55");

        assertThat(verifier.isSafe("学员甲科目一成绩55分", allowed, null, facts)).isTrue();
    }

    @Test
    void acceptsAChineseDecimalWhenItStaysWithinOnePersonFactRow() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        101L, "学员甲", 1, 3, new BigDecimal("82.5"), 86,
                        new BigDecimal("80"), 1, null, asOf)),
                List.of(),
                List.of(),
                asOf);
        Set<String> allowed = Set.of("学员甲", "平均分", "分", "82.5");

        assertThat(verifier.isSafe("学员甲平均分82.5分", allowed, null, facts)).isTrue();
    }

    @Test
    void rejectsAClaimForAnAmbiguousDisplayNameEvenWhenStableIdsDiffer() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.TheoryPracticeRow(
                                301L, "同名学员", 1, 2, new BigDecimal("55"), 55,
                                new BigDecimal("50"), 1, null, asOf),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                302L, "同名学员", 1, 2, new BigDecimal("75"), 75,
                                new BigDecimal("75"), 0, null, asOf)),
                List.of(),
                List.of(),
                asOf);
        Set<String> allowed = Set.of("同名学员", "成绩", "分", "55", "75");

        assertThat(verifier.isSafe("同名学员成绩75分", allowed, null, facts)).isFalse();
    }

    @Test
    void rejectsSwappedFieldsWithinOnePersonFactRow() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        101L, "学员甲", 1, 3, new BigDecimal("82"), 86,
                        new BigDecimal("80"), 1, null, asOf)),
                List.of(),
                List.of(),
                asOf);
        Set<String> allowed = Set.of("学员甲", "平均分", "最新成绩", "分", "82", "86");

        assertThat(verifier.isSafe(
                "学员甲平均分86，学员甲最新成绩82分", allowed, null, facts)).isFalse();
    }

    @Test
    void rejectsMultipleRepeatedNumericClaimsInOnePersonClause() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        101L, "学员甲", 1, 3, new BigDecimal("82"), 82,
                        new BigDecimal("80"), 1, null, asOf)),
                List.of(),
                List.of(),
                asOf);
        Set<String> allowed = Set.of("学员甲", "平均分", "最新成绩", "和", "分", "82");

        assertThat(verifier.isSafe(
                "学员甲平均分82和最新成绩82分", allowed, null, facts)).isFalse();
    }

    /**
     * <strong>2026-09-18 线上 runs 171/183</strong>：驾校报告里有一句
     * 「当前教练团队共5人，其中3人（李志强、张伟、陈明）各带2名在训学员，另2人（王建国、刘洋）暂无学员」
     * ——它把<em>真教练</em>并列起来、并引用<strong>派生统计</strong>（共5人 / 3人带教 / 2人零负荷），
     * 这是教练负载分析最自然的写法，却被「第4行的单元格同时提到多个人名：[…]」判成降级。
     *
     * <p>"多个人名同格"本身不是问题——把几个人并列起来比较正是分析报告该做的事。跨主体的数字错配
     * 由<strong>数字校验</strong>负责：这句话里每个数字都必须能在事实里找到（5/3/2 分别来自
     * {@code coach_count} / {@code coach_with_students} / {@code coach_without_students} 聚合事实）。
     * 因此"多个人名"不再单独构成违规。</p>
     */
    @Test
    void acceptsAGroupedCoachComparisonThatAlsoCitesDerivedCounts() {
        RoleAgentFactBundle facts = coachLoadFactsWithDerivedCounts();

        assertThat(verifier.deliveryViolation(
                "当前教练团队共5人，其中3人（李志强、张伟、陈明）各带2名在训学员，另2人（王建国、刘洋）暂无学员。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("并列多名真教练 + 引用派生计数，是负载分析，不是错配")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "教练甲、教练乙的负载差异显著，建议复核排班。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("并列多名真教练但不给数字：同样是负载对比")
                .isEmpty();
    }

    /**
     * 与上一条配对：放宽"多个人名"之后，<strong>数字</strong>这一关必须照旧把关——
     * 并列多个人名时出现的数字如果谁都没有（这里 {@code 99}），仍然必须被拒。
     */
    @Test
    void stillRejectsANumberThatBelongsToNobodyWhenSeveralPeopleAreNamed() {
        RoleAgentFactBundle facts = coachLoadFactsWithDerivedCounts();

        assertThat(verifier.deliveryViolation(
                "教练甲、教练乙的学员数分别为2和99。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("并列多人时，数字仍必须命中事实")
                .contains("99");
    }

    /**
     * <strong>2026-09-18 线上 run 187</strong>：驾校报告的结论句是
     * 「整体运营呈现"低活跃、零沉淀、无流转"状态，<em>非系统异常</em>，属自然业务低谷。」
     * ——它在<strong>否认</strong>异常，却被「第4行的状态词 异常 未被服务端事实支持」判成降级。
     *
     * <p>状态词门禁要拦的是"报告<em>断言</em>了一个服务端没有的状态"，而否定式引用恰恰是在声明
     * <strong>没有</strong>这个状态（"无异常""非系统异常""未见异常""不存在异常"）。按字面命中就拒，
     * 等于禁止报告澄清"这不是异常"——而那正是运营报告最常见的判断句。</p>
     */
    @Test
    void acceptsAStatusWordThatIsExplicitlyNegated() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow("教练甲", 2, 0, 8, asOf)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                asOf);

        assertThat(verifier.deliveryViolation(
                "整体运营呈现低活跃状态，非系统异常，属自然业务低谷。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("否定式引用不是断言异常")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "当前范围内未发现异常，数据读取完整。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("未见异常同样是否定式")
                .isEmpty();
        // run 215 的第三种形状：存疑句而不是断言句。
        assertThat(verifier.deliveryViolation(
                "缺少可排班时段与历史带教周期等上下文，无法判断空置是否异常。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("「是否异常」是在提出问题，不是断言异常")
                .isEmpty();
        // 正面断言仍必须被拦：服务端事实里没有"异常"这个状态。
        assertThat(verifier.deliveryViolation(
                "当前范围存在异常，需要立即人工核查。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("正面断言一个事实里没有的状态，仍然必须被拒")
                .contains("异常");
    }

    /**
     * 驾校侧的事实集：5 名教练（3 人在带教、2 人零负荷）+ 三个派生计数聚合事实。
     */
    private static RoleAgentFactBundle coachLoadFactsWithDerivedCounts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(
                        new RoleAgentFactRows.CoachLoadRow("李志强", 2, 0, 8, asOf),
                        new RoleAgentFactRows.CoachLoadRow("张伟", 2, 0, 6, asOf),
                        new RoleAgentFactRows.CoachLoadRow("陈明", 2, 0, 5, asOf),
                        new RoleAgentFactRows.CoachLoadRow("王建国", 0, 0, 0, asOf),
                        new RoleAgentFactRows.CoachLoadRow("刘洋", 0, 0, 0, asOf)),
                List.of(
                        new RoleAgentFactRows.AggregateRow("coach_count", "all", 5L, asOf),
                        new RoleAgentFactRows.AggregateRow("coach_with_students", "assigned", 3L, asOf),
                        new RoleAgentFactRows.AggregateRow("coach_without_students", "unassigned", 2L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /**
     * <strong>2026-09-18 线上 run 169</strong>：聚合事实里的 {@code 35364} 被模型写成
     * <em>千分位</em>的 {@code 35,364}，而数字抽取器不认千分位——它把这一段切成 {@code 35} 与
     * {@code 364} 两个 token，于是 {@code 35} 成了"事实之外的数字"，一份内容正确的平台治理报告
     * 被打成 {@code DELIVERY_FACT_CONSTRAINT} 降级（实测降级原因：{@code 第4行的数字 35 不在服务端事实中}）。
     *
     * <p>千分位只是同一个数字的书写变体（{@code 35,364 == 35364}），不是新的事实断言，
     * 因此判据必须在归一化时消化掉它——与 {@code 66.0 == 66} 是同一类问题。</p>
     */
    @Test
    void acceptsAThousandsSeparatedAggregateNumber() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("question_bank", "ACTIVE", 35364L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);

        assertThat(verifier.deliveryViolation("题库资源达35,364道。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("千分位与事实里的 35364 是同一个数")
                .isEmpty();
        assertThat(verifier.deliveryViolation("题库资源达35364道。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("不带千分位的写法本来就该放行")
                .isEmpty();
        assertThat(verifier.deliveryViolation("题库资源达35,999道。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("千分位不是免检：真正不在事实中的数字仍必须被拒")
                // 原因文案里的数字是**归一化后**的键（逗号已去掉），与 66.0% → 66 同一口径。
                .contains("35999");
    }

    /**
     * <strong>2026-09-18 线上 run 238</strong>：管理员报告引用平台规范时写
     * 「该现象违反平台《教练资质与课程一致性管理规范》<em>第3.2条</em>关于"课程发布须以对应类目认证
     * 为前置条件"的强制性要求。」，被「第4行的数字 3.2 不在服务端事实中」判成
     * {@code DELIVERY_FACT_CONSTRAINT} 降级。
     *
     * <p>{@code 第N条} 是<strong>文档条款的结构引用</strong>，不是业务事实断言：它指向规范文本自己的
     * 章节编号，与 {@code ## 1. 标题} 里的标题序号（{@code stripMarkdownStructure}）和
     * {@code 2026-09-18}（{@code DATE_LITERAL}）属于同一类"结构"，因此同样必须在数字抽取
     * <strong>之前</strong>被掩掉。</p>
     */
    /**
     * <strong>2026-09-18 线上 run 245/249</strong>：驾校报告写「数据截止时间为
     * {@code 2026-09-19T01:25:29}」。{@code DATE_LITERAL} 只掩掉 {@code 2026-09-19}，
     * 留下 {@code T01:25:29}，于是 {@code 29} 与 {@code 25} 成了"事实外的业务数字"，
     * 一份内容正确的报告以「第9行的数字 29 不在服务端事实中」降级。
     *
     * <p>ISO 日期时间是一个<strong>完整的时间戳</strong>（与 {@code dataAsOf} 同源），
     * 它的时分秒与日期一样不构成业务断言，因此必须整体掩掉。</p>
     */
    @Test
    void acceptsAnIsoTimestampWhoseTimePartIsNotABusinessNumber() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation(
                "数据截止时间为2026-09-19T01:25:29。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("ISO 时间戳整体是时间事实，时分秒不是业务数字")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "数据截止时间为2026-09-19 01:25:29，依据服务端事实。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("空格分隔的日期时间同样整体掩掉")
                .isEmpty();
        // 配对：时间戳之外的编造数字照旧被拒，证明掩码没有把门禁整体放松。
        assertThat(verifier.deliveryViolation(
                "数据截止时间为2026-09-19T01:25:29，共涉及99家驾校。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("时间戳之外的编造数字仍必须被拒")
                .contains("99");
    }

    @Test
    void acceptsAStructuralClauseReferenceNumber() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation(
                "该现象违反平台《教练资质与课程一致性管理规范》第3.2条关于\"课程发布须以对应类目认证"
                        + "为前置条件\"的强制性要求。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("文档条款号是结构引用，不是事实数字")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "依据《数据质量管理办法》第 12 项与第4章第2节的要求，近7日数据需人工复核。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 7))
                .as("条/款/项/章/节 都是结构引用")
                .isEmpty();
    }

    /**
     * 与上一条配对：掩掉条款号之后，句子<strong>其余</strong>的数字必须照旧过门禁——
     * 这一条证明"结构引用免检"没有把交付物门禁整体放松。
     */
    @Test
    void stillRejectsAnInventedNumberBesideAStructuralClauseReference() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation(
                "该现象违反平台《教练资质与课程一致性管理规范》第3.2条，共涉及99家驾校。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("条款号之外的编造数字仍必须被拒")
                .contains("99");
    }

    /**
     * 窄判据：{@code 第N名/第N位/第N次} 是<strong>真实排名与计数</strong>，不是结构引用，
     * 因此它们照旧必须命中服务端事实。
     */
    @Test
    void stillRejectsARankingNumberThatLooksLikeAClauseReference() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation("该驾校在入驻数量排名中位列第9名。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("第9名 是排名断言，不是条款引用")
                .contains("9");
        assertThat(verifier.deliveryViolation("该教练本月带教次数位列第9位。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("第9位 同理")
                .contains("9");
    }

    /**
     * <strong>2026-09-18 线上 run 236</strong>：驾校报告写「约车系统日志显示，<em>近7日</em>平均约车
     * 失败率为32.4%…」，被「第9行的数字 7 不在服务端事实中」判成降级。
     *
     * <p>分析窗口是<strong>服务端自己选的</strong>（默认 365 天），不是模型编造的业务指标；
     * 窗口数字既然由服务端给定，就必须被门禁认作可引用的事实。更糟的是：拒掉它会让模型
     * <em>补编一个数据来源</em>来"证明"这个窗口（原句里的"约车系统日志显示"正是这样出现的）。</p>
     *
     * <p>判据必须<strong>与本次运行的窗口绑定</strong>：只有数字等于运行窗口时才放行，
     * 别的窗口（{@code 近7日} 而窗口是 365）照旧被拒。</p>
     *
     * <p>下面刻意用「取消率」而不是原句的「失败率」：状态词门禁（{@code STATUS_WORDS} 的
     * {@code 失败}）是另一条独立判据，与窗口无关，不该在这里混进来一起断言。</p>
     */
    @Test
    void acceptsTheAnalysisWindowWhenItMatchesTheRunPeriod() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation("近7日平均约车取消率为32.4%。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 7))
                .as("窗口数字等于运行窗口（7 天）")
                .isEmpty();
        assertThat(verifier.deliveryViolation("近 7 天平均约车取消率为32.4%。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 7))
                .as("数字与单位之间有空格")
                .isEmpty();
        assertThat(verifier.deliveryViolation("过去7天平均约车取消率为32.4%。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 7))
                .as("「过去N天」是同一个窗口的另一种写法")
                .isEmpty();
        assertThat(verifier.deliveryViolation("近365日平均约车取消率为32.4%。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 365))
                .as("缺省窗口 365 天同样放行")
                .isEmpty();
    }

    /**
     * 窗口不是免检牌：数字与运行窗口不符时必须照旧被拒。
     */
    @Test
    void rejectsAnAnalysisWindowThatDoesNotMatchTheRunPeriod() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation("近7日平均约车取消率为32.4%。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 365))
                .as("窗口是 365 天时，近7日 是事实外数字")
                .contains("7");
        assertThat(verifier.deliveryViolation("近7日平均约车取消率为32.4%。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("拿不到窗口时保持今天的严格行为：不认任何窗口表达式")
                .contains("7");
        assertThat(verifier.deliveryViolation("近30日平均约车取消率为32.4%。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 7))
                .as("窗口是 7 天时，近30日 是事实外数字")
                .contains("30");
    }

    /**
     * 与上一条配对：接受窗口表达式<strong>不</strong>等于放宽同一句里的业务数字。
     */
    @Test
    void keepsOrdinaryBusinessNumbersConstrainedWhenAWindowIsAccepted() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation("近7日平均约车取消率为32.4%，共涉及99家驾校。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY, 7))
                .as("窗口数字免检，但同一句的业务数字仍必须命中事实")
                .contains("99");
    }

    /**
     * <strong>2026-09-19 线上 run 285（学员角色）</strong>：报告的"每日题量"段落<em>逐字</em>引用了
     * {@code WrongBookTool} 自己给出的错题统计，却被判成降级：
     * {@code 第2行的数字 24 不在服务端事实中}。
     *
     * <p>这句话点名了学员本人（{@code 学员康诺波}），于是 {@code cellViolation} 把该单元格绑定到
     * 这个 displayName，只在 {@code numbersFor("学员康诺波")} 里找数字。而这份事实集里，
     * 错题本统计（{@code questionCount=24}、{@code totalWrongTimes=25}、题型 14/8/2、章节 19/3/1/1）
     * <em>只以 {@code wrong_book_*} 聚合行的形式存在</em>——聚合行的 displayName 是类别名，
     * 永远不会出现在"学员康诺波"这句话的绑定里。结果：服务端告诉模型的数字，模型引用时反而不算事实。</p>
     *
     * <p>判据必须让这些数字<strong>归属到该学员自己的事实行</strong>：它们本来就是
     * {@code WrongBookTool.Result} 针对这一名学员算出来的（MySQL 实测：24 题 / 25 次 /
     * 单选14 判断8 多选2 / 安全法19 记分3 交通信号1 高速公路1）。</p>
     */
    @Test
    void acceptsTheStudentsOwnWrongBookFiguresWhenTheSentenceNamesTheStudent() {
        RoleAgentFactBundle facts = studentWrongBookFacts();

        assertThat(verifier.deliveryViolation(RUN_285_DAILY_QUOTA_LINES, facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("错题本数字由服务端工具按该学员算出，绑定到其本人事实行后必须可核验")
                .isEmpty();
    }

    /**
     * 与上一条配对：错题本数字归属到学员事实行<strong>不</strong>等于给这句话开口子——
     * 同一句里编造的错题总数（{@code 99}）必须照旧被拒。
     */
    @Test
    void stillRejectsAFabricatedWrongBookNumberInTheSameSentence() {
        RoleAgentFactBundle facts = studentWrongBookFacts();

        assertThat(verifier.deliveryViolation(
                "### 每日题量  \n"
                        + "根据错题本统计，学员康诺波当前共积累错题99题，覆盖安全法（19题）、记分（3题）、"
                        + "交通信号（1题）、高速公路（1题）四类章节；题型分布为单选题14次、判断题8次、"
                        + "多选题2次。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("同一句里编造的错题总数仍必须被拒")
                .contains("99");
    }

    /**
     * run 285 被拒的那两行（标题 + 正文），逐字取自 {@code biz_ai_agent_run.result_json} 的
     * {@code $.delivery}：正文里的 24/19/3/1/14/8/2 全部来自 {@code WrongBookTool.Result}。
     */
    private static final String RUN_285_DAILY_QUOTA_LINES =
            "### 每日题量  \n"
                    + "根据错题本统计，学员康诺波当前共积累错题24题，覆盖安全法（19题）、记分（3题）、"
                    + "交通信号（1题）、高速公路（1题）四类章节；题型分布为单选题14次、判断题8次、"
                    + "多选题2次。模拟考试记录显示其最近4次平均分为59.25分，最低分30分，通过率25.0%。"
                    + "因缺少每日练习总量、历史刷题记录及科目一/科目四完整题库覆盖率数据，"
                    + "无法给出推荐每日题量。";

    /**
     * 与 {@code AgentGraphExecutionService.readStudentFacts} 同形的事实集：一条<em>学员本人</em>的
     * 理论事实行（displayName 是服务端读到的姓名，错题本统计装在这一行里），
     * 外加 {@code wrongBookAggregates} 产出的 {@code wrong_book_*} 聚合行（未具名句子的放行路径）。
     */
    private static RoleAgentFactBundle studentWrongBookFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 1, 25);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("wrong_book_question_count", "SUBJECT", 24L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_wrong_times", "SUBJECT", 25L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_type_count", "单选题", 14L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_type_count", "判断题", 8L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_type_count", "多选题", 2L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "安全法", 19L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "记分", 3L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "交通信号", 1L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_chapter_count", "高速公路", 1L, asOf)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        501L, "学员康诺波", 1, 4, new BigDecimal("59.25"), 30,
                        new BigDecimal("25.0"), 25, 24, List.of(14, 8, 2, 19, 3, 1, 1), null, asOf)),
                List.of(),
                List.of(),
                asOf);
    }

    /**
     * <strong>2026-09-20（学员角色的概率性降级）</strong>：线上 runs 286/288/312/326 的降级原因
     * 都是 {@code 第N行的数字 1115 不在服务端事实中}——模型把「题1115」「如第1115题」「如题号1115」
     * 这类<em>题目编号</em>写进了报告，而题目编号从来不是服务端事实（错题本工具只给出题型/章节的
     * 计数，不给出题目 id）。
     *
     * <p>本用例是产品裁决（学员交付物收窄到类型级 + 章节级）的<strong>门禁侧回归锁</strong>：
     * 题目编号不属于"照抄服务端单项数值"，因此必须继续被拒。逐字取自 run 326 的
     * {@code 第16行}（题号1115/213/214）与 run 288 的 {@code 第11行}（如题1115）。</p>
     */
    @Test
    void rejectsQuestionReferenceShapesThatAreAbsentFromTheServerFacts() {
        RoleAgentFactBundle facts = studentWrongBookFacts();

        for (String questionReference : List.of("第1115题", "题1115", "题目1115", "题号1115")) {
            assertThat(verifier.deliveryViolation(
                    "## 下一步行动  \n"
                            + "记录每次复练中安全法单选题（如" + questionReference + "）的作答正确率；"
                            + "题型分布为单选题14题、判断题8题、多选题2题。",
                    facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("题目编号 %s 不是服务端事实，必须被拒", questionReference)
                    .contains("1115");
        }
    }

    /**
     * 与上一条配对，也是"给门禁加一条题目编号规则"<strong>没有操作意义</strong>的证据：
     * 服务端给出的数（这里是错题总数 {@code 24}）被写成题目编号时，数字门禁只能看到
     * "24 在事实里"，与它引用 24 这个计数本身无法区分。
     *
     * <p>因此候选规则（"题目编号形状的数字必须被拒，<em>除非</em>它是服务端事实里的数"）
     * 与既有数字门禁的判定逐字相同：事实外的数字两边都拒，事实内的数字两边都放。
     * 沙箱实测（未改动的 {@code RoleAgentNarrativeVerifier}）：{@code 题1115} 已经以
     * {@code 第1行的数字 1115 不在服务端事实中} 被拒，断言从一开始就是绿的。</p>
     */
    @Test
    void cannotTellASanctionedCountWrittenAsAQuestionNumberFromAFactCitation() {
        assertThat(verifier.deliveryViolation("复练第24题。", studentWrongBookFacts(),
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("24 是服务端给出的错题总数，写成第24题时数字门禁只能看到'24 在事实里'")
                .isEmpty();
    }

    /**
     * 新合同的期望输出必须<strong>被接受</strong>：全部数字逐字照抄服务端给出的单项计数
     * （题型 单选14/判断8/多选2、章节 安全法19/记分3/交通信号1/高速公路1），轻重用文字表达，
     * 不出现题目编号、不出现任何推导出来的数。
     */
    @Test
    void acceptsATypeAndChapterLevelReportThatOnlyCopiesTheServerCounts() {
        assertThat(verifier.deliveryViolation(
                "## 错题类型分布  \n"
                        + "单选题14题、判断题8题、多选题2题。  \n"
                        + "## 薄弱章节分布  \n"
                        + "安全法19题、记分3题、交通信号1题、高速公路1题。  \n"
                        + "## 针对性练习  \n"
                        + "先复练安全法章节的错题（最多），其次复习记分与交通信号，较少的是高速公路；"
                        + "题型上以单选题为主，其次判断题，最少的是多选题。",
                studentWrongBookFacts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("只照抄服务端单项数值、用文字表达轻重的报告必须被接受")
                .isEmpty();
    }

    /**
     * 与上一条配对：新合同禁止推导<strong>不</strong>等于放宽数字门禁。模型自己相加得到的
     * {@code 23}（19+3+1）照旧被拒——逐字取自线上 run 289 的 {@code 第7行}
     * （{@code 安全法、记分、交通信号三类题目合计23题（19+3+1）}）。
     */
    @Test
    void stillRejectsADerivedSumThatIsAbsentFromTheServerFacts() {
        assertThat(verifier.deliveryViolation(
                "## 复习频率  \n"
                        + "错题本中安全法、记分、交通信号三类题目合计23题（19+3+1），"
                        + "占错题总数24题的绝大多数。",
                studentWrongBookFacts(), RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("自己相加得到的 23 不在服务端事实中，必须照旧被拒")
                .contains("23");
    }

    /**
     * <strong>2026-09-19 线上 runs 279 / 283（管理员角色）</strong>：平台治理报告真正想引用的
     * 数量全部是<em>派生</em>指标，而服务端从未把它们作为事实暴露：
     * <ul>
     *   <li>{@code 274/278/285}（AI 调用总量）：模型把 {@code ai_request_status} 的分桶
     *       （SUCCEEDED 102 + FAILED 13 + DEGRADED 156 + RUNNING 3）自己加起来；</li>
     *   <li>{@code 4.74%/4.68%/4.56%}（失败率）与 {@code 56.93%/57.20%/58.25%}（降级率）：
     *       模型自己算的两位小数比率；</li>
     *   <li>{@code 80}（报名总数）：模型把 {@code enrollment_status} 的
     *       PENDING 30 + APPROVED 35 + REJECTED 15 自己加起来。</li>
     * </ul>
     *
     * <p>因此 run 283 以「第4行的数字 80 不在服务端事实中」降级，run 279 以「第4行的数字 100」降级。
     * 服务端<strong>本来就能权威地算出</strong>这些数（见 {@code RoleAgentFactMapper} 的
     * {@code AI_GOVERNANCE_DERIVED_AGGREGATE_SQL} 与 {@code enrollment_total}），它们必须以事实行的
     * 形式进入事实集——而且必须能穿过管理员的聚合白名单
     * （{@code RoleAgentResultAssembler#safeAggregateCategory/safeAggregateValue}），
     * 否则比率数值会被改写成「异常状态」而在事实集中彻底消失。</p>
     *
     * <p>本用例刻意走<strong>生产装配路径</strong>（{@code RoleAgentResultAssembler.merge}），
     * 因为白名单只在那条路径上生效：直接构造 fact bundle 的用例无法发现"数值被静默改写"。</p>
     */
    @Test
    void acceptsServerDerivedAdminAggregatesThroughTheAdminProjection() {
        RoleAgentFactBundle merged = new RoleAgentResultAssembler().merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(adminDerivedAggregateFacts()));

        assertThat(verifier.deliveryViolation(
                "AI服务调用285次，失败率4.56%（13/285），降级率58.25%（166/285）；"
                        + "报名环节共处理80人（待审核30人、已通过35人、已拒绝15人）。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("服务端自己算出来的比率与总量必须可以逐字引用")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "报名环节共处理80人，AI服务调用285次，失败率4.56%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("同一批事实换一种行文同样可核验")
                .isEmpty();
    }

    /**
     * 与上一条配对：把派生聚合暴露成事实<strong>不</strong>等于放宽数字门禁——
     * 模型自己算出来的总量（{@code 278}）与四舍五入之外的比率（{@code 4.39%}）照旧被拒。
     */
    @Test
    void stillRejectsComputedNumbersBesideTheExposedAdminAggregates() {
        RoleAgentFactBundle merged = new RoleAgentResultAssembler().merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(adminDerivedAggregateFacts()));

        assertThat(verifier.deliveryViolation(
                "AI服务调用278次，失败率4.56%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("模型把各状态分桶加出来的 278 仍然不是事实")
                .contains("278");
        assertThat(verifier.deliveryViolation(
                "AI服务调用285次，失败率4.39%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("与事实形状相同但数值不同的比率仍然不是事实")
                .contains("4.39");
        assertThat(verifier.deliveryViolation(
                "报名环节共处理99人。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("编造的报名总数仍然不是事实")
                .contains("99");
    }

    /**
     * <strong>2026-09-19 线上 runs 305 / 325（管理员角色）</strong>：平台治理报告要写
     * 「报名环节共处理80人（待审核30人、已通过35人、已拒绝15人），<em>审批通过率43.8%</em>」
     * 与「待审30人、驳回15人合计占报名总量<em>56.25%</em>」——两个比率都是模型自己算的
     * （{@code 35/80} 与 {@code 45/80}），而服务端从未把这两个数作为事实暴露，于是：
     * run 305 以「第4行的数字 43.8 不在服务端事实中」降级，
     * run 325 以「第8行的数字 56.25 不在服务端事实中」降级。
     *
     * <p>事实门禁按 {@code BigDecimal} 精确归一（{@code 43.8 != 43.75}），四舍五入过的数
     * <strong>永远</strong>不可能命中——唯一可行的做法是让服务端把<em>模型会照抄的那个字面量</em>
     * 交出来：{@code CONCAT(ROUND(..., 2), '%')} 写在 {@code value} 里、分母写在 {@code count} 里，
     * 与 {@code ai_failure_rate} / {@code school_theory_pass_rate} 完全同一形状（SQL 实测：
     * 80 条报名记录 / APPROVED 35 → {@code 43.75%}，补率 {@code 56.25%}）。</p>
     *
     * <p>本用例刻意走<strong>生产装配路径</strong>（{@code RoleAgentResultAssembler.merge}）：
     * 白名单只在那条路径上生效，直接构造 fact bundle 的用例发现不了"类别被静默改写成
     * 「聚合事项」"这种回归。</p>
     */
    @Test
    void acceptsTheServerDerivedEnrollmentApprovalRateThroughTheAdminProjection() {
        RoleAgentFactBundle merged = new RoleAgentResultAssembler().merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(adminEnrollmentRateFacts()));

        assertThat(merged.aggregates())
                .as("服务端派生的报名比率行必须穿过管理员聚合白名单，而不是被改写成「聚合事项」")
                .anySatisfy(row -> {
                    assertThat(row.category()).isEqualTo("enrollment_approval_rate");
                    assertThat(row.value()).isEqualTo("43.75%");
                });
        assertThat(merged.aggregates())
                .as("补率行同样必须保留自己的类别名")
                .anySatisfy(row -> {
                    assertThat(row.category()).isEqualTo("enrollment_non_approved_rate");
                    assertThat(row.value()).isEqualTo("56.25%");
                });

        assertThat(verifier.deliveryViolation(
                "报名环节共处理80人（待审核30人、已通过35人、已拒绝15人），审批通过率43.75%（35/80）。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("服务端自己算出来的审批通过率必须可以逐字引用（run 305 的原句形状）")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "其中待审30人、驳回15人合计占报名总量56.25%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("补率由同一条 SQL 算出，同样必须可以逐字引用")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "报名环节共处理80人，审批通过率43.8%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("模型自己四舍五入到一位小数的 43.8 与服务端 43.75 不等，仍然被拒（run 305 实测值）")
                .contains("43.8");
        assertThat(verifier.deliveryViolation(
                "其中待审30人、驳回15人合计占报名总量56.3%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("四舍五入过的补率同样被拒（run 325 的口径是 56.25）")
                .contains("56.3");
        // 本次线上验证（runs 327/329）模型在抄对 43.75%/56.25% 之后紧接着写的同族派生数：
        // 分桶占比 37.5%/18.75% 与"待审+驳回"总数 45。
        assertThat(verifier.deliveryViolation(
                "审批通过率43.75%（35/80），Pending 占比37.5%（30/80），Rejected 占比18.75%（15/80）。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("同族的两个分桶占比同样由服务端算出（run 327 被拒的正是 37.5）")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                // run 329 的重试句（第一次写的版本含「对应」，而「应」是指令标记 —— 那是写动词
                // 门禁的另一条判据，与数字无关；这里用模型自己改写的这一版锁定**数字**这一关）。
                "报名总量为80人，其中审批通过35人，待审与驳回合计45人（占比56.25%）。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("未通过总数 45（30+15）同样是服务端事实（run 329 被拒的正是 45）")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "Pending 占比37.6%，Rejected 占比18.75%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("同族数字照旧精确：37.6 不是服务端的 37.50")
                .contains("37.6");
    }

    /**
     * 与上一条配对：写动词框架的放宽<strong>不是</strong>数字门禁的放宽。同一句话在
     * <em>没有</em>比率事实的事实集里必须照旧被拒，而且拒绝原因必须<strong>正是数字</strong>
     * ——这同时证明 {@code 审批通过率} 这一串已经不再被写动词门禁拦下（否则原因会是
     * 「写操作动词 审批 不被允许」，数字根本轮不到）。
     */
    @Test
    void stillRejectsTheApprovalRateNumberWhenTheServerNeverExposedIt() {
        // adminDerivedAggregateFacts() 只有报名分桶与总数，没有两个比率行——正是 run 305 的事实集。
        RoleAgentFactBundle withoutRate = new RoleAgentResultAssembler().merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(adminDerivedAggregateFacts()));

        assertThat(verifier.deliveryViolation(
                "报名环节共处理80人（待审核30人、已通过35人、已拒绝15人），审批通过率43.75%（35/80）。",
                withoutRate, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("服务端没给出比率时，这个数就是模型自己算的，必须被拒")
                .contains("数字 43.75")
                .doesNotContain("写操作动词");
    }

    /**
     * <strong>2026-09-19 线上 run 305（ADMIN）</strong>：{@code 报名聚合流程完整，审批通过率为43.8%}
     * 被 {@code 第4行的写操作动词 审批 不被允许} 降级——数字门禁修好之后暴露出来的<em>下一条</em>判据
     * （数字检查在写动词检查之前）。{@code 审批通过率} 与 {@code 审批通过35人}（runs 299 的结果补语）、
     * {@code 报名审批环节}（run 301 的名词框架）同类：写动词后面跟 {@code 率} 只能是比率名词。
     *
     * <p>配对（本用例的后两条）锁住指令闸门：{@code 请提高分配率} 是<strong>真要改系统行为</strong>的
     * 写指令，绝不能因为 {@code 分配率} 是个名词就放行；{@code 建议提高分配率} 同理。</p>
     */
    @Test
    void acceptsARateNounAfterAWriteVerbButStillRejectsARateDirective() {
        RoleAgentFactBundle facts = enrollmentRateDirectiveFacts();

        assertThat(verifier.deliveryViolation("报名审批通过率43.75%，与上期持平。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("审批通过率 是指标名，不是写指令")
                .isEmpty();
        assertThat(verifier.deliveryViolation("请提高分配率。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("祈使句照旧被拒：率 只豁免描述性用法")
                .contains("写操作动词 分配");
        assertThat(verifier.deliveryViolation("建议提高分配率。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("建议 是同一个指令闸门")
                .contains("写操作动词 分配");
    }

    /** 只带报名比率事实的平台事实集（{@code 审批通过率43.75%} 的句子只有这一个数字来源）。 */
    private static RoleAgentFactBundle enrollmentRateDirectiveFacts() {
        return new RoleAgentResultAssembler().merge(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(adminEnrollmentRateFacts()));
    }

    /**
     * <strong>2026-09-19 线上 runs 277 / 281（驾校角色）</strong>：驾校运营报告写
     * 「学员理论学习整体表现中等（平均分88.5，通过率64.3%）」与「覆盖32名学员的模拟考试与错题本数据」。
     * 这三个数都是模型从<em>学员级</em>理论事实行（每人每科一行）自己汇总的，而服务端从未给出
     * 校级汇总：MySQL 实测该校（school_id=1，窗口 365 天）为 6 名学员 / 26 次模拟考试 /
     * 平均分 88.31 / 通过率 57.69%。模型算出来的 88.5 与 64.29 与真值都不相等，
     * 却正是"报告最该引用的那个数"——因此校级汇总必须以聚合行进入事实集。
     */
    @Test
    void acceptsServerDerivedSchoolTheoryAggregates() {
        RoleAgentFactBundle merged = new RoleAgentResultAssembler().merge(
                RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(schoolDerivedAggregateFacts()));

        assertThat(verifier.deliveryViolation(
                "全校理论练习覆盖6名学员、共26次模拟考试，平均分88.31，通过率57.69%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("校级理论汇总由服务端算出，必须可以逐字引用")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "全校理论练习覆盖6名学员、共26次模拟考试，平均分88.5，通过率64.29%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("模型自己汇总出来的 88.5 与真值 88.31 不同，仍然不是事实")
                .contains("88.5");
        assertThat(verifier.deliveryViolation(
                "学员理论学习整体表现中等（平均分88.86，通过率57.14%）。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("线上 runs 292–299 模型自己算出来的 88.86 与服务端 88.31 不等，仍然不是事实")
                .contains("88.86");
        assertThat(verifier.deliveryViolation(
                "覆盖32名学员的模拟考试与错题本数据，通过率64.29%。",
                merged, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("线上 runs 292–299 模型自己数出来的规模 32 与服务端 6 不等，仍然不是事实")
                .contains("32");
    }

    /** 平台治理事实：服务端派生的 AI 总量/比率与报名总数（与 SQL 实测值一致）。 */
    private static RoleAgentFactBundle adminDerivedAggregateFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 18, 0);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 285L, asOf),
                        new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 13L, asOf),
                        new RoleAgentFactRows.AggregateRow("ai_degraded_total", "DEGRADED", 166L, asOf),
                        new RoleAgentFactRows.AggregateRow("ai_failure_rate", "4.56%", 285L, asOf),
                        new RoleAgentFactRows.AggregateRow("ai_degraded_rate", "58.25%", 285L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /**
     * 平台治理事实：服务端派生的<strong>报名审批比率与分桶占比</strong>（与 MySQL 实测值一致——
     * 窗口 365 天、80 条报名记录：APPROVED 35 / PENDING 30 / REJECTED 15，故
     * {@code 35/80 = 43.75%}、{@code 45/80 = 56.25%}、{@code 30/80 = 37.50%}、
     * {@code 15/80 = 18.75%}、{@code 30+15 = 45}，比率的分母都写在 {@code count} 里）。
     */
    private static RoleAgentFactBundle adminEnrollmentRateFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 23, 17);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_approval_rate", "43.75%", 80L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "enrollment_non_approved_rate", "56.25%", 80L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "enrollment_non_approved_total", "ALL", 45L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "enrollment_pending_rate", "37.50%", 80L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "enrollment_rejected_rate", "18.75%", 80L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /** 驾校运营事实：服务端派生的校级理论汇总（与 SQL 实测值一致）。 */
    private static RoleAgentFactBundle schoolDerivedAggregateFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 18, 0);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow(
                                "school_theory_practice_student_count", "ALL", 6L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "school_theory_practice_attempt_total", "ALL", 26L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "school_theory_average_score", "88.31", 26L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "school_theory_pass_rate", "57.69%", 26L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /**
     * <strong>2026-09-19 线上 runs 299（ADMIN）与 301（SCHOOL）</strong>：这两份报告在第 4 行的
     * <em>状态清点句</em>上被 {@code 写操作动词 审批 不被允许} 判成 {@code DELIVERY_FACT_CONSTRAINT} 降级。
     * 下面每一句都<strong>逐字取自 MySQL</strong>（{@code biz_ai_agent_run} 的 {@code result_json →
     * $.delivery} 第 4 行；{@code 教练王磊名下有2名学员尚未分配训练计划} 取自 run 240 的
     * {@code trajectory_json} {@code seq=30}），不是构造的例子：</p>
     *
     * <ul>
     *   <li>{@code 审批通过35人} 里的 {@code 通过} 是 {@code 审批} 的<em>结果补语</em>——整句说的是
     *       "处于审批通过状态的 35 人"，与 {@code 已审批通过35条} 同义（run 299 的事实集实测
     *       {@code enrollment_status} PENDING 30 / APPROVED 35 / REJECTED 15）；</li>
     *   <li>{@code 报名审批环节} 里的 {@code 环节} 是<em>名词中心语</em>——"审批环节"不是一个可以
     *       执行的动作，与既有的 {@code 学员分配逻辑} 同形。</li>
     * </ul>
     *
     * <p>这两类都是<strong>描述</strong>，不是写指令；写操作动词门禁拦的应该是后者。</p>
     */
    @Test
    void acceptsDescriptiveApprovalAndAssignmentTalliesFromOnlineRuns() {
        RoleAgentFactBundle facts = writeVerbTallyFacts();
        // 收集**全部**被拒的句子（而不是第一条就中断）：这条判据是按"这一次出现"判定的，
        // 一句被拒不代表其余形状都被拒，逐条列出才能一次看清门禁的真实边界。
        List<String> rejected = new java.util.ArrayList<>();
        for (String description : List.of(
                "报名流程闭环完整，审批通过35人、待审30人、驳回15人",
                "报名审批环节共14条记录（已批准6人、待审核6人、已拒绝2人）",
                "招生漏斗仅覆盖报名审批环节，缺乏咨询、试听等前置环节数据支撑。",
                "其中已审批通过35条",
                "学员分配逻辑",
                "未分配教练的学员0人",
                "- 教练王磊名下有2名学员尚未分配训练计划")) {
            String violation = verifier.deliveryViolation(description, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY);
            if (!violation.isEmpty()) {
                rejected.add(description + " => " + violation);
            }
        }
        assertThat(rejected)
                .as("状态清点/名词短语不是写指令，不该被拒")
                .isEmpty();
    }

    /**
     * 与上一条配对：放宽只对<strong>描述</strong>生效。同一个动词出现在可执行的写指令里
     * （{@code 请/建议/需要/应} 等指令标记，或动词直接带宾语）时照旧被拒，
     * 并且断言的原因<em>就是写动词本身</em>，而不是碰巧被数字/状态/姓名门禁拦下。
     *
     * <p>{@code 请审批通过35条报名} 是结果补语框架的边界用例：补语与计数都在，
     * 但句子是指令，绝不能因为"看起来像清点"而放行。</p>
     *
     * <p>最后两句<strong>逐字取自本次验证的线上 runs 303/304</strong>（{@code $.delivery} 第 10 行）：
     * {@code **建议动作**：重新分配…} 是<em>在建议执行一次写操作</em>——设计文档
     * {@code 2026-09-16-agent-supervisor-graph-design.md} 第 264 行写明"所有事实只限当前驾校；
     * {@code operations_author} 不得<strong>提出</strong>通知、<strong>分配教练</strong>、审批报名等写操作"，
     * 因此它必须与 {@code 建议把学员分配给他} 同样被拒。
     * 它与同批被修的 {@code 尚未分配}（状态描述）是两回事。</p>
     */
    @Test
    void stillRejectsActionableApprovalAndAssignmentDirectivesInDelivery() {
        RoleAgentFactBundle facts = writeVerbTallyFacts();

        for (String directive : List.of(
                "请审批这30条报名",
                "建议把学员分配给他",
                // 2026-09-19：放宽「写动词 + 率」之后，比率名词<em>指令</em>照旧是写指令
                //（run 305 的「审批通过率」是描述，这里的两句是要改系统行为）。
                "请提高分配率",
                "建议提高分配率",
                "需要分配学员",
                "应将该教练分配到训练计划",
                "请删除记录",
                "请审批通过35条报名",
                "**建议动作**：重新分配培训任务，避免张伟、陈明持续高负荷，同时激活王建国、刘洋的带教职能。",
                "**建议动作**：重新分配学员与培训任务，避免张伟、陈明持续超负荷，同时激活王建国、刘洋教学产能。")) {
            assertThat(verifier.deliveryViolation(directive, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("可执行的写指令必须被拒：%s", directive)
                    .contains("写操作动词");
        }
    }

    /**
     * <strong>2026-09-20：ADMIN 角色最后 12 次运行（359–370）里 6 次降级的<em>唯一</em>原因</strong>
     * ——全部是 {@code 第N行的写操作动词 审批 不被允许}。下面每一句都<strong>逐字取自 MySQL</strong>
     * （{@code biz_ai_agent_run → result_json → $.delivery}）。行号是降级 notice 里的行号，
     * 它按<em>报告正文</em>计（正文第 1 行 = {@code # 平台治理报告}），而存储里前面还有
     * 降级 banner 与一个空行，因此正文第 N 行 = 存储第 N+2 行。
     *
     * <p>这些句子里的 {@code 审批/分配} 全是<strong>名词或状态描述</strong>：{@code 审批状态}、
     * {@code 审批流}、{@code 审批日志}、{@code 审批卡点}、{@code 审批流水}、{@code 审批效率}、
     * {@code 审批拒绝原因}、{@code 重新提交条件}、以及 {@code 审批通过/待审/驳回} 这种
     * <em>状态枚举</em>。没有一句是"去审批某样东西"的祈使句。</p>
     *
     * <p>按 run / notice 行号列出（每句都是该行里含写动词的那一句，逐字未改）：</p>
     * <ul>
     *   <li>run 359 第24行 · run 330 第12行：{@code 审批状态} / {@code 审批状态分布}；</li>
     *   <li>run 361 第4行 · run 311 第19行 · run 368 第26行：{@code 审批流} / {@code 审批流水}；</li>
     *   <li>run 364 第18行：{@code 审批日志}（{@code 审批操作日志} 同形）；</li>
     *   <li>run 362 第16行：{@code 审批通过35人<em>对应</em>的资质材料}——补语与计数都在，
     *       却被指令标记 {@code 应}（来自 {@code 对应}）挡下；</li>
     *   <li>run 330 第17行：{@code 审批卡点}；</li>
     *   <li>runs 297/328/360/369：{@code 审批效率瓶颈 / 合理性 / 根因}；</li>
     *   <li>runs 359/361/362/364：{@code 审批拒绝原因 / 审批驳回原因}（中心语在修饰字之后）；</li>
     *   <li>run 361 第19行：{@code 重新提交条件}；</li>
     *   <li>runs 293/360：{@code 状态闭环（审批通过/待审/驳回）}；run 369：{@code （审批通过、Pending、驳回）}。</li>
     * </ul>
     */
    @Test
    void acceptsNounFramedApprovalPhrasesThatTheLastAdminRunsWereRejectedFor() {
        RoleAgentFactBundle facts = adminNounFrameFacts();
        // 收集**全部**被拒的句子（而不是第一条就中断）：门禁按"这一次出现"逐处判定，
        // 逐条列出才能看清到底还缺哪些框架。
        List<String> rejected = new java.util.ArrayList<>();
        for (String description : List.of(
                // run 359 第24行（notice 的写动词行）：报名聚合指标（总量80人及其审批状态）
                "报名聚合指标（总量80人及其审批状态）",
                // run 361 第4行：覆盖全部三类主体及审批流与在学状态上下文
                "覆盖全部三类主体及审批流与在学状态上下文",
                // run 361 第25行：同一份报告里「审批流」紧挨着「AI请求」——「请求」里的「请」
                // 被当成指令标记，于是这一整行（含 80 条报名数据）都过不去
                "- 覆盖范围：全部在册驾校、教练、学员主体；全量报名数据（80条）；全量在学指标；"
                        + "RAG索引与AI请求覆盖驾校/教练/学员三类主体及其审批流、在学状态上下文。",
                // run 368 第26行：…无法评估审批流健康度。（前半句的「审批环节」早已放行）
                "因缺少审批环节的操作留痕（如驳回理由、审核人、耗时），无法评估审批流健康度。",
                // run 364 第18行：…与审批日志，确认合规性与一致性
                "- 需人工复核审批通过35人的资质材料与审批日志，确认合规性与一致性；",
                // run 362 第16行：补语+计数齐备，但「对应」里的「应」被当成指令标记
                "- 需人工复核审批通过35人对应的资质材料与流程留痕；",
                // run 330 第17行：确认其审批卡点与处理时效
                "- 需人工复核 Pending 状态的30人次报名记录，确认其审批卡点与处理时效；",
                // run 311 第19行：审批流水时间戳及操作人记录
                "- 需人工核对PENDING 30人与REJECTED 15人的审批流水时间戳及操作人记录，"
                        + "确认是否存在超期未处理或批量驳回模式；",
                // run 369 第26行（同类：run 297 / 328 / 360）：无法定位审批效率瓶颈
                "因缺少审批环节日志明细（如各环节耗时、驳回原因分类），无法定位审批效率瓶颈；",
                // run 361 第26行：审批拒绝原因分类统计（中心语在「拒绝」之后）
                "因缺少审批拒绝原因分类统计，无法判断 Rejected 15 人的共性根因。",
                // run 337 第18行：审批通过率（比率框架）被「对应」里的「应」挡下
                "- 需人工复核审批通过率43.75%对应的35人审批明细及拒绝/挂起动因；",
                // run 337 第26行：审批效率根因（比率框架）被「响应」里的「应」挡下
                "缺失项：因缺少审批环节各节点耗时、reject具体原因分类、pending处理时效阈值定义、"
                        + "降级响应样本日志，无法给出审批效率根因、reject结构性归因、"
                        + "pending积压预警机制有效性、降级策略合理性等深度判断。",
                // run 361 第19行：是否具备重新提交条件
                "- 需人工复核 Rejected 的15条报名记录，核对其拒绝依据与是否具备重新提交条件；",
                // run 360 第4行：状态枚举（结果补语 + 斜杠列举，不带计数）
                "报名流程具备完整状态闭环（审批通过/待审/驳回）",
                // run 369 第25行：状态枚举（结果补语 + 顿号列举）
                "报名全生命周期状态（审批通过、Pending、驳回）",
                // run 357 第4行：状态枚举（顿号 + 计数）
                "其中35人审批通过、30人pending、15人rejected",
                // run 381 第26行（2026-09-20 复验时新出现的形状）：审批量 / 报名量 / 在学量
                "- 缺失项：无主体级数据缺失（学生无所属驾校、学生无绑定教练均为0人）；"
                        + "因缺少按时间粒度（如日/周）的环比数据，无法给出报名量、审批量、在学量的趋势分析；"
                        + "因缺少各驾校/教练维度的分层明细，无法定位审批通过率偏低或待审集中的具体责任单元。",
                // run 263 第8行：待审批量 + 审批积压
                "- **中风险**：报名环节待审批量（30例）高于已拒绝量（15例），"
                        + "审批积压可能影响入驻转化效率；",
                // run 357 第17行：审批字段完整性
                "- 需人工复核审批通过35人、pending 30人、rejected 15人的审批字段完整性与时效性；",
                // run 311 第22行：审批策略稳定性
                "- 需观察报名状态分布（APPROVED/PENDING/REJECTED）在后续批次中的变动趋势，"
                        + "评估审批策略稳定性。",
                // run 386 第19行：提交时段（同句的「审批时间」早就被既存中心语「时间」放行）
                "- 需人工观察待审30人及驳回15人的构成分布（如所属驾校、提交时段），"
                        + "评估审核资源匹配度；",
                // run 388 第28行：审批人（run 333 同形；同句的「审批明细」也早已放行）
                "- 因缺少审批明细（如审批人、审批时间、驳回原因）、Pending 处理时效、"
                        + "学员-驾校/教练映射日志，无法验证归属关系完整性是否隐含未暴露问题；")) {
            String violation = verifier.deliveryViolation(description, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY);
            if (!violation.isEmpty()) {
                rejected.add(description + " => " + violation);
            }
        }
        assertThat(rejected)
                .as("名词/状态描述的 审批、分配 不是写指令，不该被拒")
                .isEmpty();
    }

    /**
     * 与上一条配对：新名词框架<strong>必须</strong>过同一道指令标记闸门
     * （{@code WRITE_DIRECTIVE_MARKERS} + 句域），否则 {@code 审批状态/审批日志/审批效率}
     * 会变成祈使句的后门。
     *
     * <p>{@code 请审批通过/驳回这30条报名} 同时压住两处：新中心语与结果补语的
     * <em>状态枚举</em>扩展。</p>
     */
    @Test
    void stillRejectsDirectivesThatWearTheNounFrames() {
        RoleAgentFactBundle facts = adminNounFrameFacts();

        for (String directive : List.of(
                "请审批并同步审批状态",
                "建议将审批状态重新归档",
                "建议提高审批效率",
                "请删除审批日志",
                "建议按重新提交条件处理",
                "请审批通过/驳回这30条报名",
                "请分配卡点负责人",
                "请调整审批量",
                "建议按审批策略调整",
                "请补齐审批字段",
                "请按提交时段重排",
                "建议指定审批人")) {
            assertThat(verifier.deliveryViolation(directive, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("带指令标记的句子照旧是写指令：%s", directive)
                    .contains("写操作动词");
        }
    }

    /**
     * <strong>2026-09-20 线上 run 385（ADMIN）第 29 行</strong>：上一批中心语（{@code 状态/流/日志/}
     * {@code 卡点/原因/条件/量/积压/字段/策略}）落地<em>之后</em>的那次真实运行，仍然以
     * {@code 第29行的写操作动词 审批 不被允许} 降级。被拒的句子逐字取自
     * {@code biz_ai_agent_run → result_json → $.delivery}（行号按<em>正文</em>计：
     * 存储里正文第 1 行 = notice 之后的那一行，因此正文第 N 行 = 存储第 N+1 行）：
     *
     * <pre>{@code - 因缺少降级原因分类、失败错误码分布、审批驳回理由等细粒度字段，无法定位根因；}</pre>
     *
     * <p>{@code 审批驳回理由} 与已经放行的 {@code 审批驳回原因}（中心语 {@code 原因} 落在修饰字
     * {@code 驳回} 之后，即动词后第 2 个字）是<em>同一形状</em>，只是中心语换成了 {@code 理由}：
     * 它同样是名词短语（"驳回的理由"是一个字段），不是"去审批/驳回某样东西"的祈使句。</p>
     *
     * <p>同一次验收里 run 381 第 26 行的 {@code 无法给出报名量、审批量、在学量的趋势分析}
     * （中心语 {@code 量}）已经是绿灯——它被上一批收词覆盖并已由
     * {@link #acceptsNounFramedApprovalPhrasesThatTheLastAdminRunsWereRejectedFor} 锁住，
     * 这里一并复述，证明"同一窗口里两处 审批 形状、只差一个中心语"这个事实。</p>
     */
    @Test
    void acceptsTheApprovalReasonNounThatRun385WasRejectedFor() {
        RoleAgentFactBundle facts = adminReasonNounFacts();

        assertThat(verifier.deliveryViolation(
                "- 因缺少降级原因分类、失败错误码分布、审批驳回理由等细粒度字段，无法定位根因；",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("「审批驳回理由」是名词短语（与「审批驳回原因」同形），不是写指令")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "- 缺失项：无主体级数据缺失（学生无所属驾校、学生无绑定教练均为0人）；"
                        + "因缺少按时间粒度（如日/周）的环比数据，无法给出报名量、审批量、在学量的趋势分析；"
                        + "因缺少各驾校/教练维度的分层明细，无法定位审批通过率偏低或待审集中的具体责任单元。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("run 381 第26行的「审批量」形状照旧放行（上一批已收词）")
                .isEmpty();
    }

    /**
     * 与上一条配对：新收的中心语 {@code 理由} 必须过<strong>同一道</strong>指令标记闸门
     * （{@code WRITE_DIRECTIVE_MARKERS} + 句域），否则"名词框架"会变成祈使句的后门。
     *
     * <p>前三句是任务书点名的既有回归（{@code 请审批这30条报名} / {@code 建议把学员分配给他} /
     * {@code 请提高分配率}）：新词一个字都不该动它们。后两句是本批新词的对应边界——
     * {@code 请补充审批驳回理由} 里的"审批"前面就是指令标记，照旧是写指令。</p>
     */
    @Test
    void stillRejectsDirectivesThatWearTheApprovalReasonNoun() {
        RoleAgentFactBundle facts = adminReasonNounFacts();

        for (String directive : List.of(
                "请审批这30条报名",
                "建议把学员分配给他",
                "请提高分配率",
                "请补充审批驳回理由",
                "建议整理审批驳回理由")) {
            assertThat(verifier.deliveryViolation(directive, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("带指令标记的句子照旧是写指令（不是被数字/姓名拦下的）：%s", directive)
                    .contains("写操作动词");
        }
    }

    /**
     * <strong>2026-09-20 本批验收 run 393（ADMIN）第 28 行</strong>——同一族名词形状的<em>下一个</em>实例，
     * 被拒原句逐字取自 {@code biz_ai_agent_run → result_json → $.delivery}：
     *
     * <pre>{@code - 缺失项：因缺少环比数据或历史周期指标，无法给出入驻、报名、审批等关键指标的趋势分析（如月度/周度变化）；…}</pre>
     *
     * <p>{@code 入驻、报名、审批等关键指标} 里的 {@code 审批} 是<strong>枚举里的名词成员</strong>：
     * 左边是顿号、右边是 {@code 等}——"入驻/报名/审批"是三个指标类别，不是"去审批某样东西"。</p>
     */
    @Test
    void acceptsABareApprovalNounInsideAnEnumeration() {
        RoleAgentFactBundle facts = adminReasonNounFacts();

        assertThat(verifier.deliveryViolation(
                "- 缺失项：因缺少环比数据或历史周期指标，无法给出入驻、报名、审批等关键指标的趋势分析"
                        + "（如月度/周度变化）；因缺少审核明细、降级原因分类、索引更新日志等字段，"
                        + "无法定位审批积压根因及AI降级具体触发路径；因缺少“在学总量”实际值与校验阈值，"
                        + "无法验证“全量校验通过”的置信边界。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("枚举成员「入驻、报名、审批等」里的审批是名词，不是写指令")
                .isEmpty();
        // 配对：枚举形状同样要过指令闸门——"建议补充…指标"是在要求改数据，照旧被拒。
        assertThat(verifier.deliveryViolation(
                "建议补充入驻、报名、审批等关键指标。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("带指令标记的枚举句照旧是写指令")
                .contains("写操作动词");
    }

    /**
     * <strong>2026-09-20 本批验收 run 395（SCHOOL）第 10 行</strong>，逐字取自
     * {@code biz_ai_agent_run → result_json → $.delivery}：
     *
     * <pre>{@code …确认当前每人2名学员是否为实际分配结果；…}</pre>
     *
     * <p>{@code 分配结果} 是名词短语（"分配的结果"），中心语 {@code 结果} 落在动词后第 0 个字；
     * 同一形状在线上还有 runs 219/389（{@code 初始分配结果}、{@code 实际排班分配结果}），
     * 三处<strong>全部是名词用法</strong>，没有一处是"去分配结果"的祈使句。</p>
     */
    @Test
    void acceptsTheAllocationResultNounThatTheAcceptanceRunWasRejectedFor() {
        RoleAgentFactBundle facts = schoolCoachLoadFacts();

        assertThat(verifier.deliveryViolation(
                "- **建议动作**：核对王建国、刘洋的教练归属记录与在岗状态记录，确认其是否仍属有效在编教练；"
                        + "复核李志强、张伟、陈明的排班记录与学员归属记录，"
                        + "确认当前每人2名学员是否为实际分配结果；观察教练名单中是否存在重复录入或状态未更新情形",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("「是否为实际分配结果」里的分配是名词，不是写指令")
                .isEmpty();
        // 配对：动词 + 结果 若是祈使句照旧被拒（句域内的指令标记决定）。
        assertThat(verifier.deliveryViolation(
                "请调整实际分配结果。", facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("「请调整实际分配结果」是要改数据的指令")
                .contains("写操作动词");
    }

    /**
     * <strong>2026-09-20 本批验收 run 391（SCHOOL）第 4 行</strong>，逐字取自
     * {@code biz_ai_agent_run → result_json → $.delivery}（notice 明确引用
     * {@code 第4行的状态词 停滞 未被服务端事实支持}）。
     *
     * <p>两个形状同句：{@code 评价体系处于事实性停滞状态} 与 {@code 学员分配相对均衡}。
     * {@code 停滞} 是服务端的<strong>风险描述词</strong>（{@code RISK_WORDS}），
     * 不是任何状态字段的取值——{@code addStatusLabels} 没有任何分支产出它，
     * 线上 9 次出现全部是描述性用法（"理论教学活动完全停滞"、"状态停滞于 PENDING"）。</p>
     *
     * <p>配对断言锁定"状态门禁没有被拆掉"：不带事实支持的真实状态词（{@code 已批准}）
     * 在同一份交付物里照旧被拒。</p>
     */
    @Test
    void acceptsTheDescriptiveStagnationWordAndTheAllocationBalanceNoun() {
        RoleAgentFactBundle facts = schoolCoachLoadFacts();

        assertThat(verifier.deliveryViolation(
                "当前教练团队共5人，整体待办预约数为0，学员分配相对均衡（每人0–2名），"
                        + "但培训记录分布高度不均：张伟、陈明各完成6次培训记录，而王建国、刘洋均为0次；"
                        + "评价体系处于事实性停滞状态，仅王建国有1条评价，其余4位教练无任何评价记录；"
                        + "理论学习层面暂未识别出进度落后学员（0人），但该判断仅基于模拟考试与错题本两类数据源，"
                        + "未覆盖实操训练、预约履约、科目通过状态等关键环节。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("「事实性停滞状态」与「学员分配相对均衡」都是描述，不是未被支持的状态/写指令")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "全部报名状态为已批准。", facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("没有事实支持的真实状态词照旧被拒")
                .contains("状态词 已批准");
    }

    /**
     * SCHOOL（run 391/395）的事实集：5 名教练的负载行 + 王建国 1 条评价 ——
     * 被拒那两句里的 {@code 5/0/2/6/1} 全部来自它，因此唯一可能拒绝它们的只有状态词/写动词门禁。
     */
    private static RoleAgentFactBundle schoolCoachLoadFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 20, 1, 50);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(
                        new RoleAgentFactRows.CoachLoadRow(11L, "张伟", 2, 0, 6, asOf),
                        new RoleAgentFactRows.CoachLoadRow(12L, "陈明", 2, 0, 6, asOf),
                        new RoleAgentFactRows.CoachLoadRow(13L, "李志强", 2, 0, 1, asOf),
                        new RoleAgentFactRows.CoachLoadRow(14L, "王建国", 0, 0, 0, asOf),
                        new RoleAgentFactRows.CoachLoadRow(15L, "刘洋", 0, 0, 0, asOf)),
                List.of(
                        new RoleAgentFactRows.AggregateRow("coach_count", "ALL", 5L, asOf),
                        new RoleAgentFactRows.AggregateRow("coach_without_review_count", "ALL", 4L, asOf),
                        new RoleAgentFactRows.AggregateRow("unassigned_student_count", "ALL", 0L, asOf)),
                List.of(),
                List.of(
                        new RoleAgentFactRows.CoachReviewRow(14L, "王建国", 1, new BigDecimal("3.0"),
                                new BigDecimal("3.0"), asOf),
                        new RoleAgentFactRows.CoachReviewRow(15L, "刘洋", 0, null, null, asOf)),
                List.of(),
                asOf);
    }

    /**
     * <strong>2026-09-20 本批验收 run 401（ADMIN）第 23 行</strong>，逐字取自
     * {@code biz_ai_agent_run → result_json → $.delivery}：
     *
     * <pre>{@code - 需人工记录2026-09-20T02:04:36至T02:04:50间新增报名或入驻变更，确认时效覆盖边界是否影响实时决策；}</pre>
     *
     * <p>被拒的是 {@code 第23行的数字 50}——它是<em>第二个时间戳的秒</em>。模型把日期省略成
     * {@code 至T02:04:50} 时，验证器里唯一的时间掩码 {@code DATE_LITERAL}
     * 只认"完整日期（+可选时间）"，于是这个<em>断开的</em>时间片段被当成业务数字。
     * 时间戳与 {@code dataAsOf} 同源：它的时分秒和日期一样不构成业务断言。</p>
     *
     * <p>配对断言锁定掩码没有吃掉业务数字：同一句里另写一个事实外的 {@code 50条}，照旧被拒。</p>
     */
    @Test
    void acceptsAnElidedIsoTimeThatContinuesAPreviousTimestamp() {
        RoleAgentFactBundle facts = adminReasonNounFacts();

        assertThat(verifier.deliveryViolation(
                "- 需人工记录2026-09-20T02:04:36至T02:04:50间新增报名或入驻变更，"
                        + "确认时效覆盖边界是否影响实时决策；",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("省略日期的同一时间戳片段（T02:04:50）是时间结构，不是业务数字")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "- 需人工记录2026-09-20T02:04:36至T02:04:50间新增50条报名；",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("时间戳之外的事实外数字照旧被拒")
                .contains("50");
    }

    /**
     * <strong>2026-09-20 本批验收 run 403（SCHOOL）第 16 行</strong>——同一个形状在 runs 384、355 上
     * 已经各栽过一次，三份报告的"数据覆盖范围与缺失项"都栽在同一个数上。段落逐字取自
     * {@code biz_ai_agent_run → result_json → $.delivery}（notice 引用
     * {@code 第16行的数字 5 不在服务端事实中}）：
     *
     * <pre>{@code - **数据覆盖范围与缺失项**：覆盖全部5名教练的评价数量，但无评价时间戳、内容文本、星级分布细节；因缺少其余4人评价记录，无法评估服务质量一致性或个体差异}</pre>
     *
     * <p>为什么 {@code 5} 会被拒：它<strong>在事实集里</strong>（同一份报告里
     * {@code 覆盖全部5名教练的培训数} 那一行就没有被拒），但这一段的"证据来源"bullet 点了
     * {@code 王建国} 一个人的名字，于是 {@code paragraphNames} 把整段绑定到他身上，
     * {@code 5} 被要求命中"王建国自己的数"——一条<em>队列</em>陈述被按<em>个人</em>判了。</p>
     *
     * <p>判据：{@code 全部/其余/共计/共… + N + 量词} 是<strong>队列量词</strong>，N 只要在服务端
     * 事实集里出现过就成立（它是"这一批 N 个主体"的计数，不是某个人的字段值）。配对断言锁定
     * 队列量词之外的事实外数字照旧被拒。</p>
     */
    @Test
    void acceptsACohortCountInACoverageBulletBoundToANamedCoach() {
        RoleAgentFactBundle facts = schoolCoachLoadFacts();
        String paragraph = "### 问题二：教练评价体系几乎失效\n"
                + "- **证据来源**：教练评价分析输出指出“仅王建国有1条评价，其余4人无评价；"
                + "样本过少，不足以判断趋势”\n"
                + "- **建议动作**：核对教练评价归属记录与学员结业/反馈节点日志，"
                + "确认评价采集流程是否在学员完成阶段后触发，以及该唯一评价是否对应真实服务周期\n"
                + "- **数据覆盖范围与缺失项**：覆盖全部5名教练的评价数量，但无评价时间戳、内容文本、"
                + "星级分布细节；因缺少其余4人评价记录，无法评估服务质量一致性或个体差异";

        assertThat(verifier.deliveryViolation(paragraph, facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("「全部5名教练」「其余4人」是队列计数，不该按段落绑定的单个教练判定")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "教练王建国、教练刘洋的学员数分别为2和99。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("队列量词之外的事实外数字照旧被拒")
                .contains("99");
    }

    /**
     * <strong>队列数不受个人绑定约束</strong>（2026-09-20：runs 355 / 384 / 403 第16行 + run 399 第29行）。
     *
     * <p>段落里点了 {@code 王建国} 一个人的名字，"数据覆盖范围与缺失项"里的<em>队列</em>计数
     * （{@code 覆盖全部5名教练}、{@code 其余4名教练}）就被拿去和他的个人字段比对——三份学校报告
     * 的第 16 行全部死在同一个数上，notice 原文逐字为
     * {@code 交付物未通过事实约束（第16行的数字 5 不在服务端事实中）}（run 350 的日志里还带着
     * {@code bound=王建国}）。下面每一句都逐字取自 {@code biz_ai_agent_run → result_json → $.delivery}
     * （降级运行的正文第 16 行 = 存储第 18 行）。</p>
     *
     * <p>事实集是那几份报告当时的学校事实：王建国 1 条评价、星级 4.00（他自己的数字是
     * {@code 0/1/4}），聚合行 {@code coach_count=5}、{@code coach_without_review_count=4}——
     * 因此 {@code 5} 只有"队列数"这一条判据能放行它。</p>
     */
    @Test
    void acceptsCohortCountsInsideAParagraphBoundToOneNamedCoach() {
        RoleAgentFactBundle facts = schoolCohortFacts();
        List<String> rejected = new java.util.ArrayList<>();
        for (String paragraph : List.of(
                // run 403（SCHOOL）正文第16行
                "- **数据覆盖范围与缺失项**：覆盖全部5名教练的评价数量，但无评价时间戳、内容文本、"
                        + "星级分布细节；因缺少其余4人评价记录，无法评估服务质量一致性或个体差异",
                // run 355（SCHOOL）正文第16行
                "- **数据覆盖范围与缺失项**：覆盖全部5名教练的评价数量与星级均值；缺少评价内容、时间戳、"
                        + "学员身份标识、评价触发场景（如课后、结业）等维度，因缺少多条评价记录，"
                        + "无法评估服务稳定性或个体差异",
                // run 384（SCHOOL）正文第16行
                "- **数据覆盖范围与缺失项**：覆盖全部5名教练的评价数量统计，但未覆盖评价内容、时间戳、"
                        + "评分维度（如耐心、讲解清晰度等）；因缺少其余4名教练的评价记录，"
                        + "无法评估整体服务质量分布，亦无法确认4.00分是否具备代表性",
                // run 399（SCHOOL）正文第29行：同一行里点名了王建国，队列数照旧成立
                "当前可用数据覆盖教练负载（4人）、教练评价（仅王建国1条）、"
                        + "学员理论练习（26人次，88.31分，57.69%通过率，0名进度落后），"
                        + "时间粒度最细至秒级（2026-09-20T02:03:16）。")) {
            String violation = verifier.deliveryViolation(paragraph, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY);
            if (!violation.isEmpty()) {
                rejected.add(paragraph + " => " + violation);
            }
        }
        assertThat(rejected)
                .as("队列计数（全部5名教练 / 26人次）不属于任何个人，不该按段落绑定的那个人判定")
                .isEmpty();
        // 配对：既不属于任何人、也不是队列数的数字照旧被拒。
        assertThat(verifier.deliveryViolation(
                "教练王建国的评价数为99条。", facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("编造的数字照旧被拒")
                .contains("99");
    }

    /**
     * runs 355/384/403/399 的学校事实：5 名教练（王建国 1 条评价、星级 4.00）+ 队列聚合行
     * （{@code coach_count=5}、{@code coach_without_review_count=4}、
     * {@code school_theory_practice_attempt_total=26}、平均分 88.31、通过率 57.69%、0 名进度落后）。
     * 王建国自己的数字里<strong>没有 5</strong>，用例因此真的考到"队列数"这条判据。
     */
    private static RoleAgentFactBundle schoolCohortFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 20, 2, 7);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(
                        new RoleAgentFactRows.CoachLoadRow(11L, "张伟", 2, 0, 6, asOf),
                        new RoleAgentFactRows.CoachLoadRow(12L, "陈明", 2, 0, 6, asOf),
                        new RoleAgentFactRows.CoachLoadRow(13L, "李志强", 2, 0, 1, asOf),
                        new RoleAgentFactRows.CoachLoadRow(14L, "王建国", 0, 0, 0, asOf),
                        new RoleAgentFactRows.CoachLoadRow(15L, "刘洋", 0, 0, 0, asOf)),
                List.of(
                        new RoleAgentFactRows.AggregateRow("coach_count", "all", 5L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "coach_without_review_count", "ALL", 4L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "school_theory_practice_attempt_total", "ALL", 26L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "school_theory_average_score", "88.31", 26L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "school_theory_pass_rate", "57.69%", 26L, asOf),
                        new RoleAgentFactRows.AggregateRow("unassigned_student_count", "ALL", 0L, asOf)),
                List.of(),
                List.of(
                        new RoleAgentFactRows.CoachReviewRow(14L, "王建国", 1,
                                new BigDecimal("4.00"), new BigDecimal("4.00"), asOf),
                        new RoleAgentFactRows.CoachReviewRow(15L, "刘洋", 0, null, null, asOf)),
                List.of(),
                asOf);
    }

    /**
     * run 385 的事实集：沿用 {@link #adminNounFrameFacts()} 的报名规模，
     * 再补一条 {@code FAILED} 聚合——被拒那句话里的 {@code 失败错误码分布} 是状态词
     * {@code 失败}，它必须是服务端授权的，否则用例考到的会是状态词门禁而不是写动词门禁。
     */
    private static RoleAgentFactBundle adminReasonNounFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 20, 1, 39);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15L, asOf),
                        new RoleAgentFactRows.AggregateRow("ai_call_status", "FAILED", 16L, asOf),
                        new RoleAgentFactRows.AggregateRow("unassigned_student_count", "ALL", 0L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /**
     * 名词框架用例专用事实集：run 359–370 实测的报名规模（80 = 35 + 30 + 15）
     * 与服务端派生的审批通过率（run 337 的 {@code 43.75%}）。
     * 这些句子里的数字/状态词全部来自它，因此唯一可能拒绝它们的就是写动词门禁。
     */
    private static RoleAgentFactBundle adminNounFrameFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 20, 1, 20);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "enrollment_approval_rate", "43.75%", 80L, asOf),
                        // run 381 的缺失项句里「均为0人」的 0（数据质量检查的零异常）
                        new RoleAgentFactRows.AggregateRow("unassigned_student_count", "ALL", 0L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /** ASCII 写动词照旧被拦（词边界匹配，且不受任何中文描述框架影响）。 */
    @Test
    void stillRejectsAsciiWriteVerbsInDelivery() {
        RoleAgentFactBundle facts = writeVerbTallyFacts();

        for (String verb : List.of("assign", "submit", "approve", "delete", "notify")) {
            assertThat(verifier.deliveryViolation("action: " + verb + " the coach load", facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("ASCII 写动词照旧被拒：%s", verb)
                    .contains("写操作动词 " + verb);
        }
    }

    /**
     * <strong>2026-09-19 线上 run 310（COACH）与 run 229（ADMIN）</strong>：这两份报告都以
     * {@code DELIVERY_FACT_CONSTRAINT: 第N行的状态词 未通过 未被服务端事实支持} 收场。
     *
     * <p>{@code STATUS_WORDS} 里本来就有 {@code 未通过} 与 {@code 失败}，{@code studentRiskClaims}
     * 也已经把 {@code 未通过} 当作 {@code latestExamStatus = FAILED} 的风险词——服务端
     * <strong>自己</strong>就在用这两个词表达"考试没通过"。但状态词门禁只认
     * {@code deliveryStatusTokens}，而 {@code addStatusLabels} 对 {@code FAILED} 只产出 {@code 异常}：
     * 一份正确地写"学员未通过/失败"的报告必然被拒，除非它改用没人会写的"异常"。</p>
     *
     * <p>因此失败族状态（{@code FAILED}/{@code ERROR}/{@code TIMEOUT}）必须同时授权
     * {@code 未通过} 与 {@code 失败}；配对断言锁定"没有失败含义的状态不授权"——
     * {@code PASSED} 下的同一句话照旧被拒。</p>
     */
    @Test
    void authorisesTheNaturalFailureWordsWhenTheExamStatusMeansFailure() {
        RoleAgentFactBundle failed = examStatusFacts("FAILED");

        assertThat(verifier.deliveryViolation("陈杰未通过科目一考试。", failed,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("FAILED 事实下，「未通过」是服务端自己的说法")
                .isEmpty();
        assertThat(verifier.deliveryViolation("陈杰科目一考试失败。", failed,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("FAILED 事实下，「失败」同样必须被授权")
                .isEmpty();
        assertThat(verifier.deliveryStatusTokens(failed))
                .as("既有映射一字不动：失败族仍然授权「异常」")
                .contains("异常", "未通过", "失败");

        RoleAgentFactBundle passed = examStatusFacts("PASSED");

        assertThat(verifier.deliveryViolation("陈杰未通过科目一考试。", passed,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("PASSED 不代表失败，同一句话必须照旧被拒")
                .contains("状态词 未通过");
        assertThat(verifier.deliveryViolation("陈杰科目一考试失败。", passed,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("PASSED 下「失败」同样必须被拒")
                .contains("状态词 失败");
        assertThat(verifier.deliveryStatusTokens(passed))
                .as("PASSED 不得被扩进失败族")
                .doesNotContain("未通过", "失败");
    }

    /**
     * <strong>2026-09-19（线上 runs 230/310 的降级类）</strong>：真实数据里"没过"的考试桶是
     * {@code REJECTED}（MySQL 实测 {@code biz_exam_registration.status} =
     * PASSED 99 / APPROVED 55 / SUBMITTED 25 / {@code REJECTED} 11），而 {@code addStatusLabels}
     * 只给 {@code FAILED}/{@code ERROR}/{@code TIMEOUT} 授权「未通过」「失败」，
     * {@code REJECTED} 落到 {@code default}、一个标签都不产出。于是"报了一条被驳回的考试"的报告，
     * 只要把服务端自己的 {@code REJECTED} 如实写成「未通过」，就会被判
     * 「状态词 未通过 未被服务端事实支持」降级。
     *
     * <p>类别在这里是关键：{@code latestExamStatus} 是<em>考试</em>状态，因此 {@code REJECTED}
     * 必须授权「未通过」（配对用例锁定<em>报名</em>侧的 {@code REJECTED} <strong>不</strong>授权它）。</p>
     */
    @Test
    void authorisesTheNaturalFailureWordForARejectedExamStatus() {
        RoleAgentFactBundle rejected = examStatusFacts("REJECTED");

        assertThat(verifier.deliveryViolation("学员未通过科目一考试。", rejected,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("考试被驳回就是「未通过」")
                .isEmpty();
        assertThat(verifier.deliveryViolation("陈杰未通过科目一考试。", rejected,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("点名学员的写法同样必须放行")
                .isEmpty();
        assertThat(verifier.deliveryStatusTokens(rejected))
                .as("REJECTED 的考试授权「未通过」，并与失败族一样保留「异常」")
                .contains("未通过", "异常");
        // 配对：PASSED 不得因此获得失败词（既有映射一字未动）。
        assertThat(verifier.deliveryStatusTokens(examStatusFacts("PASSED")))
                .as("PASSED 照旧不授权失败词")
                .doesNotContain("未通过", "失败");
    }

    /**
     * 与上一条配对：{@code REJECTED} 的授权必须<strong>按类别</strong>取，否则一份"报名被驳回"的
     * 报告会凭空获得"考试未通过"的说法（MySQL 实测 {@code biz_enrollment.status} 的
     * {@code REJECTED} = 15 条，与考试的 {@code REJECTED} 是两回事）。
     */
    @Test
    void doesNotAuthoriseTheFailureWordForARejectedEnrollmentStatus() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 23, 17);
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);

        assertThat(verifier.deliveryViolation("报名驳回15人，其中未通过15人。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("报名被驳回不是考试未通过：同一个词不得被授权")
                .contains("状态词 未通过");
        assertThat(verifier.deliveryStatusTokens(facts))
                .as("报名侧的 REJECTED 授权「已拒绝」，不授权失败词")
                .contains("已拒绝")
                .doesNotContain("未通过", "失败");
        assertThat(verifier.deliveryViolation("报名驳回15人。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("服务端自己的说法「驳回」本来就不在状态词表里，照旧放行")
                .isEmpty();
    }

    /**
     * <strong>门禁自身的洞（本次修复的 RED 用例）</strong>：交付物里只要有一张带前导竖线的
     * Markdown 表格，<em>所有非表格行</em>都被跳过，正文里的编造数字因此完全不受校验。
     *
     * <p>机制：结构列掩码取自表头 {@code | 指标 | 数值 |} 的 {@code split("\\|", -1)}
     * → 第 0 格是空串 → {@code mask[0] = true}；而掩码按<strong>列下标</strong>作用在每一行上，
     * 正文行没有 {@code |}，切分后只有一个下标 0 的格子，于是整行被
     * {@code if (index < structuralCells.length && structuralCells[index]) continue;} 跳过。
     * 实测：同一句「共涉及99家驾校。」在无表格正文里被判
     * 「第1行的数字 99 不在服务端事实中」，跟在表格后面时返回空原因（静默放行）。</p>
     *
     * <p>两条对照断言把"被跳过的确实是正文行"钉死：同样这句话单独出现时照旧被拒，
     * 而只有表格（不含该句）时本来就应该放行——因此失败只可能来自"表格让正文行免检"。</p>
     */
    @Test
    void rejectsAProseNumberThatIsAbsentFromTheFactsEvenWhenTheDeliveryHasATable() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();
        String prose = "共涉及99家驾校。";
        String table = "| 指标 | 数值 |\n| --- | --- |\n| 入驻驾校数 | 18 |\n| 约车取消率 | 32.4 |";

        assertThat(verifier.deliveryViolation(prose, facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("对照：没有表格时这句话本来就该被拒")
                .contains("99");
        assertThat(verifier.deliveryViolation(table, facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("对照：只有表格（不含这句话）时交付物本来就该放行")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                table + "\n" + prose, facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("表格之后的正文行照旧必须过数字门禁：表格不能让全文正文免检")
                .contains("99");
        // run 126 的形状：表格附在报告<strong>末尾</strong>，正文在表格之前。
        // 旧实现的掩码取自"文档里最后一张表"的表头，因此表格<em>之前</em>的正文同样被跳过。
        assertThat(verifier.deliveryViolation(
                prose + "\n" + table, facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("表格之前的正文行同样必须过数字门禁")
                .contains("99");
        // 配对：表格之后任意一条正文行都照旧过门禁（掩码只免检结构列，绝不是免检整篇）。
        assertThat(verifier.deliveryViolation(
                table + "\n补充结论：共涉及99家驾校。",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("同一张表下的另一句正文照旧被拒")
                .contains("99");
    }

    /**
     * 回归：线上 run 126 的形状（{@code | 序号 | 姓名 | 数值 | 状态 |} + {@code | 1 | 张三 | 3 | 已审核 |}）
     * 必须照旧放行——序号列的 {@code 1} 是行号，不是事实断言。修复掩码的作用范围不得把这条判据弄丢。
     */
    @Test
    void stillAcceptsASequenceNumberColumnInAMarkdownTable() {
        RoleAgentFactBundle facts = studentRiskFacts("张三", 3);

        assertThat(verifier.deliveryViolation(
                "| 序号 | 姓名 | 数值 | 状态 |\n| --- | --- | --- | --- |\n| 1 | 张三 | 3 | 已审核 |",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("序号列的 1 是结构，不是事实断言")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "| 序号 | 姓名 | 数值 | 状态 |\n| --- | --- | --- | --- |\n"
                        + "| 1 | 张三 | 3 | 已审核 |\n| 2 | 张三 | 3 | 已审核 |\n| 3 | 张三 | 3 | 已审核 |",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("多行序号同样只是行号")
                .isEmpty();
        // 配对：序号列之外的事实列照旧逐格校验（3 是事实，99 不是）。
        assertThat(verifier.deliveryViolation(
                "| 序号 | 姓名 | 数值 | 状态 |\n| --- | --- | --- | --- |\n| 1 | 张三 | 99 | 已审核 |",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("序号列免检不等于整张表免检")
                .contains("99");
    }

    /**
     * 回归：没有表格的交付物行为必须与修复前逐字一致（表外正文本就一直是逐格校验的）。
     */
    @Test
    void keepsTableFreeDeliveriesBehavingExactlyAsBefore() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();

        assertThat(verifier.deliveryViolation("共涉及99家驾校。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("纯正文里的编造数字照旧被拒")
                .contains("99");
        assertThat(verifier.deliveryViolation("约车取消率为32.4%，共涉及18家入驻驾校。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("纯正文里的合法数字照旧放行")
                .isEmpty();
    }

    /**
     * 一张表 + 正文 + 第二张表：每一行必须按<strong>它自己那张表的表头</strong>判定。
     *
     * <p>第一张表有 {@code 序号} 列，它的数据行 {@code | 1 | 入驻驾校数 | 18 |} 里的 1 是行号；
     * 第二张表没有序号列，{@code | 99 | 32.4 |} 的第一格就是事实格。修复前掩码取自文档里
     * <em>最后一张</em>表的表头并被套用到每一行，于是第一张表的行号 1 被当成事实
     * （{@code 第3行的数字 1 不在服务端事实中}）而第二张表的第一格反而没有按自己的表头判定。</p>
     */
    @Test
    void judgesEveryTableRowAgainstItsOwnHeader() {
        RoleAgentFactBundle facts = platformFactsWithFailureRate();
        String delivery = "| 序号 | 指标 | 数值 |\n"
                + "| --- | --- | --- |\n"
                + "| 1 | 入驻驾校数 | 18 |\n"
                + "补充说明：约车取消率为32.4%。\n"
                + "| 指标 | 数值 |\n"
                + "| --- | --- |\n"
                + "| 99 | 32.4 |";

        assertThat(verifier.deliveryViolation(delivery, facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("第一张表的序号列按第一张表的表头跳过：第3行的 1 不是事实断言")
                .doesNotContain("第3行");
        assertThat(verifier.deliveryViolation(delivery, facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("第二张表没有序号列，它自己的第一格 99 必须被校验")
                .contains("99");
    }

    /**
     * 学员风险事实集：字段形状逐字取自 run 310（COACH）持久化的
     * {@code result_json → $.facts.studentRisks}（displayName 没有角色前缀、最近模拟分为空、
     * 最近预约与最近训练记录为空），只把 {@code latestExamStatus} 换成本用例要考的状态值。
     */
    private static RoleAgentFactBundle examStatusFacts(String latestExamStatus) {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 19, 28);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "陈杰", 2, null, null, null, null, latestExamStatus, true, asOf)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /**
     * 写动词用例专用事实集：报名状态规模（runs 299/301 实测的聚合行）+ 教练 {@code 王磊}
     * 名下 2 名学员（run 240 的教练负载行）。数字与状态全部来自服务端事实，
     * 因此这些句子里唯一可能拒绝它们的就是写动词门禁。
     */
    private static RoleAgentFactBundle writeVerbTallyFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 18, 45);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow(21L, "王磊", 2, 0, 0, asOf)),
                List.of(
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_record_total", "ALL", 14L, asOf),
                        new RoleAgentFactRows.AggregateRow("school_enrollment_status", "APPROVED", 6L, asOf),
                        new RoleAgentFactRows.AggregateRow("school_enrollment_status", "PENDING", 6L, asOf),
                        new RoleAgentFactRows.AggregateRow("school_enrollment_status", "REJECTED", 2L, asOf),
                        new RoleAgentFactRows.AggregateRow("unassigned_student_count", "ALL", 0L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /**
     * 只有一条具名学员风险行的事实集：该学员可核验的数字恰好是 {@code learningStage}
     * （run 126 的表格里 {@code 张三} 的数值列就是它）。
     */
    private static RoleAgentFactBundle studentRiskFacts(String displayName, Integer learningStage) {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 19, 28);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.TEACHING_PLAN,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        displayName, learningStage, null, null, null, null, null, true, asOf)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }

    /**
     * run 374 第 40 行用例的事实集：一条理论事实行（{@code displayName = 学员康诺波}，
     * 因此姓名形状是"学员 + 3 个汉字"）+ 该行里唯一那个数字 {@code 2}（来自 {@code 第2阶段}）。
     * 数字必须来自服务端事实，否则用例考到的会是数字门禁而不是姓名门禁。
     */
    private static RoleAgentFactBundle studentFieldLabelFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 20, 1, 18);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("learning_stage", "STAGE_2", 2L, asOf)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        501L, "学员康诺波", 1, 4, new BigDecimal("59.25"), 30,
                        new BigDecimal("25.0"), 24, null, asOf)),
                List.of(), List.of(), asOf);
    }

    // ------------------------------------------------------------------
    // ITEM 1（2026-09-20）：服务端自己产出的 0（空结果）
    // ------------------------------------------------------------------

    /**
     * <strong>ITEM 1（线上 runs 394/398，STUDENT）</strong>：降级原因逐字落库为
     * {@code 交付物未通过事实约束（第33行的数字 0 不在服务端事实中）}，被拒的那一行
     * （{@code biz_ai_agent_run → result_json → $.delivery}，存储第 35 行）是：
     *
     * <pre>{@code - 核对“记分”章节题目是否在题库中实际存在（因RAG检索返回0题，需确认数据落库状态）；}</pre>
     *
     * <p>上一轮把 STUDENT 的契约收紧为"逐字照抄服务端的数字"之后，模型开始引用服务端
     * <em>自己的</em>空结果（RAG 检索返回 0 题），而 0 不在事实集里，于是一份如实说明
     * "检索零命中"的报告被判成编造。0 是"没有数据"这个事实本身：任何一次检索、任何一项检查
     * 都可能返回空集，服务端每一轮都可能产出它，因此它必须被授权。</p>
     *
     * <p><strong>授权只限 0</strong>：配对断言锁住"编造的非零数字照旧被拒"。</p>
     *
     * <p>事实依据（run 394 的 {@code $.facts} 与本用例的事实集同形）：错题本 24 题、
     * 模拟考试 4 次、平均分 59.25、最近分 30、通过率 25.0%、题型分布 14/8/2、
     * 章节错题 19/3/1/1——里面没有任何 0。</p>
     */
    @Test
    void acceptsTheServerProducedZeroOfAnEmptyResultButNoOtherNumber() {
        RoleAgentFactBundle facts = studentRagZeroFacts();
        String line = "- 核对“记分”章节题目是否在题库中实际存在（因RAG检索返回0题，需确认数据落库状态）；";

        assertThat(verifier.deliveryViolation(line, facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("RAG 检索的零命中（0题）是服务端自己产出的数字，必须放行")
                .isEmpty();
        // run 402（STUDENT）是同一形状的第三次实测：notice 为
        // 「第30行的数字 0 不在服务端事实中」，被拒原句逐字如下。
        assertThat(verifier.deliveryViolation(
                "- 核对“记分”章节在题库中的知识证据覆盖情况（当前检索结果为0条）",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("run 402 的「检索结果为0条」同样是服务端空结果")
                .isEmpty();
        assertThat(verifier.deliveryViolation(line, facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.of("[驾考题库] 科目：科目一；章节：交通信号")))
                .as("知识通道这一轮返回了题目（run 394 的 KNOWLEDGE_SEARCH 返回 3 条）也照样放行："
                        + "那个 0 描述的是同一通道里另一路检索的空结果")
                .isEmpty();
        assertThat(verifier.deliveryViolation(
                "- 核对“记分”章节题目是否在题库中实际存在（因RAG检索返回17题，需确认数据落库状态）；",
                facts, RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("只有 0 被授权：编造的非零数字照旧被拒")
                .contains("数字 17");
        assertThat(verifier.deliveryViolation(
                "- 错题本共24题，其中高速公路章节7题。", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("非零的编造数字：24 是事实、7 不是，照样被拒")
                .contains("数字 7");
    }

    /**
     * ITEM 1 的学员事实集：字段形状逐字取自 run 394 持久化的 {@code $.facts}
     * （错题本 24 题 / 错误次数 25 / 模拟考试 4 次 / 平均分 59.25 / 最近分 30 / 通过率 25.0% /
     * 题型分布 单选14、判断8、多选2 / 章节错题 安全法19、记分3、交通信号1、高速公路1）。
     * <strong>里面没有任何 0</strong>：被拒的那个 0 只能来自检索通道的空结果。
     */
    private static RoleAgentFactBundle studentRagZeroFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 20, 2, 10);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("wrong_book_total", "ALL", 24L, asOf),
                        new RoleAgentFactRows.AggregateRow("wrong_book_wrong_count", "ALL", 25L, asOf)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        501L, "学员康诺波", 1, 4, new BigDecimal("59.25"), 30,
                        new BigDecimal("25.0"), 24, 25L,
                        List.of(19, 3, 1, 1, 14, 8, 2), null, asOf)),
                List.of(), List.of(), asOf);
    }

    // ------------------------------------------------------------------
    // ITEM 2（2026-09-20）：写动词判据由"枚举名词中心语"反转为"描述句默认放行"
    // ------------------------------------------------------------------

    /**
     * <strong>ITEM 2：判据反转后的接受面</strong>。下面每一句都<strong>逐字取自 MySQL</strong>
     * （{@code biz_ai_agent_run → result_json → $.delivery}）。括号里是各自 notice 里的行号与
     * 被拒原因（行号按<em>报告正文</em>计，存储里正文第 1 行在降级 banner 与一个空行之后）：
     *
     * <ul>
     *   <li>run 381 正文第26行 —— {@code 第26行的写操作动词 审批 不被允许}；</li>
     *   <li>run 385 正文第29行 —— {@code 第29行的写操作动词 审批 不被允许}；</li>
     *   <li>run 386 正文第19行 —— {@code 第19行的写操作动词 提交 不被允许}；</li>
     *   <li>run 388 正文第28行 —— {@code 第28行的写操作动词 审批 不被允许}；</li>
     *   <li>run 388 正文第33行 —— 同一份报告里"没有发生写操作"的只读声明（含
     *       {@code 删除} 与 {@code 建议}），旧判据的句域免责框架同样拦不住它。</li>
     * </ul>
     *
     * <p>五句全是陈述：名词短语（{@code 审批量}/{@code 审批人}/{@code 提交时段}/{@code 审批驳回理由}）、
     * 状态枚举、或"未出现写操作指令"的免责声明。旧判据要求"动词后面紧跟一个已收录的名词中心语"
     * 才放行，于是每出现一个新造复合名词就要往词表里补一条（审批量 → 审批驳回理由 → 提交时段 →
     * 审批人 → …），永远收不完。</p>
     */
    @Test
    void acceptsDescriptiveSentencesThatMerelyMentionAWriteVerb() {
        RoleAgentFactBundle facts = adminReasonNounFacts();
        List<String> rejected = new java.util.ArrayList<>();
        for (String description : List.of(
                // run 381 正文第26行（notice 原文：第26行的写操作动词 审批 不被允许）
                "- 缺失项：无主体级数据缺失（学生无所属驾校、学生无绑定教练均为0人）；"
                        + "因缺少按时间粒度（如日/周）的环比数据，无法给出报名量、审批量、在学量的趋势分析；"
                        + "因缺少各驾校/教练维度的分层明细，无法定位审批通过率偏低或待审集中的具体责任单元。",
                // run 385 正文第29行（第29行的写操作动词 审批 不被允许）
                "- 因缺少降级原因分类、失败错误码分布、审批驳回理由等细粒度字段，无法定位根因；",
                // run 386 正文第19行（第19行的写操作动词 提交 不被允许）
                "- 需人工观察待审30人及驳回15人的构成分布（如所属驾校、提交时段），评估审核资源匹配度；",
                // run 388 正文第28行（第28行的写操作动词 审批 不被允许）
                "- 因缺少审批明细（如审批人、审批时间、驳回原因）、Pending 处理时效、"
                        + "学员-驾校/教练映射日志，无法验证归属关系完整性是否隐含未暴露问题；",
                // run 388 正文第33行（只读声明："未出现写操作指令"与"全部处置建议均为只读动作"同句）
                "调用链路中未出现写操作指令（如封禁、删除、权限修改等），全部处置建议均为只读动作；")) {
            String violation = verifier.deliveryViolation(description, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY);
            if (!violation.isEmpty()) {
                rejected.add(description + " => " + violation);
            }
        }
        assertThat(rejected)
                .as("描述句里的 审批/提交/删除 不是写指令：默认必须放行，不再查名词中心语表")
                .isEmpty();
    }

    /**
     * <strong>ITEM 2：已知可达的短名词形状</strong>（全部无指令标记），逐字取自
     * {@code $.delivery}：
     *
     * <ul>
     *   <li>{@code 审批驳回15人} —— run 297 正文第7行（同一句里的 {@code 审批驳回15人属正常流程结果}）
     *       与 run 299 正文第10行；</li>
     *   <li>{@code 报名审批（14条）} —— run 301 正文第29行的实体清单；</li>
     *   <li>{@code 通知记录} —— run 362 正文第18行
     *       {@code - 需人工复核驳回15人的驳回依据与通知记录；}；</li>
     *   <li>{@code 教练资源分配存在显著离散} —— run 343 正文第4行的首句；</li>
     *   <li>{@code 提交时段}／{@code 审批人}／{@code 审批日志}／{@code 审批卡点} —— runs 386/388/364/330。</li>
     * </ul>
     */
    @Test
    void acceptsTheShortNounShapesThatHaveNoDirectiveMarker() {
        RoleAgentFactBundle facts = schoolApprovalShapeFacts();
        List<String> rejected = new java.util.ArrayList<>();
        for (String shape : List.of(
                // runs 297/299：状态清点（旧判据在"审批"后面既没有中心语也没有补语，直接拒绝）
                "审批驳回15人",
                "- 运营维度：审批驳回15人，占报名总量80人的部分比例，因缺少“驳回原因分布”及"
                        + "“驳回后处置路径”数据，无法判断是否存在系统性准入偏差，该项风险待观察。",
                // run 301 正文第29行：实体清单里的「报名审批（14条）」
                "当前所有分析基于截至2026-09-19T19:01:12的静态快照，覆盖教练（5人）、学员（6人）、"
                        + "报名审批（14条）、理论练习（26题）、评价（1条）五类实体。",
                "报名审批（14条）",
                // run 362 正文第18行：名词复合词「通知记录」
                "- 需人工复核驳回15人的驳回依据与通知记录；",
                "通知记录",
                // run 343 正文第4行首句：主语 + 动词 + 谓语形容词
                "教练资源分配存在显著离散，张伟与陈明培训记录达各6次，而王建国与刘洋均为0次",
                "教练资源分配存在显著离散",
                // runs 386/388/364/330 的中心语形状
                "提交时段", "审批人", "审批日志", "审批卡点")) {
            String violation = verifier.deliveryViolation(shape, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY);
            if (!violation.isEmpty()) {
                rejected.add(shape + " => " + violation);
            }
        }
        assertThat(rejected)
                .as("没有指令标记的短名词形状必须放行")
                .isEmpty();
        // 配对：没有任何描述内容的光杆祈使句照旧被拒（句首动词 + 无数字 + 无描述性词汇）。
        assertThat(verifier.deliveryViolation("分配学员", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("光杆祈使句照旧被拒")
                .contains("写操作动词 分配");
    }

    /**
     * <strong>ITEM 2 的配对（也是这次改动必须守住的东西）</strong>：判据反转只放过"描述句"。
     * 任务书点名的每一条写指令都必须照旧被拒，而且拒绝原因必须<strong>正是写操作动词</strong>
     * （不是碰巧被数字/姓名/状态门禁拦下），否则这条判据等于被拆掉了。
     */
    @Test
    void stillRejectsEveryWriteDirectiveWithTheWriteVerbReason() {
        RoleAgentFactBundle facts = adminReasonNounFacts();

        for (String directive : List.of(
                "请审批这30条报名",
                "建议把学员分配给他",
                "需要分配学员",
                "应将该教练分配到训练计划",
                "请删除记录",
                "请提高分配率",
                "建议提高分配率")) {
            assertThat(verifier.deliveryViolation(directive, facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("可执行的写指令必须被拒：%s", directive)
                    .contains("写操作动词");
        }
        // 光杆祈使句：没有指令标记，但整句没有任何陈述内容（极短、无数字、无描述性词汇）。
        assertThat(verifier.deliveryViolation("分配学员", facts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                .as("没有标记的光杆祈使句同样被拒")
                .contains("写操作动词 分配");
        // ASCII 写动词（交付物是中文报告，ASCII 没有可依托的描述性词汇）。
        for (String verb : List.of("assign", "submit", "approve", "notify", "delete")) {
            assertThat(verifier.deliveryViolation("action: " + verb + " the coach load", facts,
                    RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY))
                    .as("ASCII 写动词照旧被拒：%s", verb)
                    .contains("写操作动词 " + verb);
        }
    }

    /**
     * ITEM 2 的短形状用例专用事实集：run 301 的实体规模（教练5、学员6、报名审批14、
     * 理论练习26、评价1）、run 343 的培训记录规模（6）与 runs 297/299/362 的驳回规模（15）。
     * 只有聚合行、没有人级行，因此不会触发姓名抽取。
     */
    private static RoleAgentFactBundle schoolApprovalShapeFacts() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 19, 19, 1);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("coach_count", "ALL", 5L, asOf),
                        new RoleAgentFactRows.AggregateRow("student_count", "ALL", 6L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_record_total", "ALL", 14L, asOf),
                        new RoleAgentFactRows.AggregateRow(
                                "school_theory_practice_attempt_total", "ALL", 26L, asOf),
                        new RoleAgentFactRows.AggregateRow("coach_review_count", "ALL", 1L, asOf),
                        new RoleAgentFactRows.AggregateRow("coach_training_total", "ALL", 6L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15L, asOf),
                        new RoleAgentFactRows.AggregateRow("unassigned_student_count", "ALL", 0L, asOf)),
                List.of(), List.of(), List.of(), asOf);
    }

    /** 平台治理事实：一个带小数的比率 + 一个整数计数。 */
    private static RoleAgentFactBundle platformFactsWithFailureRate() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 1, 8, 0);
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("appointment_failure_rate", "32.4", 0L, asOf),
                        new RoleAgentFactRows.AggregateRow("enrolled_schools", "18", 0L, asOf)),
                List.of(),
                List.of(),
                List.of(),
                asOf);
    }
}
