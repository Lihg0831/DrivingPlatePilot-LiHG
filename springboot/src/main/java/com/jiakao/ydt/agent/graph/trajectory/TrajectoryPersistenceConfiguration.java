package com.jiakao.ydt.agent.graph.trajectory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.config.AiAgentProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

/**
 * 轨迹设施的装配（计划 Task 13 Step 3）。
 *
 * <p><b>默认值一字不改</b>（设计 §11.1）：{@code ai.agent.graph.trajectory.database-enabled=true}、
 * {@code jsonl-enabled=false}、{@code jsonl-path=logs/agent-trajectory.jsonl}——它们来自
 * {@link AiAgentProperties.Graph.Trajectory} 的字段缺省，本类不复制也不覆盖。</p>
 *
 * <p><b>JSONL / 人读轮次日志默认关闭是结构性的</b>：两个文件 sink 由<em>同一个</em>
 * {@code @ConditionalOnProperty(name = "jsonl-enabled", havingValue = "true")} 一起生产。
 * 默认 profile 下它们<strong>都不是 Bean</strong>，因此既没有写入者、也没有任何
 * "先创建文件再决定不写"的窗口：配置路径上不可能出现文件，人读轮次日志也不可能出现
 * （{@code TrajectoryStructuredLogger} 拿到的是 {@code null} sink）。</p>
 */
@Configuration(proxyBeanMethods = false)
public class TrajectoryPersistenceConfiguration {

    /**
     * 持久化面向的 recorder（生产 Bean）：数据库载荷默认编（{@code database-enabled=true}），
     * JSONL 镜像只在开关打开时可用。
     *
     * <p>数据库写入端口不在这里绑定，而是由<em>调用方</em>在它的终态 {@code UPDATE} 里使用
     * {@link TrajectoryRecorder#encode} 的结果：{@code trajectory_json} 的唯一写入者是那一条
     * {@code UPDATE}，把它绑成一个全局 Bean 就会造出第二条写路径。</p>
     */
    @Bean
    public TrajectoryRecorder trajectoryRecorder(AiAgentProperties properties,
                                                AiHistoryJsonCodec jsonCodec,
                                                ObjectProvider<JsonlTrajectoryWriter> jsonlWriter,
                                                ObjectProvider<TrajectoryTurnLogWriter> turnLogWriter) {
        return new DatabaseTrajectoryRecorder(properties.getGraph().getTrajectory(), jsonCodec,
                jsonlWriter.getIfAvailable(), turnLogWriter.getIfAvailable());
    }

    /**
     * 文件 sink 的<strong>唯一开关点</strong>：轨迹 JSONL 与人读轮次日志共享
     * {@code ai.agent.graph.trajectory.jsonl-enabled}，两者要么都在、要么都不在。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "ai.agent.graph.trajectory", name = "jsonl-enabled",
            havingValue = "true")
    static class JsonlSinksConfiguration {

        @Bean
        public JsonlTrajectoryWriter jsonlTrajectoryWriter(AiAgentProperties properties,
                                                          ObjectMapper json) {
            return new JsonlTrajectoryWriter(
                    Path.of(properties.getGraph().getTrajectory().getJsonlPath()), json);
        }

        @Bean
        public TrajectoryTurnLogWriter trajectoryTurnLogWriter(AiAgentProperties properties,
                                                              TrajectoryReplayService replay) {
            return new TrajectoryTurnLogWriter(TrajectoryTurnLogWriter.pathFor(
                    Path.of(properties.getGraph().getTrajectory().getJsonlPath())), replay);
        }
    }
}
