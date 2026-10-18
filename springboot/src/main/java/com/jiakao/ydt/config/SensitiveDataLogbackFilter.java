package com.jiakao.ydt.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.slf4j.Marker;

/**
 * 敏感数据日志闸门（设计 §10.1.6 / Task 9 Important 5）。
 *
 * <p><b>它挡住的是什么</b>：RC2 的 {@code AgentLlmNode} 在自己的 {@code catch} 里把 provider
 * 异常<strong>原样</strong>打成 ERROR 日志（{@code "Exception during invoking model call: {}"}），
 * 这发生在 {@link com.jiakao.ydt.agent.graph.runtime.ProviderFailureInterceptor} 把它重新变成异常
 * <em>之前</em>。provider 异常常常把请求体（含模型输入）嵌在自己的 message 里，于是
 * “护栏与结果里的脱敏”再严密，原文也已经落进应用日志——那是一条与 payload 约束等价的泄露路径。</p>
 *
 * <p><b>为什么用 TurboFilter 而不是普通 appender filter</b>：它在日志事件被创建后<em>最早</em>
 * 被询问，且可以用 {@code logger} 维度精确限定，不影响其它日志；被拒绝的事件既不会进 appender，
 * 也不会继承到子 logger。它挂在 logback-spring.xml 里，只对
 * {@code com.alibaba.cloud.ai.graph} 启用。</p>
 *
 * <p><b>为什么是“拒绝”而不是“改写”</b>：logback 的过滤器只能返回 {@code DENY}/{@code NEUTRAL}/
 * {@code ACCEPT}，没有改写事件文本的钩子；要真正“打码后照常记录”得替换 layout 或实现自定义
 * appender，那会把整个应用的日志格式绑到本类上。因此这里的裁定是：<strong>含敏感值的这条
 * 第三方异常日志整体拒写</strong>，可观测性由我们自己的降级文案与轨迹（都已脱敏且带原因）承担。
 * 这与 §12.2 的“降级必须可解释”不冲突——解释来自我们的出口，而不是第三方日志。</p>
 *
 * <p>判定复用 {@link RoleAgentSensitiveDataPolicy#redactModelText}：只有“脱敏后文本与原文不同”
 * 才说明这条日志里真的出现了手机号、邮箱、JWT、{@code password=}、{@code sk-} 或 {@code jdbc:}
 * 之类的敏感形态。判定只读，绝不修改事件。</p>
 */
public final class SensitiveDataLogbackFilter extends TurboFilter {

    /** 需要被本闸门约束的第三方 logger 前缀（RC2 图运行时）。 */
    public static final String GUARDED_LOGGER_PREFIX = "com.alibaba.cloud.ai.graph";

    /** 判定阈值：只有 ERROR 及以上才拦（其余级别不含 provider 异常原文）。 */
    private static final Level MINIMUM_LEVEL = Level.ERROR;

    /** cause 链遍历深度上限：坏掉的异常链不能把日志闸门拖进死循环。 */
    private static final int CAUSE_CHAIN_LIMIT = 16;

    public SensitiveDataLogbackFilter() {
    }

    /** 测试与日志配置共用的命名构造：{@code name} 出现在 logback 的过滤器状态里。 */
    public SensitiveDataLogbackFilter(String name) {
        setName(name);
    }

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format,
                              Object[] params, Throwable throwable) {
        if (level == null || !level.isGreaterOrEqual(MINIMUM_LEVEL)) {
            return FilterReply.NEUTRAL;
        }
        if (!guards(logger)) {
            return FilterReply.NEUTRAL;
        }
        if (carriesSensitiveText(format, params, throwable)) {
            return FilterReply.DENY;
        }
        return FilterReply.NEUTRAL;
    }

    /** 只约束被点名的第三方 logger，且不牵连它的父 logger。 */
    private static boolean guards(Logger logger) {
        return logger != null && logger.getName().startsWith(GUARDED_LOGGER_PREFIX);
    }

    /**
     * 日志事件是否携带敏感文本。
     *
     * <p>三处都查——任一命中即拒写：</p>
     * <ol>
     *   <li>格式串本身；</li>
     *   <li>每一个参数：{@link Throwable} 参数<strong>连同整条 cause 链</strong>一起走，
     *       其余参数按 {@code String.valueOf} 的文本判定；</li>
     *   <li>{@code t} 位置上的 {@link Throwable} 及其整条 cause 链。</li>
     * </ol>
     *
     * <p><b>为什么参数也要走 cause 链</b>：RC2 的形状是
     * {@code log.error("...: {}", e)}——异常作为<em>参数</em>传入，而不是 slf4j 的 {@code t} 位置。
     * 此时 {@code t} 为 {@code null}，而参数只会被 {@code String.valueOf} 取到<strong>自己的
     * message</strong>（不含 cause）。只查 {@code t} 会把「provider 异常包着带敏感值的底层原因」
     * 这条最常见的形状漏过去。链路遍历有 {@value #CAUSE_CHAIN_LIMIT} 深度上限并防自环。</p>
     *
     * <p>只调 {@link RoleAgentSensitiveDataPolicy#redactModelText}（纯函数、幂等），不写任何状态。</p>
     */
    static boolean carriesSensitiveText(String format, Object[] params, Throwable throwable) {
        if (containsSensitive(format)) {
            return true;
        }
        if (params != null) {
            for (Object param : params) {
                if (param instanceof Throwable failure) {
                    if (carriesSensitive(failure)) {
                        return true;
                    }
                }
                else if (containsSensitive(param == null ? null : String.valueOf(param))) {
                    return true;
                }
            }
        }
        return carriesSensitive(throwable);
    }

    /** 异常自身与其整条 cause 链上是否出现敏感文本。 */
    private static boolean carriesSensitive(Throwable throwable) {
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < CAUSE_CHAIN_LIMIT; depth++) {
            if (containsSensitive(current.getMessage())) {
                return true;
            }
            Throwable cause = current.getCause();
            if (cause == current) {
                return false;
            }
            current = cause;
        }
        return false;
    }

    /** 脱敏会改变文本 ⇔ 原文里存在敏感形态。 */
    private static boolean containsSensitive(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return !RoleAgentSensitiveDataPolicy.redactModelText(text).equals(text);
    }
}
