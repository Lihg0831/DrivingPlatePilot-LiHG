package com.jiakao.ydt.agent.graph.trajectory;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 人可读轮次日志与回放（设计 §11.3）。
 *
 * <p><b>一行一条事件</b>，格式为</p>
 * <pre>
 * #&lt;seq+1&gt; &lt;event&gt; [ -&gt; &lt;target&gt; | &lt;agent&gt; | &lt;tool&gt; ]
 *     turn=&lt;n&gt; llmCallIndex=&lt;i&gt; agent=&lt;…&gt; decision=&lt;…&gt; outputKey=&lt;…&gt;
 *     tool=&lt;…&gt; duration=&lt;ms&gt;ms tokens=&lt;in&gt;/&lt;out&gt; degraded=&lt;bool&gt; summary=&lt;脱敏摘要&gt;
 * </pre>
 *
 * <p>{@code #N} 渲染事件的 {@code seq}（{@link AgentTrajectoryEvent#seq()} 从 0 开始且无缺口，
 * 因此它同时是"第几条"）。{@code summary} 是 recorder 已经脱敏并截断到 200 字的片段——
 * 本类<strong>不</strong>重新脱敏、也拿不到原文，因此"人读日志泄露原文"在这条路径上写不出来。</p>
 *
 * <p><b>可回放性</b>：{@link #replay(List)} 把同一批事件解析成结构化的 {@link Replay}
 * （每步的 event/agent/decision/tool 与序号），于是两件事可以被<em>验证</em>而不是被声称：</p>
 * <ul>
 *   <li>{@link Replay#callIndicesAreConsecutive()}：模型调用序号从 0 起连续（tool/finalize
 *       复用当前序号，不产生跳号）；</li>
 *   <li>{@link Replay#terminatesWithFinish()} 与 {@link Replay#routingSequence()}：
 *       {@code supervisor -> 专家A -> 专家B -> … -> FINISH} 这条序列确实成立。</li>
 * </ul>
 *
 * <p>它<strong>不</strong>推导 orchestrations 的 {@code guardrailTripped}/{@code degradedReason}
 * ——那两个值在事件里没有对应字段，推导就是编造（Task 12 裁定）。</p>
 */
@Component
public class TrajectoryReplayService {

    /** 终止目标；与图的 {@link AgentGraphBuilder#FINISH_TARGET} 同值（编译期常量，无运行时耦合）。 */
    public static final String FINISH_TARGET = AgentGraphBuilder.FINISH_TARGET;

    /** 人读日志的行分隔符：固定 {@code \n}，让同一批事件在任意平台渲染成同一份文本。 */
    public static final String LINE_SEPARATOR = "\n";

    private static final String EMPTY_MARKER = "-";

    /** 渲染成一份多行的人读轮次日志。 */
    public String render(List<AgentTrajectoryEvent> events) {
        return String.join(LINE_SEPARATOR, renderLines(events));
    }

    /** 渲染成"一条事件一行"的列表（行内绝不含换行符；忽略 SPAN 生命周期事件）。 */
    public List<String> renderLines(List<AgentTrajectoryEvent> events) {
        List<String> lines = new ArrayList<>();
        if (events == null) {
            return List.of();
        }
        for (AgentTrajectoryEvent event : events) {
            if (event == null || AgentTrajectoryEvent.SPAN.equals(event.event())) {
                continue;
            }
            lines.add(renderLine(event));
        }
        return List.copyOf(lines);
    }

    /** 解析成可验证的回放结构（忽略 SPAN 生命周期事件）。 */
    public Replay replay(List<AgentTrajectoryEvent> events) {
        List<Step> steps = new ArrayList<>();
        if (events != null) {
            for (AgentTrajectoryEvent event : events) {
                if (event == null || AgentTrajectoryEvent.SPAN.equals(event.event())) {
                    continue;
                }
                steps.add(new Step(event.seq(), event.turn(), event.llmCallIndex(), event.event(),
                        value(event.agent()), value(event.decision()), value(event.outputKey()),
                        value(toolName(event)), event.durationMs(), event.promptTokens(),
                        event.completionTokens(), event.degraded()));
            }
        }
        return new Replay(steps);
    }

    /** 单行渲染（公开：单点实现，实时轮次日志 sink 复用它）。 */
    public String renderLine(AgentTrajectoryEvent event) {
        return "#" + (event.seq() + 1) + " " + headline(event)
                + " runId=" + event.runId()
                + " turn=" + event.turn()
                + " llmCallIndex=" + event.llmCallIndex()
                + " agent=" + value(event.agent())
                + " decision=" + value(event.decision())
                + " outputKey=" + value(event.outputKey())
                + " tool=" + value(toolName(event))
                + " duration=" + event.durationMs() + "ms"
                + " tokens=" + event.promptTokens() + "/" + event.completionTokens()
                + " degraded=" + event.degraded()
                + " summary=" + flatten(event.summary());
    }

    /**
     * 行首的"这条事件在做什么"：路由事件渲染<strong>决策</strong>（因此
     * {@code route -> FINISH} 直接可读），工具事件渲染工具名，finalize 只渲染事件名，
     * 其余（model/guardrail）渲染节点名。
     *
     * <p><strong>每个分支都过 {@link #flatten}</strong>：决策/节点名同样可能带换行或制表符
     * （模型输出里的转义、YAML 里的多行值），"一条事件一行"必须是结构性保证，而不是
     * "摘要那一个字段恰好被压平了"。</p>
     */
    private static String headline(AgentTrajectoryEvent event) {
        if (AgentTrajectoryEvent.ROUTE.equals(event.event())) {
            String target = event.decision().isBlank()
                    ? value(event.agent())
                    : flatten(event.decision());
            return "route -> " + (target.isEmpty() ? EMPTY_MARKER : target);
        }
        if (AgentTrajectoryEvent.TOOL.equals(event.event())) {
            return "tool " + value(toolName(event));
        }
        if (AgentTrajectoryEvent.FINALIZE.equals(event.event())) {
            return "finalize";
        }
        return flatten(event.event()) + " " + value(event.agent());
    }

    private static String toolName(AgentTrajectoryEvent event) {
        return event.toolCalls().isEmpty() ? event.agent() : event.toolCalls().get(0).name();
    }

    /** 空值统一渲染成 {@code -}：一行里键值成对，读者不会把"缺字段"当成"空字符串"。 */
    private static String value(String text) {
        return text == null || text.isBlank() ? EMPTY_MARKER : flatten(text);
    }

    /** 压平空白：摘要里可能带换行，压平后"一条事件一行"才是结构性保证。 */
    private static String flatten(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }

    /**
     * 回放里的一步：与 §11.3 的字段清单一一对应，只有标识符、决策与数值。
     */
    public record Step(
            int seq,
            int turn,
            int llmCallIndex,
            String event,
            String agent,
            String decision,
            String outputKey,
            String tool,
            long durationMs,
            int promptTokens,
            int completionTokens,
            boolean degraded) {

        /** 本步是否是一次真实模型调用（route/model）；只有它们占用 {@code llmCallIndex}。 */
        public boolean modelCall() {
            return AgentTrajectoryEvent.ROUTE.equals(event) || AgentTrajectoryEvent.MODEL.equals(event);
        }

        /** 本步的路由目标；非路由事件或没有决策时为空串。 */
        public String routeTarget() {
            if (!AgentTrajectoryEvent.ROUTE.equals(event)) {
                return "";
            }
            return decision.isEmpty() || EMPTY_MARKER.equals(decision) ? agent : decision;
        }
    }

    /**
     * 一次运行的回放：有序步骤 + 可验证的序号连续性与终止条件。
     */
    public record Replay(List<Step> steps) {

        public Replay {
            steps = List.copyOf(steps == null ? List.of() : steps);
        }

        /** 真实模型调用的序号序列（从 0 起、无缺口才叫连续）。 */
        public List<Integer> modelCallIndices() {
            List<Integer> indices = new ArrayList<>();
            for (Step step : steps) {
                if (step.modelCall()) {
                    indices.add(step.llmCallIndex());
                }
            }
            return List.copyOf(indices);
        }

        /**
         * 模型调用序号是否恰好是 {@code 0..n-1}：既要求从 0 开始，也要求每个序号只出现一次，
         * 因此"跳号"和"重复记账"都会被这条断言抓住。
         */
        public boolean callIndicesAreConsecutive() {
            List<Integer> indices = modelCallIndices();
            if (indices.isEmpty()) {
                return false;
            }
            for (int index = 0; index < indices.size(); index++) {
                if (indices.get(index) != index) {
                    return false;
                }
            }
            return true;
        }

        /** 路由目标（按顺序，折叠连续重复）；正常的完成运行以 {@code FINISH} 收尾。 */
        public List<String> routeTargets() {
            List<String> targets = new ArrayList<>();
            for (Step step : steps) {
                if (!AgentTrajectoryEvent.ROUTE.equals(step.event())) {
                    continue;
                }
                String target = step.routeTarget();
                if (target.isEmpty() || target.equals(EMPTY_MARKER)) {
                    continue;
                }
                if (!targets.isEmpty() && targets.get(targets.size() - 1).equals(target)) {
                    continue;
                }
                targets.add(target);
            }
            return List.copyOf(targets);
        }

        /** 是否有过路由决策（没有路由的运行谈不上"终止于 FINISH"）。 */
        public boolean routed() {
            return !routeTargets().isEmpty();
        }

        /** 最后一次路由决策是否为 {@code FINISH}（大小写不敏感）。 */
        public boolean terminatesWithFinish() {
            List<String> targets = routeTargets();
            return !targets.isEmpty() && FINISH_TARGET.equalsIgnoreCase(targets.get(targets.size() - 1));
        }

        /**
         * 可读的路由序列：{@code supervisor -> 专家A -> 专家B -> … -> FINISH}。
         *
         * <p>头部的 {@code supervisor} 取自路由事件自己声明的 {@code agent}（不同图用自己的
         * supervisor 节点名），没有路由事件时返回空串——绝不编造一个调度者。</p>
         */
        public String routingSequence() {
            List<String> targets = routeTargets();
            if (targets.isEmpty()) {
                return "";
            }
            String supervisor = supervisorName();
            return supervisor + " -> " + String.join(" -> ", targets);
        }

        private String supervisorName() {
            for (Step step : steps) {
                if (AgentTrajectoryEvent.ROUTE.equals(step.event()) && !step.agent().isEmpty()
                        && !EMPTY_MARKER.equals(step.agent())) {
                    return step.agent();
                }
            }
            return "";
        }
    }
}
