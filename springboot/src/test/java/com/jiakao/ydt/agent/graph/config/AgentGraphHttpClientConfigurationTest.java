package com.jiakao.ydt.agent.graph.config;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.service.QuestionQueryService;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.ai.retry.autoconfigure.SpringAiRetryProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.http.client.HttpClientProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.client.OkHttp3ClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * M4 (`T5-6`) HTTP 超时与 Spring AI 重试配置测试锚点：
 * <ol>
 *   <li>验证 {@link AgentGraphHttpClientConfiguration} 注册的 {@code @Primary RestClient.Builder}
 *       使用 {@link OkHttpClient} 并配置 180s connect/read/write/call 四项超时，不会被 10s 默认值截断；</li>
 *   <li>验证 {@code application.yml} 的 {@code spring.ai.retry.*} 真正绑定到 {@link SpringAiRetryProperties}
 *       与 {@link DashScopeChatModel#retryTemplate}（有效尝试次数为 2，而不是 Spring AI 默认的 10 次）；</li>
 *   <li>验证 Boot 3.5 {@link HttpClientProperties} 正确绑定 {@code spring.http.client.*}。</li>
 * </ol>
 */
@SpringBootTest(
        classes = YdtApplication.class,
        properties = {
                "spring.flyway.enabled=false",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789",
                "spring.ai.dashscope.api-key=test-only-dashscope-key"
        }
)
class AgentGraphHttpClientConfigurationTest {

    @Autowired
    private RestClient.Builder primaryRestClientBuilder;

    @Autowired
    private SpringAiRetryProperties retryProperties;

    @Autowired
    private RetryTemplate retryTemplate;

    @Autowired
    private DashScopeChatModel dashScopeChatModel;

    @Autowired
    private HttpClientProperties httpClientProperties;

    @MockitoBean
    private DataSource dataSource;

    @MockitoBean
    private RoleAgentFactMapper roleAgentFactMapper;

    @MockitoBean
    private BizMockExamMapper bizMockExamMapper;

    @MockitoBean
    private BizWrongBookMapper bizWrongBookMapper;

    @MockitoBean
    private QuestionQueryService questionQueryService;

    @MockitoBean
    private RagSearchService ragSearchService;

    @MockitoBean
    private AiRoleContextService aiRoleContextService;

    @MockitoBean
    private SysCoachMapper sysCoachMapper;

    @MockitoBean
    private SysSchoolMapper sysSchoolMapper;

    @Test
    void primaryRestClientBuilderEnforces180sOkHttpTimeouts() {
        Object requestFactory = ReflectionTestUtils.getField(primaryRestClientBuilder, "requestFactory");
        assertThat(requestFactory).isInstanceOf(OkHttp3ClientHttpRequestFactory.class);

        OkHttpClient okHttpClient = (OkHttpClient) ReflectionTestUtils.getField(requestFactory, "client");
        assertThat(okHttpClient).isNotNull();
        assertThat(okHttpClient.connectTimeoutMillis()).isEqualTo(180_000);
        assertThat(okHttpClient.readTimeoutMillis()).isEqualTo(180_000);
        assertThat(okHttpClient.writeTimeoutMillis()).isEqualTo(180_000);
        assertThat(okHttpClient.callTimeoutMillis()).isEqualTo(180_000);
    }

    @Test
    void springAiRetryPropertiesAndDashScopeRetryTemplateHonorTwoAttemptCap() {
        assertThat(retryProperties.getMaxAttempts())
                .as("spring.ai.retry.max-attempts 必须真实生效（<= 2，绝不能退回 Spring AI 默认 10 次）")
                .isEqualTo(2);
        assertThat(retryProperties.getBackoff().getInitialInterval()).isEqualTo(Duration.ofMillis(250));
        assertThat(retryProperties.getBackoff().getMultiplier()).isEqualTo(2);
        assertThat(retryProperties.getBackoff().getMaxInterval()).isEqualTo(Duration.ofMillis(1000));

        assertThat(dashScopeChatModel.retryTemplate).isSameAs(retryTemplate);

        AtomicInteger attempts = new AtomicInteger();
        assertThatThrownBy(() -> dashScopeChatModel.retryTemplate.execute(context -> {
            attempts.incrementAndGet();
            throw new TransientAiException("simulated transient failure");
        })).isInstanceOf(TransientAiException.class);

        assertThat(attempts.get())
                .as("DashScopeChatModel 实际使用的 RetryTemplate 最多只能尝试 2 次")
                .isEqualTo(2);
    }

    @Test
    void bootHttpClientPropertiesBindExplicitlyFromApplicationYaml() {
        assertThat(httpClientProperties.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(httpClientProperties.getReadTimeout()).isEqualTo(Duration.ofSeconds(60));
    }
}
