package com.jiakao.ydt.agent.graph.config;

import okhttp3.OkHttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.OkHttp3ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * 图链路模型调用的 HTTP 客户端超时（2026-09-18 实测修复）。
 *
 * <h3>为什么需要这个 Bean</h3>
 * <p>实测症状：一次完整图运行在约 47 秒撞 {@code maxDeadline}，而轨迹里 {@code model+route}
 * 只有 17 秒——<strong>30 秒是"未记账的失败尝试"</strong>。服务端日志里成对出现
 * {@code Retry error ... SocketTimeoutException: timeout}，两次尝试间隔≈12 秒，而失败在轨迹里
 * 不留事件；每次失败又按"已消耗"永久吃掉自己那份额度，于是图上还没跑到作者就把预算耗光。</p>
 *
 * <p>直接对 DashScope 发同样的请求只要 <strong>2 秒</strong>返回，所以不是 provider 慢：
 * Spring Boot 在 classpath 上看到 OkHttp（DashScope SDK 带的），就用
 * {@code OkHttp3ClientHttpRequestFactory}，而 <strong>OkHttp 的默认 read timeout 是 10 秒</strong>。
 * {@code spring.http.client.read-timeout} 只作用于 Boot 自己自动配置的那个
 * {@code RestClient.Builder}，而模型走的是 {@code DashScopeChatAutoConfiguration} 通过
 * {@code ObjectProvider<RestClient.Builder>} 取到的构建器——那条属性对它无效（实测：改完重试间隔仍是 12 秒）。
 * 另外 {@code spring.ai.dashscope.chat.options.timeout} 在本版本（1.1.0.0-RC2）**也是无效的**：
 * 已用 {@code javap} 核对，{@code DashScopeChatOptions} 里根本没有 timeout 字段，
 * 所以那个写法只是个不会被绑定的占位属性。真正生效的只有下面这个 Bean。</p>
 *
 * <h3>口径（对齐同机可用的参考实现 SuperBizAgent 的 DashScopeConfig）</h3>
 * <p>连接 / 读 / 写 / 整次调用四个超时一起给足。{@code callTimeout} 尤其重要：它封顶整个调用，
 * 避免"读超时设得很大但连接卡住"这类形状。</p>
 *
 * <p><b>为什么是 180 秒</b>：单次调用的等待窗口上限是 25 秒（{@code AgentGraphRunContext.MAX_TIMEOUT}），
 * 最终作者按其专属预留可更长。传输层超时必须<strong>明显长于</strong>该窗口，否则
 * "我们主动放弃"与"客户端自己先断了"会混在一起——那正是把排障带偏两轮的原因。</p>
 */
@Configuration(proxyBeanMethods = false)
public class AgentGraphHttpClientConfiguration {

    /** HTTP 超时：与参考实现 SuperBizAgent 的 DashScopeConfig 取同一量级。 */
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(180);

    /**
     * {@code @Primary} 的 RestClient 构建器：DashScope 自动配置取到它，因此模型的 HTTP 调用
     * 不再被 OkHttp 默认的 10 秒读超时截断。
     *
     * <p>只注册 {@code RestClient.Builder}，不注册 {@code RestClient} 本体，
     * 因此其他 RestClient 使用点不受影响。</p>
     */
    @Bean
    @Primary
    public RestClient.Builder agentGraphRestClientBuilder() {
        OkHttpClient okHttpClient = new OkHttpClient.Builder()
                .connectTimeout(HTTP_TIMEOUT)
                .readTimeout(HTTP_TIMEOUT)
                .writeTimeout(HTTP_TIMEOUT)
                .callTimeout(HTTP_TIMEOUT)
                .build();
        return RestClient.builder().requestFactory(new OkHttp3ClientHttpRequestFactory(okHttpClient));
    }
}

