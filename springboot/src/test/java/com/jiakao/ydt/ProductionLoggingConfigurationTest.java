package com.jiakao.ydt;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ProductionLoggingConfigurationTest {

    @Test
    void doesNotEnableStdoutMybatisLoggingByDefault() throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/application.yml")) {
            String configuration = new String(input.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(configuration)
                    .contains("org.apache.ibatis.logging.nologging.NoLoggingImpl")
                    .doesNotContain("org.apache.ibatis.logging.stdout.StdOutImpl");
        }
    }

    /**
     * Task 9 Important 5：生产日志配置必须给 RC2 图运行时的 logger 装上敏感数据闸门。
     *
     * <p>只断言“配置文件里写了这个类”还不够，但它是配置生效的<em>必要条件</em>；
     * 判定行为本身由 {@code SensitiveDataLogbackFilterTest} 用 logback 真正装配出来的
     * turboFilter 列表验证。</p>
     */
    @Test
    void shipsTheSensitiveDataGateForTheThirdPartyGraphLogger() throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/logback-spring.xml")) {
            assertThat(input)
                    .as("生产必须有 logback-spring.xml：否则第三方 logger 会原样写出 provider 异常")
                    .isNotNull();
            String configuration = new String(input.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(configuration)
                    .contains("SensitiveDataLogbackFilter")
                    .contains("<turboFilter");
        }
    }
}
