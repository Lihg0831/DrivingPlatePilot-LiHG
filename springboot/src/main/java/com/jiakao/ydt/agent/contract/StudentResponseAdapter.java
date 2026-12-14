package com.jiakao.ydt.agent.contract;

import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 学员端兼容响应适配器（SPEC-06 §6.2, T6-1）。
 *
 * <p>只做字段映射，不重新计算任何服务端事实；保持 {@link DrivingAgentResponse}
 * 对外 JSON 形状 100% 不变，且绝不透出 {@code adminDiagnostics}。</p>
 */
@Component
public class StudentResponseAdapter {

    public record Context(
            int subject,
            MockExamStatsTool.Stats examStats,
            WrongBookTool.Result wrongBook,
            List<DrivingAgentStep> steps,
            int replanningRounds,
            String knowledgeStatus,
            AgentOrchestration orchestration,
            boolean baselineDegraded) {

        public Context {
            steps = steps == null ? List.of() : List.copyOf(steps);
            knowledgeStatus = (knowledgeStatus == null || knowledgeStatus.isBlank())
                    ? "NOT_EXECUTED" : knowledgeStatus;
        }
    }

    public DrivingAgentResponse adapt(AgentAnalysisOutcome outcome, Context context) {
        return toDrivingAgentResponse(outcome, context);
    }

    public static DrivingAgentResponse toDrivingAgentResponse(
            AgentAnalysisOutcome outcome,
            Context context) {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(context, "context");

        boolean hasHistory = context.examStats() != null && context.examStats().hasHistory();
        boolean degraded = outcome.isDegraded() || outcome.isFailed() || context.baselineDegraded();
        String deliveryMarkdown = outcome.delivery().markdown();
        String advice = resolveAdvice(outcome, deliveryMarkdown);

        DrivingAgentResponse response = new DrivingAgentResponse(
                context.subject(),
                advice,
                degraded,
                !hasHistory,
                context.examStats(),
                context.wrongBook(),
                outcome.facts().sources(),
                context.steps(),
                context.replanningRounds(),
                context.knowledgeStatus());
        response.attachDelivery(deliveryMarkdown, advice, degraded);
        if (outcome.runId() > 0) {
            response.attachRunId(outcome.runId());
        }
        if (context.orchestration() != null) {
            response.attachOrchestration(context.orchestration());
        }
        if (outcome.dashboard() != null) {
            response.attachDashboard(outcome.dashboard());
        }
        return response;
    }

    private static String resolveAdvice(AgentAnalysisOutcome outcome, String deliveryMarkdown) {
        if (!outcome.delivery().summary().isBlank()) {
            return outcome.delivery().summary();
        }
        if (outcome.dashboard() != null
                && outcome.dashboard().statusBadge() != null
                && !outcome.dashboard().statusBadge().headline().isBlank()) {
            return outcome.dashboard().statusBadge().headline();
        }
        return deliveryMarkdown;
    }
}
