package com.jiakao.ydt.config;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.filter.ThresholdFilter;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.FileAppender;
import ch.qos.logback.core.joran.spi.JoranException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.logging.LogFile;
import org.springframework.boot.logging.logback.LogbackLoggingSystemProperties;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 生产日志配置必须<strong>保留 Spring Boot 的默认 appender 与全部 {@code logging.*} 属性</strong>
 * （fix round 2 的 New Important）。
 *
 * <p><b>被证明的行为</b>：用户提供的 {@code logback-spring.xml} 会<em>整体替换</em> Boot 的默认
 * 日志配置。旧版本只 include 了 {@code defaults.xml} 并自己声明一个 CONSOLE appender，
 * 于是 Boot 的 {@code FILE} appender 消失——{@code logging.file.name}/{@code logging.file.path}、
 * {@code logging.pattern.file}、{@code logging.logback.rollingpolicy.*} 全部静默失效，
 * 而文件注释却声称“只是加了一个 TurboFilter”。</p>
 *
 * <p>这里做两件事：</p>
 * <ol>
 *   <li><strong>静态</strong>：配置文件必须 include Boot 的 {@code base.xml}（它才会接上
 *       CONSOLE + FILE 两个 appender）；</li>
 *   <li><strong>行为</strong>：用 Boot 自己的 {@link LogbackLoggingSystemProperties} 把
 *       {@code logging.file.name} 映射成 {@code LOG_FILE}，再按生产配置装配 context，
 *       断言 FILE appender 真的被配置成那个文件、CONSOLE 仍带 {@code ThresholdFilter}，
 *       并且敏感数据闸门仍然只作用于第三方 logger。</li>
 * </ol>
 */
class BootLoggingDefaultsPreservedTest {

    private static final String ROOT = org.slf4j.Logger.ROOT_LOGGER_NAME;

    @Test
    void theConfigurationIncludesBootsBaseLogging() throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/logback-spring.xml")) {
            assertThat(input).as("生产必须有 logback-spring.xml").isNotNull();
            String configuration = new String(input.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(configuration)
                    .as("必须 include Boot 的 base.xml：只 include defaults.xml 会丢掉 FILE appender "
                            + "与 console 阈值，让 logging.file.*/pattern.file/rollingpolicy.* 静默失效")
                    .contains("org/springframework/boot/logging/logback/base.xml")
                    .doesNotContain("logback/defaults.xml");
        }
    }

    @Test
    void loggingFileNameStillProducesAConfiguredFileAppender() throws IOException, JoranException {
        Path logFile = Files.createTempDirectory("boot-logging-defaults").resolve("agent.log");
        MockEnvironment environment = new MockEnvironment()
                .withProperty("logging.file.name", logFile.toString());
        LoggerContext context = new LoggerContext();
        // 走 Boot 自己的属性映射：logging.file.name -> LOG_FILE。
        // LOG_FILE/LOG_PATH 由带 LogFile 的重载设置，所以这里要先把 LogFile 从环境里解析出来。
        new LogbackLoggingSystemProperties(environment, context::putProperty)
                .apply(LogFile.get(environment));

        configure(context);

        Appender<ILoggingEvent> file = context.getLogger(ROOT).getAppender("FILE");
        assertThat(file)
                .as("logging.file.name 必须仍然生效：FILE appender 不能被用户配置悄悄丢掉")
                .isInstanceOf(FileAppender.class);
        assertThat(((FileAppender<?>) file).getFile())
                .as("FILE appender 必须指向 logging.file.name 指定的文件")
                .isEqualTo(logFile.toString());

        Appender<ILoggingEvent> console = context.getLogger(ROOT).getAppender("CONSOLE");
        assertThat(console)
                .as("CONSOLE appender 也必须存在")
                .isNotNull();
        assertThat(console.getCopyOfAttachedFiltersList())
                .as("CONSOLE 必须保留 Boot 的 ThresholdFilter（logging.threshold.console 的落点）")
                .anySatisfy(filter -> assertThat(filter).isInstanceOf(ThresholdFilter.class));
    }

    @Test
    void theSensitiveDataGateIsStillRegisteredAndNarrowlyScoped() throws IOException, JoranException {
        LoggerContext context = new LoggerContext();
        configure(context);

        assertThat(context.getTurboFilterList())
                .as("闸门必须仍然注册在生产配置里")
                .anySatisfy(filter -> assertThat(filter).isInstanceOf(SensitiveDataLogbackFilter.class));
        assertThat(SensitiveDataLogbackFilter.GUARDED_LOGGER_PREFIX)
                .as("闸门的范围仍然只有第三方图运行时 logger")
                .isEqualTo("com.alibaba.cloud.ai.graph");
    }

    private static void configure(LoggerContext context) throws JoranException {
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        try (InputStream configuration = BootLoggingDefaultsPreservedTest.class
                .getResourceAsStream("/logback-spring.xml")) {
            assertThat(configuration).isNotNull();
            configurator.doConfigure(configuration);
        }
        catch (IOException ex) {
            throw new IllegalStateException("无法读取 logback-spring.xml", ex);
        }
    }
}
