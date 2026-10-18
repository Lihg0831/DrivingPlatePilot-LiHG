package com.jiakao.ydt.agent.role.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.common.exception.BusinessException;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

/** Strict boundary parser for the public role-agent request contract. */
public class RoleAgentRequestParser {

    private static final int MAX_FOCUS_CODE_POINTS = 200;
    private static final Set<String> ALLOWED = Set.of("analysisType", "periodDays", "focus");
    private static final Set<String> IDENTITY = Set.of(
            "userid", "targetuserid", "studentid", "studentids",
            "coachid", "coachids", "schoolid", "schoolids", "ids");

    public RoleAgentAnalysisRequest parse(JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            throw new BusinessException("请求必须是 JSON 对象");
        }
        Set<String> seen = new HashSet<>();
        Iterator<String> names = payload.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            String canonical = canonicalize(name);
            if ("retry".equals(canonical) || canonical.startsWith("retrycontrol")) {
                throw new BusinessException("不允许客户端控制重试");
            }
            if (IDENTITY.contains(canonical)) {
                throw new BusinessException("不允许指定人员或组织范围");
            }
            if (!ALLOWED.contains(name)) {
                throw new BusinessException("不支持的字段");
            }
            if (!seen.add(name)) {
                throw new BusinessException("请求字段重复: " + name);
            }
        }

        JsonNode analysisTypeNode = payload.get("analysisType");
        if (analysisTypeNode == null || !analysisTypeNode.isTextual()
                || analysisTypeNode.asText().isBlank()) {
            throw new BusinessException("analysisType 不能为空");
        }
        Integer period = resolvePeriodDays(analysisTypeNode.asText().trim(), payload.get("periodDays"));
        JsonNode focusNode = payload.get("focus");
        String focus = null;
        if (focusNode != null && !focusNode.isNull()) {
            if (!focusNode.isTextual()) {
                throw new BusinessException("focus 必须是文本");
            }
            focus = focusNode.asText().trim();
            RoleAgentSensitiveDataPolicy.rejectFocus(focus);
            if (focus.codePointCount(0, focus.length()) > MAX_FOCUS_CODE_POINTS) {
                throw new BusinessException("关注点不能超过" + MAX_FOCUS_CODE_POINTS + "个字符");
            }
        }
        return new RoleAgentAnalysisRequest(analysisTypeNode.asText().trim(), period, focus);
    }

    /**
     * {@code periodDays} 的边界规范化：<strong>缺省是合法的</strong>（2026-09-18 起）。
     *
     * <p>业务原因：演示库长期不更新，30 天窗口会把真实数据全部滤掉，四个角色的 Agent 只能回
     * "当前范围暂无可分析数据"。默认周期因此改成 365 天（= 全部历史），并且<em>允许客户端完全不传
     * 周期</em>——此时由服务端按分析类型给出目录里的缺省值，客户端不需要知道这个数字。</p>
     *
     * <p>仍然拒绝的形状<strong>逐字不变</strong>：非整数（含小数、字符串、数组、对象）报
     * {@code periodDays 必须是整数}，越界（不在 1..365）报 {@code periodDays 必须在 1 到 365 之间}。
     * 只有"字段缺失 / JSON null"从拒绝变成"取分析类型缺省"。</p>
     *
     * <p>未知分析类型在这里<strong>不做判定</strong>：返回 {@code null} 交给
     * {@code RoleAgentRuntime} 的角色目录给出权威拒绝，避免把目录错误伪装成周期错误。</p>
     */
    private Integer resolvePeriodDays(String analysisType, JsonNode periodNode) {
        if (periodNode == null || periodNode.isNull()) {
            try {
                return RoleAgentAnalysisType.valueOf(analysisType).defaultPeriodDays();
            } catch (IllegalArgumentException unknownAnalysisType) {
                return null;
            }
        }
        if (!periodNode.isIntegralNumber() || !periodNode.canConvertToInt()) {
            throw new BusinessException("periodDays 必须是整数");
        }
        int period = periodNode.intValue();
        if (period < 1 || period > 365) {
            throw new BusinessException("periodDays 必须在 1 到 365 之间");
        }
        return period;
    }

    private String canonicalize(String name) {
        return name.replaceAll("[_-]", "").toLowerCase(Locale.ROOT);
    }
}
