package com.jiakao.ydt.agent.observability;

import com.jiakao.ydt.agent.failure.FailureClassifier;

import java.util.Locale;
import java.util.Map;

/**
 * 稳定降级原因码与中文标签映射（SPEC-03 FR-03-03 / §2.3 / §2.5）。
 */
public final class DegradedReasonCodeMapper {

    private static final int MAX_CODE_CHARS = 64;

    private static final Map<String, String> CODE_ALIASES = Map.ofEntries(
            Map.entry("MAXROUNDS", "MAX_ROUNDS"),
            Map.entry("MAX_ROUNDS", "MAX_ROUNDS"),
            Map.entry("MAXLLMCALLS", "MAX_LLM_CALLS"),
            Map.entry("MAX_LLM_CALLS", "MAX_LLM_CALLS"),
            Map.entry("MAXTOTALTOKENS", "MAX_TOTAL_TOKENS"),
            Map.entry("MAX_TOTAL_TOKENS", "MAX_TOTAL_TOKENS"),
            Map.entry("MAXDEADLINE", "MAX_DEADLINE"),
            Map.entry("MAX_DEADLINE", "MAX_DEADLINE"),
            Map.entry("DELIVERY_FACT_CONSTRAINT", "DELIVERY_FACT_CONSTRAINT"),
            Map.entry("FORMATTER_FAILURE", "FORMATTER_FAILURE"),
            Map.entry("PROVIDER", "PROVIDER_ERROR"),
            Map.entry("PROVIDER_ERROR", "PROVIDER_ERROR"),
            Map.entry("ROUTING", "ROUTING_ERROR"),
            Map.entry("ROUTING_ERROR", "ROUTING_ERROR"),
            Map.entry("TIMEOUT", "TIMEOUT"),
            Map.entry("TOOL_FAILURE", "TOOL_ERROR"),
            Map.entry("TOOL_ERROR", "TOOL_ERROR"),
            Map.entry("SCOPE_UNAVAILABLE", "SCOPE_UNAVAILABLE"),
            Map.entry("PARTIAL_FACTS", "PARTIAL_FACTS"),
            Map.entry("RAG_UNAVAILABLE", "RAG_UNAVAILABLE"),
            Map.entry("NO_DATA", "NO_DATA"),
            Map.entry("EXPERT_ROUND_LIMIT", "EXPERT_ROUND_LIMIT"),
            Map.entry("NO_DELIVERY", "NO_DELIVERY"),
            Map.entry("INVALID_REQUEST", "INVALID_REQUEST"),
            Map.entry("FINOPS_BUDGET_EXCEEDED", "FINOPS_BUDGET_EXCEEDED"),
            Map.entry("FINOPSBUDGETEXCEEDED", "FINOPS_BUDGET_EXCEEDED"),
            Map.entry("AGENTFAILURE", "AGENT_FAILURE"),
            Map.entry("AGENT_FAILURE", "AGENT_FAILURE"));

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("MAX_ROUNDS", "轮次上限"),
            Map.entry("MAX_LLM_CALLS", "模型调用上限"),
            Map.entry("MAX_TOTAL_TOKENS", "Token 上限"),
            Map.entry("MAX_DEADLINE", "本次运行时长上限"),
            Map.entry("DELIVERY_FACT_CONSTRAINT", "交付物事实约束未通过"),
            Map.entry("FORMATTER_FAILURE", "兼容格式化失败"),
            Map.entry("PROVIDER_ERROR", "模型服务异常"),
            Map.entry("ROUTING_ERROR", "调度未收敛"),
            Map.entry("TIMEOUT", "执行超时"),
            Map.entry("TOOL_ERROR", "工具数据读取失败"),
            Map.entry("SCOPE_UNAVAILABLE", "身份范围不可用"),
            Map.entry("PARTIAL_FACTS", "部分事实缺失"),
            Map.entry("RAG_UNAVAILABLE", "知识库暂不可用"),
            Map.entry("NO_DATA", "当前范围暂无可分析数据"),
            Map.entry("EXPERT_ROUND_LIMIT", "专家工具轮次上限"),
            Map.entry("NO_DELIVERY", "未生成有效交付物"),
            Map.entry("INVALID_REQUEST", "请求参数无效"),
            Map.entry("FINOPS_BUDGET_EXCEEDED", "AI 平台预算已达当日/当月上限，已切换为确定性规则方案"),
            Map.entry("AGENT_FAILURE", "执行失败"));

    private DegradedReasonCodeMapper() {
    }

    public static String normalizeCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        String alias = CODE_ALIASES.get(upper);
        if (alias != null) {
            return alias;
        }
        String ascii = upper.replaceAll("[^A-Z0-9_]+", "_")
                .replaceAll("^_+|_+$", "");
        if (ascii.isEmpty()) {
            return "UNKNOWN";
        }
        alias = CODE_ALIASES.get(ascii);
        if (alias != null) {
            return alias;
        }
        return ascii.length() <= MAX_CODE_CHARS ? ascii : ascii.substring(0, MAX_CODE_CHARS);
    }

    public static String labelOf(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = normalizeCode(code);
        return LABELS.getOrDefault(normalized, "未知降级原因");
    }

    public static String classifySpanError(Throwable failure) {
        if (failure == null) {
            return "UNKNOWN";
        }
        return FailureClassifier.classify(failure).spanErrorCategory();
    }
}
