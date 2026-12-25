package com.jiakao.ydt.agent.graph.l2.grounded;

import java.util.List;

/**
 * 全四角色统一的精简 Fact-ID 锚定洞察 JSON 契约（AC-FG-02）。
 */
public record FactGroundedInsightPayload(
        String headline,
        String focusAnswer,
        List<InsightItem> insights,
        List<String> plainActions) {

    public FactGroundedInsightPayload {
        headline = headline == null ? "" : headline.trim();
        focusAnswer = focusAnswer == null ? "" : focusAnswer.trim();
        insights = List.copyOf(insights == null ? List.of() : insights);
        plainActions = List.copyOf(plainActions == null ? List.of() : plainActions);
    }

    public record InsightItem(
            List<String> factIds,
            String title,
            String analysis,
            String action) {

        public InsightItem {
            factIds = List.copyOf(factIds == null ? List.of() : factIds);
            title = title == null ? "" : title.trim();
            analysis = analysis == null ? "" : analysis.trim();
            action = action == null ? "" : action.trim();
        }
    }
}
