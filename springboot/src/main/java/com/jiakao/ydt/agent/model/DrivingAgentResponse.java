package com.jiakao.ydt.agent.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.dto.AiSource;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Structured response for the student-facing driving advice Agent.
 */
@Getter
@NoArgsConstructor
public class DrivingAgentResponse {

    private Long runId;
    private Integer subject;
    private String advice;
    /** SPEC-02A FR-2A-08 / §11：显式标识 advice 未做 160 码点有损截断。 */
    private boolean adviceTruncated = false;
    /**
     * 图链路的完整交付物（安全 Markdown，来自 final author 的 output key，经事实门禁清洗）。
     *
     * <p><b>唯一权威来源</b>：{@link #advice} 只是它的短摘要投影，旧的结构化统计字段是
     * 服务端工具事实的投影。三者由 {@code AgentGraphResultAssembler} 一次性装配，
     * 模型输出不能改写其中任何一项（设计 §10.1.5 / §15.1）。</p>
     */
    private String delivery = "";
    private boolean degraded;
    private boolean baseline;
    private int examCount;
    private Double averageScore;
    private Integer latestScore;
    private Double passRate;
    private String trend;
    private int wrongQuestionCount;
    private int totalWrongTimes;
    private List<String> weakChapters = List.of();
    private List<String> weakQuestionTypes = List.of();
    private List<AiSource> sources = List.of();
    private List<DrivingAgentStep> steps = List.of();
    private int replanningRounds;
    private String knowledgeStatus = "NOT_EXECUTED";
    /**
     * 本次图运行的编排摘要（设计 §8.3 的可选新增字段：轮次、模型调用、token、final author、
     * 护栏与降级原因）。
     *
     * <p>{@code null} 表示"这次结果没有图编排摘要"（手工构造的旧响应、或尚未经过图链路的装配）；
     * 图链路的同步响应一定带着它。它是运行记录里同一个 {@code AgentOrchestration} 实例的投影，
     * 不是第二份真相。</p>
     */
    private AgentOrchestration orchestration;
    /** SPEC-04 FR-04-10 / AC-04-12：面向业务的通俗化看板视图（可选加性字段，旧历史行反序列化为 null）。 */
    private BusinessDashboardView dashboard;
    /** 学员端报告契约版本（v1 / v2；旧历史行反序列化为 null）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String contractVersion;
    /** 服务端确定性测算的量化备考计划预算（可选加性字段，旧历史行反序列化为 null）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private StudentPlanBudget planBudget;

    public DrivingAgentResponse(
            Integer subject,
            String advice,
            boolean degraded,
            boolean baseline,
            MockExamStatsTool.Stats examStats,
            WrongBookTool.Result wrongBook,
            List<AiSource> sources,
            List<DrivingAgentStep> steps,
            int replanningRounds) {
        this(subject, advice, degraded, baseline, examStats, wrongBook, sources, steps,
                replanningRounds, "NOT_EXECUTED");
    }

    public DrivingAgentResponse(
            Integer subject,
            String advice,
            boolean degraded,
            boolean baseline,
            MockExamStatsTool.Stats examStats,
            WrongBookTool.Result wrongBook,
            List<AiSource> sources,
            List<DrivingAgentStep> steps,
            int replanningRounds,
            String knowledgeStatus) {
        this.subject = subject;
        this.advice = advice;
        this.degraded = degraded;
        this.baseline = baseline;
        if (examStats != null) {
            this.examCount = examStats.examCount();
            this.latestScore = examStats.latestScore();
            this.trend = examStats.trend();
            this.weakChapters = List.copyOf(examStats.weakChapters());
            this.weakQuestionTypes = List.copyOf(examStats.weakQuestionTypes());
            if (examStats.hasHistory()) {
                this.averageScore = examStats.averageScore();
                this.passRate = examStats.passRate();
            }
        }
        if (wrongBook != null) {
            this.wrongQuestionCount = wrongBook.questionCount();
            this.totalWrongTimes = wrongBook.totalWrongTimes();
            this.weakChapters = mergeDistinct(this.weakChapters, wrongBook.chapterCounts().keySet());
            this.weakQuestionTypes = mergeDistinct(this.weakQuestionTypes,
                    wrongBook.typeCounts().keySet());
        }
        this.sources = List.copyOf(sources == null ? List.of() : sources);
        this.steps = List.copyOf(steps == null ? List.of() : steps);
        this.replanningRounds = replanningRounds;
        this.knowledgeStatus = knowledgeStatus == null || knowledgeStatus.isBlank()
                ? "NOT_EXECUTED" : knowledgeStatus;
    }

    public DrivingAgentResponse attachRunId(Long runId) {
        this.runId = runId;
        return this;
    }

    /**
     * 只挂上交付物，保留已有的 {@code advice} 与降级标记（旧构造器路径的兼容投影）。
     */
    public DrivingAgentResponse attachDelivery(String delivery) {
        this.delivery = delivery == null ? "" : delivery;
        return this;
    }

    /**
     * 挂上图链路的交付物与它的短摘要投影。
     *
     * <p>{@code degraded} 是<strong>或</strong>语义：已经降级的结果绝不会因为这次装配被"升级"回成功
     * （设计 §12.2 的保守状态原则）。</p>
     *
     * @param delivery 完整交付物（唯一权威来源；为空时保持原值）
     * @param advice   短摘要投影（为空时保持原值）
     * @param degraded 本次图运行是否显式降级
     */
    public DrivingAgentResponse attachDelivery(String delivery, String advice, boolean degraded) {
        if (delivery != null && !delivery.isEmpty()) {
            this.delivery = delivery;
        }
        if (advice != null && !advice.isBlank()) {
            this.advice = advice;
        }
        this.degraded = this.degraded || degraded;
        return this;
    }

    /**
     * 挂上图编排摘要（设计 §8.3）。{@code null} 表示"这次结果没有摘要"，不会清空已有值。
     */
    public DrivingAgentResponse attachOrchestration(AgentOrchestration orchestration) {
        if (orchestration != null) {
            this.orchestration = orchestration;
        }
        return this;
    }

    /**
     * 挂上服务端确定性装配的业务看板视图（SPEC-04 FR-04-10 / AC-04-12）。
     * {@code null} 不会清空已有值。
     */
    public DrivingAgentResponse attachDashboard(BusinessDashboardView dashboard) {
        if (dashboard != null) {
            this.dashboard = dashboard;
        }
        return this;
    }

    /** 挂上报告契约版本（{@code v1} / {@code v2}）；空白或 {@code null} 不覆盖已有值。 */
    public DrivingAgentResponse attachContractVersion(String contractVersion) {
        if (contractVersion != null && !contractVersion.isBlank()) {
            this.contractVersion = contractVersion.trim();
        }
        return this;
    }

    /** 挂上服务端确定性量化计划预算摘要；{@code null} 不清空已有值。 */
    public DrivingAgentResponse attachPlanBudget(StudentPlanBudget planBudget) {
        if (planBudget != null) {
            this.planBudget = planBudget;
        }
        return this;
    }

    private List<String> mergeDistinct(List<String> first, java.util.Collection<String> second) {
        java.util.LinkedHashSet<String> values = new java.util.LinkedHashSet<>(first);
        values.addAll(second);
        return List.copyOf(values);
    }
}
