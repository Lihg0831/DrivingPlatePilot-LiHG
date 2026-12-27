package com.jiakao.ydt.agent.graph.l2.grounded;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;

/**
 * 统一事实目录单条只读事实条目（AC-FG-01 / AC-FG-02）。
 *
 * <p>每条权威服务端数据被分配稳定短编号（{@code F1}..{@code Fn}），
 * 供 LLM 在精简洞察 JSON 中通过 {@code factIds} 引用，最终由服务端确定性回填精确数值。</p>
 */
public record FactEntry(
        String factId,
        String domain,
        String subjectName,
        String label,
        String metricText,
        String severity,
        String hint) {

    public FactEntry {
        factId = factId == null ? "" : factId.trim();
        domain = domain == null || domain.isBlank() ? "核心指标" : domain.trim();
        subjectName = subjectName == null || subjectName.isBlank() ? null : subjectName.trim();
        label = label == null ? "" : label.trim();
        metricText = metricText == null ? "" : metricText.trim();
        severity = severity == null || severity.isBlank()
                ? BusinessDashboardView.HIGHLIGHT_LOW : severity.trim().toUpperCase(java.util.Locale.ROOT);
        hint = hint == null ? "" : hint.trim();
    }

    public FactEntry withFactId(String assignedId) {
        return new FactEntry(assignedId, domain, subjectName, label, metricText, severity, hint);
    }

    /**
     * 服务端确定性回填到 Markdown 报告中的权威依据短文本。
     */
    public String citationText() {
        StringBuilder sb = new StringBuilder();
        if (subjectName != null && !label.contains(subjectName)) {
            sb.append(subjectName);
            if (!label.isBlank()) {
                sb.append("·").append(label);
            }
        } else {
            sb.append(label);
        }
        if (!metricText.isBlank()) {
            String prefix = sb.toString();
            if (!prefix.endsWith(metricText)) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append(metricText);
            }
        }
        return sb.toString().trim();
    }

    /**
     * 面向 LLM Prompt 的单行纯中文事实描述（不含数据库表名或英文枚举）。
     */
    public String promptLine() {
        StringBuilder sb = new StringBuilder();
        sb.append("- [").append(factId).append("]（").append(domain).append("）");
        sb.append(citationText());
        if (BusinessDashboardView.HIGHLIGHT_HIGH.equals(severity)) {
            sb.append(" [高优先]");
        } else if (BusinessDashboardView.HIGHLIGHT_MEDIUM.equals(severity)) {
            sb.append(" [需关注]");
        }
        if (!hint.isBlank()) {
            sb.append(" —— ").append(hint);
        }
        return sb.toString();
    }
}
