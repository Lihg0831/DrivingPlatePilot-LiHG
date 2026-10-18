package com.jiakao.ydt.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.joran.spi.JoranException;
import ch.qos.logback.core.read.ListAppender;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 敏感数据日志闸门（Task 9 Important 5）。
 *
 * <p><b>它挡住的是什么</b>：RC2 的 {@code AgentLlmNode} 在自己的 {@code catch} 里把 provider
 * 异常<strong>原样</strong>打成 ERROR（{@code "Exception during invoking model call: {}"}），
 * 而这发生在 {@code ProviderFailureInterceptor} 把异常重新抛出<em>之前</em>。provider 异常常把
 * 请求体（含模型输入）嵌在 message 里，于是原文会落进应用日志——一条与 payload 约束等价的泄露路径。</p>
 *
 * <p><b>为什么测试要自己装配日志上下文</b>：{@code logback-spring.xml} 只由 Spring Boot 的
 * {@code LoggingSystem} 加载，普通 JUnit（surefire）不会读它。因此这里用 logback 自己的
 * {@link JoranConfigurator} 把<strong>生产那一份配置</strong>装配到独立的 {@link LoggerContext} 上，
 * 再从 appender 读回真正会被写出的事件——证明的是“生产配置真的生效”，
 * 而不是“一个同名判定函数能算出 true”。</p>
 *
 * <p><b>被证明的行为</b>：</p>
 * <ol>
 *   <li>含手机号 / {@code password=} / JWT / 邮箱形态的 provider 异常 ERROR 事件被拒绝（不会写出）；</li>
 *   <li>不含敏感形态的同类异常<strong>照常</strong>写出（闸门不是“把 logger 关掉”）；</li>
 *   <li>闸门只约束 {@code com.alibaba.cloud.ai.graph}，本项目 logger 的同类内容不受影响；</li>
 *   <li>WARN 及以下不拦（目标只有那条 provider 异常 ERROR）。</li>
 * </ol>
 */
class SensitiveDataLogbackFilterTest {

    /** 与 RC2 {@code AgentLlmNode} 的 logger 名一致。 */
    private static final String AGENT_LLM_NODE_LOGGER = "com.alibaba.cloud.ai.graph.agent.node.AgentLlmNode";

    /** 本项目自己的 logger（闸门不该碰它）。 */
    private static final String OWN_LOGGER = "com.jiakao.ydt.agent.graph.runtime.TracedChatModel";

    /** 与 RC2 {@code AgentLlmNode} 的 catch 分支一致的格式串。 */
    private static final String FORMAT = "Exception during invoking model call: ";

    /** 用生产 {@code logback-spring.xml} 装配出来的独立上下文。 */
    private static LoggerContext context;

    /** 每个测试读回“真正会被写出的事件”的 appender。 */
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeAll
    static void loadProductionLoggingConfiguration() throws JoranException {
        LoggerContext fresh = new LoggerContext();
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(fresh);
        try (InputStream configuration = SensitiveDataLogbackFilterTest.class
                .getResourceAsStream("/logback-spring.xml")) {
            assertThat(configuration)
                    .as("生产必须有 logback-spring.xml，否则第三方 logger 会原样写出 provider 异常")
                    .isNotNull();
            configurator.doConfigure(configuration);
        }
        catch (IOException ex) {
            throw new IllegalStateException("无法读取 logback-spring.xml", ex);
        }
        context = fresh;
    }

    @BeforeEach
    void attachAppender() {
        appender.setContext(context);
        appender.start();
        context.getLogger(AGENT_LLM_NODE_LOGGER).addAppender(appender);
        context.getLogger(OWN_LOGGER).addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        context.getLogger(AGENT_LLM_NODE_LOGGER).detachAppender(appender);
        context.getLogger(OWN_LOGGER).detachAppender(appender);
        appender.stop();
    }

    /** 生产配置必须把闸门真的装上。 */
    @Test
    void theProductionLoggingConfigurationRegistersTheGate() {
        assertThat(context.getTurboFilterList())
                .as("logback-spring.xml 必须注册 SensitiveDataLogbackFilter，否则本测试后面几条毫无意义")
                .anySatisfy(filter -> assertThat(filter).isInstanceOf(SensitiveDataLogbackFilter.class));
        assertThat(SensitiveDataLogbackFilter.GUARDED_LOGGER_PREFIX)
                .isEqualTo("com.alibaba.cloud.ai.graph");
    }

    @Test
    void sensitiveProviderExceptionIsNotWrittenToTheLog() {
        assertThat(logError(AGENT_LLM_NODE_LOGGER,
                new IllegalStateException("provider exploded: password=secret123, phone 13800138000")))
                .as("含敏感形态的 provider 异常原文绝不能落进日志")
                .isEmpty();
    }

    @Test
    void jsonWebTokenAndEmailFormsAreAlsoBlocked() {
        assertThat(logError(AGENT_LLM_NODE_LOGGER, new IllegalStateException(
                "401 for Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc, user a@b.com")))
                .isEmpty();
    }

