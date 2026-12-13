package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentRecommendation;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.dto.AiSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 结果装配（设计 §10.1.6 / §12.2 / §13.1）：交付物事实门禁、一次反馈重试、显式降级出口，
 * 以及"只有叙事字段来自模型"的兼容 DTO 组装。
 *
 * <p><b>顺序</b>（与 §10.1.6 逐条对应）：</p>
 * <ol>
 *   <li>先对作者原文做<strong>清洗</strong>（只脱敏，绝不压平、绝不截断）；</li>
 *   <li>交付物过 {@link RoleAgentNarrativeVerifier#isSafeDelivery} 布尔门禁；</li>
 *   <li>不通过时把<strong>具体</strong>事实约束反馈给 final author，最多<strong>再调用一次</strong>
 *       （{@link FinalAuthorRetry} 只有一个调用点，结构上不可能多调）；</li>
 *   <li>仍不通过 → {@code degraded=true}、{@code status=DEGRADED}、
 *       {@code guardrailTripped=DELIVERY_FACT_CONSTRAINT}，交付物 = 已生成部分 +
 *       {@link RoleAgentNarrativeTemplates#deliveryFactConstraintFallback} 的最小兜底文本，
 *       并补一条 {@code degraded=true} 的 {@code finalize} 事件；</li>
 *   <li>通过 → 兼容格式化<strong>恰好一次</strong>；格式化失败（<em>包括</em>重试成功之后才失败，
 *       Important 1）保留交付物与事实并标记 {@code FORMATTER_FAILURE} 降级；</li>
 *   <li>已经被 Task 9 判成降级的运行（护栏/provider/预算/final author 失败）<strong>不再调用
 *       兼容格式化</strong>（Minor 1）：出口标签与降级文本是权威的，本类绝不复判、绝不上调，
 *       也不再把剩余预算花在一次叙事格式化上；但降级交付物<strong>仍然先过 §10.1.1③ 的脱敏</strong>
 *       （C1：图保留的是作者原文，敏感数据策略只在装配器这一层生效）。</li>
 * </ol>
 *
 * <p><b>绝不伪装成功</b>：这条路径上没有确定性模板顶替模型产物，也没有对
 * {@code Planner}/{@code Executor}/{@code Replanner} 的任何引用（不变式 §13.1）。</p>
 *
 * <p><b>重试的预算口径是结构性的</b>：生产装配用
 * {@link FinalAuthorRetry#forChatModel(TracedChatModel, AgentModelCallScope, String)}，它把重试接到
 * 唯一的 {@link TracedChatModel} 入口（同一个 per-run scope），因此这次调用与其他模型调用一样被
 * {@code maxLlmCalls}/{@code maxTotalTokens} 计数与拒绝——预算不足时 {@code TracedChatModel} 会在
 * 联系 provider 之前抛 {@code DeadlineExceededException}/{@code GuardrailTripException}，
 * 重试实现应当把它转成空回复，于是这里直接进入降级出口。</p>
 */
@Slf4j
public final class AgentGraphResultAssembler {

    /** §10.1.6③ 的出口标签：交付物未通过事实约束。 */
    public static final String DELIVERY_FACT_CONSTRAINT = "DELIVERY_FACT_CONSTRAINT";

    /** §12.2 的出口标签：兼容格式化失败（交付物与事实保留）。 */
    public static final String FORMATTER_FAILURE = "FORMATTER_FAILURE";

    /**
     * 一次"重新生成交付物"的模型调用。
     *
     * <p><b>预算口径是结构性的</b>（Important 2）：生产装配必须用
     * {@link #forChatModel(TracedChatModel, AgentModelCallScope, String)}，它把这次重试接到唯一的
     * {@link TracedChatModel} 入口，于是这次调用像其他模型调用一样被护栏计数
     * （{@code maxLlmCalls}/{@code maxTotalTokens}）并在预算不足时被拒绝——
     * 与 {@link AgentCompatibilityFormatter#forChatModel} 同一条纪律。</p>
     *
     * <p><b>为什么签名里必须有"上一版原文"</b>（D1，2026-09-19 线上 runs 239/236/240/244）：
     * 只带"上一版没通过 + 一句约束"时，模型看不到自己在修订什么，只能从零编——run 239 编出
     * {@code 共 18 题}、{@code 第一章/第三章/第五章}、{@code "三位教练共同标记为必考"}（事实里
     * 都不存在），run 240 编出事实里没有的教练 {@code 王磊}，run 236 编出
     * {@code 约车系统日志显示，近7日平均约车失败率为32.4%}。原文是这次重试<em>唯一</em>可信的
     * 输入，因此它是缝的一部分，而不是某个实现的可选细节。</p>
     * <p><b>为什么签名里必须有"可引用的事实摘要"</b>（E1，2026-09-19 线上 runs 327/329/330）：
     * 只有"上一版没通过 + 约束 + 原文"时，模型看得到<em>自己写了什么</em>，却看不到
     * <em>自己可以写什么</em>。于是它只能现算：run 327 用 30/80 算出 {@code 37.5}，run 329 用
     * 30+15 算出 {@code 45}——这些数必然不在事实集里，重试的每一个数字都被门禁拒绝，而这两次运行的
     * <em>第一次</em>交付物引用的正是服务端原值 {@code 43.75%}。摘要就是"允许照抄的清单"，
     * 它是这次重试唯一的许可来源，因此同样是缝的一部分。</p>
     */
    @FunctionalInterface
    public interface FinalAuthorRetry {
        /**
         * @param factConstraintFeedback 具体事实约束（第几行的什么不成立）
         * @param previousDelivery       正在被修订的上一版交付物原文；空白表示没有可修订的文本
         *                               （此时只发事实约束，行为与今天一致）
         * @param factDigest             {@link #factDigestBlock} 渲染好的"可引用事实摘要"；
         *                               空白表示没有可授权的事实（此时不追加任何许可消息）
         */
        String regenerate(String factConstraintFeedback, String previousDelivery, String factDigest);


        /**
         * 生产缝：用唯一的图模型入口重发一次 final author，并把具体事实约束注入用户消息。
         *
         * <p><b>失败即降级，绝不抛出</b>（fix round 2）：护栏触发（{@code GuardrailTripException}）、
         * 预算耗尽（{@code DeadlineExceededException}）与 provider 失败都在这里被转成<strong>空回复</strong>，
         * 于是装配器走已有的显式降级出口，而不是把异常抛出 {@code assemble}。
         * 这与 {@link AgentCompatibilityFormatter#format} 捕获 {@code RuntimeException} 是同一条纪律：
         * 两个模型缝在失败时的行为必须一致。</p>
         *
         * @param chatModel   唯一的图模型入口（每次调用都会被护栏计数并写轨迹事件）
         * @param scope       本次运行的调用归属（graphId/agent/recorder/guardrail）
         * @param instruction 用户消息模板；{@code {factConstraint}} 会被替换成具体事实约束；
         *                    为空时使用 {@link #DEFAULT_RETRY_INSTRUCTION}
         */
        static FinalAuthorRetry forChatModel(TracedChatModel chatModel,
                                             AgentModelCallScope scope,
                                             String instruction) {
            return forChatModel(chatModel, scope, instruction, null);
        }

        /**
         * 生产缝：用唯一的图模型入口重发一次 final author，并把具体事实约束注入用户消息。
         *
         * <p><b>为什么要带 {@code systemPrompt}</b>（2026-09-18 线上 run 207）：只带"上一版没通过 +
         * 一句约束"时，模型不知道自己正以哪张角色卡写作，实测直接回了一句
         * {@code 无有效交付物可生成。}（10 字符），把一份已经写好的 1418 字报告顶掉。
         * final author 的 {@code system_prompt} 是"你是什么角色、要产出什么样的完整交付物"的唯一来源，
         * 因此重试必须把它一起带上；{@code null}/空白表示不注入（轻量单测与旧装配点）。</p>
         *
         * <p><b>为什么要带上一版原文</b>（D1，2026-09-19 线上 runs 239/236/240/244）：不给原文，
         * 重试就是"从零写一份新报告"，实测每次都凭空造出事实里没有的数字、章节与人物。
         * 原文自成一条 {@link UserMessage}（见 {@link #previousDeliveryBlock(String)}），因此指令那条
         * 只留约束，两者不会串在一起；上限 {@value #RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS} 个码点，
         * 超长保头并明写截断标记。原文空白时<strong>不</strong>追加这条消息——行为与今天完全一致。</p>
         *
         * <p><b>为什么要带可引用的事实摘要</b>（E1，2026-09-19 线上 runs 327/329/330）：原文告诉模型
         * "你写了什么"，摘要告诉它"你可以写什么"。少了摘要，重试只能自己算（{@code 37.5} = 30/80、
         * {@code 45} = 30+15），算出来的每个数字都不在事实集里。摘要同样自成一条
         * {@link UserMessage}（见 {@link #factDigestBlock}），并自带开始/结束标记与码点上限；
         * 空白摘要（没有事实可授权）时<strong>不</strong>追加。</p>
         *
         * <p><b>失败即降级，绝不抛出</b>（fix round 2）：护栏触发（{@code GuardrailTripException}）、
         * 预算耗尽（{@code DeadlineExceededException}）与 provider 失败都在这里被转成<strong>空回复</strong>，
         * 于是装配器走已有的显式降级出口，而不是把异常抛出 {@code assemble}。
         * 这与 {@link AgentCompatibilityFormatter#format} 捕获 {@code RuntimeException} 是同一条纪律：
         * 两个模型缝在失败时的行为必须一致。</p>
         *
         * @param chatModel    唯一的图模型入口（每次调用都会被护栏计数并写轨迹事件）
         * @param scope        本次运行的调用归属（graphId/agent/recorder/guardrail）
         * @param instruction  用户消息模板；{@code {factConstraint}} 会被替换成具体事实约束；
         *                     为空时使用 {@link #DEFAULT_RETRY_INSTRUCTION}
         * @param systemPrompt final author 的角色卡；空白表示不注入
         */
        static FinalAuthorRetry forChatModel(TracedChatModel chatModel,
                                             AgentModelCallScope scope,
                                             String instruction,
                                             String systemPrompt) {
            Objects.requireNonNull(chatModel, "chatModel");
            Objects.requireNonNull(scope, "scope");
            String template = instruction == null || instruction.isBlank()
                    ? DEFAULT_RETRY_INSTRUCTION : instruction;
            boolean withSystem = systemPrompt != null && !systemPrompt.isBlank();
            return (feedback, previousDelivery, factDigest) -> {
                try {
                    String userText = template.replace("{factConstraint}", feedback);
                    String revision = previousDeliveryBlock(previousDelivery);
                    // 上一版原文自成一条 user 消息：既不与指令拼接（指令那条只讲约束），
                    // 也让模型看到"要修订的就是这一段"，而不是被要求从零再写一份。
                    List<Message> messages = new ArrayList<>(4);
                    if (withSystem) {
                        messages.add(new SystemMessage(systemPrompt));
                    }
                    messages.add(new UserMessage(userText));
                    // E1：可引用的事实摘要也是一条独立 user 消息，位置在指令与"正在修订的原文"
                    // 之间——模型先看到"你能引用什么"，再看到"你要改的是哪一段"。
                    if (factDigest != null && !factDigest.isBlank()) {
                        messages.add(new UserMessage(factDigest));
                    }
                    if (!revision.isEmpty()) {
                        messages.add(new UserMessage(revision));
                    }
                    ChatResponse response = chatModel.call(new Prompt(messages), scope);
                    if (response == null || response.getResult() == null
                            || response.getResult().getOutput() == null) {
                        return "";
                    }
                    String text = response.getResult().getOutput().getText();
                    return text == null ? "" : text;
                }
                catch (RuntimeException failure) {
                    // 这次重试没有产出：交给装配器按 §10.1.6 的显式降级出口收场。
                    return "";
                }
            };
        }
    }

    /**
     * 重试提示词里的"上一版交付物原文"块（D1）：开始/结束标记 + 原文本身，保头限长。
     *
     * <p>返回空串表示<strong>没有</strong>可修订的文本（第一次交付物为空）——此时不追加那条消息，
     * 重试的行为与今天逐字一致。截断必须是<em>可见</em>的：模型要能判断自己拿到的是残篇，
     * 而不是把半句话当成完整报告继续往下写。</p>
     */
    static String previousDeliveryBlock(String previousDelivery) {
        String text = previousDelivery == null ? "" : previousDelivery;
        if (text.isBlank()) {
            return "";
        }
        String bounded = bound(text, RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS);
        StringBuilder block = new StringBuilder(RETRY_PREVIOUS_DELIVERY_HEADER);
        block.append(LINE_SEPARATOR).append(bounded);
        if (bounded.length() < text.length()) {
            block.append(LINE_SEPARATOR).append(String.format(
                    RETRY_PREVIOUS_DELIVERY_TRUNCATED, RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS));
        }
        return block.append(LINE_SEPARATOR).append(RETRY_PREVIOUS_DELIVERY_FOOTER).toString();
    }

    /**
     * 重试提示词里的"可引用事实摘要"块（E1）：开始/结束标记 + 三类许可 token，<strong>限长且截断留痕</strong>。
     *
     * <p><b>为什么需要它</b>（2026-09-19 线上 runs 327/329/330）：重试那一轮只有"上一版没通过 + 约束 +
     * 原文"，模型看得到自己写了什么、看不到自己能写什么，于是把数字<em>算</em>出来——run 327 的
     * {@code 37.5}（30/80）、run 329 的 {@code 45}（30+15）、run 330 的写动词 {@code 审批}。
     * 三次运行的第一次交付物引用的都是服务端原值（{@code 43.75%} 就在事实集里）。摘要把
     * "可以照抄的清单"交给它，算出来的数字就不再有任何借口。</p>
     *
     * <p><b>来源是门禁本身</b>：三类 token 全部来自
     * {@link RoleAgentNarrativeVerifier#deliveryVocabulary}（与 {@code isSafeDelivery} 同一套抽取），
     * 因此摘要列出的就是门禁会接受的东西。它<strong>不改变</strong>任何判定：清单之外照旧拒绝
     * （见 {@code theFactDigestDoesNotAuthorizeAnInventedNumber}）。</p>
     *
     * <p><b>预算口径</b>：重试提示词<em>不经过</em> {@code GraphExpertFactory.trimToBudget}
     * （那条预算只作用于专家窗口），因此上限由本方法自己保证——整块
     * ≤ {@value #RETRY_FACT_DIGEST_MAX_CODE_POINTS} 个码点，数字段优先，超长段明写
     * {@link #RETRY_FACT_DIGEST_TRUNCATED}。空视图返回空串：没有事实可授权时
     * <strong>不</strong>追加任何许可消息，行为与今天一致。</p>
     */
    public static String factDigestBlock(RoleAgentNarrativeVerifier.DeliveryVocabulary vocabulary) {
        if (vocabulary == null || vocabulary.isEmpty()) {
            return "";
        }
        // 预算先扣掉头尾与非内容换行：剩下的才是三段清单真正能用的码点数。
        int budget = RETRY_FACT_DIGEST_MAX_CODE_POINTS
                - codePoints(RETRY_FACT_DIGEST_HEADER) - codePoints(RETRY_FACT_DIGEST_FOOTER)
                - LINE_SEPARATOR.length() * 2;
        StringBuilder body = new StringBuilder();
        budget -= appendFactDigestSection(body, RETRY_FACT_DIGEST_NUMBERS_LABEL, vocabulary.numbers(),
                Math.min(budget, RETRY_FACT_DIGEST_NUMBERS_MAX_CODE_POINTS));
        budget -= appendFactDigestSection(body, RETRY_FACT_DIGEST_NAMES_LABEL, vocabulary.names(),
                Math.min(budget, RETRY_FACT_DIGEST_NAMES_MAX_CODE_POINTS));
        appendFactDigestSection(body, RETRY_FACT_DIGEST_STATUSES_LABEL, vocabulary.statuses(), budget);
        return RETRY_FACT_DIGEST_HEADER + LINE_SEPARATOR + body + RETRY_FACT_DIGEST_FOOTER;
    }

    /**
     * 追加一段"标签 + 空格分隔条目"，条目按预算截断并明写截断标记。
     *
     * @return 本次消耗的码点数（含标签、分隔符与换行）；{@code 0} 表示这一段没有条目或预算已尽
     */
    private static int appendFactDigestSection(StringBuilder body,
                                               String label,
                                               List<String> items,
                                               int budget) {
        if (items == null || items.isEmpty() || budget <= codePoints(label)) {
            return 0;
        }
        StringBuilder section = new StringBuilder(label);
        int used = codePoints(label);
        boolean truncated = false;
        for (String item : items) {
            if (item == null || item.isBlank()) {
                continue;
            }
            int cost = codePoints(item) + 1;
            if (used + cost > budget) {
                truncated = true;
                break;
            }
            section.append(item).append(' ');
            used += cost;
        }
        if (truncated) {
            section.append(RETRY_FACT_DIGEST_TRUNCATED);
            used += codePoints(RETRY_FACT_DIGEST_TRUNCATED);
        }
        body.append(section).append(LINE_SEPARATOR);
        return used + LINE_SEPARATOR.length();
    }

    private static int codePoints(String value) {
        return value == null ? 0 : value.codePointCount(0, value.length());
    }

    /**
     * 重试反馈的默认用户消息模板；{@code {factConstraint}} 是具体约束。
     *
     * <p><b>为什么要把"不要照抄示例数据"写进重试模板</b>（2026-09-18 线上 runs 191/195/199）：
     * 重试走的是 {@link TracedChatModel} 直发，<em>不</em>经过 {@code agent-graphs.yml} 的作者提示词，
     * 因此作者提示词里那条"严禁用示例/占位数据充数"对它无效。实测被拒交付物里反复出现
     * {@code 张三，20240510，待审核}——占位名 + 示例编号整行照搬，正是这一路没有约束造成的。
     * 这里把同一组禁令复述一遍，并明确"不要把约束里引用的那一行再写回去"。</p>
     *
     * <p><b>为什么不写操作祈使句也必须写进重试模板</b>（2026-09-19 线上 run 309（SCHOOL））：
     * 那次运行以 {@code 第4行的写操作动词 审批 不被允许} 降级，而被拒的单元格不在已交付正文的
     * 同一行上——它是<em>重试那一轮</em>新写下的。四条作者提示词刚加上"「建议…」只能写成只读动作、
     * 严禁写操作祈使句"这条规则，重试却仍然只有"删除写入类业务动作"这一句笼统的话：模型不知道
     * 建议该<em>改成什么</em>，于是换一个写动词重新写了一遍。这里把同一条规则按同样的措辞补上，
     * 并给出可用的只读动作清单。</p>
     *
     * <p><b>为什么措辞是"修订"而不是"重新输出"</b>（D1，2026-09-19 线上 runs 239/236/240/244）：
     * 这条指令的下一句就是"以下面提供的上一版原文为基础"——上一版原文由
     * {@link #previousDeliveryBlock(String)} 作为<em>紧随其后</em>的一条 user 消息给出。
     * 只写"重新输出完整交付物"时，模型面对一条没有输入的指令只能从零编（runs 239/236/240 的
     * 编造内容都是这样出现的）；把它改成"逐行修订下面那份"，重试就不再是自由创作。
     * 没有提供原文时（第一次交付物为空）末句明确要求照旧输出一份完整交付物。</p>
     */
    public static final String DEFAULT_RETRY_INSTRUCTION = """
            上一版交付物未通过服务端事实约束：{factConstraint}
            请以下面提供的上一版交付物原文为基础逐行修订：只引用服务端事实中出现过的姓名、数字与状态，
            删除写入类业务动作，保留原有结构与篇幅，重新输出一份完整交付物。
            所有"建议/下一步"只能写成**只读动作**：复核、核对、确认、观察、记录、评估、排查、比对、留档。
            严禁写成写操作祈使句——不得出现"（重新）分配…""审批…""调整…""重新安排…""通知…""发送…"这类
            让人去改数据的说法；要提同一件事就写成复核口径（例如"复核排班与教练负荷记录"）。
            严禁用示例/占位数据充数：不得出现"张三""李四""王五""某某"这类示例姓名，
            不得出现"20240510"这类示例编号或日期，也不要把上面约束里引用的那一行原样写回来。
            包含不合格数据的行必须**整行删除**，而不是保留占位内容；宁可少写一行，也不要示例数据。
            如果没有提供上一版原文，就按上面的约束重新输出一份完整交付物。""";

    /**
     * 重试时回传给 final author 的"上一版交付物原文"码点上限（D1）。
     *
     * <p>实测作者交付物 1~3k 字符（库里最长的一份 3293），因此 4000 足够覆盖真实交付物，
     * 又不会把一次重试的提示词撑到 {@code max-prompt-tokens}（缺省 8000）之上——中文约 1 字符
     * 1 token，4000 字符的重试提示仍然在本图其余调用留下的预算之内。超限时保头 + 明写截断标记，
     * <strong>绝不静默截断</strong>：模型必须知道自己拿到的是残篇。</p>
     */
    public static final int RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS = 4_000;

    /** 上一版原文在重试提示词里的分隔标记（开始/结束），以及截断提示。 */
    static final String RETRY_PREVIOUS_DELIVERY_HEADER = "以下是需要你修订的上一版交付物原文（原样提供）：";
    static final String RETRY_PREVIOUS_DELIVERY_FOOTER = "（上一版交付物原文结束）";
    static final String RETRY_PREVIOUS_DELIVERY_TRUNCATED =
            "（原文过长，已截断，仅保留前 %d 个字符）";

    /**
     * 重试提示词里"可引用事实摘要"块的<strong>总</strong>码点上限（E1）。
     *
     * <p>比上一版原文的上限小一个数量级：原文是模型自己的产物（必须给足才谈得上"修订"），
     * 摘要是服务端许可清单（几百个码点足以覆盖实测的管理员/驾校聚合事实）。中文约 1 字符 1 token，
     * 600 码点在 {@code max-prompt-tokens}（缺省 8000）面前可以忽略，而重试提示词本身
     * <strong>不经过</strong> {@code GraphExpertFactory} 的窗口裁剪，所以这个上限必须在这里成立。</p>
     */
    public static final int RETRY_FACT_DIGEST_MAX_CODE_POINTS = 600;

    /**
     * 数字段的码点上限：清单的主体（"数字远比散文重要"），但不吃光整块预算——
     * 姓名与状态标签决定"谁的数字可以用"，缺了它们，模型仍会把数字绑到错的主体上而被拒。
     */
    static final int RETRY_FACT_DIGEST_NUMBERS_MAX_CODE_POINTS = 320;

    /** 姓名/名称段的码点上限。 */
    static final int RETRY_FACT_DIGEST_NAMES_MAX_CODE_POINTS = 140;

    /** 状态标签段的码点上限。 */
    static final int RETRY_FACT_DIGEST_STATUSES_MAX_CODE_POINTS = 90;

    /** 事实摘要的分隔标记与三段标签；截断标记明写，绝不静默截断。 */
    static final String RETRY_FACT_DIGEST_HEADER =
            "以下是本次运行的服务端事实摘要：你只能引用其中列出的数字、姓名与状态标签；"
                    + "数字必须原样照抄，不要自行相加、相除、换算或四舍五入（百分号与千分位不影响判定）。";
    static final String RETRY_FACT_DIGEST_FOOTER = "（服务端事实摘要结束）";
    static final String RETRY_FACT_DIGEST_NUMBERS_LABEL = "可引用的数字：";
    static final String RETRY_FACT_DIGEST_NAMES_LABEL = "可引用的姓名/名称：";
    static final String RETRY_FACT_DIGEST_STATUSES_LABEL = "可引用的状态标签：";
    static final String RETRY_FACT_DIGEST_TRUNCATED = "…（清单过长，已截断）";

    private static final String LINE_SEPARATOR = System.lineSeparator();

    /**
     * 交付物正文的换行符：<strong>恒为 {@code \n}</strong>，与 {@link #LINE_SEPARATOR} 刻意分开。
     *
     * <p>{@code LINE_SEPARATOR} 来自 {@link System#lineSeparator()}，仅用于服务端自己拼的通知文本；
     * 交付物正文是跨平台数据（落库、导出、前端渲染），换行符不能随运行平台变化——Windows 上一次
     * {@code \r\n} 会让"章节之间空一行"的判据在前端与测试里表现不一致。</p>
     */
    private static final String DELIVERY_LINE_SEPARATOR = "\n";

    /** 围栏开启 / 关闭（与前端 {@code safeMarkdown} 同一套判定：同种字符、长度不短于开启者）。 */
    private static final Pattern FENCE_OPENER = Pattern.compile("(`{3,}|~{3,}).*");
    private static final Pattern FENCE_CLOSER = Pattern.compile("(`{3,}|~{3,})\\s*");

    /** Markdown 标题：分级 + 标题文本。 */
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^(#{1,6})\\s*(.*)$");

    /** 用户可见告警里最多列出的字段名个数（Minor 1：恶意信封不能撑爆一条告警）。 */
    private static final int MAX_WARNING_FIELDS = 8;

    /** 单个字段名的码点上限（Minor 1）。 */
    private static final int MAX_WARNING_FIELD_CODE_POINTS = 64;

    /**
     * 整条字段降级告警的码点上限（Minor 1）。
     *
     * <p>与 {@code RoleAgentAnalysisResponse} 自己给告警的 256 码点上限一致，
     * 因此在装配器这一层就已经封顶，DTO 只是第二道。</p>
     */
    private static final int MAX_WARNING_CODE_POINTS = 256;

    private final RoleAgentNarrativeVerifier verifier;
    private final AgentCompatibilityFormatter formatter;
    private final RoleAgentNarrativeTemplates templates;

    /** 无格式化器的装配（只做门禁与降级；测试与嵌入式装配用）。 */
    public AgentGraphResultAssembler() {
        this(new RoleAgentNarrativeVerifier(), null, new RoleAgentNarrativeTemplates());
    }

    public AgentGraphResultAssembler(RoleAgentNarrativeVerifier verifier,
                                     AgentCompatibilityFormatter formatter) {
        this(verifier, formatter, new RoleAgentNarrativeTemplates());
    }

    public AgentGraphResultAssembler(RoleAgentNarrativeVerifier verifier,
                                     AgentCompatibilityFormatter formatter,
                                     RoleAgentNarrativeTemplates templates) {
        this.verifier = verifier == null ? new RoleAgentNarrativeVerifier() : verifier;
        this.formatter = formatter;
        this.templates = templates == null ? new RoleAgentNarrativeTemplates() : templates;
    }

    /**
     * 装配输入：图运行结果、轨迹权威、分析类型、服务端事实与知识证据、服务端来源、轨迹摘要与重试缝。
     */
    public record AssemblyRequest(
            AgentGraphResult run,
            AgentTrajectoryRecorder recorder,
            String analysisType,
            RoleAgentFactBundle trustedRoleData,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            List<AiSource> sources,
            String trajectorySummary,
            FinalAuthorRetry finalAuthorRetry,
            Integer analysisPeriodDays) {

        /**
         * 兼容构造器：不携带分析窗口。
         *
         * <p>{@code null} 窗口意味着交付物门禁按<strong>最严格</strong>口径判定
         * （任何窗口表达式里的数字都必须命中服务端事实），而不是"放行一切"。</p>
         */
        public AssemblyRequest(
                AgentGraphResult run,
                AgentTrajectoryRecorder recorder,
                String analysisType,
                RoleAgentFactBundle trustedRoleData,
                RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
                List<AiSource> sources,
                String trajectorySummary,
                FinalAuthorRetry finalAuthorRetry) {
            this(run, recorder, analysisType, trustedRoleData, knowledgeEvidence, sources,
                    trajectorySummary, finalAuthorRetry, null);
        }

        public AssemblyRequest {
            Objects.requireNonNull(run, "run");
            Objects.requireNonNull(recorder, "recorder");
            Objects.requireNonNull(trustedRoleData, "trustedRoleData");
            knowledgeEvidence = knowledgeEvidence == null
                    ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                    : knowledgeEvidence;
            sources = List.copyOf(sources == null ? List.of() : sources);
            trajectorySummary = trajectorySummary == null ? "" : trajectorySummary;
            // 越界窗口按"没有窗口"处理（fail-closed），绝不因此放宽门禁。
            analysisPeriodDays = analysisPeriodDays == null || analysisPeriodDays < 1
                    ? null : analysisPeriodDays;
        }
    }

    /**
     * 装配结果。
     *
     * @param run           门禁/降级之后的结果（{@code delivery} 是唯一权威交付物）
     * @param narrative     兼容格式化的叙事字段（降级出口上是 {@code empty()}）
     * @param retried       final author 是否被重试过一次
     * @param factConstraint 非空表示交付物事实约束降级出口的原因
     */
    public record Assembly(
            AgentGraphResult run,
            AgentCompatibilityFormatter.Narrative narrative,
            boolean retried,
            String factConstraint) {

        public Assembly {
            Objects.requireNonNull(run, "run");
            narrative = narrative == null ? AgentCompatibilityFormatter.Narrative.empty() : narrative;
            factConstraint = factConstraint == null ? "" : factConstraint;
        }

        /** 交付物是否因事实约束而降级。 */
        public boolean deliveryDegraded() {
            return !factConstraint.isBlank();
        }
    }

    /**
     * 按 §10.1.6 的顺序装配一次运行的结果。
     */
    public Assembly assemble(AssemblyRequest request) {
        Objects.requireNonNull(request, "request");
        AgentGraphResult run = request.run();
        RoleAgentFactBundle facts = request.trustedRoleData();
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge = request.knowledgeEvidence();

        String produced = cleanDelivery(run.delivery());
        if (run.degraded()) {
            // Task 9 已经给出显式降级结果（护栏/provider/预算/final author 失败）：出口标签与
            // 降级文本是权威的，本类绝不复判、绝不上调。
            // Minor 1：兼容格式化只在"成功交付物"之后运行（Step 4），因此这里不再调用模型——
            // 已经降级的运行不该把剩余预算花在一次叙事格式化上。
            //
            // C1：降级出口同样要过 §10.1.1③ 的脱敏。图只负责"把作者原文原样保留在降级通知之下"，
            // 它交给护栏的文本还没有经过敏感数据策略；因此这里必须用 cleanDelivery 之后的结果
            // 重新装配，绝不能把 run 原样传出去——否则原始作者文本会顺着
            // result_json / summary / 两个同步响应外泄。
            // withDelivery 复用同一批 recorder 事件，只替换 delivery，轨迹与编排摘要不变。
            return new Assembly(
                    withDelivery(request, produced, run.status(), run.orchestration()),
                    AgentCompatibilityFormatter.Narrative.empty(), false, "");
        }

        String violation = verifier.deliveryViolation(
                produced, facts, knowledge, request.analysisPeriodDays());
        // 2026-09-18（线上 runs 150/154）：作者偶发只吐出一段"围栏包裹的裸清单"——
        // ```markdown\n王建国  李志强  张伟  刘洋  陈明\n```（40 字符），而不是报告。
        // 那两次运行以 SUCCEEDED / degraded=false 落库，页面一片空白；而事实门禁放行它，
        // 因为清单里每个名字都真实存在于事实中。
        //
        // 这条判据刻意取**窄**（只认"整段被代码围栏包住、且内部没有散文句"），
        // 因此它只命中"把中间产物当交付物"的形状，不会碰合法的短报告——前两轮我用
        // "长度闸/结构闸"（宽判据）试过，每次都在既有测试里误杀 13 处短交付物。
        //
        // 关键在于**判定之后走重试而不是降级**：这是"作者没写好"，不是"运行必须降级"，
        // 复用已有的 finalAuthorRetry 缝给它一次重写机会；重试仍不合格才降级。
        if (violation.isEmpty() && isFencedBareList(produced)) {
            violation = NOT_A_REPORT_REASON;
        }
        // 用户 2026-09-20：交付物末尾"戛然而止"——末节缺失或以半句话收尾的运行此前照旧 SUCCEEDED。
        // 与上一条同构：这是"作者没写好"，不是"运行必须降级"，因此同样只触发一次重试。
        if (violation.isEmpty() && !isCompleteReportFor(run, produced)) {
            violation = NOT_A_COMPLETE_REPORT_REASON;
        }
        boolean retried = false;
        if (!violation.isEmpty() && request.finalAuthorRetry() != null) {
            retried = true;
            String firstViolation = violation;
            // E1（2026-09-19 线上 runs 327/329/330）：重试那一轮此前<strong>没有任何事实</strong>，
            // 于是每个数字都是现算的（30/80 → 37.5、30+15 → 45），而算出来的数必然不在事实集里。
            // 这里把门禁**会接受**的事实视图（数字/姓名/状态）交给重试缝——它是权限上下文，不是放宽：
            // 门禁一字未改，清单之外的数字照旧拒绝（配对用例锁定）。
            String factDigest = factDigestBlock(verifier.deliveryVocabulary(
                    request.trustedRoleData(), request.knowledgeEvidence()));
            String retryDelivery = cleanDelivery(retryOnce(request, firstViolation, produced, factDigest));
            // 2026-09-18（线上 run 166）：接受判据必须与**第一次交付物**完全同构。
            //
            // 此前这里只看 `isSafeDelivery`（数字/人名命中事实），于是"重试又吐了一段围栏裸清单"
            // 会被当成重试成功：名字都真实、门禁放行，`Assembly.run()` 随即被换成那段碎片。
            // 实测 run 166：finalize 读到 1373 字的真报告 → 装配入参仍是 1373 →
            // 重试拿回 40 字的 ```markdown\n王建国 …\n``` → 以 40 字落库，页面一片空白。
            //
            // "这不是报告"的判据（上面 isFencedBareList）只作用在第一次交付物上，重试却绕过了它——
            // 同一个形状在同一个方法里被两套标准对待，就是那段 40 字碎片的来源。因此这里把两套标准
            // 合成一个判据：重试同样要过 `isFencedBareList`；不过就按"重试没有产出"处理，
            // 由下面的出口保留第一次的真报告原文并写明第一次的具体原因。
            if (isAcceptableRetry(retryDelivery, produced, facts, knowledge,
                    request.analysisPeriodDays(), isStudentGraph(run))) {
                AgentGraphResult accepted = withDelivery(request, retryDelivery, run.status(),
                        run.orchestration());
                // Important 1：重试成功后的格式化失败必须与直接路径完全同构地降级，
                // 否则同一个失败会在这里报成 COMPLETED。
                AgentCompatibilityFormatter.Narrative retryNarrative = format(request, retryDelivery);
                if (retryNarrative.failed()) {
                    return formatterFailure(request, retryDelivery, retryNarrative, true);
                }
                return new Assembly(accepted, retryNarrative, true, "");
            }
            // 重试没有产出（护栏拒绝、预算耗尽、provider 失败、空回复，**模型回了一段求助/元对话**，
            // 或者重试交付物本身就不是一份报告）时保留第一次的具体约束作为降级原因：那才是读者需要的
            // "哪条事实不成立"，而不是"交付物为空"，更不是把模型的求助文本当成交付物再校验一遍。
            //
            // 2026-09-18（线上 runs 152/153）：重试实际拿到的是
            // 「请提供具体的服务端事实内容（例如：姓名列表、有效数字范围…）以及原始交付物…」
            // ——模型在向我们索要数据。此前这段元文本会被当成交付物送到 `deliveryViolation`，
            // 于是它以"数字不在事实中"再次被拒（它当然不含事实），既掩盖了"重试没产出"这个事实，
            // 又白烧一次调用。识别出来之后按"重试无产出"处理，并且**不把它拼进交付物**。
            String retryViolation = retryDelivery.isBlank() || isMetaRequest(retryDelivery)
                    ? "" : verifier.deliveryViolation(retryDelivery, facts, knowledge,
                            request.analysisPeriodDays());
            // D2（2026-09-19 线上 runs 240/236）：通知必须描述<strong>被交付的那份文本</strong>。
            //
            // 此前这里是 `retryViolation.isBlank() ? firstViolation : retryViolation`：只要重试那句
            // 自己有违规，落库的通知就引用**重试**的行号——哪怕那段重试根本没有进入交付物
            // （比原文短 / 是围栏裸清单 / 是元对话）。run 240 的通知因此写着
            // 「第8行的写操作动词 分配 不被允许」，而交付物第 8 行是空行，那句
            // 「教练王磊名下有2名学员尚未分配训练计划」压根没被交付；run 236 的通知引用
            // 「第9行的数字 7」（重试编造的"近7日"），交付物里同样没有这个 7。
            //
            // 正确口径按"交付物最终是哪一份"选：
            //   1. 重试**被拼进**交付物时（joinsDelivery），正文 = 第一次 + 重试：对拼接后的正文
            //      重新判定，于是重试自己的原因照旧成立，而行号也属于正文（不再是某个片段的相对行号）；
            //   2. 重试没有进入交付物时，正文就是第一次那份，通知必须引用**第一次**的具体原因。
            if (joinsDelivery(produced, retryDelivery, retryViolation)) {
                produced = joinProduced(produced, retryDelivery);
                String joinedViolation = verifier.deliveryViolation(
                        produced, facts, knowledge, request.analysisPeriodDays());
                // 拼接后的复核万一为空（段落绑定会随拼接改变），仍以重试自身的违规收场：
                // fail-closed，绝不因为一次复核而把已经拒绝过的运行上调成成功。
                violation = joinedViolation.isBlank() ? retryViolation : joinedViolation;
            }
            else {
                violation = firstViolation;
            }
        }

        if (!violation.isEmpty()) {
            return deliveryFactConstraint(request, violation, produced, retried);
        }
        // 2026-09-18 修正（线上 run 90 的误报）：图已经带着降级出口结束时（护栏触发 / provider /
        // 预算 / final author 无产出），**不再跑兼容格式化**——它只会花掉本就不多的剩余预算，然后
        // 以自己的失败把这次运行的"真实原因"从编排摘要里覆盖掉：run 90 的 guardrailTripped 因此
        // 变成 FORMATTER_FAILURE，而真正的原因是 maxDeadline（作者 14.2s 额度被 provider 吃光）。
        // 出口标签与降级文本本来就是权威的，本类绝不复判、也绝不用一个次要失败去改写它。
        if (run.degraded() || !run.orchestration().guardrailTripped().isEmpty()) {
            return new Assembly(
                    withDelivery(request, produced, run.status(), run.orchestration()),
                    AgentCompatibilityFormatter.Narrative.empty(), retried, "");
        }
        AgentCompatibilityFormatter.Narrative narrative = format(request, produced);
        if (narrative.failed()) {
            return formatterFailure(request, produced, narrative, retried);
        }
        return new Assembly(withDelivery(request, produced, run.status(), run.orchestration()),
                narrative, retried, "");
    }

    /** "不构成报告"的降级原因（服务端文案，不含模型文本）。 */
    static final String NOT_A_REPORT_REASON = "交付物不是一份报告（只是被围栏包裹的清单/片段）";

    /** "没有收尾"的降级原因（服务端文案，不含模型文本）。 */
    static final String NOT_A_COMPLETE_REPORT_REASON = "交付物没有写完整（末节缺失或正文未收尾）";

    /** 围栏包裹的裸清单上限：超过这个体量就不再按"碎片"处理。 */
    static final int FENCED_LIST_MAX_CHARS = 200;

    /**
     * 交付物体量下限（码点）：在这个体量以下的回复不再被当作"一份交付物"，
     * 而是拒绝/碎片（与 {@link #FENCED_LIST_MAX_CHARS} 同一量级）。
     */
    public static final int NON_DELIVERY_REPLY_MAX_CODE_POINTS = 200;

    /**
     * 是否为"整段被代码围栏包住的裸清单"——线上 runs 150/154 那种把中间产物当交付物的形状。
     *
     * <p>判据三条同时成立：</p>
     * <ol>
     *   <li>整段（去空白后）以 {@code ```} 开头并以 {@code ```} 结尾；</li>
     *   <li>去掉围栏后<strong>没有散文句</strong>——不以句号/问号/叹号收尾，也不含冒号引出的说明；</li>
     *   <li>体量 ≤ {@link #FENCED_LIST_MAX_CHARS} 字符。</li>
     * </ol>
     *
     * <p>刻意取窄：一份正常报告不会整段被围栏包住（提示词明确要求直接输出 Markdown 正文），
     * 因此这条判据不会误杀合法的短交付物。前两轮"长度闸/结构闸"之所以失败，
     * 正是因为它们对<em>所有</em>交付物生效。</p>
     */
    public static boolean isFencedBareList(String delivery) {
        if (delivery == null) {
            return false;
        }
        String text = delivery.strip();
        if (text.isEmpty() || text.length() > FENCED_LIST_MAX_CHARS) {
            return false;
        }
        if (!text.startsWith("```") || !text.endsWith("```") || text.length() < 8) {
            return false;
        }
        // 逐行考察**围栏内的全部内容**：语言标记（```markdown）与表格分隔行属于结构，不算散文。
        // （第一版只看"第一个换行之后"，于是漏掉了 `| 序号 | 姓名 | 状态 |` 这种以表格开头的形状——
        //   线上 run 161 正是这个形状：围栏里是一张姓名表。）
        String[] lines = text.substring(3, text.length() - 3).split("\r?\n");
        boolean sawContent = false;
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index].strip();
            if (line.isEmpty() || isFenceLanguageMarker(line, index)) {
                continue;
            }
            // 表格行（含表头 `| 序号 | 姓名 | 状态 |`）是**结构化数据**，一律当"清单内容"看待：
            // 它的单元格里天然带冒号/竖线，先做散文判定会把整张表误判成散文
            // （线上 run 161 的 `| 序号 | …` 表头就是这样漏过第一版判据的）。
            if (isTableRow(line)) {
                sawContent = true;
                continue;
            }
            sawContent = true;
            // 非表格行才做散文判定：句末标点，或"冒号 + 说明"这类叙述。
            if (line.matches("(?s).*[。！？；!?;].*") || line.contains("：") || line.contains(": ")) {
                return false;
            }
        }
        return sawContent;
    }

    /** 围栏后的语言标记（```markdown / ```json）：只可能出现在第一行。 */
    private static boolean isFenceLanguageMarker(String line, int index) {
        return index == 0 && line.matches("[A-Za-z0-9_+-]{1,20}");
    }

    /** Markdown 表格行（含分隔行）：结构化数据，不是散文句。 */
    private static boolean isTableRow(String line) {
        return line.startsWith("|") || line.matches("\\|?[\\s:|-]+\\|?");
    }

    /**
     * 学员交付物的末节标题（与 {@code agent-graphs.yml} 的骨架逐字一致）。
     *
     * <p>{@link #FINAL_SECTION_HEADING} 由本常量派生，因此骨架改名时两处不会各自漂移。</p>
     */
    public static final String STUDENT_FINAL_SECTION_TITLE = "## 下一步行动";

    /** {@link #STUDENT_FINAL_SECTION_TITLE} 的章节名部分（去掉 {@code ## } 前缀）。 */
    private static final String STUDENT_FINAL_SECTION_NAME =
            STUDENT_FINAL_SECTION_TITLE.replaceFirst("^#+\\s*", "");

    /** 学员图 id：只有它受完整性门禁约束。 */
    private static final String STUDENT_GRAPH_ID = "student_driving_graph";

    /** 末节标题必须落在正文的这个相对位置之后（35%）。 */
    private static final double FINAL_SECTION_TAIL_RATIO = 0.35;

    /** 句末标点：完整句子的判据（与提示词里"必须以句末标点结尾"同源）。 */
    private static final String SENTENCE_FINAL_PUNCTUATION = "。！？";

    /**
     * 允许紧跟在句末标点之后的收尾符号：成对符号（`（…。）`、`「…。」`）与 Markdown 装饰
     * （`**…。**`、`` `…。` ``）。
     *
     * <p><b>这里绝不能混入句末标点本身</b>：{@link #endsWithSentenceFinalPunctuation} 的做法是
     * "先跳过尾部的成对符号，再看停下来的那个字符是不是句末标点"。若本集合里含 {@code 。！？}，
     * 循环会先把真正的句末标点吃掉，再去要求它前面那个字是句末标点——于是<em>每一份正常收尾的报告
     * 都会被判成未收尾</em>（"…错。"结尾时停在"错"上）。集合因此只留收尾符号。</p>
     *
     * <p><b>2026-09-20 最终评审 Important 3：把 Markdown 装饰也纳进来。</b>此前集合只有成对符号，
     * 于是"末句被 {@code **} 或反引号包裹"（{@code …记录。**}）、"末句用 {@code 》}/{@code 】} 收尾"
     * 这类<em>正常收尾</em>会被判成未收尾 → 白烧一次重试 → 可能挂上一条"没有写完整"的降级通知。
     * 这是本分支新增门禁里的假阳性，因此按评审要求收窄。</p>
     *
     * <p>注意 {@code >} 不在集合里：它是引用标记且会出现在行首；尾部出现 {@code >} 的正文
     * 由提示词与事实门禁负责，门禁不为它开门。</p>
     */
    private static final String TRAILING_PAIR_SYMBOLS = "）)」』”\"'》】*`";

    /**
     * 末节标题匹配：行首、恰好二级（{@code ##}）、标题名逐字相同、整行只有标题。
     *
     * <p><b>2026-09-20 最终评审 Important 3：从子串匹配改成行首精确匹配。</b>原先用
     * {@code lastIndexOf("## 下一步行动")}，于是 {@code ### 下一步行动} 会因为<em>子串</em>关系通过门禁——
     * 而前端只把 {@code ##}（二级）当章节卡片与导航项，那种输入在页面上既没有卡片也没有导航项，
     * "没有层次"的症状会静默回来。</p>
     *
     * <p>围栏里的同名标题由 {@link #lastSectionHeadingIndex(String)} 用围栏状态机排除——
     * 正则看不到围栏，所以那一层必须单独做（见该方法的注释）。</p>
     */
    private static final Pattern FINAL_SECTION_HEADING =
            Pattern.compile("^##\\s+" + Pattern.quote(STUDENT_FINAL_SECTION_NAME) + "\\s*$");

    /**
     * 报告是否<strong>完整收尾</strong>——三条判据同时成立（都逐条有用例证伪，见
     * {@code FinalAuthorTrustedDataVerifierTest}）：
     *
     * <ol>
     *   <li><b>体量</b>高于 {@link #NON_DELIVERY_REPLY_MAX_CODE_POINTS}；</li>
     *   <li>末节标题 {@link #STUDENT_FINAL_SECTION_TITLE} 落在正文后段
     *       （{@link #FINAL_SECTION_TAIL_RATIO}）——<em>整节缺失与"末节提前"落在同一条判定里</em>：
     *       {@code lastIndexOf} 的 {@code -1} 永远小于任何非负阈值，因此缺失不需要单独一条分支；</li>
     *   <li>正文以句末标点收尾（{@link #endsWithSentenceFinalPunctuation}）。</li>
     * </ol>
     *
     * <p><b>只对学员图生效</b>（见 {@link #isCompleteReportFor}）：教练 / 驾校 / 管理员三份报告
     * 没有 {@code ## 下一步行动} 这一节，这条判据对它们不成立。</p>
     *
     * <p><b>体量下限是这里唯一一条"长度闸"，必须诚实说明</b>：2026-09-18 那两轮被撤回的
     * "长度闸/结构闸"之所以误杀短交付物，是因为它们对<em>所有</em>交付物生效；这里的下限只作用于
     * 学员图，而且问的不是"够不够长"，而是"这到底是不是一份报告"——
     * {@link #isNonDeliveryReply} 在重试那一侧用的就是同一把尺子。它因此会拒绝"结构齐全但只有
     * 一两百字"的回复，这是有意为之（配对用例锁定），不是漏判。</p>
     *
     * <p>除此之外判据刻意取窄：它不数章节、不要求每一节都有内容、不评价内容质量——
     * 后者由提示词与事实门禁负责。</p>
     */
    public static boolean isCompleteReport(String delivery) {
        String text = normalizeDeliveryStructure(delivery).strip();
        if (text.codePointCount(0, text.length()) <= NON_DELIVERY_REPLY_MAX_CODE_POINTS) {
            return false;
        }
        // 行首精确匹配 + 围栏排除：`### 下一步行动` 与围栏里的同名标题都不算末节
        // （前端只把 `##` 当章节卡片与导航项）。找不到时返回 -1，必然小于任何非负阈值——
        // 整节缺失与"末节提前"共用这一条判定。
        int lastSectionAt = lastSectionHeadingIndex(text);
        if (lastSectionAt < text.length() * FINAL_SECTION_TAIL_RATIO) {
            return false;
        }
        return endsWithSentenceFinalPunctuation(text);
    }

    /**
     * 最后一个<strong>不在代码围栏里</strong>的末节标题的字符下标；没有则返回 {@code -1}。
     *
     * <p><b>为什么不能用一条多行正则搜全文</b>：正则看不到围栏，于是 {@code ```\n## 下一步行动\n``` }
     * 这种<em>示例文本</em>会让门禁放行一份其实没有末节的报告（2026-09-20 最终评审 Important 3 的
     * 第二个硬度点；写成例子的用例 {@code doesNotAcceptADeepOrFencedFinalSectionAsTheLastSection}
     * 在只用正则时变红）。围栏判定复用本类与前端 {@code safeMarkdown} 同一套"同种字符 + 长度不短于
     * 开启者"的规则，避免两处漂移。</p>
     */
    private static int lastSectionHeadingIndex(String text) {
        int index = 0;
        int last = -1;
        String fence = "";
        for (String line : text.split("\n", -1)) {
            int length = line.length();
            if (fence.isEmpty()) {
                String opened = opensFence(line.stripLeading());
                if (opened != null) {
                    fence = opened;
                }
                else if (FINAL_SECTION_HEADING.matcher(line.strip()).matches()) {
                    last = index + (length - line.stripLeading().length());
                }
            }
            else if (closesFence(line.strip(), fence) != null) {
                fence = "";
            }
            index += length + 1;
        }
        return last;
    }

    /**
     * 末字符（忽略尾部空白与成对收尾符号）是否为句末标点。
     *
     * <p>成对符号必须一起跳过：`（…。）` 的最后一个字符是 `）`，但它是一句完整的收尾。</p>
     */
    public static boolean endsWithSentenceFinalPunctuation(String text) {
        String stripped = text == null ? "" : text.strip();
        int index = stripped.length();
        while (index > 0 && TRAILING_PAIR_SYMBOLS.indexOf(stripped.charAt(index - 1)) >= 0) {
            index--;
        }
        return index > 0 && SENTENCE_FINAL_PUNCTUATION.indexOf(stripped.charAt(index - 1)) >= 0;
    }

    /**
     * 完整性门禁的适用范围：只有学员图受约束（硬边界，见 §7.3）。
     *
     * <p>判据本体（{@link #isCompleteReport}）与重试那一侧都通过 {@link #isStudentGraph} 问同一个
     * 问题——本文件自己的教训是"同一个形状在同一个方法里被两套标准对待"（线上 run 166），
     * 图身份的判断因此只有一处实现。</p>
     */
    private static boolean isCompleteReportFor(AgentGraphResult run, String delivery) {
        return !isStudentGraph(run) || isCompleteReport(delivery);
    }

    /** 是否是学员图：完整性门禁的唯一适用范围判据（两处调用共用）。 */
    private static boolean isStudentGraph(AgentGraphResult run) {
        return STUDENT_GRAPH_ID.equals(run.graphId());
    }

    /**
     * 重试交付物是否<strong>值得替换</strong>第一次交付物——与第一次走完全相同的判据
     * （"不是空 / 不是围栏裸清单 / 学员图要完整收尾 / 事实安全"）。
     *
     * <p>为什么必须同构（线上 run 166）：第一次交付物要过"不是空 / 事实安全 / 不是围栏裸清单"，
     * 而重试此前只过"不是空 / 事实安全"。同一段 40 字的裸清单，作为第一次交付物会被判
     * {@link #NOT_A_REPORT_REASON} 并触发重试；作为重试结果却被接受，把一次已经有 1373 字真报告的
     * 运行换成碎片落库。判据不对称，重试就成了绕过质量门的后门。</p>
     *
     * <p><b>用户 2026-09-20（交付物末尾"戛然而止"）</b>：完整性判据（{@link #isCompleteReport}）走的是
     * 同一条缝，因此它在这里也必须成立一次——否则"不完整 ⇒ 重试"只做了一半：重试自己仍然缺末节时
     * 会被当作合格的重写采纳，读者看到的还是截断的正文。图身份由调用方以 {@code studentGraph} 传入
     * （本方法只拿到那个布尔量，没有 {@code AgentGraphResult}），判据本身照旧只在学员图上生效。</p>
     *
     * <p>这里只做"值不值得换"的取舍，不产出降级原因：不合格时调用方按"重试没有产出"处理，
     * 保留第一次的具体原因与第一次的原文。</p>
     *
     * <p><b>E2（2026-09-19 线上 runs 327/329/330 与 8 连跑 335–342）</b>：这条判据的<em>顺序</em>
     * 曾经把整条重试缝废掉。旧形态是"比原文短 ⇒ 直接丢弃"，而事实判定排在它后面——于是
     * 实测 5/5 次真实重试（1471&lt;1502、1508&lt;1617、1242&lt;1374 码点）全都在<strong>第一次
     * 事实判定之前</strong>被丢掉，重试的角色卡、上一版原文、服务端事实摘要一次也没有走到门禁，
     * 每一次运行都只能拿<strong>第一次交付物自己的违规</strong>去降级。</p>
     *
     * <p>因此顺序反过来：先算重试<strong>自己</strong>的事实违规，长度只是"它有没有真的修好"的
     * 后置条件——事实干净的重写即使更短也照旧替换原文（把违规删掉本来就会让它变短）。</p>
     */
    private boolean isAcceptableRetry(String retryDelivery,
                                     String originalDelivery,
                                     RoleAgentFactBundle facts,
                                     RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge,
                                     Integer analysisPeriodDays,
                                     boolean studentGraph) {
        if (retryDelivery == null || retryDelivery.isBlank()) {
            return false;
        }
        if (isFencedBareList(retryDelivery)) {
            return false;
        }
        // 重试同样要"写完"：与第一次交付物完全同构，否则"重试绕过质量门"这个后门会重开
        // （2026-09-18 线上 run 166 的教训：同一个形状在同一个方法里被两套标准对待）。
        if (studentGraph && !isCompleteReport(retryDelivery)) {
            return false;
        }
        // 判据 3（先算，不再让长度抢在它前面）：重试自己的事实违规。
        String retryViolation = verifier.deliveryViolation(
                retryDelivery, facts, knowledge, analysisPeriodDays);
        if (isShorterThanOriginal(retryDelivery, originalDelivery)) {
            // 判据 4（收窄后的长度规则）：更短的重试只要把违规<strong>修掉</strong>了、
            // 并且自己仍然是一份交付物，就替换原文。
            //
            // run 207 的保护没有消失，而是变成这条判据里"是不是一份交付物"那一半：那句
            // 「无有效交付物可生成。」同样是事实干净的（10 个码点里没有任何数字/姓名/状态词），
            // 旧的绝对长度规则是它唯一的拦路石——所以拦它的判据必须保留，只是不能再连
            // "事实干净的重写"一起拦掉（见 {@link #isNonDeliveryReply}）。
            return retryViolation.isEmpty() && !isNonDeliveryReply(retryDelivery);
        }
        return retryViolation.isEmpty();
    }

    /**
     * 回复是否<strong>根本不是一份交付物</strong>：拒绝、请假、向我们要数据的元对话，或者碎片。
     *
     * <p>这是长度规则收窄后的形态。旧的绝对判据是"重试不能比它所替换的原文更短"，它挡住了
     * run 207 那句 10 码点的 {@code 无有效交付物可生成。}，代价是把 5/5 次真实重写也一起丢掉
     * （实测真实重写 906~1508 码点，只在被删掉的那一期上比原文短几十码点）。收窄之后的判据只问
     * "这段回复有没有报告体量"，与原文多长无关。</p>
     *
     * <p><strong>为什么不能只靠事实门禁</strong>：run 207 的拒绝文案事实干净——
     * {@code deliveryViolation} 对 {@code 无有效交付物可生成。} 返回空串。因此"事实安全"从来
     * 不是它的保护，保护只能来自"这不是交付物"这一类判据（{@link #isFencedBareList} 是同族的另一条）。</p>
     */
    static boolean isNonDeliveryReply(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        String normalized = text.strip();
        // 元对话（模型在向我们索要输入）同样不是交付物：拼接路径已经用 isMetaRequest 把它排除在外
        // （见 joinsDelivery），接受路径必须用同一条判据，否则"重试在向我们索要数据"会以交付物的
        // 身份落库——线上 runs 152/153 就是这个形状。
        if (isMetaRequest(normalized)) {
            return true;
        }
        return normalized.codePointCount(0, normalized.length())
                <= NON_DELIVERY_REPLY_MAX_CODE_POINTS;
    }

    /**
     * 重试交付物是否会被<strong>拼进</strong>交付物（原判据 + "它自己确实带着一条事实违规"）。
     *
     * <p><b>排除了两类"不是内容"的重试</b>：</p>
     * <ol>
     *   <li>围栏裸清单——它不是事实错误，而压根不是内容（run 166 的 40 字碎片）；</li>
     *   <li>比原文更短的拒绝文案——它只会让降级文案末尾多挂一句"无有效交付物可生成"（run 207）。</li>
     * </ol>
     *
     * <p>元对话（模型向我们要数据）同样不拼：那段文本不是交付物。四个判据之外再加上
     * {@code retryViolation} 非空——这不是新增限制，而是把已有事实写成结构：能走到这里
     * （没有被 {@link #isAcceptableRetry} 接受）的重试，要么空、要么是碎片、要么更短、要么自带违规。
     * 因此"被拼进交付物"与"重试自带具体原因"是同一件事，D2 的通知选择可以依赖它。</p>
     *
     * <p><b>E2 之后两条路径为什么仍然不矛盾</b>：接受路径现在把"事实干净的重写"全部拿走
     * （无论长短），于是能走到这里的重试只剩两类——</p>
     * <ol>
     *   <li><strong>自带违规</strong>（{@code retryViolation} 非空）：本判据要求它<em>不比原文短</em>
     *       才允许拼进来。更短的自带违规重试只会往正文里塞一段与事实冲突的碎片，因此照旧不拼；</li>
     *   <li><strong>事实干净但不是交付物</strong>（拒绝/元对话/碎片）：{@code retryViolation} 是空串，
     *       本判据第一项就不成立 ⇒ 不拼。run 207 与 runs 152/153 走的是这条。</li>
     * </ol>
     * <p>也就是说：{@code retryViolation} 是否为空把两条路径<strong>划分</strong>成互斥的两半，
     * 而"更短"在拼接路径上拦的始终是"自带违规的短碎片"。接受路径因此不需要知道自己有没有
     * 和拼接路径重复——一个重试要么被接受（替换），要么被拼接（追加），要么两者都不发生。</p>
     */
    private static boolean joinsDelivery(String originalDelivery,
                                        String retryDelivery,
                                        String retryViolation) {
        return !retryViolation.isBlank()
                && !isMetaRequest(retryDelivery)
                && !isFencedBareList(retryDelivery)
                && !isShorterThanOriginal(retryDelivery, originalDelivery);
    }

    /**
     * 重试是否<strong>比原文更短</strong>（两处复用，因此只写一遍）。
     *
     * <p>它的含义在 E2 之后收窄成了<em>两个不同的问题</em>，两处各自成立：</p>
     * <ol>
     *   <li>接受路径（{@link #isAcceptableRetry}）：更短 ⇒ 只接受"把违规修掉了且仍然是一份交付物"
     *       的重写（旧的绝对否决会让事实干净的重写也进不来）；</li>
     *   <li>拼接路径（{@link #joinsDelivery}）：更短 ⇒ 一律不拼，那段文本不进入正文。</li>
     * </ol>
     */
    private static boolean isShorterThanOriginal(String retryDelivery, String originalDelivery) {
        return originalDelivery != null && !originalDelivery.isBlank()
                && retryDelivery.codePointCount(0, retryDelivery.length())
                < originalDelivery.codePointCount(0, originalDelivery.length());
    }

    /**
     * 是否为"模型在向我们索要数据"的元对话，而不是一份交付物。
     *
     * <p>这是一份<strong>窄</strong>判据，只覆盖实测见过的求助形状；它不试图判断"内容好不好"，
     * 那属于另一道闸（交付物质量），不是这里的职责。判据取窄的代价是漏判（漏判只是回到旧行为），
     * 好处是不会把一份正常报告误杀成"没有产出"。</p>
     *
     * <p>实测原句（runs 152/153）："请提供具体的服务端事实内容（例如：姓名列表、有效数字范围、
     * 合法状态值等）以及原始交付物（特别是第13行上下文），否则无法准确识别哪些姓名、数字与状态
     * 属于服务端事实，也无法判断"0"为何未被接受。"</p>
     */
    public static boolean isMetaRequest(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = text.strip();
        // 求助文本天然很短：一份真实报告不会只有一两百字就交付。
        if (normalized.length() > META_REQUEST_MAX_CHARS) {
            return false;
        }
        for (String marker : META_REQUEST_MARKERS) {
            if (normalized.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /** 求助文本的长度上限（码点）：超过它就不再按元对话处理。 */
    static final int META_REQUEST_MAX_CHARS = 400;

    /** 实测的求助句特征；刻意只收"向我们要输入"的说法。 */
    private static final List<String> META_REQUEST_MARKERS = List.of(
            "请提供", "请给出", "请告知", "请补充", "请贴出", "请上传",
            "未给出服务端事实", "未提供", "无法准确", "无法判断", "否则无法");

    /**
     * 把兼容叙事字段投影到角色的兼容 DTO 上。
     *
     * <p>{@code facts}/{@code coverage}/{@code sources}/{@code steps} 只从服务端基线取，
     * 模型输出里的同名键一律不参与；{@code delivery} 是唯一权威来源；
     * 旧结构化字段（{@code summary}/{@code priorities}/{@code recommendations}/{@code actions}/
     * {@code situation}/{@code warnings}）是叙事投影，字段级降级时回落到服务端基线。</p>
     */
    public RoleAgentAnalysisResponse attachDelivery(RoleAgentAnalysisResponse serverFacts,
                                                    Assembly assembly) {
        Objects.requireNonNull(serverFacts, "serverFacts");
        Objects.requireNonNull(assembly, "assembly");
        AgentCompatibilityFormatter.Narrative narrative = assembly.narrative();
        // 这里要的是"这次运行算不算失败"，因此用 deliveredUsableContent() 而不是 degraded()：
        // incomplete（作者没产出）同样必须让响应标成降级，否则页面与落库都会把它当成功。
        boolean degraded = !assembly.run().deliveredUsableContent();

        String summary = narrative.summary().isBlank() ? serverFacts.summary() : narrative.summary();
        List<RoleAgentPriority> priorities = narrative.priorities().isEmpty()
                ? serverFacts.priorities() : narrative.priorities();
        List<RoleAgentRecommendation> recommendations = narrative.recommendations().isEmpty()
                ? serverFacts.recommendations() : narrative.recommendations();
        // 传 null 让记录从（已被校验的）recommendations/situation 派生动作，
        // 避免把服务端基线里与新叙事不再对应的动作塞回来。
        List<String> actions = narrative.actions().isEmpty() ? null : narrative.actions();
        RoleAgentSituation situation = narrative.situation() == null
                ? serverFacts.situation() : narrative.situation();
        List<String> warnings = mergeWarnings(serverFacts.warnings(), narrative.degradedFields());

        String resultState = degraded
                && ("ANALYZED".equals(serverFacts.resultState())
                || "NO_DATA".equals(serverFacts.resultState()))
                ? "PARTIAL" : serverFacts.resultState();

        return new RoleAgentAnalysisResponse(
                serverFacts.runId(),
                serverFacts.agentType(),
                serverFacts.analysisType(),
                resultState,
                serverFacts.degraded() || degraded,
                serverFacts.scopeLabel(),
                serverFacts.generatedAt(),
                summary,
                priorities,
                recommendations,
                actions,
                serverFacts.dataCaveats(),
                serverFacts.sources(),
                serverFacts.steps(),
                situation,
                serverFacts.facts(),
                serverFacts.coverage(),
                warnings,
                assembly.run().delivery(),
                // 编排摘要与 delivery 同源（都在本次 assembly 里），因此兼容投影不会丢它。
                assembly.run().orchestration(),
                serverFacts.dashboard());
    }

    /**
     * 把交付物与 formatter 短摘要投影到学生兼容 DTO 上：{@code delivery} 是唯一权威来源，
     * {@code advice} 是短摘要，旧结构化字段（服务端工具事实）保持不变。
     */
    public DrivingAgentResponse attachDelivery(DrivingAgentResponse serverFacts, Assembly assembly) {
        Objects.requireNonNull(serverFacts, "serverFacts");
        Objects.requireNonNull(assembly, "assembly");
        String summary = assembly.narrative().summary();
        String advice = summary.isBlank() ? serverFacts.getAdvice() : summary;
        return serverFacts.attachDelivery(assembly.run().delivery(), advice,
                !assembly.run().deliveredUsableContent());
    }

    /**
     * §10.1.5：单字段降级是服务端可读的告警，不是模型文本。
     *
     * <p><b>Minor 1（fix round 2）</b>：{@code degradedFields} 里可能有<em>模型自取的键名</em>
     * （未知/服务端自有顶层键就是这样被记录的），因此这里的每一个字段名都必须先经
     * {@link RoleAgentSensitiveDataPolicy#redactModelText} 脱敏、再单独限长，
     * 最后整条告警也限长：一个恶意信封不能把敏感文本或无限长的内容塞进用户可见字段。</p>
     */
    private static List<String> mergeWarnings(List<String> warnings, Set<String> degradedFields) {
        List<String> merged = new ArrayList<>(warnings == null ? List.of() : warnings);
        if (degradedFields != null && !degradedFields.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (String field : degradedFields) {
                String safe = safeFieldName(field);
                if (!safe.isBlank()) {
                    names.add(safe);
                }
                if (names.size() >= MAX_WARNING_FIELDS) {
                    break;
                }
            }
            if (!names.isEmpty()) {
                String notice = bound("兼容格式化字段未通过事实校验：" + String.join("、", names),
                        MAX_WARNING_CODE_POINTS);
                if (!merged.contains(notice)) {
                    merged.add(notice);
                }
            }
        }
        return List.copyOf(merged);
    }

    /**
     * 六个叙事字段名 → 用户能读的中文说法。
     *
     * <p><b>用户 2026-09-20：数据告警里的英文字段名一律口语化。</b>这些是
     * {@code AgentCompatibilityFormatter} 的顶层字段名（也是服务端自有键名），
     * 过去被原样拼进「兼容格式化字段未通过事实校验：…」，用户读到的是一串英文。
     * Task 1 让 {@code priorities}/{@code recommendations} 也走回落之后这条告警触发得更频繁，
     * 因此它必须汉化（R7：告警本身保留、只换字段名，绝不为「回落成功」开特例屏蔽它）。</p>
     */
    private static final Map<String, String> NARRATIVE_FIELD_LABELS = Map.of(
            "summary", "结论摘要",
            "priorities", "优先事项",
            "recommendations", "建议",
            "actions", "下一步行动",
            "situation", "当前状态",
            "warnings", "提示");

    /**
     * 单个字段名的脱敏 + 限长（用户可见告警里的最小单元）。
     *
     * <p>顺序是「脱敏 → 去换行 → 查字典 → 兜底清洗 → 限长」：字典命中的六个叙事字段名换成中文；
     * <strong>未命中</strong>的（模型自取的键名、内部 output key、真实表名）继续走既有的
     * {@link #readableIdentifiers(String)}，绝不把英文标识符直出。本方法自己不复制任何清洗规则。</p>
     *
     * <p>{@link #readableIdentifiers(String)} 内部唯一被两个包共用的那条规则（真实表名 → 中文）
     * 已收敛到 {@link RoleAgentSensitiveDataPolicy#readableTableNames(String)}
     * —— 事实层的 {@code RoleAgentFactReader#readableCaveat} 此前抄了一份正则，现已改为调用同一份实现。</p>
     */
    private static String safeFieldName(String field) {
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(field == null ? "" : field)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        String labelled = NARRATIVE_FIELD_LABELS.get(redacted);
        return bound(labelled != null ? labelled : readableIdentifiers(redacted),
                MAX_WARNING_FIELD_CODE_POINTS);
    }

    private static String bound(String value, int maxCodePoints) {
        String text = value == null ? "" : value;
        return text.codePointCount(0, text.length()) <= maxCodePoints
                ? text
                : text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
    }

    // ------------------------------------------------------------------
    // delivery path
    // ------------------------------------------------------------------

    /**
     * 交付物清洗：敏感数据脱敏（§10.1.1③ 的先脱敏再校验）+ <strong>内部标识符可读化</strong>。
     *
     * <p><b>绝不</b>替换为 {@code verifiedOrFallback} 的结果：那会经过 {@code bound(...)}，
     * 把完整 Markdown 压平成一行并截断到 180 个码点。交付物的长度与换行结构必须原样保留。</p>
     *
     * <p>内部标识符可读化见 {@link #readableIdentifiers(String)}：交付物是给用户看的，
     * 不该出现 {@code exam_stats_digest} 这类内部 output key，也不该出现 {@code biz_} / {@code sys_}
     * 这类真实表名前缀（既是专业词汇，也是给不法用户探测库表的线索）。</p>
     *
     * <p>最后过一次 {@link #normalizeDeliveryStructure(String)}：它只动空白、标题分级与标题文本
     * 开头的装饰前缀（见该方法的"只增删空白字符"一节），因此与上面那条"绝不压平、绝不截断"的
     * 纪律不冲突。</p>
     */
    private String cleanDelivery(String raw) {
        return normalizeDeliveryStructure(
                readableIdentifiers(RoleAgentSensitiveDataPolicy.redactModelText(raw == null ? "" : raw)));
    }

    /**
     * 交付物结构归一化：把模型偶发写成的"一行多章节"还原成 Markdown 的章节结构。
     *
     * <p><b>为什么必须在服务端做</b>：换行是<em>落库数据</em>的一部分，前端容错修不了
     * 复制文本、导出、历史行与其它消费方；而且提示词是概率性的，只有确定性归一化才配称修复。</p>
     *
     * <p><b>只增删空白字符</b>：断点之前补的空行、行内标题之前的换行、CRLF 与 LF 的差别，
     * 全部只动空白，因此事实门禁（{@link RoleAgentNarrativeVerifier}）在归一化前后看到的是
     * 同一组词元，不会因为补换行而多出或漏掉一个数字 / 姓名。例外<strong>只有两处，都在标题行上</strong>：
     * 标题分级（见下，{@code #} 的个数会变）与标题文本开头的装饰前缀（见
     * {@link #stripHeadingDecoration(String)}，装饰 emoji 会被删掉）。两者都不参与词元抽取
     * （{@code #} 与 emoji 都不是数字/姓名/状态词/写动词），因此门禁看到的词元集合不变；
     * 正文行一个字符都不动。</p>
     *
     * <p><b>围栏里一个字符都不动</b>：代码围栏里的 {@code ##} 是示例文本，拆断它等于破坏示例。
     * 围栏状态用与 {@code safeMarkdown} 同一套"同种字符 + 长度不短于开启者"的判定；
     * 未闭合的围栏按"一直到文末都在围栏内"处理——宁可少改，不可改错。</p>
     *
     * <p><b>标题分级只在文档<em>没有</em>章节级标题时才折叠</b>：本图交付物的章节就是二级标题
     * （前端章节卡片与锚点导航都以 {@code h2} 为锚），因此模型把章节写成 {@code #} / {@code ###}
     * 时要拉回 {@code ##}。但一旦文档里<em>已经</em>出现 {@code ## } 章节，{@code ### } 表达的就是
     * 作者的分级意图（子节），拉平会把子节变成章节——既有交付物用例逐字钉住了这种形状
     * （{@code LONG_DELIVERY} 与 {@code REPORT_WITHOUT_A_TABLE} 的
     * {@code ### 关键指标 / 重点关注 / 结论}）。</p>
     *
     * <p><b>不裁剪首尾</b>：最后一行是不是以换行结束属于原文的一部分，归一化只负责结构，
     * 不负责替作者裁掉结尾（{@code normalizesCarriageReturnsToLineFeeds} 与
     * {@code neverBreaksHeadingsInsideACodeFence} 逐字钉住了这一点）。</p>
     *
     * <p><b>为什么是 {@code public}</b>：调用点其实都在包内，但交付物用例在
     * {@code com.jiakao.ydt.agent.graph} 包下（与 {@link #factDigestBlock} 同一条理由），
     * 包级可见无法从那里<em>直接</em>调用这个方法。</p>
     *
     * @param raw 作者原文；{@code null} 与全空白都归一成空串（装配器与渲染器都不猜类型）
     * @return 归一化后的交付物正文：除标题行（分级 + 标题文本开头的装饰前缀）与空白之外逐字不变
     */
    public static String normalizeDeliveryStructure(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        // \r\n 与裸 \r 一律先归一成 \n：后面所有判据（围栏、标题、行边界）都只认 \n。
        // split(..., -1)：末尾的空串是"文件以换行结束"这件事本身，不能丢。
        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        boolean foldHeadingLevels = !usesSectionLevel(lines);
        StringBuilder out = new StringBuilder(raw.length() + 16);
        String fence = "";
        for (String line : lines) {
            if (!fence.isEmpty()) {
                appendLine(out, line);
                if (closesFence(line.strip(), fence) != null) {
                    fence = "";
                }
                continue;
            }
            String opened = opensFence(line.stripLeading());
            if (opened != null) {
                fence = opened;
                appendLine(out, line);
                continue;
            }
            appendLine(out, breakInlinedHeadings(line, foldHeadingLevels));
        }
        return out.toString();
    }

    /**
     * 文档是否已经用二级标题（{@code ## }）分章——即模型的分级已经落在章节层级上。
     *
     * <p>围栏里的 {@code ##} 是示例文本，不参与判定（与正文扫描同一套围栏判定）。</p>
     */
    private static boolean usesSectionLevel(String[] lines) {
        String fence = "";
        for (String line : lines) {
            if (!fence.isEmpty()) {
                if (closesFence(line.strip(), fence) != null) {
                    fence = "";
                }
                continue;
            }
            String opened = opensFence(line.stripLeading());
            if (opened != null) {
                fence = opened;
                continue;
            }
            String[] heading = splitMarkdownHeading(line.strip());
            if (heading != null && heading[0].length() == 2) {
                return true;
            }
        }
        return false;
    }

    /**
     * 断开一行里的<strong>行内</strong>章节标记，并在需要时把行首标题拉到章节层级。
     *
     * <p><b>为什么逐字符扫描而不用正则替换</b>：标记之后的标题文本长度不定，用"`##` + 前瞻下一个
     * `##`"的正则来切分会在长行上吞掉正文（前瞻太贪则整行不动、太省则切错）。这里只认一个位置判据：
     * <em>不在行首</em>的 {@code ##}…{@code ######}、后面紧跟空白或行尾——与行首标题
     * （{@code #{1,6}} 后跟空白）是同一套判据。因此正文里的单个 {@code #} 不会被误断
     * （{@code C# 语言}这类写法原地不动）。</p>
     *
     * <p>断点之前补<strong>一个空行</strong>（"章节之间空一行"），并把紧邻标记的空白吃掉：
     * 章节标题落到新行行首，正文段落留在原处——只补空白，不搬动词句。</p>
     *
     * <p>最后逐行过 {@link #stripHeadingDecoration(String)}：标题文本开头的装饰前缀被删掉，
     * 正文行原样返回。它与分级折叠同一条流水线，因为两者都只作用于<strong>标题行</strong>。</p>
     */
    private static String breakInlinedHeadings(String line, boolean foldHeadingLevels) {
        StringBuilder broken = new StringBuilder(line.length() + 16);
        int written = 0;
        int probe = 0;
        while (probe < line.length()) {
            int marker = line.indexOf('#', probe);
            if (marker < 0) {
                break;
            }
            int hashes = hashRun(line, marker);
            if (isInlineHeading(line, marker, hashes)) {
                // 标记本身也一并写到新行行首，扫描从标记之后继续，因此不可能重复命中同一个标记。
                broken.append(line, written, trimTrailing(line, written, marker))
                        .append(DELIVERY_LINE_SEPARATOR).append(DELIVERY_LINE_SEPARATOR)
                        .append(line, marker, marker + hashes);
                written = marker + hashes;
            }
            probe = marker + hashes;
        }
        broken.append(line, written, line.length());
        return broken.toString().lines()
                .map(segment -> foldHeadingLevels ? foldToSectionLevel(segment) : segment)
                .map(AgentGraphResultAssembler::stripHeadingDecoration)
                .collect(Collectors.joining(DELIVERY_LINE_SEPARATOR));
    }

    /**
     * 标题行去掉<strong>装饰前缀</strong>：{@code ## ✅ 下一步行动} → {@code ## 下一步行动}。
     *
     * <p><b>为什么在归一化里做，而不是在完整性判据里</b>：作者卡（{@code agent-graphs.yml}）明确允许
     * "在章节标题或要点前使用少量装饰性 emoji"，而按标题文本工作的东西不止一处——完整性判据认末节
     * 标题、前端把 {@code h2} 渲染成章节卡片并按标题做锚点导航。三处各自容错就会各自漂移，因此在
     * 交付物的唯一入口把标题文本收敛成逐字的骨架标题；判据与前端于是看到同一份标题。</p>
     *
     * <p><b>标题行收敛成规范形状</b>：{@code [行首缩进] + # 个数 + 一个空格 + 标题名}。具体地——</p>
     * <ul>
     *   <li>装饰（emoji/图形符号、变体选择符、零宽连接符、肤色修饰符）与其后的分隔空白一起删掉；
     *       {@code ## ✅ 下一步行动}、{@code ## 📘}<b>NBSP</b>{@code 下一步行动} 与
     *       {@code ## ✅ 📘 下一步行动}（多个装饰夹着空格）都收敛成 {@code ## 下一步行动}。
     *       <strong>有文字含义的符号不算装饰</strong>：{@code ## °C 换算} 保住它的 {@code °}
     *       （见 {@link #isTextSymbol}）；</li>
     *   <li>{@code #} 与标题名之间的<strong>分隔空白一律收敛成一个普通空格</strong>：{@code ##   标题}
     *       也收敛成 {@code ## 标题}。分隔空白认 {@link Character#isWhitespace} <em>与</em>
     *       {@link Character#isSpaceChar}（不换行空格 NBSP 只属于后者，只认前者会让
     *       {@code ## ✅}NBSP{@code 下一步行动} 继续漏过判据）；</li>
     *   <li>行首缩进与 {@code #} 的个数<strong>原样保留</strong>（分级折叠是另一条规则的事），标题名
     *       里的字词一个不动；标题名之后的行尾空白会被裁掉（空白改动）；</li>
     *   <li>{@code #} 串之后<strong>没有分隔空白时整行逐字返回</strong>：CommonMark 的标题必须有那个
     *       空白，{@code #科目一}、{@code #1 核对错题本记录。} 都是正文——重建成 {@code # 科目一}
     *       会把一段正文变成标题，那是改结构，不是清装饰。</li>
     * </ul>
     *
     * <p>正文行与围栏内容<strong>逐字返回</strong>：装饰留在要点前照旧是装饰，只有标题行才是"结构"。
     * 标题文本全是装饰（{@code ## ✅}）或没有标题名（{@code ##}）时同样返回原行：删掉它等于删掉
     * 整节标题，而不是删装饰——宁可少改，不可改错（与围栏那条纪律同源）。</p>
     *
     * <p><b>这是字符级改动，不是空白改动</b>：{@link #normalizeDeliveryStructure(String)} 的
     * "只增删空白字符"一节因此有<em>两处</em>例外——标题分级（{@code #} 的个数）与本方法删掉的
     * 装饰字符。两者都在标题行上，都不参与事实门禁的词元抽取（emoji 与 {@code #} 都不是
     * 数字/姓名/状态词/写动词），因此归一化前后门禁看到的词元集合不变。</p>
     */
    private static String stripHeadingDecoration(String line) {
        String content = line.strip();
        String[] heading = splitMarkdownHeading(content);
        if (heading == null) {
            return line;
        }
        // CommonMark 的标题必须在 `#` 串之后有空白。没有它，这一行<strong>根本不是标题</strong>
        // （{@code #科目一}、{@code #1 核对错题本记录。} 都是正文），重建会把一段正文变成标题——
        // 这属于"正文行逐字返回"，不是例外，因此这里逐字返回。
        int separatorAt = heading[0].length();
        if (separatorAt >= content.length() || !isSeparator(content.charAt(separatorAt))) {
            return line;
        }
        String name = headingName(heading[1]);
        if (name.isEmpty()) {
            // `## ✅` / `##` 这类没有标题名的行原样留着：删掉它是删掉整节标题，而不是删装饰。
            return line;
        }
        // 行首缩进原样保留；"# 个数 + 分隔空白 + 标题名"一律重建，分隔因此只有规范的那一个空格。
        String indent = line.substring(0, line.length() - line.stripLeading().length());
        return indent + heading[0] + " " + name;
    }

    /**
     * 标题文本 → <strong>标题名</strong>：删掉开头的"分隔空白 + 装饰"序列。
     *
     * <p>例子：{@code "✅ 下一步行动"} → {@code "下一步行动"}；{@code "📘\u00A0每日题量"} →
     * {@code "每日题量"}（NBSP 也是分隔空白）；{@code "✅ 📘 下一步行动"} → {@code "下一步行动"}
     * ——<strong>多个装饰之间夹着空格</strong>时必须一路吃完，只做"一轮装饰 + 一轮空白"会停在
     * 第二个装饰上，标题名照旧对不上判据（与只吃一个空格是同一类假重试）。</p>
     *
     * <p>循环形如 {@code (分隔空白* 装饰*)*}：两种字符会互相跟在对方后面（emoji + 空格 + emoji +
     * NBSP…），两侧都不再消耗任何字符时结束。因此不以装饰或分隔空白开头的标题<strong>原样返回</strong>，
     * 字词一个不动。</p>
     */
    private static String headingName(String title) {
        int index = 0;
        while (index < title.length()) {
            int before = index;
            while (index < title.length() && isSeparator(title.charAt(index))) {
                index++;
            }
            while (index < title.length() && isDecoration(title.codePointAt(index))) {
                index += Character.charCount(title.codePointAt(index));
            }
            if (index == before) {
                break;
            }
        }
        return title.substring(index);
    }

    /**
     * 标题里的分隔空白：{@link Character#isWhitespace} <em>或</em> {@link Character#isSpaceChar}。
     *
     * <p>两者都要认：Java 的 {@code isWhitespace} 明确排除不换行空格（NBSP，{@code U+00A0}）等
     * 空格字符，而模型恰好会用它们当"装饰与标题之间"的分隔——只认前者，那条形状就会漏过
     * {@link #isCompleteReport(String)} 的逐字标题匹配（假重试）。</p>
     */
    private static boolean isSeparator(char character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }

    /**
     * 是否是"装饰"字符：emoji 与图形符号（{@link Character#OTHER_SYMBOL}）、肤色修饰符
     * （{@link Character#MODIFIER_SYMBOL}）、变体选择符（含补充平面）、零宽连接符与非连接符、
     * 组合用包围键帽。
     *
     * <p><b>有文字含义的符号块不算装饰</b>（见 {@link #isTextSymbol}）：{@code °}、{@code ©}、
     * {@code ®}、{@code ™} 都是 {@code OTHER_SYMBOL}，但它们是标题里的<em>内容字符</em>——
     * 悄悄删掉一个内容字符，比在标题里留下一个装饰糟得多。货币符号（{@code ¥} {@code €} 等）本类
     * 从来不会命中：它们的类型是 {@code CURRENCY_SYMBOL}，不是 {@code OTHER_SYMBOL}。</p>
     *
     * <p>只用于标题文本的<strong>开头</strong>，因此"标题文本以符号开头"与"标题前面挂了装饰"在这里
     * 是同一件事；正文里同样的字符一个都不动（{@link #stripHeadingDecoration(String)} 只被
     * 标题行调用）。</p>
     */
    private static boolean isDecoration(int codePoint) {
        if (codePoint == 0x200C || codePoint == 0x200D || codePoint == 0x20E3) {
            return true;
        }
        if (codePoint >= 0xFE00 && codePoint <= 0xFE0F) {
            return true;
        }
        if (codePoint >= 0xE0100 && codePoint <= 0xE01EF) {
            return true;
        }
        if (isTextSymbol(codePoint)) {
            return false;
        }
        int type = Character.getType(codePoint);
        return type == Character.OTHER_SYMBOL || type == Character.MODIFIER_SYMBOL;
    }

    /**
     * 有文字含义的符号：{@code ©}(U+00A9)、{@code ®}(U+00AE)、{@code °}(U+00B0) 与
     * Letterlike Symbols 整块（U+2100–U+214F：{@code ™} {@code №} {@code ℃} {@code ℉}
     * {@code Ω} {@code Å} {@code ℅} …）。
     *
     * <p>作者卡授权的是"装饰性 emoji"；这一块是排版/计量/法律含义的符号，删掉会改变标题的意思。
     * 边界宁可取窄：<strong>漏删一个装饰只是回到本修复之前的行为（假重试），删错一个内容字符是改内容</strong>。</p>
     */
    private static boolean isTextSymbol(int codePoint) {
        return codePoint == 0x00A9 || codePoint == 0x00AE || codePoint == 0x00B0
                || (codePoint >= 0x2100 && codePoint <= 0x214F);
    }

    /** 行内章节标记：不在行首、2~6 个 {@code #}、后面紧跟空白或行尾。 */
    private static boolean isInlineHeading(String line, int marker, int hashes) {
        return marker > 0 && hashes >= 2 && hashes <= 6
                && (marker + hashes >= line.length()
                    || Character.isWhitespace(line.charAt(marker + hashes)));
    }

    /** 从 {@code from} 起连续的 {@code #} 个数（{@code 0} 表示那里不是 {@code #}）。 */
    private static int hashRun(String line, int from) {
        int hashes = 0;
        while (from + hashes < line.length() && line.charAt(from + hashes) == '#') {
            hashes++;
        }
        return hashes;
    }

    /** {@code line[from, to)} 去掉行尾空白之后的下标：断点前的两个空格不该留在章节标题行尾。 */
    private static int trimTrailing(String line, int from, int to) {
        int end = to;
        while (end > from && Character.isWhitespace(line.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    /** 行首标题 → 章节层级（{@code ## 标题}）；不是标题的行原样返回。 */
    private static String foldToSectionLevel(String line) {
        String[] heading = splitMarkdownHeading(line.strip());
        return heading == null ? line : "## " + heading[1];
    }

    /**
     * 把行首标题解析成 {@code [# 的个数, 标题文本]}；不是标题时返回 {@code null}。
     *
     * <p>返回的是<strong>原文里的分级</strong>，而不是折好的章节层级：调用方要先知道分级，
     * 才知道该不该折叠（见 {@link #usesSectionLevel}）。只有 {@code #} 没有标题文本的行不是标题。</p>
     */
    private static String[] splitMarkdownHeading(String line) {
        Matcher heading = MARKDOWN_HEADING.matcher(line);
        if (!heading.matches()) {
            return null;
        }
        String text = heading.group(2).strip();
        return text.isEmpty() ? null : new String[]{heading.group(1), text};
    }

    /** 围栏开启：返回围栏字符（反引号或波浪号）；不是围栏返回 {@code null}。 */
    private static String opensFence(String line) {
        Matcher opener = FENCE_OPENER.matcher(line);
        return opener.matches() ? opener.group(1).substring(0, 1) : null;
    }

    /** 围栏关闭：同种字符且长度不短于开启者时返回该行，否则 {@code null}。 */
    private static String closesFence(String line, String fence) {
        Matcher closer = FENCE_CLOSER.matcher(line);
        return closer.matches() && closer.group(1).startsWith(fence) ? line : null;
    }

    private static void appendLine(StringBuilder out, String line) {
        if (out.length() > 0) {
            out.append(DELIVERY_LINE_SEPARATOR);
        }
        out.append(line);
    }

    /**
     * 把交付物里的<strong>内部标识符</strong>换成用户能读的中文说法。
     *
     * <p>实测（runs 215/217/218/219/221/222）：四个角色的报告都会写"来自 {@code exam_stats_digest}"
     * 这类内部 output key，个别运行还带出示例编号 {@code 20240510}。用户要求两类东西都不出现：
     * 一是看不懂的专业词汇，二是可被用来探测表名/字段名的线索。</p>
     *
     * <p><strong>按类别替换，不逐个人工映射</strong>：output key 的语义前缀（{@code exam_} /
     * {@code school_} / {@code coach_} …）已经决定它是哪一类数据，因此新增专家也不会漏掉。</p>
     *
     * <p><strong>只删不增</strong>：替换文本里不含任何数字，因此清洗不可能凭<em>新增</em>一个数字
     * 骗过事实门禁；它只会把"事实外的编号"这一类内容消掉。清洗发生在事实校验<em>之前</em>，
     * 因此校验看到的就是用户最终看到的那份文本。</p>
     */
    private static String readableIdentifiers(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String cleaned = text;
        // 1) 内部 output key / digest 名（含结尾反引号一并吃掉，避免留下孤立的 `）。
        for (Map.Entry<String, String> entry : DIGEST_PREFIX_LABELS.entrySet()) {
            cleaned = cleaned.replaceAll(
                    "`?\\b" + entry.getKey() + "[a-z0-9_]*_?digest\\b`?", entry.getValue());
        }
        cleaned = cleaned.replaceAll("`?\\b[a-z][a-z0-9]*_digest\\b`?", "系统数据");
        cleaned = cleaned.replaceAll("`?\\bknowledge_evidence\\b`?", "题库知识依据");
        // 2) 真实表名：整名先替，再兜前缀（biz_/sys_ 后跟标识符）。规则本体在
        // RoleAgentSensitiveDataPolicy.readableTableNames —— 事实层的 readableCaveat 用同一份实现。
        cleaned = RoleAgentSensitiveDataPolicy.readableTableNames(cleaned);
        // 3) 示例编号：只吃掉"长度 ≥ 5 的纯数字串"，绝不碰业务数值（人数/分数/条数）。
        cleaned = cleaned.replaceAll("(?<![\\d.])\\d{5,}(?![\\d.])", "内部编号");
        return cleaned;
    }

    /**
     * 内部 output key 的语义前缀 → 中文说法。
     *
     * <p>键名本身（{@code *_digest}）是实现细节，但前缀（{@code exam_} / {@code school_} …）
     * 表达的是"这是哪一类数据"，因此按前缀给一个用户能读的类别名即可，新增专家不必改这里。</p>
     */
    private static final Map<String, String> DIGEST_PREFIX_LABELS = Map.ofEntries(
            Map.entry("student", "学员数据"),
            Map.entry("wrongbook", "错题本数据"),
            Map.entry("exam", "模拟考试数据"),
            Map.entry("school", "驾校数据"),
            Map.entry("coach", "教练数据"),
            Map.entry("admin", "平台数据"));

    private static String feedback(String violation) {
        return "交付物未通过事实约束：" + violation
                + "。请只引用服务端事实中出现过的姓名、数字与状态，删除写入类业务动作后重新生成。";
    }

    /**
     * 执行一次重试并把它归一成"可能有内容、也可能为空"。
     *
     * <p><b>纵深防御</b>（fix round 2）：{@link FinalAuthorRetry#forChatModel} 已经自己吞掉
     * 护栏/预算/provider 失败，但装配器不能依赖某一个实现的自律——任何 {@code RuntimeException}
     * 都在这里被转成空回复，于是运行一定走 §10.1.6 的显式降级出口，绝不把异常冒泡给调用方。</p>
     *
     * <p><b>D1</b>：重试拿到的是"具体约束 + 正在被修订的那份原文"，因此它是一次<em>修订</em>，
     * 而不是一次从零重写。</p>
     *
     * <p><b>E1</b>：重试还拿到"可引用的事实摘要"（允许的数字/姓名/状态），因此它是一次
     * <em>在许可清单内</em>的修订，而不是一次必须自己算数的重写。</p>
     */
    private static String retryOnce(AssemblyRequest request,
                                    String violation,
                                    String previousDelivery,
                                    String factDigest) {
        try {
            String reply = request.finalAuthorRetry()
                    .regenerate(feedback(violation), previousDelivery, factDigest);
            return reply == null ? "" : reply;
        }
        catch (RuntimeException failure) {
            return "";
        }
    }

    private Assembly deliveryFactConstraint(AssemblyRequest request,
                                            String violation,
                                            String produced,
                                            boolean retried) {
        String fallback = templates.deliveryFactConstraintFallback(violation);
        // 用户 2026-09-20：内部标识符不得出现在用户可见文案里。通知里的 kind 原本直出
        // DELIVERY_FACT_CONSTRAINT，与前端 GUARDRAIL_LABELS 对同一个值的「交付物事实约束」不一致。
        String notice = AgentGraphResult.DEGRADE_LABEL + "本次运行提前结束（"
                + "交付物事实约束）：" + fallback;
        String delivery = produced == null || produced.isBlank()
                ? notice
                : notice + LINE_SEPARATOR + produced;
        AgentGraphResult degraded = degraded(request, delivery, DELIVERY_FACT_CONSTRAINT, violation);
        return new Assembly(degraded, AgentCompatibilityFormatter.Narrative.empty(), retried, violation);
    }

    /**
     * §12.2 的兼容格式化失败出口：交付物与事实<strong>原样保留</strong>（作者原文一字不改地放在
     * 标注通知之下），运行标记为 {@code DEGRADED} + {@link #FORMATTER_FAILURE}。
     */
    private Assembly formatterFailure(AssemblyRequest request,
                                      String delivery,
                                      AgentCompatibilityFormatter.Narrative narrative,
                                      boolean retried) {
        // 用户 2026-09-20：内部标识符不得出现在用户可见文案里。原文案是
        // 「本次运行提前结束（FORMATTER_FAILURE）：兼容格式化失败，交付物保持不变。」
        // ——同一句话把同一件事说了两遍，且带英文枚举；现在括号里就是中文原因。
        String notice = AgentGraphResult.DEGRADE_LABEL + "本次运行提前结束（兼容格式化失败）：交付物保持不变。";
        String labelled = delivery == null || delivery.isBlank()
                ? notice
                : notice + LINE_SEPARATOR + delivery;
        AgentGraphResult degraded = degraded(request, labelled, FORMATTER_FAILURE,
                narrative.failureReason());
        return new Assembly(degraded, narrative, retried, "");
    }

    private AgentCompatibilityFormatter.Narrative format(AssemblyRequest request, String delivery) {
        if (formatter == null) {
            return AgentCompatibilityFormatter.Narrative.empty();
        }
        return formatter.format(new AgentCompatibilityFormatter.FormatterInput(
                request.run().graphId(),
                request.run().orchestration().roleCode(),
                request.analysisType(),
                delivery,
                request.trustedRoleData(),
                coverageOf(request.trustedRoleData()),
                request.sources(),
                request.trajectorySummary()));
    }

    /** 服务端事实覆盖（只由事实集算出，绝不来自模型输出）。 */
    public static RoleAgentCoverage coverageOf(RoleAgentFactBundle facts) {
        if (facts == null) {
            return RoleAgentCoverage.empty();
        }
        int subjectOne = 0;
        int subjectFour = 0;
        for (RoleAgentFactRows.TheoryPracticeRow row : facts.theoryPractice()) {
            if (row == null || row.subject() == null) {
                continue;
            }
            if (row.subject() == 1) {
                subjectOne++;
            }
            else if (row.subject() == 4) {
                subjectFour++;
            }
        }
        return new RoleAgentCoverage(
                facts.studentRisks().size(),
                facts.coachLoads().size(),
                facts.aggregates().size(),
                facts.theoryPractice().size(),
                facts.coachReviews().size(),
                subjectOne,
                subjectFour,
                facts.dataAsOf());
    }

    private static String joinProduced(String first, String second) {
        String left = first == null ? "" : first;
        String right = second == null ? "" : second;
        if (right.isBlank()) {
            return left;
        }
        if (left.isBlank()) {
            return right;
        }
        return left + LINE_SEPARATOR + right;
    }

    private AgentGraphResult withDelivery(AssemblyRequest request,
                                          String delivery,
                                          String status,
                                          AgentOrchestration orchestration) {
        // Minor 8：AssemblyRequest 的紧凑构造器已要求 recorder 非空，这里没有 null 分支。
        return new AgentGraphResult(request.run().graphId(), status, delivery, orchestration,
                request.recorder().events());
    }

    /**
     * 显式降级出口：状态、编排摘要与轨迹三处同时写明出口标签（§12.2）。
     *
     * <p>轨迹补一条 {@code degraded=true} 的 {@code finalize} 事件：图的 finalize 已经在
     * 作者产出时写过一条（当时交付物看起来是完整的），事实门禁在它之后才判定失败，
     * 因此终态必须有一条带 {@code guardrailTripped} 的事件，而不是让读者以为运行成功。
     * 事件通过 recorder 追加，{@code seq}/{@code llmCallIndex} 仍由同一个权威来源编号。</p>
     */
    private AgentGraphResult degraded(AssemblyRequest request,
                                      String delivery,
                                      String kind,
                                      String reason) {
        AgentOrchestration base = request.run().orchestration();
        String safeReason = RoleAgentSensitiveDataPolicy.redactModelText(reason == null ? "" : reason);
        AgentOrchestration orchestration = new AgentOrchestration(
                base.graphId(),
                base.roleCode(),
                base.turns(),
                base.llmCallCount(),
                base.promptTokens(),
                base.completionTokens(),
                base.totalTokens(),
                base.finalAuthor(),
                kind,
                true,
                safeReason);

        AgentTrajectoryRecorder recorder = request.recorder();
        if (recorder != null) {
            recorder.recordDegraded(
                    AgentTrajectoryEvent.FINALIZE,
                    base.finalAuthor().isBlank() ? AgentGraphBuilder.FINALIZE_NODE : base.finalAuthor(),
                    recorder.graphModel(),
                    "",
                    delivery,
                    kind + ": " + safeReason);
        }
        return withDelivery(request, delivery, AgentGraphResult.STATUS_DEGRADED, orchestration);
    }
}
