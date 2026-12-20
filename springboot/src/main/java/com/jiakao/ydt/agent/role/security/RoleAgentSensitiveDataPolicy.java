package com.jiakao.ydt.agent.role.security;

import com.jiakao.ydt.common.exception.BusinessException;

import java.util.regex.Pattern;

/** Detects common credential and personal-data formats before model execution. */
public final class RoleAgentSensitiveDataPolicy {

    private static final Pattern SENSITIVE_PATTERN = Pattern.compile(
            "(?i)(?:" +
                    "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----" +
                    "|-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----" +
                    "|(?<!\\d)1[3-9]\\d{9}(?!\\d)" +
                    "|(?<![0-9A-Za-z])\\d{17}[0-9Xx](?![0-9A-Za-z])" +
                    "|(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?![A-Za-z0-9._%+-])" +
                    "|(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+" +
                    "|\"?(?:password|passwd|api_key|apiKey|secret|token)\"?\\s*[:=]\\s*\"?[^\\s,;\"'}\\]]*\"?" +
                    "|sk-(?:[A-Za-z0-9][A-Za-z0-9_-]*)?" +
                    "|(?:jdbc|mongodb(?:\\+srv)?|redis):[^\\s]+" +
                    "|Authorization\\s*:\\s*Bearer\\s+[A-Za-z0-9._~+/=-]+" +
                    "|\\bBearer\\s+[A-Za-z0-9._~+/=-]+" +
                    "|###\\s*SQL:[^\\r\\n]*" +
                    "|\\b(?:SELECT\\b[^\\r\\n;]*?\\bFROM\\b|INSERT\\s+INTO|UPDATE\\s+\\S+\\s+SET|DELETE\\s+FROM)\\b[^\\r\\n;]*" +
                    "|\\bat\\s+[a-zA-Z0-9_.$]+\\([^)]*\\)" +
                    "|Caused by:\\s*[^\\r\\n]*" +
                    ")");

    private RoleAgentSensitiveDataPolicy() {
    }

    public static void rejectFocus(String focus) {
        if (focus != null && SENSITIVE_PATTERN.matcher(focus).find()) {
            throw new BusinessException("关注点不能包含敏感信息");
        }
    }

    public static String redactModelText(String text) {
        return text == null ? "" : SENSITIVE_PATTERN.matcher(text).replaceAll("[已隐藏]");
    }

    /**
     * 真实表名（{@code biz_*} / {@code sys_*}，含被反引号包住的写法）→ 中文说法「系统数据表」。
     *
     * <p><b>这是这条规则的唯一一份实现</b>（用户 2026-09-20：数据库字段名一律口语化）。
     * 两个调用点都走这里，不各自抄一份正则：</p>
     * <ul>
     *   <li>{@code AgentGraphResultAssembler#readableIdentifiers}（交付物清洗的最后一步）；</li>
     *   <li>{@code RoleAgentFactReader#readableCaveat}（用户可见数据告警的兜底清理）。</li>
     * </ul>
     *
     * <p>两个调用点各有自己的上游处理（前者的 output key / 示例编号替换，后者只做表名清理），
     * 但"表名怎么读"必须只有一种说法 —— 否则两处会慢慢漂移成两种文案。</p>
     */
    public static String readableTableNames(String text) {
        return text == null ? "" : text.replaceAll(
                "`?(?<![A-Za-z0-9_])(?:biz|sys)_[a-z0-9_]+(?![A-Za-z0-9_])`?", "系统数据表");
    }
}