    @Test
    void aProviderExceptionWithoutSensitiveValuesIsStillLogged() {
        List<ILoggingEvent> written =
                logError(AGENT_LLM_NODE_LOGGER, new IllegalStateException("dashscope 503 service unavailable"));

        assertThat(written)
                .as("闸门不是把 logger 关掉：不含敏感形态的同类异常照常记录")
                .hasSize(1);
        assertThat(written.get(0).getThrowableProxy().getMessage()).contains("503 service unavailable");
    }

    @Test
    void theGateOnlyGuardsTheThirdPartyGraphLogger() {
        assertThat(logError(OWN_LOGGER, new IllegalStateException("password=secret123")))
                .as("闸门只针对 com.alibaba.cloud.ai.graph：本项目 logger 不受影响")
                .hasSize(1);
    }

    @Test
    void belowErrorIsNeverBlocked() {
        assertThat(logAtLevel(AGENT_LLM_NODE_LOGGER, Level.WARN,
                new IllegalStateException("password=secret123")))
                .as("只有 ERROR 及以上才拦：provider 异常日志是那条 ERROR")
                .hasSize(1);
    }

    /** 判定口径就是脱敏策略：脱敏会改变文本 ⇔ 判为敏感。 */
    @Test
    void theDecisionIsExactlyTheRedactionPolicyDecision() {
        assertThat(RoleAgentSensitiveDataPolicy.redactModelText("password=secret123"))
                .isNotEqualTo("password=secret123");
        assertThat(RoleAgentSensitiveDataPolicy.redactModelText("dashscope 503"))
                .isEqualTo("dashscope 503");
    }

    // ------------------------------------------------------------------
    // log capture helpers
    // ------------------------------------------------------------------

    /**
     * New Minor 2：RC2 的形状是 {@code log.error("...: {}", e)}——异常作为<strong>参数</strong>传入，
     * 不是 slf4j 的 {@code t} 位置。此时 {@code t} 为 {@code null}，参数只会被取到自己的 message；
     * 只查 {@code t} 会漏掉“provider 异常包着带敏感值的底层原因”这条最常见的形状。
     */
    @Test
    void sensitiveValuesHiddenInAParameterCauseChainAreAlsoBlocked() {
        Throwable providerFailure = new IllegalStateException("dashscope call failed",
                new IllegalArgumentException("request body rejected: password=secret123"));

        assertThat(logErrorParameterOnly(AGENT_LLM_NODE_LOGGER, providerFailure))
                .as("参数里的异常必须连同整条 cause 链一起判定")
                .isEmpty();
    }

    /**
     * New Minor 3：过拦的取舍必须也被钉住——数值很多、但没有任何敏感形态的第三方 ERROR
     * 仍要照常写出，否则闸门会退化成“静默降低可观测性”。
     */
    @Test
    void aNumericHeavyButBenignThirdPartyErrorIsStillLogged() {
        List<ILoggingEvent> written = logError(AGENT_LLM_NODE_LOGGER, new IllegalStateException(
                "dashscope 429 rate limited: retryAfter=3 attempts=5 latencyMs=1200 code=Throttling"));

        assertThat(written)
                .as("没有敏感形态的第三方 ERROR 必须照常写出（闸门不是把日志静默掉）")
                .hasSize(1);
    }

    private List<ILoggingEvent> logError(String loggerName, Throwable failure) {
        return logAtLevel(loggerName, Level.ERROR, failure);
    }

    /** 只把异常放在<em>参数</em>位置（{@code t} 为 null），复现 RC2 的 slf4j 形状。 */
    private List<ILoggingEvent> logErrorParameterOnly(String loggerName, Throwable failure) {
        appender.list.clear();
        Logger logger = context.getLogger(loggerName);
        logger.setLevel(Level.ERROR);
        logger.error(FORMAT + "{}", (Object) failure);
        return List.copyOf(appender.list);
    }

    /**
     * 用与 {@code AgentLlmNode} 相同的调用方式记一条日志，返回真正会被写出的事件。
     *
     * <p>走 {@code logger.error/warn} 这条真实路径（而不是 {@code callAppenders}）：
     * logback 的 turboFilter 只在 {@code Logger.filterAndLog_*} 里被询问，
     * {@code callAppenders} 会绕过它们——那样测的就不是生产配置了。</p>
     */
    private List<ILoggingEvent> logAtLevel(String loggerName, Level level, Throwable failure) {
        appender.list.clear();
        Logger logger = context.getLogger(loggerName);
        logger.setLevel(level);

        if (Level.ERROR.equals(level)) {
            logger.error(FORMAT, (Object) failure);
        }
        else if (Level.WARN.equals(level)) {
            logger.warn(FORMAT, (Object) failure);
        }
        else {
            logger.info(FORMAT, (Object) failure);
        }
        return List.copyOf(appender.list);
    }
}
