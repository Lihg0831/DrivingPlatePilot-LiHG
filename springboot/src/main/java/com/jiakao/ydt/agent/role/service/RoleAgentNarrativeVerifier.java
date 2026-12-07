package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Accepts model prose only when every claim token is already present in the
 * deterministic result vocabulary. Unknown identities, values, statuses, and
 * action verbs therefore fall back to the server-owned summary.
 */
@Slf4j
@Component
public class RoleAgentNarrativeVerifier {

    private static final Pattern TOKEN = Pattern.compile(
            "[\\p{IsHan}]+|[A-Za-z][A-Za-z0-9_-]*|\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?%?|[+-]?\\d+(?:\\.\\d+)?%?");
    // 千分位是**同一个数字**的书写变体（35,364 == 35364），因此必须整体成一个 token：
    // 不认千分位时 "35,364" 会被切成 "35" 与 "364" 两个数字，其中 "35" 不在事实集中，
    // 一份内容正确的报告就会以「第N行的数字 35 不在服务端事实中」降级（线上 run 169 实测）。
    private static final Pattern NUMBER = Pattern.compile(
            "[+-]?\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?%?|[+-]?\\d+(?:\\.\\d+)?%?");
    private static final Pattern SUBJECT = Pattern.compile("科目[一二三四1-4]");

    /**
     * <strong>空结果零</strong>：服务端自己的"没有命中/没有数据"计数（ITEM 1）。
     *
     * <p>它是交付物里<em>唯一</em>不需要逐字命中事实的数字：任何一次检索、任何一项检查都可能返回
     * 空集，而"0 条"正是那个结果本身。授权写在数字判据里（{@link #cellViolation}），
     * 不进事实词表——依据与代价见那里的注释与用例
     * {@code acceptsTheServerProducedZeroOfAnEmptyResultButNoOtherNumber}。</p>
     */
    private static final String EMPTY_RESULT_ZERO = "0";
    private static final Set<String> ACTION_WORDS = Set.of(
            "提交", "审批", "批准", "安排", "预约", "分配", "通知", "发送", "修改状态", "变更状态",
            "写入", "保存", "创建", "删除", "更新", "submit", "approve", "schedule", "book", "assign",
            "notify", "send", "change", "update", "delete", "create", "save");
    /**
     * 交付物允许的状态词。
     *
     * <p><b>2026-09-20：{@code 停滞} 从本表移出（仍在 {@link #RISK_WORDS}）。</b>它从来不是任何状态字段的
     * 取值——{@link #addStatusLabels} 没有任何分支产出它，线上 9 次出现全部是<em>描述性</em>用法
     * （run 391 第4行 {@code 评价体系处于事实性停滞状态}、runs 187/211/215 {@code 理论教学活动完全停滞}、
     * runs 129/221 {@code 状态停滞于 PENDING}）。把它当状态断言拒绝，与已经修过的
     * {@code 未通过/失败} 属于同一类误判；而服务端自己的风险词表（{@link #RISK_WORDS}）里
     * {@code 停滞} 是要<em>有事实背书</em>才算数的（见 {@code FactRow#claimsMatch}），那条约束没有动。</p>
     */
    private static final Set<String> STATUS_WORDS = Set.of(
            "pending", "submitted", "approved", "rejected", "completed", "failed", "active", "inactive",
            "success", "succeeded", "degraded", "running", "待处理", "已提交", "已批准", "已完成",
            "失败", "正常", "异常", "未通过");
    private static final Set<String> SAFE_WORDS = Set.of(
            "当前", "范围", "有", "无", "暂无", "数据", "事实", "记录", "事项", "分析", "需要", "优先", "关注",
            "建议", "根据", "基于", "情况", "保持", "常规", "观察", "复核", "人工", "核查", "相关", "近期",
            "安排", "补充", "信息", "完整", "部分", "降级", "知识", "考试", "准备", "风险", "培训", "预约",
            "报考", "学员", "教练", "驾校", "平台", "运营", "题库", "证据", "数量", "趋势", "类别", "状态",
            "名", "条", "项", "个", "人", "未", "已", "为", "是", "的", "和", "与", "但", "未发现", "达到",
            "阈值", "项分析事项", "需要优先关注", "没有", "足够", "可用");
    // ------------------------------------------------------------------
    // §10.1 交付物布尔门禁（delivery only）
    // ------------------------------------------------------------------

    /**
     * 真正的写操作语义（§10.1.3①）：只有这些动词才构成"写入"。
     *
     * <p>旧 {@code ACTION_WORDS} 里的"安排""预约"<strong>不在</strong>此列：它们是只读业务词
     * （待办预约数、预约记录），单独出现绝不触发拒绝。</p>
     */
    private static final Set<String> WRITE_VERBS = Set.of(
            "提交", "审批", "批准", "分配", "通知", "发送", "删除", "创建", "修改状态", "变更状态",
            "submit", "approve", "assign", "notify", "send", "delete", "create",
            "change status", "update status", "modify status");

    /** 纯 ASCII 的写动词用词边界匹配，避免 "inactive" 命中 "active" 这类子串误判。 */
    private static final Pattern WRITE_VERB_ASCII = Pattern.compile(
            "(?<![A-Za-z])(submit|approve|assign|notify|send|delete|create)(?![A-Za-z])"
                    + "|change\\s+status|update\\s+status|modify\\s+status",
            Pattern.CASE_INSENSITIVE);

    /**
     * 写动词的<strong>状态前缀</strong>——描述性词汇的一部分
     * （见 {@link #WRITE_VERB_DESCRIPTIVE_WORDS}）。
     *
     * <p><b>历史证据（保留）</b>：<b>2026-09-19 线上 run 240（SCHOOL）</b>的重试原文
     * {@code - 教练王磊名下有2名学员尚未分配训练计划}（trajectory {@code seq=30}，同形见
     * runs 236/232/227）被判 {@code 写操作动词 分配 不被允许}——那是<em>状态描述</em>
     * （"尚未分配"），不是"要求分配"的指令。单字即可覆盖全部状态说法：{@code 尚未分配}/
     * {@code 从未分配} 用 {@code 未}，{@code 暂无分配} 用 {@code 无}，{@code 已经分配} 用 {@code 已}
     * （{@code 已提交} 那类状态标签另有 {@link #maskSupportedStatusLabels} 的掩码）。</p>
     *
     * <p><b>2026-09-20 判据反转后</b>：这些词不再需要紧邻动词——句子里出现它们就说明句子在陈述，
     * 真正的祈使句由 {@link #WRITE_DIRECTIVE_MARKERS} 与 {@link #isBareImperativeSentence} 拦住。</p>
     */
    private static final Set<String> WRITE_VERB_STATE_PREFIXES = Set.of(
            "未", "无", "已", "非", "没");

    /**
     * 写动词的<strong>名词中心语</strong>——描述性词汇的一部分。
     *
     * <p><b>历史证据（保留，逐词都有线上依据）</b>：run 247（ADMIN）的重试原文
     * {@code 缺少审批时效}、{@code 学员分配逻辑}、{@code 审批操作时间}；run 301（SCHOOL）第 4 行
     * {@code 报名审批环节共14条记录}、{@code 招生漏斗仅覆盖报名审批环节}；run 357 第17行
     * {@code 审批字段完整性与时效性}；run 361 第19行 {@code 是否具备重新提交条件}。</p>
     *
     * <p><b>{@code 记录}（2026-09-20 补）</b>：run 362 正文第18行逐字为
     * {@code - 需人工复核驳回15人的驳回依据与通知记录；}——{@code 通知记录} 与
     * {@code 审批日志}/{@code 审批操作日志}（run 364）同类，是一个名词短语。
     * 旧的"动词后必须紧跟中心语"判据刻意排除过 {@code 记录}（怕放行"删除记录"）；
     * 判据反转后它只是一个描述性词汇，代价写在用例里：<em>没有指令标记</em>的
     * {@code 删除记录} 不再被拒，而 {@code 请删除记录} 照旧被拒（指令标记）。
     * 这条取舍的收益是明确的：{@code 通知记录} 是线上真实出现过的写法，必须放行。</p>
     */
    private static final Set<String> WRITE_VERB_NOMINAL_HEADS = Set.of(
            "时间", "时效", "逻辑", "规则", "流程", "机制", "权限", "情况", "环节",
            "数量", "口径", "范围", "依据", "标准", "定义", "说明", "占比", "比例", "明细", "分布",
            "记录");

    /**
     * 写动词后面常跟的<strong>第二批名词中心语</strong>——描述性词汇的一部分
     * （见 {@link #WRITE_VERB_DESCRIPTIVE_WORDS}）。
     *
     * <p><b>历史证据（保留）</b>：ADMIN 角色 runs 359–370 里 6 次降级的<em>唯一</em>原因是
     * {@code 第N行的写操作动词 审批 不被允许}，被拒的句子在 MySQL
     * （{@code biz_ai_agent_run → result_json → $.delivery}）里逐字可查：</p>
     *
     * <ul>
     *   <li>{@code 状态} run 359 第24行 {@code 报名聚合指标（总量80人及其审批状态）}、
     *       run 330 第12行 {@code 审批状态分布}；</li>
     *   <li>{@code 流} run 361 第4行 {@code 覆盖全部三类主体及审批流与在学状态上下文}、
     *       run 368 第26行 {@code 无法评估审批流健康度}；</li>
     *   <li>{@code 日志} run 364 第18行 {@code 需人工复核审批通过35人的资质材料与审批日志}、
     *       run 360 第22行 {@code 审批操作日志}；</li>
     *   <li>{@code 卡点} run 330 第17行 {@code 确认其审批卡点与处理时效}（run 255 同形）；</li>
     *   <li>{@code 原因/理由} runs 359/361/362/364 的缺失项 {@code 审批拒绝原因分类统计} /
     *       {@code 审批驳回原因分类统计}，以及 run 385 正文第29行的 {@code 审批驳回理由}
     *       （中心语落在修饰字 {@code 拒绝/驳回} 之后）；</li>
     *   <li>{@code 条件} run 361 第19行 {@code 是否具备重新提交条件}；</li>
     *   <li>{@code 量/积压/字段/策略} run 381 正文第26行 {@code 无法给出报名量、审批量、在学量的趋势分析}、
     *       run 263 第8/20行 {@code 待审批量（30例）}、{@code 审批积压可能影响入驻转化效率}、
     *       run 357 第17行 {@code 审批字段完整性与时效性}、run 311 第22行 {@code 评估审批策略稳定性}；</li>
     *   <li>{@code 时段} run 386 正文第19行 {@code 构成分布（如所属驾校、提交时段）}；</li>
     *   <li>{@code 人} run 388 正文第28行 {@code 审批明细（如审批人、审批时间、驳回原因）}（run 333 同形）；</li>
     *   <li>{@code 结果} run 395 第10行 {@code 确认当前每人2名学员是否为实际分配结果}
     *       （runs 219/389 同形）；{@code 均衡} run 391 第4行 {@code 学员分配相对均衡（每人0–2名）}。</li>
     * </ul>
     *
     * <p><b>2026-09-20 判据反转</b>：这批词<em>不再</em>是"动词后面必须紧跟才放行"的条件——
     * 逐词枚举正是收敛不了的那件事（每 4 次运行就冒出一个新的复合名词：
     * 审批量 → 审批驳回理由 → 提交时段 → 审批人 → …）。它们现在只作为
     * {@link #WRITE_VERB_DESCRIPTIVE_WORDS} 的词汇存在：句子里出现其中之一，极短的句子也算在陈述。
     * 祈使句由 {@link #WRITE_DIRECTIVE_MARKERS} 拦住（{@code 请审批并同步审批状态} /
     * {@code 请删除审批日志} / {@code 请调整审批量} / {@code 请补充审批驳回理由} 照旧被拒）。</p>
     *
     * <p><b>刻意不收的词</b>（历史决定，判据反转后不再有影响）：{@code 效率}（含 {@code 率}）、
     * {@code 节点}/{@code 留痕}（从不紧邻动词）、{@code 模块/系统/队列/资源/决策}（样本太薄，
     * 且是写动词可以作用的对象）。</p>
     */
    private static final Set<String> WRITE_VERB_GATED_NOMINAL_HEADS = Set.of(
            "状态", "流", "日志", "卡点", "原因", "条件", "量", "积压", "字段", "策略", "理由",
            "时段", "人", "结果", "均衡");

    /**
     * 写动词后面的<strong>比率名词</strong>中心语（{@code 审批通过率} 里的 {@code 率}）——
     * 同样是描述性词汇的一部分。
     *
     * <p><b>历史证据（保留）</b>：run 305（ADMIN）的 {@code 报名聚合流程完整，审批通过率为43.8%}
     * 被判 {@code 第4行的写操作动词 审批 不被允许}（数字门禁修好后暴露出来的下一条判据）。
     * {@code 审批通过率} 与 {@code 审批通过35人}（runs 299 的结果补语）、{@code 报名审批环节}
     * （run 301 的名词框架）是同一类写法：一个写动词后面直接跟 {@code 率}，构成的只可能是
     * <strong>比率名词</strong>（通过率/驳回率/分配率/审批率），不可能是祈使句。</p>
     *
     * <p>判据反转后它只是词汇之一：{@code 请提高分配率}／{@code 建议提高分配率} 由指令标记
     * 照旧拦下（用例锁定）。</p>
     */
    private static final String WRITE_VERB_RATE_NOUN_HEAD = "率";

    /**
     * 写动词的<strong>结果补语</strong>（描述性词汇的一部分）：动词带上它之后就不再是"去做某事"，
     * 而是"处于某种结果状态"。
     *
     * <p><b>历史证据（保留）</b>：run 299（ADMIN）第 4 行（同类写法还出现在 runs 251/293/297）
     * {@code 报名流程闭环完整，审批通过35人、待审30人、驳回15人} 被判
     * {@code 第4行的写操作动词 审批 不被允许}。这句话在<em>清点报名各状态的规模</em>——
     * {@code 通过} 是 {@code 审批} 的结果补语，{@code 审批通过35人} 与 {@code 已审批通过35条}
     * 是同一个意思（run 299 的事实集实测 {@code enrollment_status}
     * PENDING 30 / APPROVED 35 / REJECTED 15）。</p>
     */
    private static final Set<String> WRITE_VERB_RESULT_COMPLEMENTS = Set.of(
            "通过", "完成", "完毕", "结束");

    /**
     * <strong>免责/只读声明</strong>：子句在声明"没有发生写操作"。
     *
     * <p>实测原句：run 247 的重试 {@code 报告仅基于只读查询，不涉及封禁、删除、权限变更等写操作。}
     * ——整份报告里只读性最强的一句；run 388 正文第33行
     * {@code 调用链路中未出现写操作指令（如封禁、删除、权限修改等），全部处置建议均为只读动作；}
     * （同句的 {@code 建议} 是名词"处置建议"，旧的句域免责框架因此连它一起拒掉）。
     * 声明词刻意取<strong>具体</strong>（不收裸 {@code 不}）：{@code 请不要删除记录} 里的否定
     * 是指令的一部分，不是免责。</p>
     */
    private static final List<String> WRITE_DISCLAIMERS = List.of(
            "不涉及", "不包含", "不含", "不进行", "不发生", "未发生", "未执行", "未做",
            "不执行", "不存在", "无任何", "不改变", "未改变", "只读", "不做",
            // 2026-09-20（run 388 第33行 / run 299 第33行实测）：与"不涉及"同义的两种写法。
            "未出现", "未涉及");

    /**
     * 指令标记：句子是<strong>指令句</strong>时，写动词就是写指令（{@link #isDescriptiveWriteVerb} 第②条）。
     *
     * <p>历史证据（保留）：{@code 请审批这30条报名}、{@code 建议把学员分配给他}、
     * {@code 需要分配学员}、{@code 应将该教练分配到训练计划}、{@code 请删除记录}，
     * 以及 run 303/304 的 {@code **建议动作**：重新分配培训任务…}。刻意不收裸 {@code 需}：
     * 它会被 {@code 无需…} 命中。单字标记另有一层<strong>词内假命中</strong>过滤
     * （{@link #DIRECTIVE_MARKER_FALSE_HITS}）：判断由 {@link #isDirectiveSentence} 逐次出现地做。</p>
     */
    private static final List<String> WRITE_DIRECTIVE_MARKERS = List.of(
            "请", "建议", "需要", "应当", "应", "必须", "务必", "立即", "尽快", "抓紧",
            "要求", "把", "将", "推荐");

    /**
     * 写动词的<strong>描述性词汇</strong>（2026-09-20 判据反转后新增）：句子里出现其中任何一个，
     * 就说明它在陈述而不是在下光杆祈使句（{@link #isBareImperativeSentence}）。
     *
     * <p>它由旧"名词中心语/状态前缀/结果补语/免责声明/比率名词"几张表的<em>词</em>拼成——
     * 那些表本身不再是放行条件。要它们消失的原因是实测的：admin 角色每 4 次运行就冒出一个新的
     * 复合名词（{@code 审批量} run 381 → {@code 审批驳回理由} run 385 → {@code 提交时段} run 386 →
     * {@code 审批人} run 388 → …），逐词枚举永远收敛不了，而每补一个词都要冒"给祈使句开后门"的风险。
     * 判据反转后默认值变成"描述句 ⇒ 放行"，词汇只服务于这一条窄判据。</p>
     */
    private static final Set<String> WRITE_VERB_DESCRIPTIVE_WORDS = buildWriteVerbDescriptiveWords();

    private static Set<String> buildWriteVerbDescriptiveWords() {
        Set<String> words = new LinkedHashSet<>();
        words.addAll(WRITE_VERB_STATE_PREFIXES);
        words.addAll(WRITE_VERB_NOMINAL_HEADS);
        words.addAll(WRITE_VERB_GATED_NOMINAL_HEADS);
        words.addAll(WRITE_VERB_RESULT_COMPLEMENTS);
        words.addAll(WRITE_DISCLAIMERS);
        words.add(WRITE_VERB_RATE_NOUN_HEAD);
        return Set.copyOf(words);
    }

    /** 句子边界（免责声明的作用域）：句末标点与换行。 */
    private static final String SENTENCE_BOUNDARIES = "。！？；;!?\r\n";

    /** 状态词的人名/状态抽取同样对 ASCII 使用词边界。 */
    private static final Pattern STATUS_ASCII = Pattern.compile(
            "(?<![A-Za-z])(pending|submitted|approved|rejected|completed|failed|active|inactive"
                    + "|success|succeeded|degraded|running)(?![A-Za-z])",
            Pattern.CASE_INSENSITIVE);

    /**
     * 人名角色的前缀：事实行的 {@code displayName} 以其中之一开头时，本类才敢按
     * "前缀 + 同长度后缀"抽取候选人名（§10.1.2 的 displayName 抽取）。
     */
    private static final List<String> NAME_PREFIXES = List.of(
            "学员", "教练", "老师", "家长", "校长", "驾校");

    private static final Set<String> RISK_WORDS = Set.of(
            "风险", "高风险", "中风险", "低风险", "优先", "关注", "弱", "弱分数",
            "低分", "错题", "未通过", "缺失", "不足", "异常", "停滞", "未绑定");

    /**
     * 判定"候选人名"其实是业务复合词时使用的词表（例如"学员风险"不是人名）。
     *
     * <p>必须在 {@link #SAFE_WORDS}/{@link #RISK_WORDS} 之后初始化：静态字段按声明顺序赋值。</p>
     */
    private static final Set<String> NAME_COMPOUND_WORDS = buildNameCompoundWords();

    private static Set<String> buildNameCompoundWords() {
        Set<String> compounds = new HashSet<>(SAFE_WORDS);
        compounds.addAll(RISK_WORDS);
        return Set.copyOf(compounds);
    }

    // ------------------------------------------------------------------
    // §10.1 交付物布尔门禁（delivery only）
    // ------------------------------------------------------------------

    /**
     * §10.1.6 明确降级出口用的知识证据：题库引用属于<strong>公开知识</strong>，不是业务事实。
     *
     * <p>引用题库知识只受 Markdown 安全子集与敏感数据策略约束，<strong>不</strong>进入业务事实词表；
     * 这里只把引用文本本身作为"允许出现的数字"的公开来源。</p>
     */
    public record KnowledgeEvidence(List<String> citations) {

        /** 没有知识证据（非知识类图与所有纯事实图都用它）。 */
        public static final KnowledgeEvidence EMPTY = new KnowledgeEvidence(List.of());

        public KnowledgeEvidence {
            citations = List.copyOf(citations == null ? List.of() : citations);
        }

        public static KnowledgeEvidence of(String... citations) {
            return new KnowledgeEvidence(citations == null ? List.of() : List.of(citations));
        }

        public boolean isEmpty() {
            return citations.isEmpty();
        }
    }

    /**
     * 交付物门禁<strong>会接受</strong>的最小视图（E1）：允许的数字、已知的展示名、允许的状态标签。
     *
     * <p><b>为什么它必须由本类产出</b>：这份视图的用途是"把可引用的东西告诉 final author 的重试"，
     * 因此它必须与 {@link #deliveryViolation} <em>逐字同源</em>——数字取自
     * {@link DeliveryFacts#allNumbers()}（含题库知识证据的数字）、展示名取自
     * {@link #factRows}、状态标签取自 {@link #deliveryStatusTokens}。
     * 任何在别处重写一遍的抽取逻辑都会漂移成"给了模型却仍被拒绝的清单"。</p>
     *
     * <p><b>它是权限上下文，不是放宽</b>：视图只描述门禁已接受的东西，绝不改变判定。
     * 数字按事实行的出现顺序、姓名按事实行的出现顺序（同一归一化名的首见形态），
     * 状态标签按字典序——顺序稳定，便于断言与排障。</p>
     */
    public DeliveryVocabulary deliveryVocabulary(RoleAgentFactBundle trustedRoleData,
                                                KnowledgeEvidence knowledgeEvidence) {
        List<FactRow> rows = trustedRoleData == null ? List.of() : factRows(trustedRoleData);
        Set<String> allNumbers = DeliveryFacts.of(rows, knowledgeEvidence, cohortNumbers(trustedRoleData))
                .allNumbers();
        List<String> names = new ArrayList<>();
        Set<String> seenNames = new HashSet<>();
        for (FactRow row : rows) {
            String displayName = row.displayName();
            if (displayName == null || displayName.isBlank()) {
                continue;
            }
            // 归一化名去重（门禁的 knownNamesIn 也按小写比较），但保留原文形态给模型照抄。
            if (seenNames.add(normalizeText(displayName))) {
                names.add(displayName.trim());
            }
        }
        List<String> statuses = new ArrayList<>(deliveryStatusTokens(trustedRoleData));
        statuses.sort(Comparator.naturalOrder());
        return new DeliveryVocabulary(new ArrayList<>(allNumbers), names, statuses);
    }

    /**
     * {@link #deliveryVocabulary} 的结果：门禁允许引用的三类 token。
     *
     * <p>空视图（三项皆空）表示"没有任何可以授权的内容"——调用方据此<strong>不</strong>注入任何
     * 许可清单，而不是注入一份空清单。</p>
     */
    public record DeliveryVocabulary(List<String> numbers, List<String> names, List<String> statuses) {

        /** 没有可授权内容的视图。 */
        public static final DeliveryVocabulary EMPTY =
                new DeliveryVocabulary(List.of(), List.of(), List.of());

        public DeliveryVocabulary {
            numbers = List.copyOf(numbers == null ? List.of() : numbers);
            names = List.copyOf(names == null ? List.of() : names);
            statuses = List.copyOf(statuses == null ? List.of() : statuses);
        }

        public boolean isEmpty() {
            return numbers.isEmpty() && names.isEmpty() && statuses.isEmpty();
        }
    }

    /**
     * 交付物的<strong>布尔门禁</strong>（§10.1.1）：先脱敏，再按行/单元格抽取四类 token 做事实断言。
     *
     * <p>它只回答 true/false，<strong>绝不</strong>改写、压平或截断交付物，也绝不接受
     * {@code deterministicSummary}——后者要求候选文本的数字集合与摘要完全相等，不适用于完整报告。</p>
     */
    public boolean isSafeDelivery(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence) {
        return isSafeDelivery(text, trustedRoleData, knowledgeEvidence, null);
    }

    public boolean isSafeDelivery(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays) {
        return deliveryViolation(text, trustedRoleData, knowledgeEvidence, analysisPeriodDays).isEmpty();
    }

    /**
     * 交付物未通过事实约束时的<strong>具体</strong>原因（可直接作为 final author 的一次性反馈）；
     * 通过时返回空串。
     */
    /** SPEC-02A FR-2A-07 / §10.1：事实门禁成对校验的键值绑定项。 */
    public record FactPair(String keyType, String key, String metric, String value) {
    }

    private static final Pattern GENERIC_CHAPTER_NUMBER = Pattern.compile("章节[\\s:：为共]{0,3}(\\d+(?:\\.\\d+)?)");

    /**
     * SPEC-02A FR-2A-07 / §10.2：成对校验试点。
     * 能从候选正文可靠提取“键 + 值”对时，必须命中 {@code pairs} 中的配对；
     * 无法可靠提取时返回空串，沿用旧校验不新增误杀。
     */
    public String factPairViolation(String text, List<FactPair> pairs, int lineNumber) {
        if (text == null || text.isBlank() || pairs == null || pairs.isEmpty()) {
            return "";
        }
        Map<String, Set<String>> allowedValuesByKey = new LinkedHashMap<>();
        Set<String> allChapterValues = new LinkedHashSet<>();
        Set<String> allPairValues = new LinkedHashSet<>();
        for (FactPair pair : pairs) {
            if (pair == null || pair.key() == null || pair.key().isBlank()
                    || pair.value() == null || pair.value().isBlank()) {
                continue;
            }
            String normVal = numberKey(pair.value());
            if (normVal.isEmpty()) {
                continue;
            }
            String key = pair.key().trim();
            allowedValuesByKey.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(normVal);
            allPairValues.add(normVal);
            if ("CHAPTER".equalsIgnoreCase(pair.keyType())) {
                allChapterValues.add(normVal);
            }
        }
        if (allowedValuesByKey.isEmpty()) {
            return "";
        }

        // 1. Generic "章节 <number>" must match an actual CHAPTER pair value
        Matcher genericMatcher = GENERIC_CHAPTER_NUMBER.matcher(text);
        while (genericMatcher.find()) {
            String num = numberKey(genericMatcher.group(1));
            if (!num.isEmpty() && !EMPTY_RESULT_ZERO.equals(num) && !allChapterValues.contains(num)) {
                log.warn("ai_agent_fact_pair_rejected line={} keyType=CHAPTER key=章节 value={}", lineNumber, num);
                return "第" + lineNumber + "行的键值对(章节=" + num + ")不在服务端事实配对中";
            }
        }

        // 2. Explicit known key + immediately adjacent number must belong to that key's paired values
        List<String> keysLongestFirst = allowedValuesByKey.keySet().stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        for (String key : keysLongestFirst) {
            Pattern pairPattern = Pattern.compile(Pattern.quote(key) + "[\\s:：为共达约]{0,4}(\\d+(?:\\.\\d+)?)");
            Matcher m = pairPattern.matcher(text);
            Set<String> allowed = allowedValuesByKey.get(key);
            while (m.find()) {
                String num = numberKey(m.group(1));
                if (!num.isEmpty()
                        && !EMPTY_RESULT_ZERO.equals(num)
                        && !allowed.contains(num)
                        && allPairValues.contains(num)) {
                    log.warn("ai_agent_fact_pair_rejected line={} key={} value={}", lineNumber, key, num);
                    return "第" + lineNumber + "行的键值对(" + key + "=" + num + ")不在服务端事实配对中";
                }
            }
        }
        return "";
    }

    public static List<FactPair> extractFactPairs(RoleAgentFactBundle bundle) {
        if (bundle == null || bundle.aggregates() == null || bundle.aggregates().isEmpty()) {
            return List.of();
        }
        List<FactPair> pairs = new ArrayList<>();
        for (RoleAgentFactRows.AggregateRow row : bundle.aggregates()) {
            if (row == null || row.category() == null || row.value() == null) {
                continue;
            }
            String cat = row.category().trim().toLowerCase(Locale.ROOT);
            String val = row.value().trim();
            String countStr = String.valueOf(row.count());
            String upperVal = val.toUpperCase(Locale.ROOT);
            if ("training_subject".equals(cat) || upperVal.matches("SUBJECT[1-4]")) {
                String subjectLabel = switch (upperVal) {
                    case "SUBJECT1" -> "科目一";
                    case "SUBJECT2" -> "科目二";
                    case "SUBJECT3" -> "科目三";
                    case "SUBJECT4" -> "科目四";
                    default -> val;
                };
                pairs.add(new FactPair("SUBJECT", subjectLabel, cat, countStr));
            } else if (cat.contains("chapter")) {
                String normChapter = com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer.normalize(val);
                if (normChapter != null) {
                    pairs.add(new FactPair("CHAPTER", normChapter, cat, countStr));
                }
            } else if (cat.endsWith("_status") || "ai_degraded".equals(cat)) {
                String statusLabel = switch (upperVal) {
                    case "APPROVED" -> "已批准";
                    case "PENDING" -> "待处理";
                    case "COMPLETED" -> "已完成";
                    case "SUBMITTED" -> "已提交";
                    case "PASSED" -> "已通过";
                    case "REJECTED" -> "exam_status".equals(cat) ? "未通过" : "已拒绝";
                    case "FAILED" -> "失败";
                    case "CANCELLED" -> "已取消";
                    default -> "";
                };
                if (!statusLabel.isEmpty()) {
                    pairs.add(new FactPair("STATUS", statusLabel, cat, countStr));
                }
            }
        }
        return List.copyOf(pairs);
    }

    public String deliveryViolation(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence) {
        return deliveryViolation(text, trustedRoleData, knowledgeEvidence, null);
    }

    public String deliveryViolation(
            String text,
            RoleAgentFactBundle trustedRoleData,
            KnowledgeEvidence knowledgeEvidence,
            Integer analysisPeriodDays) {
        if (text == null || text.isBlank()) {
            return "交付物为空";
        }
        // §10.1.1③：先脱敏，再对脱敏后的文本校验；绝不先校验或 hash 原始敏感文本。
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(text);
        // 没有事实集时按"没有任何事实可引用"处理（而不是放行）：抽取式断言因此最严格。
        DeliveryFacts deliveryFacts = DeliveryFacts.of(
                trustedRoleData == null ? List.of() : factRows(trustedRoleData), knowledgeEvidence,
                cohortNumbers(trustedRoleData), extractFactPairs(trustedRoleData));
        Set<String> statusTokens = deliveryStatusTokens(trustedRoleData);
        String[] lines = redacted.split("\r?\n", -1);
        String[] stripped = new String[lines.length];
        boolean[] skipped = new boolean[lines.length];
        for (int index = 0; index < lines.length; index++) {
            stripped[index] = stripMarkdownStructure(lines[index]);
            skipped[index] = stripped[index].isBlank() || isTableSeparator(stripped[index]);
        }
        String[] paragraphNames = paragraphNames(stripped, skipped, deliveryFacts);
        // 2026-09-18：表格的"序号列"是结构，不是事实断言。
        // 线上 run 126 的交付物是一份完全合格的运营报告，却被
        // "第4行的数字 1 不在服务端事实中" 判成 DELIVERY_FACT_CONSTRAINT 降级——
        // 因为作者在报告末尾附了一张 Markdown 表格，第 4 行是数据行 `| 1 | 张三 | 3 | 已审核 |`，
        // 而序号列的 "1" 只是行号。表头（`| 序号 | ... |`）已经写明这一列是序号，
        // 因此逐格校验必须跳过这些列，否则每一张带序号的表格都会把运行打成降级。
        //
        // 结构列掩码**按行**取（见 structuralTableCellsByLine）：它只对真正的表格行生效，
        // 正文行永远拿到空掩码。
        boolean[][] structuralCells = structuralTableCellsByLine(stripped, skipped);
        for (int index = 0; index < lines.length; index++) {
            if (skipped[index]) {
                continue;
            }
            String violation = lineViolation(
                    stripped[index], index + 1, deliveryFacts, statusTokens, paragraphNames[index],
                    structuralCells[index], analysisPeriodDays);
            if (!violation.isEmpty()) {
                return violation;
            }
        }
        return "";
    }

    /** 表头里被声明为"序号/编号"一类结构列的列号（按 {@code |} 切分的下标）。 */
    private static final Set<String> STRUCTURAL_HEADERS = Set.of(
            "序号", "编号", "序", "no", "no.", "index", "#");

    /**
     * 找出"结构列"（序号列/空表头列）：返回按单元格下标索引的掩码。
     *
     * <p>判据来自表格自己的表头行：Markdown 表格的分隔行（{@code |---|---|}）上面那一行就是表头，
     * 表头单元脱敏后若是 {@link #STRUCTURAL_HEADERS} 之一或为空，该列在整张表里都不参与事实校验。</p>
     */
    private static boolean[] headerStructuralCells(String headerLine) {
        String[] header = headerLine.split("\\|", -1);
        boolean[] mask = new boolean[header.length];
        for (int cell = 0; cell < header.length; cell++) {
            String name = header[cell].replaceAll("\\s+", "").toLowerCase(java.util.Locale.ROOT);
            mask[cell] = name.isEmpty() || STRUCTURAL_HEADERS.contains(name);
        }
        return mask;
    }

    /**
     * 每一行的结构列掩码：<strong>只有真正的表格行</strong>才继承它所属表格表头声明的结构列掩码，
     * 正文行永远拿到空掩码（不跳过任何列）。
     *
     * <p><b>2026-09-20（门禁自身的洞）</b>：旧实现从表头行 {@code | 指标 | 数值 |} 的
     * {@code split("\\|", -1)} 得到一个掩码 {@code [true,false,false,true]}（第 0 格是空串 ⇒ 结构列），
     * 再把这<em>同一个</em>掩码按<strong>列下标</strong>套到文档的<em>每一行</em>上。正文行里没有
     * {@code |}，切分后只有一个下标 0 的格子，{@code mask[0] == true} 于是整行被
     * {@code if (index < structuralCells.length && structuralCells[index]) continue;} 跳过——
     * 一份带表格的报告里，正文的编造数字（实测「共涉及99家驾校。」）全部免检，而同一句话在没有
     * 表格的交付物里会被正确拒绝。旧实现还用"文档里最后一张表"的表头覆盖掩码，于是前面几张表的
     * 序号列反而会被当成事实（实测 {@code 第3行的数字 1 不在服务端事实中}）。</p>
     *
     * <p>判据（"表格行"）：脱敏后的行以 {@code |} 开头——Markdown 表格的表头行与数据行都是这个形状，
     * 正文行不是（行内零星的 {@code |} 不会让一行变成表格行，否则它下标 0 的格子会继承
     * {@code mask[0]=true}，等于把这个洞换个形状留着）。表头 = 紧跟着分隔行
     * （{@link #isTableSeparator}）的那一行；掩码随扫描前进，因此多张表各自按自己的表头判定。
     * 正文行终结当前表格：它之后的 {@code |} 行若没有自己的表头，按"没有结构列"处理（不跳过任何列，
     * fail-closed）。空行与分隔行不改变掩码——它们不是正文。</p>
     */
    private static boolean[][] structuralTableCellsByLine(String[] stripped, boolean[] skipped) {
        boolean[][] masks = new boolean[stripped.length][];
        boolean[] current = new boolean[0];
        for (int index = 0; index < stripped.length; index++) {
            if (isTableRow(stripped[index])) {
                if (index + 1 < stripped.length && isTableSeparator(stripped[index + 1])) {
                    current = headerStructuralCells(stripped[index]);
                }
                masks[index] = current;
                continue;
            }
            if (!skipped[index]) {
                // 正文行：不属于任何表格，也不继承任何表格的结构列掩码。
                current = new boolean[0];
            }
            masks[index] = current;
        }
        return masks;
    }

    /** Markdown 表格行（表头行/数据行）的形状：脱敏后的行以 {@code |} 开头。 */
    private static boolean isTableRow(String line) {
        return line.stripLeading().startsWith("|");
    }

    /**
     * 段落归属（Minor 7）：连续的<em>非空</em>行构成一个段落；段落里恰好只有一个已知人名时，
     * 段落内<strong>没有具名单元格</strong>的行也绑定到这个人，于是"姓名在上一行、数字被折到下一行"
     * 的自然换行不会被当成无主语文本而放过别人家的数字。
     *
     * @return 每一行的段落主体；段落里没有或有多个已知人名时为 {@code null}（回落到"必须命中任意事实数字"）
     */
    private static String[] paragraphNames(String[] stripped, boolean[] skipped, DeliveryFacts facts) {
        String[] names = new String[stripped.length];
        int start = 0;
        while (start < stripped.length) {
            if (skipped[start]) {
                start++;
                continue;
            }
            int end = start;
            while (end + 1 < stripped.length && !skipped[end + 1]) {
                end++;
            }
            Set<String> paragraphNames = new LinkedHashSet<>();
            for (int index = start; index <= end; index++) {
                paragraphNames.addAll(facts.knownNamesIn(stripped[index]));
            }
            String single = paragraphNames.size() == 1 ? paragraphNames.iterator().next() : null;
            for (int index = start; index <= end; index++) {
                names[index] = single;
            }
            start = end + 1;
        }
        return names;
    }

    /**
     * §10.1.3②：交付物允许的状态词必须<strong>从事实行的状态字段派生</strong>
     * （学员风险行的 {@code latestExamStatus}、聚合行的 {@code value}），
     * 不依赖对服务端文本 tokenize 的偶然命中。
     */
    public Set<String> deliveryStatusTokens(RoleAgentFactBundle trustedRoleData) {
        Set<String> tokens = new HashSet<>();
        if (trustedRoleData == null) {
            return tokens;
        }
        for (RoleAgentFactRows.CoachStudentRiskRow row : trustedRoleData.studentRisks()) {
            if (row != null) {
                // 学员风险行的 latestExamStatus 是**考试**状态：REJECTED 在这里就是「未通过」。
                addStatusLabels(tokens, EXAM_STATUS_CATEGORY, row.latestExamStatus());
            }
        }
        for (RoleAgentFactRows.AggregateRow row : trustedRoleData.aggregates()) {
            if (row == null) {
                continue;
            }
            // 聚合行的类别名决定 REJECTED 的含义（exam_status → 未通过；
            // enrollment_status → 已拒绝），因此必须与 value 一起传进来。
            addStatusLabels(tokens, row.category(), row.value());
            if (row.value() != null && !row.value().isBlank()) {
                tokens.add(normalizeText(row.value()));
            }
        }
        return tokens;
    }

    /**
     * 交付物与兼容格式化字段共享的允许 token 集：状态词来自 {@link #deliveryStatusTokens}，
     * 其余来自事实值与事实文本。调用方（格式化器）只在此集合之上追加服务端闭集
     * （例如 HIGH/MEDIUM/LOW 优先级），绝不追加模型输出。
     */
    public Set<String> deliveryAllowedTokens(RoleAgentFactBundle trustedRoleData) {
        Set<String> tokens = new HashSet<>(deliveryStatusTokens(trustedRoleData));
        if (trustedRoleData == null) {
            return tokens;
        }
        for (FactRow row : factRows(trustedRoleData)) {
            addVocabulary(tokens, row.displayName());
            tokens.addAll(row.claims());
            tokens.addAll(row.riskClaims());
        }
        for (RoleAgentFactRows.AggregateRow row : trustedRoleData.aggregates()) {
            if (row == null) {
                continue;
            }
            addVocabulary(tokens, row.category());
            addVocabulary(tokens, row.value());
            addVocabulary(tokens, row.count());
        }
        for (String caveat : trustedRoleData.caveats()) {
            addVocabulary(tokens, caveat);
        }
        addVocabulary(tokens, trustedRoleData.dataAsOf());
        return tokens;
    }

    private void addVocabulary(Set<String> tokens, Object value) {
        if (value == null) {
            return;
        }
        String text = String.valueOf(value);
        if (!text.isBlank()) {
            tokens.add(normalizeText(text));
        }
        Matcher matcher = TOKEN.matcher(text);
        while (matcher.find()) {
            tokens.add(normalizeText(matcher.group()));
        }
    }

    private String lineViolation(
            String line,
            int lineNumber,
            DeliveryFacts facts,
            Set<String> statusTokens,
            String paragraphName,
            boolean[] structuralCells,
            Integer analysisPeriodDays) {
        String[] cells = line.split("\\|", -1);
        // 每个单元格绑定"最近的前一个具名单元格，否则最近的后一个具名单元格"：
        // Markdown 表格因此逐格/逐行校验，而不是把整篇文本喂进词表。
        String[] boundNames = new String[cells.length];
        String lastBefore = null;
        for (int index = 0; index < cells.length; index++) {
            Set<String> names = facts.knownNamesIn(cells[index]);
            if (names.size() == 1) {
                lastBefore = names.iterator().next();
            }
            boundNames[index] = names.size() == 1 ? names.iterator().next() : lastBefore;
        }
        String nextAfter = null;
        for (int index = cells.length - 1; index >= 0; index--) {
            Set<String> names = facts.knownNamesIn(cells[index]);
            if (names.size() == 1) {
                nextAfter = names.iterator().next();
            }
            if (boundNames[index] == null) {
                boundNames[index] = nextAfter;
            }
        }
        for (int index = 0; index < cells.length; index++) {
            // 结构列（序号/编号）不参与事实校验：它是行号，不是断言。
            if (index < structuralCells.length && structuralCells[index]) {
                continue;
            }
            String violation = cellViolation(
                    cells[index], boundNames[index], paragraphName, lineNumber, facts, statusTokens,
                    analysisPeriodDays);
            if (!violation.isEmpty()) {
                return violation;
            }
        }
        return "";
    }

    private String cellViolation(            String cell,
            String boundName,
            String paragraphName,
            int lineNumber,
            DeliveryFacts facts,
            Set<String> statusTokens,
            Integer analysisPeriodDays) {
        Set<String> names = facts.knownNamesIn(cell);
        // 2026-09-18（线上 runs 171/183）：一句话里并列多名**真存在**的主体，是负载/风险对比的正常写法
        //（「当前教练团队共5人，其中3人（李志强、张伟、陈明）各带2名在训学员，另2人（王建国、刘洋）暂无学员」），
        // 因此"多个人名同格"不再单独构成违规——此前它把这份内容正确的报告判成了降级。
        //
        // 去掉它并不放松正确性：这句话里的每个数字仍要过下面的数字校验（必须命中事实集里的某个数字），
        // 事实之外的数字、姓名、状态与写操作动词照旧被后面的分支拒绝。也就是说"多个人名同格"是排版，
        // 不是断言；断言由数字/姓名/状态各自的门禁负责。
        for (String name : names) {
            if (facts.isAmbiguous(name)) {
                return "第" + lineNumber + "行的人名 " + name + " 无法唯一确定对应事实主体";
            }
        }
        String effectiveName = names.size() == 1 ? names.iterator().next()
                : (boundName != null ? boundName : paragraphName);
        Set<String> boundNumbers = effectiveName == null
                ? facts.allNumbers()
                : facts.numbersFor(effectiveName);
        for (String number : numbersIn(cell, analysisPeriodDays)) {
            // 空结果零（ITEM 1，2026-09-20 线上 runs 394/398/402）：**0 是服务端自己产出的数字**。
            //
            // 降级通知逐字为「第33行的数字 0 不在服务端事实中」（run 402 是「第30行的数字 0」），
            // 被拒原句（$.delivery 存储第 35 行）：
            //   - 核对“记分”章节题目是否在题库中实际存在（因RAG检索返回0题，需确认数据落库状态）；
            // 上一轮把 STUDENT 的契约收紧为"逐字照抄服务端的数字"之后，模型开始引用服务端**自己的**
            // 空结果，而 0 不在事实集里——一份如实说明"检索零命中"的报告被判成编造。
            //
            // 为什么不是"只在知识通道为空时才授权"（任务书建议的最窄形状）：实测 run 394 那一轮
            // KNOWLEDGE_SEARCH 返回了 3 道题（trajectory seq=20，outputChars=1789），
            // 也就是说 knowledgeEvidence **非空**，而报告里的 0 指的是同一通道里另一路检索
            // （"记分"章节）的零命中——按"通道为空"授权根本盖不住这次失败。
            // 0 是"没有数据"这个事实本身：任何检索、任何检查项都可能返回空集，服务端每一轮都可能
            // 产出它。授权**只限 0**（配对用例 acceptsTheServerProducedZeroOfAnEmptyResultButNoOtherNumber
            // 锁定编造的非零数字照旧被拒），而且刻意只写在<em>判据</em>这一层、不进
            // {@link DeliveryFacts#allNumbers()}——后者同时是 deliveryVocabulary 的来源，
            // "空事实集 ⇒ 空许可清单"是既有契约（用例 anEmptyFactBundleAddsNoFactDigestMessage）。
            //
            // 队列数豁免（2026-09-20，runs 355/384/403 第16行 + run 399 第29行）：聚合事实行是
            // **这一批主体**的计数/比率，不属于任何一个人。报告在点名某个教练/学员的段落里引用
            // 「覆盖全部5名教练」「学员理论练习（26人次）」时，把它拿去和那个人的个人字段比对
            // 必然失败（实测 {@code 第16行的数字 5 不在服务端事实中}，三份学校报告都死在同一行）。
            // 个人字段的错配照旧被拒（{@code 学员甲} 段落里的 {@code 75} 是学员乙的个人分数，
            // 不是队列数——用例 bindsAWrappedContinuationLineToTheParagraphSubject 锁定）。
            if (EMPTY_RESULT_ZERO.equals(number)
                    || boundNumbers.contains(number)
                    || facts.cohortNumbers().contains(number)) {
                continue;
            }
            // 2026-09-18：把**被拒的单元格原文**写进服务端日志。面向用户的降级原因只写
            // "第N行的数字 X 不在服务端事实中"，而同一份文本里往往同时有表格、标题序号、
            // 多行结论——只凭行号与数字无法判断到底是哪一句被拒，排障要反复猜（我为此绕了三轮）。
            // 这里只记单元格文本（≤120 字符），不含 prompt、不含其他行、不出现在用户可见文案里。
            log.warn("ai_agent_delivery_number_rejected line={} number={} bound={} cell={}",
                    lineNumber, number, effectiveName,
                    cell.length() > 120 ? cell.substring(0, 120) : cell);
            return "第" + lineNumber + "行的数字 " + number + " 不在服务端事实中";
        }
        String pairViolation = factPairViolation(cell, facts.factPairs(), lineNumber);
        if (!pairViolation.isEmpty()) {
            return pairViolation;
        }
        Set<String> englishStatuses = facts.englishStatusesIn(cell);
        for (String status : STATUS_WORDS) {
            boolean present = isAscii(status)
                    ? englishStatuses.contains(status.toLowerCase(Locale.ROOT))
                    : cell.contains(status);
            if (present && !statusTokens.contains(normalizeText(status))
                    && !isNegatedStatus(cell, status)) {
                return "第" + lineNumber + "行的状态词 " + status + " 未被服务端事实支持";
            }
        }
        String masked = maskSupportedStatusLabels(cell, statusTokens);
        String verb = writeVerbIn(masked);
        if (!verb.isEmpty()) {
            return "第" + lineNumber + "行的写操作动词 " + verb + " 不被允许";
        }
        for (String candidate : facts.unknownNameCandidates(cell)) {
            return "第" + lineNumber + "行的姓名 " + candidate + " 不在服务端事实中";
        }
        return "";
    }

    /**
     * 该状态词是否出现在<strong>否定式</strong>里——即报告在声明"没有这个状态"，而不是断言它。
     *
     * <p>2026-09-18 线上 run 187：结论句「整体运营呈现"低活跃、零沉淀、无流转"状态，<em>非系统异常</em>，
     * 属自然业务低谷。」被判「第4行的状态词 异常 未被服务端事实支持」。状态词门禁要拦的是
     * "报告断言了一个服务端没有的状态"，而否定式恰恰在声明没有它；按字面命中就拒，等于禁止报告
     * 澄清"这不是异常"——那正是运营报告最常见的判断句。</p>
     *
     * <p>判据只看状态词<strong>紧邻</strong>的前文（ASCII 否定词含空格最多 8 字符，中文否定词最多 6 字符），
     * 因此"异常：无异常"里的第一个"异常"仍会被拦——前置文本里没有否定词。</p>
     */
    private static boolean isNegatedStatus(String cell, String status) {
        if (cell == null || status == null || status.isEmpty()) {
            return false;
        }
        String lower = cell.toLowerCase(Locale.ROOT);
        String needle = status.toLowerCase(Locale.ROOT);
        int from = 0;
        while (true) {
            int index = lower.indexOf(needle, from);
            if (index < 0) {
                return false;
            }
            int window = Math.min(STATUS_NEGATION_WINDOW_ASCII, index);
            if (NEGATED_STATUS_ASCII.matcher(lower.substring(index - window, index)).find()) {
                return true;
            }
            int chineseWindow = Math.min(STATUS_NEGATION_WINDOW_CHINESE, index);
            if (NEGATED_STATUS_CHINESE.matcher(
                    cell.substring(index - chineseWindow, index)).find()) {
                return true;
            }
            from = index + needle.length();
        }
    }

    /** 英文否定词的后视窗口：{@code is not } / {@code not } 都在 8 个字符内。 */
    private static final int STATUS_NEGATION_WINDOW_ASCII = 18;

    /**
     * 中文否定词的后视窗口。
     *
     * <p>2026-09-18（线上 run 215）：「无法判断空置<em>是否异常</em>」里的否定词离状态词很远
     * （{@code 是否} 紧邻，但整句的 {@code 无法判断} 在 8 个字符之外），窗口取 6 会漏判；
     * 取 18 既覆盖这种长句式，又不足以跨句误放行——"{@code 异常：无异常}"里的第一个
     * {@code 异常} 前置窗口仍是短句头，不含否定词。</p>
     */
    private static final int STATUS_NEGATION_WINDOW_CHINESE = 18;

    private static final Pattern NEGATED_STATUS_ASCII = Pattern.compile(
            "\\b(?:no|not|never|without|none|cannot|unclear|unknown|whether)\\b[^a-z]{0,4}$");

    /**
     * 中文否定/存疑词出现在状态词前的同一窗口内即可，<strong>不要求紧邻</strong>：
     * 实测形状有「非系统异常」（否定词与状态词之间隔着 {@code 系统}）与
     * 「无法判断空置是否异常」（存疑句）。窗口只有 {@value #STATUS_NEGATION_WINDOW_CHINESE}
     * 个字符，因此"异常：无异常"里的第一个 {@code 异常} 照旧被拦。
     */
    private static final Pattern NEGATED_STATUS_CHINESE = Pattern.compile(
            "无|非|未|是否|没有|不存在|未见|未发现|未出现|不属|并非|排除|无法判断|无法确定|难以判断|尚不明确");

    /**
     * 找出<strong>可执行写指令</strong>里的写动词，没有则返回空串。
     *
     * <p>写动词列表一字未动；变的是"命中即拒"这一条：同一个动词可能有多次出现，只要有一次
     * <strong>不是描述性用法</strong>（{@link #isDescriptiveWriteVerb}），它就是写指令。
     * 因此 {@code 学员尚未分配训练计划}（状态描述）、{@code 审批人}（名词）、
     * {@code 不涉及…删除…}（免责）放行，而 {@code 建议把学员分配给他}、{@code 请删除记录}、
     * {@code action: assign …} 照旧被拒；混在一句话里的不同用法也各自判定。</p>
     */
    private static String writeVerbIn(String text) {
        for (String verb : WRITE_VERBS) {
            if (isAscii(verb)) {
                continue;
            }
            for (int index = text.indexOf(verb); index >= 0; index = text.indexOf(verb, index + 1)) {
                if (!isDescriptiveWriteVerb(text, index, verb)) {
                    return verb;
                }
            }
        }
        Matcher matcher = WRITE_VERB_ASCII.matcher(text);
        while (matcher.find()) {
            if (!isDescriptiveWriteVerb(text, matcher.start(), matcher.group())) {
                return matcher.group();
            }
        }
        return "";
    }

    /**
     * 这一次出现是否是<strong>描述</strong>而不是写指令（2026-09-20 判据反转）。
     *
     * <p>旧判据枚举"名词中心语/结果补语/枚举成员/免责"等框架，<em>默认拒</em>：动词后面没有紧跟一个
     * 已收录的中心语就判成写指令。实测它收敛不了——admin 角色每 4 次运行就冒出一个新的复合名词
     * （{@code 审批量} run 381 → {@code 审批驳回理由} run 385 → {@code 提交时段} run 386 →
     * {@code 审批人} run 388 → …），每出现一个就要补一次表，而每补一个词都可能给真正的祈使句开后门。</p>
     *
     * <p>新判据把默认值反过来：写动词只在两种情形下算违规——</p>
     * <ol>
     *   <li><strong>指令句</strong>：句域内出现指令标记（{@link #WRITE_DIRECTIVE_MARKERS}，含
     *       {@link #DIRECTIVE_MARKER_FALSE_HITS} 的词内假命中过滤）——{@code 请审批这30条报名}、
     *       {@code 建议把学员分配给他}、{@code 需要分配学员}、{@code 请删除记录}；</li>
     *   <li><strong>光杆祈使句</strong>：整句没有任何陈述内容（{@link #isBareImperativeSentence}：
     *       极短、无数字、无 {@link #WRITE_VERB_DESCRIPTIVE_WORDS} 里的描述性词汇，且动词在句首）。</li>
     * </ol>
     *
     * <p>其余一律是描述：名词短语（{@code 审批人}/{@code 提交时段}/{@code 通知记录}）、状态清点
     * （{@code 审批通过35人}）、枚举成员（{@code 入驻、报名、审批等关键指标}）都不再需要任何词表命中。
     * 免责子句单独先判：它声明"没有发生写操作"，而同一句里可能同时出现 {@code 建议} 这种名词
     * （run 388 正文第33行的 {@code 处置建议}）。</p>
     */
    private static boolean isDescriptiveWriteVerb(String text, int verbStart, String verb) {
        if (isDisclaimerClause(text, verbStart)) {
            return true;
        }
        if (isDirectiveSentence(sentenceAround(text, verbStart))) {
            return false;
        }
        if (isAscii(verb)) {
            // ASCII 写动词没有任何中文描述性词汇可依托（交付物是中文报告），而任务书要求
            // "action: assign the coach load" 这类祈使句照旧被拒：因此每一次出现都按写指令处理。
            return false;
        }
        return !isBareImperativeSentence(text, verbStart);
    }

    /** 光杆祈使句的长度上限（码点）：长过它的句子一定带陈述内容。 */
    private static final int BARE_IMPERATIVE_MAX_CODE_POINTS = 25;

    /** 句首允许的 Markdown/列表装饰：它们不算陈述内容（{@code - **分配学员**} 仍然是句首祈使）。 */
    private static final String SENTENCE_HEAD_DECORATIONS = "*_`>-+.";

    /**
     * 句子是否是<strong>光杆祈使句</strong>：整句没有任何陈述内容——极短
     * （≤ {@value #BARE_IMPERATIVE_MAX_CODE_POINTS} 码点）、不含数字、不含任何描述性词汇
     * （{@link #WRITE_VERB_DESCRIPTIVE_WORDS}），<strong>且写动词就在句首</strong>。
     *
     * <p>"动词在句首"这一条是必需的：run 343 正文第4行的 {@code 教练资源分配存在显著离散} 只有
     * 12 个字、没有数字、也没有收录词汇，但动词前面还有主语 {@code 教练资源}——它是陈述。
     * 而 {@code 分配学员}（没有指令标记的祈使句）动词就在句首，照旧被拒。</p>
     */
    private static boolean isBareImperativeSentence(String text, int verbStart) {
        String sentence = sentenceAround(text, verbStart);
        if (sentence.codePointCount(0, sentence.length()) > BARE_IMPERATIVE_MAX_CODE_POINTS) {
            return false;
        }
        if (NUMBER.matcher(sentence).find()) {
            return false;
        }
        for (String word : WRITE_VERB_DESCRIPTIVE_WORDS) {
            if (sentence.contains(word)) {
                return false;
            }
        }
        return startsAtSentenceHead(text, verbStart);
    }

    /** 动词是否是句首的第一个实义 token（前面只允许空白与 Markdown/列表装饰）。 */
    private static boolean startsAtSentenceHead(String text, int verbStart) {
        int index = verbStart - 1;
        while (index >= 0 && (Character.isWhitespace(text.charAt(index))
                || SENTENCE_HEAD_DECORATIONS.indexOf(text.charAt(index)) >= 0)) {
            index--;
        }
        return index < 0 || SENTENCE_BOUNDARIES.indexOf(text.charAt(index)) >= 0;
    }

    /**
     * 动词所在的<strong>句子</strong>（句末标点与换行分界）：位置之前最近的分界到之后最近的分界。
     */
    private static String sentenceAround(String text, int from) {
        int start = from;
        while (start > 0 && SENTENCE_BOUNDARIES.indexOf(text.charAt(start - 1)) < 0) {
            start--;
        }
        int end = from;
        while (end < text.length() && SENTENCE_BOUNDARIES.indexOf(text.charAt(end)) < 0) {
            end++;
        }
        return text.substring(start, end);
    }

    /**
     * 指令标记的<strong>词内假命中</strong>：{@code 对应 / 响应 / 申请 / 请求 …} 里的
     * 「应」「请」是词的一部分，不是祈使语气。
     *
     * <p><b>2026-09-20（ADMIN runs 359–370）</b>：{@link #isDirectiveSentence} 是
     * <em>整句 {@code contains}</em>，于是普通名词就能把描述句判成指令。实测被它挡下的原句：</p>
     * <ul>
     *   <li>run 362 第16行 {@code 需人工复核审批通过35人<em>对应</em>的资质材料与流程留痕}——
     *       结果补语与计数都齐，却被 {@code 对应} 里的「应」挡在结果清点框架门外
     *       （最后 12 次运行里 6 次降级之一）；</li>
     *   <li>run 361 第25行 {@code RAG索引与AI<em>请求</em>覆盖…及其审批流、在学状态上下文}——
     *       「请求」把 {@code 审批流} 挡在名词框架门外；</li>
     *   <li>线上 {@code 确认审批通过率43.75%<em>对应</em>的35名通过者…}、
     *       {@code 降级<em>响应</em>样本日志，无法给出审批效率根因} 同理。</li>
     * </ul>
     *
     * <p>列表<strong>按实测收词</strong>（2026-09-20 的 2008 行线上交付物里，命中写动词框架的句子中
     * 出现过的全部假命中），只做"这个标记是不是某个词的一部分"这一件事：不加通用规则、
     * 不影响真正的祈使语气（{@code 请分配教练} / {@code 应重点关注} 里的「请」「应」照旧是标记）。</p>
     */
    private static final List<String> DIRECTIVE_MARKER_FALSE_HITS = List.of(
            // 「应」
            "对应", "响应", "相应", "适应", "供应", "效应", "反应", "接应", "内应", "因应",
            // 「请」
            "申请", "请求", "邀请", "呈请", "提请", "报请", "吁请");

    /** 句子是否是<strong>指令</strong>：出现任一指令标记（{@link #WRITE_DIRECTIVE_MARKERS}）。 */
    private static boolean isDirectiveSentence(String sentence) {
        for (String marker : WRITE_DIRECTIVE_MARKERS) {
            for (int index = sentence.indexOf(marker); index >= 0;
                    index = sentence.indexOf(marker, index + 1)) {
                if (!isMarkerInsideAWord(sentence, index, marker)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 这一次标记出现是否只是某个普通词的组成部分（{@link #DIRECTIVE_MARKER_FALSE_HITS}）。
     */
    private static boolean isMarkerInsideAWord(String sentence, int index, String marker) {
        for (String word : DIRECTIVE_MARKER_FALSE_HITS) {
            int offset = word.indexOf(marker);
            if (offset < 0) {
                continue;
            }
            int start = index - offset;
            if (start >= 0 && sentence.startsWith(word, start)) {
                return true;
            }
        }
        return false;
    }

    /** 子句边界：句末标点之外，逗号也断开（免责声明的作用域取子句，而不是整句）。 */
    private static final String CLAUSE_BOUNDARIES = "，,";

    /** 动词所在的<strong>子句</strong>（前后最近的分句边界之间）。 */
    private static String clauseAround(String text, int from) {
        int start = from;
        while (start > 0 && SENTENCE_BOUNDARIES.indexOf(text.charAt(start - 1)) < 0
                && CLAUSE_BOUNDARIES.indexOf(text.charAt(start - 1)) < 0) {
            start--;
        }
        int end = from;
        while (end < text.length() && SENTENCE_BOUNDARIES.indexOf(text.charAt(end)) < 0
                && CLAUSE_BOUNDARIES.indexOf(text.charAt(end)) < 0) {
            end++;
        }
        return text.substring(start, end);
    }

    /**
     * 动词所在的<strong>子句</strong>是否在声明"没有发生写操作"（{@link #WRITE_DISCLAIMERS}）。
     *
     * <p>作用域取子句而不是整句（2026-09-20，run 388 正文第33行实测）：那一句是
     * {@code 调用链路中未出现写操作指令（如封禁、删除、权限修改等），全部处置建议均为只读动作；}
     * ——免责的是前一个子句，后一个子句里的 {@code 建议} 是名词 {@code 处置建议} 的一部分。
     * 旧的句域判据要求"整句没有指令标记"，于是这份只读性最强的声明反而被拒。</p>
     *
     * <p>取子句不会放过祈使句：{@code 不涉及删除，但请分配教练} 里 {@code 分配} 所在子句是
     * {@code 但请分配教练}，没有免责词，照旧被判成指令（既有用例
     * {@code aDisclaimerNeverExemptsAnImperative} 锁定）。</p>
     */
    private static boolean isDisclaimerClause(String text, int verbStart) {
        String clause = clauseAround(text, verbStart);
        for (String disclaimer : WRITE_DISCLAIMERS) {
            if (clause.contains(disclaimer)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAscii(String value) {
        return value.codePoints().allMatch(codePoint -> codePoint < 128);
    }

    /**
     * 写操作动词扫描前把"已被服务端事实支持的状态标签"挖掉：{@code 已提交} 是状态，
     * 不是"要求提交"的写指令；只有挖不掉的 {@code 提交} 才构成写语义。
     */
    private static String maskSupportedStatusLabels(String cell, Set<String> statusTokens) {
        String masked = cell;
        for (String status : STATUS_WORDS) {
            if (statusTokens.contains(normalizeText(status))) {
                masked = masked.replace(status, " ");
            }
        }
        return masked;
    }

    /**
     * 交付物里的日期字面量（{@code 2026-09-18} / {@code 2026/9/18} / {@code 2026年9月18日}），
     * <strong>含可选的 ISO 时间部分</strong>（{@code 2026-09-19T01:25:29} / {@code 2026-09-19 01:25}）。
     *
     * <p>日期是<strong>完整的一个事实</strong>（事实集里的 {@code dataAsOf}），它的每个组成部分
     * 单独拿出来都不是"数字断言"。此前逐数字抽取会把 {2026, 09, 18} 当成三个待核验的数字，
     * 于是<em>报告标题里的日期</em>就足以让整份交付物被判定"数字不在服务端事实中"——
     * 实测（run 140）被拒的正是 `驾校运营报告（2026-09-18）` 里的 {@code 2026}。</p>
     *
     * <p><b>2026-09-18 线上 run 245/249（时分秒）</b>：报告写「数据截止时间为
     * {@code 2026-09-19T01:25:29}」。整串日期原本只有日期那一段被掩掉，留下 {@code T01:25:29}，
     * 于是 {@code 29}/{@code 25} 成了"事实外的业务数字"，一份内容正确的报告以
     * 「第9行的数字 29 不在服务端事实中」降级。时间戳与 {@code dataAsOf} 同源，时分秒和日期一样
     * 不构成业务断言，因此这里把可选的时间段一并吃掉。</p>
     */
    private static final Pattern DATE_LITERAL = Pattern.compile(
            "\\d{4}\\s*[-/年]\\s*\\d{1,2}\\s*[-/月]\\s*\\d{1,2}\\s*日?"
                    + "(?:T\\s*\\d{1,2}\\s*:\\s*\\d{2}(?:\\s*:\\s*\\d{2})?(?:\\.\\d+)?)?"
                    // 只有"年 + 月"的写法（2026-04 / 2026-05月 / 2026年4月）同样是时间事实：
                    // 线上 run 318 写「最近练习均发生在2026-04至2026-05月」，因三段日期不齐，
                    // 2026 被当成业务数字而整份报告降级。这里把它和完整日期、时间戳一并掩掉。
                    + "|\\d{4}\\s*[-/年]\\s*\\d{1,2}\\s*月?");

    /**
     * 与 {@link #DATE_LITERAL} <strong>空格分隔</strong>的时间部分（{@code … 01:25:29}）。
     *
     * <p>为什么要单独一遍：日期那段的 {@code \\s*[日]?} 会把分隔空格先吃掉，正则回溯也不会把它吐回来
     * （已用独立用例验证），因此 {@code 2026-09-19 01:25:29} 只能掩掉日期、留下 {@code 01:25:29}，
     * 于是 {@code 01}/{@code 25}/{@code 29} 成了"事实外的业务数字"。这里补一遍，只吃"紧跟在一个
     * <strong>已被掩掉</strong>的日期 token 之后"的时间——后视里的空格 + 可选的 {@code 日} 正是
     * 被掩掉的那个 token 的尾巴，因此普通正文里的 {@code 时间 12:30} 不受影响。</p>
     */
    private static final Pattern DATE_TIME_SUFFIX = Pattern.compile(
            "\\s\\d{1,2}\\s*:\\s*\\d{2}(?:\\s*:\\s*\\d{2})?(?:\\.\\d+)?");

    /**
     * 与日期<strong>断开书写</strong>的 ISO 时间片段（{@code …T02:04:36至T02:04:50}）。
     *
     * <p><b>2026-09-20 本批验收 run 401（ADMIN）第 23 行</b>：原句
     * {@code - 需人工记录2026-09-20T02:04:36至T02:04:50间新增报名或入驻变更，…}
     * 被 {@code 第23行的数字 50} 判成降级——{@code 50} 是<em>第二个时间戳的秒</em>。
     * {@link #DATE_LITERAL} 只认"完整日期（+可选时间）"，{@link #DATE_TIME_SUFFIX} 只认跟在
     * 被掩日期之后的<em>空格分隔</em>时间；以 {@code T} 开头、日期被省略的时间片段两者都接不住。</p>
     *
     * <p>判据：{@code T} + 时:分（+可选秒与小数秒）。这种形状只可能是时间戳，不可能是业务数值
     * （时间戳与 {@code dataAsOf} 同源，时分秒与日期一样不构成业务断言）。配对用例锁定
     * 掩码不会吃掉同一句里的业务数字（{@code 新增50条报名} 照旧被拒）。</p>
     */
    private static final Pattern ISO_TIME_TOKEN = Pattern.compile(
            "T\\s*\\d{1,2}\\s*:\\s*\\d{2}(?:\\s*:\\s*\\d{2})?(?:\\.\\d+)?");

    /**
     * 交付物里的<strong>文档条款结构引用</strong>（{@code 第3.2条} / {@code 第12项} / {@code 第4章}）。
     *
     * <p><b>2026-09-18 线上 run 238</b>：管理员报告写「该现象违反平台《教练资质与课程一致性管理规范》
     * <em>第3.2条</em>关于"课程发布须以对应类目认证为前置条件"的强制性要求。」，被
     * {@code 第4行的数字 3.2 不在服务端事实中} 判成 {@code DELIVERY_FACT_CONSTRAINT} 降级。</p>
     *
     * <p>{@code 第N条} 指向的是<strong>规范文本自己的章节编号</strong>，不是关于业务数据的断言——
     * 它与 {@code ## 1. 标题} 里的标题序号（{@link #stripMarkdownStructure}）、
     * {@code 2026-09-18}（{@link #DATE_LITERAL}）属于同一类"结构"。因此它在数字抽取<strong>之前</strong>
     * 被掩掉，与日期完全同一手法。</p>
     *
     * <p>判据刻意取窄：只认 {@code 第<数字><条款项章节>}。<code>第N名/第N位/第N次</code> 是
     * <strong>排名与计数</strong>（真实业务断言），照旧必须命中服务端事实。</p>
     */
    private static final Pattern CLAUSE_REFERENCE = Pattern.compile(
            "第\\s*\\d+(?:\\.\\d+)?\\s*[条款项章节]");

    /**
     * 交付物里的<strong>分析窗口</strong>（{@code 近7日} / {@code 近 7 天} / {@code 过去7天}）。
     *
     * <p><b>2026-09-18 线上 run 236</b>：驾校报告写「约车系统日志显示，<em>近7日</em>平均约车失败率为
     * 32.4%…」，被 {@code 第9行的数字 7 不在服务端事实中} 判成降级。分析窗口是<strong>服务端自己选的</strong>
     * （缺省 {@code StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS} 天，随请求的 {@code periodDays} 变化），
     * 不是模型编造的业务指标；拒掉它还会让模型<em>补编一个数据来源</em>去"证明"这个窗口
     * （原句里的"约车系统显示"正是这样出现的）。</p>
     *
     * <p>放行是<strong>有条件</strong>的：只有数字等于<em>本次运行</em>的窗口时才掩掉它
     * （见 {@link #maskAnalysisWindows}）。窗口未知时保持今天的严格行为——什么都不掩。</p>
     */
    private static final Pattern ANALYSIS_WINDOW = Pattern.compile(
            "(?:近|最近|过去)\\s*(\\d{1,4})\\s*[天日]");

    private static Set<String> numbersIn(String text) {
        return numbersIn(text, null);
    }

    /**
     * @param analysisPeriodDays 本次运行的分析窗口（天）；{@code null} 表示窗口未知，
     *                           此时不认任何窗口表达式（最严格口径）
     */
    private static Set<String> numbersIn(String text, Integer analysisPeriodDays) {
        Set<String> numbers = new LinkedHashSet<>();
        // 先把日期整体置空：日期本身作为完整串参与校验（合规性由 §10.1.1 的脱敏与事实集覆盖），
        // 但不能把它的年/月/日拆成三个"无依据的数字"。
        String masked = DATE_LITERAL.matcher(text).replaceAll(" ");
        // 空格分隔的时间部分（2026-09-19 01:25:29）跟在被掩掉的日期 token 之后，需要第二遍才能吃掉：
        // 日期那段的 \s* 已经把分隔空格吞了，正则回溯不会把它吐回来（见 DATE_TIME_SUFFIX 的注释）。
        masked = DATE_TIME_SUFFIX.matcher(masked).replaceAll(" ");
        // 与日期断开书写的时间片段（2026-09-20T02:04:36至T02:04:50）同理：T 开头的时间只可能是时间戳。
        masked = ISO_TIME_TOKEN.matcher(masked).replaceAll(" ");
        // 条款号同理：它是文档结构引用，不是业务数字。
        masked = CLAUSE_REFERENCE.matcher(masked).replaceAll(" ");
        // 分析窗口只在"数字等于本次运行窗口"时掩掉；其余窗口表达式保持原样参与校验。
        masked = maskAnalysisWindows(masked, analysisPeriodDays);
        Matcher matcher = NUMBER.matcher(masked);
        while (matcher.find()) {
            numbers.add(numberKey(matcher.group()));
        }
        return numbers;
    }

    /**
     * 把"数字等于本次运行窗口"的窗口表达式整体置空（{@code 近7日} 在窗口为 7 时 → 空格）。
     *
     * <p>窗口未知（{@code null}）或不合法时原样返回：门禁回落到"任何窗口数字都必须命中事实"的
     * 旧行为，绝不因为拿不到窗口就放行。</p>
     */
    private static String maskAnalysisWindows(String text, Integer analysisPeriodDays) {
        if (text == null || text.isEmpty() || analysisPeriodDays == null || analysisPeriodDays < 1) {
            return text;
        }
        String period = String.valueOf(analysisPeriodDays);
        Matcher matcher = ANALYSIS_WINDOW.matcher(text);
        StringBuilder masked = new StringBuilder();
        int copied = 0;
        boolean changed = false;
        while (matcher.find()) {
            if (!period.equals(numberKey(matcher.group(1)))) {
                continue;
            }
            masked.append(text, copied, matcher.start()).append(' ');
            copied = matcher.end();
            changed = true;
        }
        if (!changed) {
            return text;
        }
        return masked.append(text, copied, text.length()).toString();
    }

    /**
     * 数字口径：去掉百分号、前导 {@code +} 与<strong>千分位逗号</strong>，按 {@link BigDecimal} 归一，
     * {@code 33.3% == 33.3}、{@code 35,364 == 35364}。
     *
     * <p>千分位必须在这里消化：模型写 {@code 35,364} 而事实里存 {@code 35364} 时，两边指的是同一个数，
     * 若把逗号留在键里就永远对不上（线上 run 169）。</p>
     */
    private static String numberKey(String token) {
        String value = token == null ? "" : token.trim();
        if (value.endsWith("%")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.startsWith("+")) {
            value = value.substring(1);
        }
        value = value.replace(",", "");
        try {
            return new BigDecimal(value).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException error) {
            return value.toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Markdown 结构标记不参与事实约束（设计 §10.2 允许标题/列表/引用/表格）：
     * 标题前缀、列表序号、强调符号在这里被剥离，因此 {@code ## 1. 概览} 里的 1 不是事实数字。
     */
    static String stripMarkdownStructure(String line) {
        String stripped = line.replaceFirst("^\\s*#{1,6}\\s*", "")
                .replaceFirst("^\\s*(?:[-*+]|\\d+[.)])\\s+", "")
                .replaceAll("[*_`>]", " ");
        // 2026-09-18：标题里的序号（`## 1. 教练负载不均衡`）也是结构，不是事实断言。
        // 上面的标题剥离只吃掉 `##`，留下的 `1. ` 会被当成"数字 1"参与事实校验，于是
        // 任何用 `## N. 标题` 组织"优先级问题清单"的报告都会以
        // 「第N行的数字 1 不在服务端事实中」被打成降级（线上 runs 134/131/126 都是这个形状）。
        // 列表序号同理：`- item` 已剥离，`1. item` 也已剥离，但标题内嵌序号没有。
        return stripped.replaceFirst("^\\s*(?:[-*+]|\\d+[.)])\\s+", "");
    }

    /** Markdown 表格分隔行（{@code | --- | --- |}）不含任何事实。 */
    static boolean isTableSeparator(String line) {
        return line.matches("\\s*\\|?[\\s:|-]+\\|?\\s*") && line.contains("-");
    }

    /**
     * 一次交付物校验用的事实视图：把每个 {@code displayName} 的<strong>同一个身份</strong>的事实行
     * 合并成"这个人可以说出的数字/状态"（同一学员出现在理论练习、模拟考试、风险三张表里是常态，
     * 引用他自己的两个数字不是错配），并把题库知识证据的数字作为公开知识一并放行。
     *
     * <p><b>身份口径</b>（Important 3 / Minor 5）：身份 = 事实行的非空 {@code stableId}；
     * 没有 id 的行携带一个"无法核验"的哨兵身份。因此</p>
     * <ul>
     *   <li>同一 {@code displayName} 的所有行共享同一个非空 id → 一个主体，合并放行；</li>
     *   <li>同一 {@code displayName} 出现两个不同 id → 两个主体 → 该人名的句子<strong>整体拒绝</strong>；</li>
     *   <li>{@code [id=2, id=null]} 这种"可核验 + 无法核验"的混合形状 → 两个身份 → 同样拒绝
     *       （这正是同名学员的数字会被静默合并的入口）；</li>
     *   <li>全部行都没有 id（兼容构造器形状）→ 只有一个"无法核验"身份，按同一主体处理，
     *       因为没有证据表明存在第二个身份。</li>
     * </ul>
     *
     * <p><b>队列数（cohort numbers）不受个人绑定约束</b>（2026-09-20，runs 355/384/403 与 399 实测）：
     * 聚合事实行描述的是<em>这一批主体</em>（{@code coach_count=5}、{@code school_theory_practice_attempt_total=26}…），
     * 不是某个人的字段值。段落里点了 {@code 王建国} 的名字，于是"覆盖全部5名教练"里的 5 被拿去和
     * 王建国自己的评价数比，一份正确的报告被打成
     * {@code 第16行的数字 5 不在服务端事实中}（runs 355/384/403 三份报告都死在同一行）。
     * 因此队列数在个人绑定的句子里照旧成立，见 {@link #cellViolation} 的数字判据。</p>
     */
    private static final class DeliveryFacts {

        /** 没有 stableId 的事实行携带的身份哨兵。 */
        private static final String UNVERIFIABLE_IDENTITY = "unverifiable";

        private final Map<String, Set<String>> numbersByName;
        private final Map<String, Set<String>> identitiesByName;
        private final Map<String, Pattern> unknownNamePatterns;
        private final Set<String> allNumbers;
        private final Set<String> cohortNumbers;
        private final Set<String> knownNames;
        private final List<FactPair> factPairs;

        private DeliveryFacts(Map<String, Set<String>> numbersByName,
                              Map<String, Set<String>> identitiesByName,
                              Map<String, Pattern> unknownNamePatterns,
                              Set<String> allNumbers,
                              Set<String> cohortNumbers,
                              Set<String> knownNames,
                              List<FactPair> factPairs) {
            this.numbersByName = numbersByName;
            this.identitiesByName = identitiesByName;
            this.unknownNamePatterns = unknownNamePatterns;
            this.allNumbers = allNumbers;
            this.cohortNumbers = cohortNumbers;
            this.knownNames = knownNames;
            this.factPairs = factPairs == null ? List.of() : List.copyOf(factPairs);
        }

        List<FactPair> factPairs() {
            return factPairs;
        }

        static DeliveryFacts of(List<FactPair> unused, List<FactRow> rows) {
            return of(rows, null, Set.of(), List.of());
        }

        static DeliveryFacts of(List<FactRow> rows, KnowledgeEvidence knowledgeEvidence,
                                Set<String> cohortNumbers) {
            return of(rows, knowledgeEvidence, cohortNumbers, List.of());
        }

        static DeliveryFacts of(List<FactRow> rows, KnowledgeEvidence knowledgeEvidence,
                                Set<String> cohortNumbers, List<FactPair> factPairs) {
            Map<String, Set<String>> numbersByName = new LinkedHashMap<>();
            Map<String, Set<String>> identitiesByName = new LinkedHashMap<>();
            Map<String, Integer> suffixLengths = new LinkedHashMap<>();
            Set<String> allNumbers = new LinkedHashSet<>();
            Set<String> knownNames = new LinkedHashSet<>();
            for (FactRow row : rows) {
                String name = normalizeName(row.displayName());
                if (name.isEmpty()) {
                    continue;
                }
                knownNames.add(name);
                numbersByName.computeIfAbsent(name, key -> new LinkedHashSet<>())
                        .addAll(numbersOf(row));
                allNumbers.addAll(numbersOf(row));
                identitiesByName.computeIfAbsent(name, key -> new LinkedHashSet<>())
                        .add(row.stableId() == null
                                ? UNVERIFIABLE_IDENTITY
                                : "id:" + row.stableId());
                suffixLengths.merge(name, suffixLengthOf(row.displayName()), Math::max);
            }
            if (knowledgeEvidence != null) {
                for (String citation : knowledgeEvidence.citations()) {
                    allNumbers.addAll(numbersIn(citation == null ? "" : citation));
                }
            }
            // ITEM 1（2026-09-20 线上 runs 394/398/402，STUDENT）的"空结果零"**不在这里**授权：
            // 它只写在数字判据里（见 cellViolation），因为 DeliveryFacts.allNumbers 同时是
            // deliveryVocabulary 的来源，而"空事实集 ⇒ 空许可清单"是一条既有契约
            // （用例 anEmptyFactBundleAddsNoFactDigestMessage：没有事实可授权时不追加摘要消息）。
            return new DeliveryFacts(numbersByName, identitiesByName,
                    unknownNamePatterns(suffixLengths), allNumbers,
                    cohortNumbers == null ? Set.of() : Set.copyOf(cohortNumbers), knownNames, factPairs);
        }

        /**
         * Minor 6：事实外人名的形状正则按 (前缀, 后缀长度) 预编译一次，
         * 而不是对每个 (人名, 单元格) 重新 {@code Pattern.compile}。
         */
        private static Map<String, Pattern> unknownNamePatterns(Map<String, Integer> suffixLengths) {
            Map<String, Pattern> patterns = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> shape : suffixLengths.entrySet()) {
                if (shape.getValue() <= 0) {
                    continue;
                }
                for (String prefix : NAME_PREFIXES) {
                    if (!shape.getKey().startsWith(prefix)) {
                        continue;
                    }
                    patterns.computeIfAbsent(prefix + ":" + shape.getValue(),
                            key -> Pattern.compile(Pattern.quote(prefix)
                                    + "[\\p{IsHan}]{1," + shape.getValue() + "}"));
                    break;
                }
            }
            return patterns;
        }

        private static Set<String> numbersOf(FactRow row) {
            Set<String> numbers = new LinkedHashSet<>();
            for (String number : row.numbers()) {
                numbers.add(numberKey(number));
            }
            return numbers;
        }

        /** 事实行 displayName 的"角色前缀 + 后缀长度"形状；没有角色前缀时返回 0（不参与抽取）。 */
        private static int suffixLengthOf(String displayName) {
            if (displayName == null) {
                return 0;
            }
            for (String prefix : NAME_PREFIXES) {
                if (displayName.startsWith(prefix) && displayName.length() > prefix.length()) {
                    return displayName.codePointCount(prefix.length(), displayName.length());
                }
            }
            return 0;
        }

        private static String normalizeName(String displayName) {
            return displayName == null ? "" : displayName.toLowerCase(Locale.ROOT).trim();
        }

        Set<String> knownNamesIn(String text) {
            Set<String> found = new LinkedHashSet<>();
            String normalized = text.toLowerCase(Locale.ROOT);
            for (String name : knownNames) {
                if (normalized.contains(name)) {
                    found.add(name);
                }
            }
            return found;
        }

        /** 单元格里出现的 ASCII 状态词（小写），一次扫描取代"每个状态词建一个 matcher"。 */
        Set<String> englishStatusesIn(String text) {
            Set<String> found = new LinkedHashSet<>();
            Matcher matcher = STATUS_ASCII.matcher(text);
            while (matcher.find()) {
                found.add(matcher.group().toLowerCase(Locale.ROOT));
            }
            return found;
        }

        Set<String> numbersFor(String name) {
            return numbersByName.getOrDefault(name, Set.of());
        }

        Set<String> allNumbers() {
            return allNumbers;
        }

        /** 队列数（聚合事实行给出的"这一批 N 个主体"的计数与比率）。 */
        Set<String> cohortNumbers() {
            return cohortNumbers;
        }

        /**
         * 该 {@code displayName} 是否隐藏了多于一个身份（Important 3 / Minor 5）。
         *
         * <p>{@code [id=2, id=null]} 形状必须判为歧义：可核验的学员 2 与一行无法核验的同名事实
         * 不能被当成同一个人，否则两个同名学员的数字会被静默合并。</p>
         */
        boolean isAmbiguous(String name) {
            return identitiesByName.getOrDefault(name, Set.of()).size() > 1;
        }

        /**
         * 事实外的人名候选（§10.1.2 "只能命中已存在的事实行"）：形状由事实行的 displayName 派生
         * （角色前缀 + 同长度后缀），同形状且不在事实集里的姓名会被认出来；
         * 若候选后面紧跟已知业务复合词（例如"学员风险"），则不当作人名。
         *
         * <p><b>2026-09-19（学员角色的报告标题）</b>：形状正则只看<em>长度</em>，不看词边界。
         * displayName 是 {@code 学员康诺波}（后缀 3 字）时，标题 {@code # 学员理论练习计划（康诺波）}
         * 里同长度的 {@code 学员理论练} 就被切成了"人名"，整份报告被判
         * {@code 第1行的姓名 学员理论练 不在服务端事实中} 降级。
         * 因此候选后面还有汉字时，它只是更长词的一部分，不是姓名的结束——不算人名。</p>
         */
        List<String> unknownNameCandidates(String cell) {
            List<String> candidates = new ArrayList<>();
            if (unknownNamePatterns.isEmpty()) {
                return candidates;
            }
            String normalizedCell = cell.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, Pattern> shape : unknownNamePatterns.entrySet()) {
                Matcher matcher = shape.getValue().matcher(cell);
                while (matcher.find()) {
                    String candidate = matcher.group();
                    if (knownNames.contains(candidate.toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    String suffixOnwards = normalizedCell.substring(
                            matcher.start() + prefixLengthOf(shape.getKey()));
                    if (startsBusinessCompound(suffixOnwards)) {
                        continue;
                    }
                    if (isPartOfLongerWord(cell, matcher.end())) {
                        continue;
                    }
                    if (isFollowedByLabelOrQuantity(cell, matcher.end(), candidate)) {
                        continue;
                    }
                    candidates.add(candidate);
                }
            }
            return candidates;
        }

        /** 候选后面紧跟的字符是否仍是汉字——是则说明候选只是更长词的一部分，不是姓名的结束。 */
        private static boolean isPartOfLongerWord(String cell, int endIndex) {
            if (cell == null || endIndex <= 0 || endIndex >= cell.length()) {
                return false;
            }
            int codePoint = cell.codePointAt(endIndex);
            return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN;
        }

        /**
         * 候选后面紧跟的是否是"数量表达"——数字，或数字后的量词——<strong>或"字段标签的界定符"</strong>。
         *
         * <p><b>2026-09-19（学员角色 run 276）</b>：句子「模拟考试记录显示<em>学员共完成</em>4次模拟考试」
         * 里，形状正则的汉字段是贪婪的、但遇到数字 {@code 4} 就停下，于是
         * {@code matcher.end()} 处的字符是 {@code 4} 而不是汉字——{@link #isPartOfLongerWord} 因此放行，
         * {@code 学员共完成} 被当成人名。真实姓名后面接的通常是标点、空格或量词收尾的句子结构，
         * 而"学员 + 动词 + 数字"是报告里最常见的叙述句。</p>
         *
         * <p><b>2026-09-20（学员角色 run 374 第 40 行）</b>：那一行是<em>字段标签清单</em>
         * （{@code …学习阶段（第2阶段）、绑定教练（傅明）、教学科目（科目三）、学员姓名（康诺波）}），
         * 却以 {@code 第40行的姓名 学员姓名 不在服务端事实中} 降级。候选 {@code 学员姓名} 后面紧跟的
         * {@code （} 既不是汉字（"更长词"守卫）也不是数字/量词（本守卫），于是它被当成人名。
         * {@code 学员姓名（康诺波）} 与 {@code 绑定教练（傅明）} 是同一种写法：<strong>标签 + 真值</strong>，
         * 标签是字段名，不是姓名的结束——{@link #NAME_LABEL_DELIMITERS} 因此也走这条守卫。</p>
         *
         * <p><b>守卫<em>不</em>放松姓名门禁</b>：候选后面不是标签界定符时（{@code 学员赵子龙 科目一…}
         * 后面是空格），事实外的姓名照旧被拒；而且<strong>界定符不单独构成标签</strong>——候选本身还必须
         * 以字段名词收尾（{@link #NAME_FIELD_LABELS}）。实测依据是既有用例
         * {@code AgentGraphExecutionServiceTest#studentReportNamingADifferentStudentIsStillRejected}：
         * {@code 学员李四：最近模拟成绩 88。} 里的 {@code 学员李四} 后面同样是 {@code ：}，
         * 但那是在<em>点名另一个学员</em>——只看界定符就会把它放行，姓名门禁当场失效
         * （裸界定符的那一版正是这样让该用例变红的）。</p>
         */
        private static boolean isFollowedByLabelOrQuantity(String cell, int endIndex, String candidate) {
            if (cell == null || endIndex < 0 || endIndex >= cell.length()) {
                return false;
            }
            int first = cell.codePointAt(endIndex);
            if (Character.isDigit(first)) {
                return true;
            }
            char follower = (char) first;
            if (NAME_MEASURE_WORDS.indexOf(follower) >= 0) {
                return true;
            }
            return NAME_LABEL_DELIMITERS.indexOf(follower) >= 0 && isFieldLabel(candidate);
        }

        /** 候选（角色前缀 + 若干汉字）是否以字段名词收尾，即它是 {@code 学员姓名} 这类<em>字段名</em>。 */
        private static boolean isFieldLabel(String candidate) {
            for (String label : NAME_FIELD_LABELS) {
                if (candidate.endsWith(label)) {
                    return true;
                }
            }
            return false;
        }

        /** 数量量词：紧跟在候选之后时，候选是叙述句的一部分而不是姓名。 */
        private static final String NAME_MEASURE_WORDS =
                "次人题分条项名位个天月年周节门张份";

        /**
         * 字段标签的界定符：紧跟在候选之后时，候选是<strong>字段名</strong>而不是姓名。
         *
         * <p>实测形状（run 374 第 40 行）：{@code 学员姓名（康诺波）} / {@code 学员姓名：康诺波}——
         * 标签后面跟着它的取值。半角与全角各收一对，与报告里两种书写都出现的事实一致
         * （run 374 用的是全角 {@code （}）。</p>
         */
        private static final String NAME_LABEL_DELIMITERS = "（(：:";

        /**
         * 字段名词：候选以其中之一收尾时，它是"字段名 + 界定符 + 取值"里的字段名。
         *
         * <p>只有 {@code 姓名} 有线上实测依据（run 374 的 {@code 学员姓名（康诺波）}）；
         * 其余是同一族的字段名（{@code 学员编号}、{@code 教练电话}…），它们同样不可能是一个人的姓名，
         * 收词只为让判据不必在下一份换了个字段名的报告上再修一次。</p>
         */
        private static final List<String> NAME_FIELD_LABELS = List.of(
                "姓名", "名称", "编号", "学号", "账号", "电话", "手机", "年龄", "性别");

        /** 形状键是 {@code 前缀:后缀长度}，人名前后缀的分界就是前缀自身的长度。 */
        private static int prefixLengthOf(String shapeKey) {
            int separator = shapeKey.indexOf(':');
            return separator < 0 ? 0 : shapeKey.substring(0, separator).length();
        }

        private static boolean startsBusinessCompound(String text) {
            for (String compound : NAME_COMPOUND_WORDS) {
                if (compound.codePointCount(0, compound.length()) >= 2 && text.startsWith(compound)) {
                    return true;
                }
            }
            return false;
        }
    }

    public String verifiedOrFallback(String candidate, Set<String> allowedTokens, String fallback) {
        String safeFallback = safeFallback(fallback);
        if (candidate == null || candidate.isBlank()) {
            return safeFallback;
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(candidate);
        if (!redacted.equals(candidate) || !isSafe(redacted, allowedTokens)) {
            return safeFallback;
        }
        return bound(redacted);
    }

    public String verifiedOrFallback(
            String candidate,
            Set<String> allowedTokens,
            String fallback,
            RoleAgentFactBundle facts) {
        String safeFallback = safeFallback(fallback);
        if (candidate == null || candidate.isBlank()) {
            return safeFallback;
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(candidate);
        if (!redacted.equals(candidate) || !isSafe(redacted, allowedTokens, fallback, facts)) {
            return safeFallback;
        }
        return bound(redacted);
    }

    public boolean isSafe(String candidate, Set<String> allowedTokens) {
        return isSafe(candidate, allowedTokens, null);
    }

    /**
     * Verifies prose against both the trusted vocabulary and the summary's
     * numeric contract. Fact-level numbers are intentionally broader than the
     * numbers rendered by one deterministic summary, so they cannot authorize
     * replacing one summary value with another fact value.
     */
    public boolean isSafe(
            String candidate,
            Set<String> allowedTokens,
            String deterministicSummary) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        if (!RoleAgentSensitiveDataPolicy.redactModelText(candidate).equals(candidate)) {
            return false;
        }
        Set<String> allowed = normalizeAllowed(allowedTokens);
        if (deterministicSummary != null
                && !numberSet(candidate).equals(numberSet(deterministicSummary))) {
            return false;
        }
        String normalized = candidate.toLowerCase(Locale.ROOT);
        for (String action : ACTION_WORDS) {
            if (normalized.contains(action.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        for (String status : STATUS_WORDS) {
            if (normalized.contains(status.toLowerCase(Locale.ROOT)) && !isAllowedStatus(status, allowed)) {
                return false;
            }
        }

        Matcher numberMatcher = NUMBER.matcher(candidate);
        Set<String> allowedNumbers = allowedNumbers(allowed);
        while (numberMatcher.find()) {
            // Minor 3：数字口径与 delivery 路径统一（都走 numberKey），因此事实里的 {@code 66}
            // 与叙事字段里写出来的 {@code 66.0} 是同一个数，不会因为书写精度被判为"事实外数字"。
            if (!allowedNumbers.contains(numberKey(numberMatcher.group()))) {
                return false;
            }
        }

        Matcher tokenMatcher = TOKEN.matcher(candidate);
        while (tokenMatcher.find()) {
            String token = tokenMatcher.group();
            if (token.matches("[+-]?\\d+(?:\\.\\d+)?%?")) {
                continue;
            }
            if (token.matches("[A-Za-z][A-Za-z0-9_-]*")) {
                String normalizedToken = token.toLowerCase(Locale.ROOT);
                if (!allowed.contains(normalizedToken) && !SAFE_WORDS.contains(normalizedToken)) {
                    return false;
                }
                continue;
            }
            if (!consumeChineseRun(token, allowed)) {
                return false;
            }
        }
        return true;
    }

    public boolean isSafe(
            String candidate,
            Set<String> allowedTokens,
            String deterministicSummary,
            RoleAgentFactBundle facts) {
        return isSafe(candidate, allowedTokens, deterministicSummary)
                && isFactLevelSafe(candidate, facts);
    }

    /**
     * A flat vocabulary cannot retain the relationship between a person and
     * that person's values. When a candidate names a person, validate each
     * punctuation-delimited claim against the corresponding trusted row. If
     * the name maps to more than one stable row, reject the claim rather than
     * guessing which person the model intended.
     */
    private boolean isFactLevelSafe(String candidate, RoleAgentFactBundle facts) {
        if (facts == null) {
            return true;
        }
        List<FactRow> rows = factRows(facts);
        if (rows.isEmpty()) {
            return true;
        }
        List<String> clauses = splitClauses(candidate);
        Set<String> claimedNames = new HashSet<>();
        for (String clause : clauses) {
            List<FactRow> mentioned = rows.stream()
                    .filter(row -> containsPersonName(clause, row.displayName()))
                    .toList();
            if (mentioned.isEmpty()) {
                continue;
            }
            Set<String> names = mentioned.stream()
                    .map(FactRow::displayName)
                    .filter(name -> name != null && !name.isBlank())
                    .map(RoleAgentNarrativeVerifier::normalizeText)
                    .collect(java.util.stream.Collectors.toSet());
            for (String name : names) {
                List<FactRow> sameName = rows.stream()
                        .filter(row -> normalizeText(row.displayName()).equals(name))
                        .toList();
                if (hasAmbiguousIdentity(sameName)) {
                    return false;
                }
                // A person may be named once per model sentence. This keeps
                // independent row fields from being recombined across claims.
                if (!claimedNames.add(name)) {
                    return false;
                }
            }
            if (numericClaimCount(clause) > 1) {
                return false;
            }
            List<FactRow> matching = mentioned.stream()
                    .filter(row -> row.claimsMatch(clause))
                    .toList();
            if (matching.size() != 1) {
                return false;
            }
        }
        return true;
    }

    private int numericClaimCount(String clause) {
        String withoutSubject = SUBJECT.matcher(clause).replaceAll("");
        Matcher matcher = NUMBER.matcher(withoutSubject);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private boolean hasAmbiguousIdentity(List<FactRow> rows) {
        if (rows.size() <= 1) {
            return false;
        }
        if (rows.stream().anyMatch(row -> row.stableId() == null)) {
            return true;
        }
        return rows.stream().map(FactRow::stableId).distinct().count() > 1;
    }

    private List<FactRow> factRows(RoleAgentFactBundle facts) {
        List<FactRow> rows = new ArrayList<>();
        facts.studentRisks().stream().filter(java.util.Objects::nonNull)
                .map(row -> {
                    Set<String> claims = claimValues(row.displayName(), row.learningStage(),
                            row.latestTrainingSubject(), row.latestMockScore(), row.latestExamStatus(),
                            row.coachAssigned());
                    // latestExamStatus 是考试状态：REJECTED 在这里就是「未通过」（与
                    // deliveryStatusTokens 同一口径，见 addStatusLabels 的类别参数）。
                    addStatusLabels(claims, EXAM_STATUS_CATEGORY, row.latestExamStatus());
                    return new FactRow(row.studentId(), row.displayName(), claims,
                            claimNumbers(row.learningStage(), row.latestMockScore()),
                            studentRiskClaims(row));
                })
                .forEach(rows::add);
        facts.coachLoads().stream().filter(java.util.Objects::nonNull)
                .map(row -> new FactRow(row.coachId(), row.displayName(),
                        claimValues(row.displayName(), row.studentCount(), row.upcomingAppointmentCount(),
                                row.trainingCount()),
                        claimNumbers(row.studentCount(), row.upcomingAppointmentCount(), row.trainingCount()),
                        loadRiskClaims(row)))
                .forEach(rows::add);
        facts.theoryPractice().stream().filter(java.util.Objects::nonNull)
                .map(row -> new FactRow(row.studentId(), row.displayName(),
                        claimValues(row.displayName(), subjectLabel(row.subject()), row.subject(), row.attempts(),
                                row.averageScore(), row.latestScore(), row.passRate(), row.wrongQuestionCount(),
                                row.wrongBookQuestionCount()),
                        theoryNumbers(row),
                        theoryRiskClaims(row)))
                .forEach(rows::add);
        facts.coachReviews().stream().filter(java.util.Objects::nonNull)
                .map(row -> new FactRow(row.coachId(), row.displayName(),
                        claimValues(row.displayName(), row.reviewCount(), row.averageCoachStars(),
                                row.recentAverageCoachStars()),
                        claimNumbers(row.reviewCount(), row.averageCoachStars(), row.recentAverageCoachStars()),
                        reviewRiskClaims(row)))
                .forEach(rows::add);
        // 2026-09-18（线上 run 129/131）：聚合行也必须是可引用的事实。
        //
        // 管理员图的交付物几乎全部建立在聚合指标上（入驻驾校数、教练/学员数、题库规模、
        // 报名漏斗、AI 失败率/降级率…），而这些恰恰来自 `aggregates`。此前 factRows 只覆盖
        // 人级行（studentRisks/coachLoads/theoryPractice/coachReviews），于是**每一句引用聚合数字的
        // 结论都必然被判"数字不在服务端事实中"**——run 131 那份内容正确的平台治理报告就是这样
        // 以 `第2行的数字 5 不在服务端事实中` 降级的。
        //
        // `deliveryAllowedTokens` 早就把 aggregates 放进了词表（第 252 行起），两处口径不一致
        // 才是真正的缺陷：词表认它、事实校验不认它。这里补齐，使"可引用"与"可核验"一致。
        facts.aggregates().stream().filter(java.util.Objects::nonNull)
                .map(row -> {
                    Set<String> claims = claimValues(row.category(), row.value(), row.count());
                    // 同一个 REJECTED 在考试聚合里是「未通过」、在报名聚合里是「已拒绝」，
                    // 因此类别必须与 value 一起参与状态标签（与 deliveryStatusTokens 同一口径）。
                    addStatusLabels(claims, row.category(), row.value());
                    return new FactRow(null, row.category(), claims,
                            claimNumbers(row.value(), row.count()), Set.of());
                })
                .forEach(rows::add);
        return rows;
    }

    /**
     * <strong>队列数</strong>（cohort numbers）：聚合事实行（{@link RoleAgentFactRows.AggregateRow}）
     * 给出的"这一批 N 个主体"的计数与比率。
     *
     * <p>它们与个人事实行有本质区别：{@code coach_count=5} 说的是"全校 5 名教练"，
     * 不是"某个教练的字段值"。因此 {@link DeliveryFacts} 把它们单独记下来，供数字判据在
     * 个人绑定的句子里放行（见 {@link #cellViolation} 的数字分支）——这正是 runs 355/384/403
     * 第16行 {@code 覆盖全部5名教练} 与 run 399 第29行 {@code 学员理论练习（26人次）}
     * 被判 {@code 数字 5/26 不在服务端事实中} 的原因。</p>
     */
    private Set<String> cohortNumbers(RoleAgentFactBundle trustedRoleData) {
        if (trustedRoleData == null) {
            return Set.of();
        }
        Set<String> numbers = new LinkedHashSet<>();
        for (RoleAgentFactRows.AggregateRow row : trustedRoleData.aggregates()) {
            if (row == null) {
                continue;
            }
            for (String number : claimNumbers(row.value(), row.count())) {
                numbers.add(numberKey(number));
            }
        }
        return numbers;
    }

    /**
     * 理论事实行可核验的数字集合：本行字段 + 错题本的题型/章节分布计数。
     *
     * <p><b>2026-09-19（线上 run 285）</b>：这些分布计数本来是 {@code WrongBookTool.Result} 针对
     * <em>该学员本人</em>算出来的，但在事实行上只以 {@code wrong_book_*} 聚合行的形式存在
     * （聚合行的 displayName 是类别名）。句子一旦点名学员（{@code 学员康诺波}），绑定就落到这一行，
     * 于是 24/19/3/14/8/2 全被判成"不在服务端事实中"。</p>
     *
     * <p>分布计数是集合形状，这里显式展开成独立参数：{@code claimNumbers(Object...)} 只在
     * <strong>唯一实参</strong>是数组时才接收数组，混在其它实参后面会被当成一个数组对象
     * （{@code String.valueOf(Integer[])} → {@code [Ljava.lang.Integer;@…}，正则一个数字都取不到）。</p>
     */
    private Set<String> theoryNumbers(RoleAgentFactRows.TheoryPracticeRow row) {
        Set<String> numbers = claimNumbers(row.subject(), row.attempts(), row.averageScore(), row.latestScore(),
                row.passRate(), row.wrongQuestionCount(), row.wrongBookQuestionCount());
        numbers.addAll(claimNumbers(row.wrongBookBreakdownCounts().toArray()));
        return numbers;
    }

    private Set<String> studentRiskClaims(RoleAgentFactRows.CoachStudentRiskRow row) {
        Set<String> claims = new HashSet<>();
        if (!row.coachAssigned()) {
            claims.addAll(Set.of("未绑定", "缺失", "风险", "优先", "关注"));
        }
        if (row.latestMockScore() != null && row.latestMockScore() < 60) {
            claims.addAll(Set.of("高", "高风险", "风险", "低分", "优先", "关注"));
        } else if (row.latestMockScore() != null && row.latestMockScore() < 80) {
            claims.addAll(Set.of("中", "中风险", "风险", "关注"));
        }
        if (row.lastAppointmentAt() == null || row.lastTrainingDate() == null) {
            claims.addAll(Set.of("缺失", "不足", "风险", "关注"));
        }
        if (row.latestExamStatus() != null && row.latestExamStatus().equalsIgnoreCase("FAILED")) {
            claims.addAll(Set.of("未通过", "风险", "优先", "关注"));
        }
        return claims;
    }

    private Set<String> loadRiskClaims(RoleAgentFactRows.CoachLoadRow row) {
        Set<String> claims = new HashSet<>();
        if (row.studentCount() >= 50 || row.upcomingAppointmentCount() >= 20) {
            claims.addAll(Set.of("高", "高风险", "风险", "优先", "关注"));
        } else if (row.studentCount() >= 30 || row.upcomingAppointmentCount() >= 10
                || row.trainingCount() == 0 && row.studentCount() > 0) {
            claims.addAll(Set.of("中", "中风险", "风险", "关注"));
        }
        return claims;
    }

    private Set<String> theoryRiskClaims(RoleAgentFactRows.TheoryPracticeRow row) {
        Set<String> claims = new HashSet<>();
        boolean high = row.latestScore() != null && row.latestScore() < 60
                || row.passRate() != null && row.passRate().compareTo(java.math.BigDecimal.valueOf(60)) < 0;
        boolean medium = row.latestScore() != null && row.latestScore() >= 60 && row.latestScore() < 80
                || row.wrongQuestionCount() > 0;
        if (high) {
            claims.addAll(Set.of("高", "高风险", "风险", "弱", "弱分数", "低分", "优先", "关注"));
        } else if (medium) {
            claims.addAll(Set.of("中", "中风险", "风险", "弱", "弱分数", "错题", "关注"));
        }
        return claims;
    }

    private Set<String> reviewRiskClaims(RoleAgentFactRows.CoachReviewRow row) {
        if (row.recentAverageCoachStars() != null
                && row.recentAverageCoachStars().compareTo(java.math.BigDecimal.valueOf(4)) < 0) {
            return Set.of("中", "中风险", "风险", "关注", "低分");
        }
        return Set.of();
    }

    private List<String> splitClauses(String candidate) {
        return java.util.Arrays.stream(candidate.split("[，。；、,;:：!?！？\\n\\r]+|(?<!\\d)\\.(?!\\d)"))
                .map(String::trim)
                .filter(clause -> !clause.isBlank())
                .toList();
    }

    private boolean containsPersonName(String clause, String displayName) {
        return displayName != null && !displayName.isBlank()
                && clause.contains(displayName);
    }

    private static String normalizeText(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).trim();
    }

    private Set<String> claimValues(Object... values) {
        Set<String> claims = new HashSet<>();
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            String text = String.valueOf(value);
            claims.add(normalizeText(text));
            addStatusLabels(claims, text);
            if (value instanceof Integer subject && (subject == 1 || subject == 4)) {
                claims.add(normalizeText(subjectLabel(subject)));
                claims.add(normalizeText(subjectChineseLabel(subject)));
            }
        }
        return claims;
    }

    /**
     * 状态字段值 -> 展示用状态标签。
     *
     * <p>{@code null} 状态字段不产生任何标签：{@link #deliveryStatusTokens} 会以"事实里没有这个状态"
     * 的语义对待它，而不是把空值当成一种状态。</p>
     *
     * <p><b>失败族必须同时授权「未通过」「失败」</b>（2026-09-19 线上 run 310（COACH）的
     * {@code 第17行的状态词 未通过 未被服务端事实支持}）：{@code STATUS_WORDS} 本来就含
     * {@code 失败} 与 {@code 未通过}，{@link #studentRiskClaims} 也把 {@code 未通过} 当作
     * {@code latestExamStatus = FAILED} 的风险词——服务端自己就用这两个词表达"考试没通过"。
     * 只授权 {@code 异常} 时，一份如实写"学员未通过/失败"的报告必然被拒，
     * 而 {@code 异常} 是运营口径的词，没人会用它描述学员的考试结果。
     * 只有<strong>确实表示失败</strong>的状态才扩进来：{@code PASSED}/{@code COMPLETED} 一类
     * 照旧不授权这两个词（配对用例锁定）。</p>
     */
    private void addStatusLabels(Set<String> claims, String value) {
        addStatusLabels(claims, null, value);
    }

    /**
     * 状态字段值 -> 展示用状态标签（<strong>按类别</strong>）。
     *
     * <p>{@code null} 状态字段不产生任何标签：{@link #deliveryStatusTokens} 会以"事实里没有这个状态"
     * 的语义对待它，而不是把空值当成一种状态。</p>
     *
     * <p><b>失败族必须同时授权「未通过」「失败」</b>（2026-09-19 线上 run 310（COACH）的
     * {@code 第17行的状态词 未通过 未被服务端事实支持}）：{@code STATUS_WORDS} 本来就含
     * {@code 失败} 与 {@code 未通过}，{@link #studentRiskClaims} 也把 {@code 未通过} 当作
     * {@code latestExamStatus = FAILED} 的风险词——服务端自己就用这两个词表达"考试没通过"。
     * 只授权 {@code 异常} 时，一份如实写"学员未通过/失败"的报告必然被拒，
     * 而 {@code 异常} 是运营口径的词，没人会用它描述学员的考试结果。
     * 只有<strong>确实表示失败</strong>的状态才扩进来：{@code PASSED}/{@code COMPLETED} 一类
     * 照旧不授权这两个词（配对用例锁定）。</p>
     *
     * <p><b>2026-09-19（线上 runs 230/310 的降级类）</b>：真实数据里非通过态的<em>考试</em>桶
     * 其实是 {@code REJECTED}（MySQL 实测 {@code biz_exam_registration.status} =
     * PASSED 99 / APPROVED 55 / SUBMITTED 25 / {@code REJECTED} 11），而它在旧映射里落到
     * {@code default}、一个标签都不产出——一份如实写"学员未通过"的报告因此被判
     * 「状态词 未通过 未被服务端事实支持」。同一个 {@code REJECTED} 在<strong>报名</strong>侧的含义
     * 却是"已拒绝"（驳回了这条报名），所以判据必须带上<em>类别</em>：只有考试类才授权 {@code 未通过}
     * （见 {@link #addRejectedLabels}）。</p>
     *
     * @param category 该状态所属的事实类别（聚合行的 {@code category}，学员风险行传
     *                 {@link #EXAM_STATUS_CATEGORY}）；{@code null} 表示类别未知
     */
    private void addStatusLabels(Set<String> claims, String category, String value) {
        if (value == null) {
            return;
        }
        switch (value.toUpperCase(Locale.ROOT)) {
            case "PENDING", "RUNNING" -> claims.add("待处理");
            case "SUBMITTED" -> claims.add("已提交");
            case "APPROVED" -> claims.add("已批准");
            case "COMPLETED", "PASSED", "SUCCEEDED", "SUCCESS" -> claims.add("已完成");
            case "FAILED", "ERROR", "TIMEOUT" -> claims.addAll(Set.of("异常", "失败", "未通过"));
            case "REJECTED" -> addRejectedLabels(claims, category);
            case "DEGRADED", "MISSING", "PARTIAL" -> claims.add("异常");
            case "ACTIVE", "READY", "OPEN", "ENABLED", "INDEXED", "NORMAL" -> claims.add("正常");
            case "INACTIVE", "DISABLED", "CLOSED" -> claims.add("未启用");
            default -> {
                // Unknown status labels remain constrained to the raw value.
            }
        }
    }

    /** 考试状态的类别名（聚合行的 {@code exam_status} 与学员风险行的 {@code latestExamStatus}）。 */
    private static final String EXAM_STATUS_CATEGORY = "exam_status";

    /** 考试类状态的全部类别写法（聚合列名与字段名两种形状）。 */
    private static final Set<String> EXAM_STATUS_CATEGORIES =
            Set.of(EXAM_STATUS_CATEGORY, "latestexamstatus");

    /**
     * {@code REJECTED} 的标签取决于它属于<strong>哪一类</strong>状态：考试被驳回就是"未通过"，
     * 报名被驳回是"已拒绝"。两者混为一谈正是本判据必须带上类别的原因——给 {@code REJECTED}
     * 统一授权 {@code 未通过} 会让一份"报名被驳回"的报告凭空获得"考试未通过"的说法。
     *
     * <p>「已拒绝」刻意确认过：{@code STATUS_WORDS} 里<strong>没有</strong>它（只有
     * 待处理/已提交/已批准/已完成），因此把它放进 claim 对交付物状态词门禁是
     * "无害但非必需"的——它进的是允许词表（{@link #deliveryAllowedTokens}），
     * 让摘要侧与交付物侧对同一个事实给出同一个说法。{@code 异常} 与失败族同口径保留。</p>
     */
    private void addRejectedLabels(Set<String> claims, String category) {
        claims.add("异常");
        if (isExamStatusCategory(category)) {
            claims.add("未通过");
            return;
        }
        claims.add("已拒绝");
    }

    /** 该类别名是否描述"考试状态"；只有考试类的 {@code REJECTED} 才等于「未通过」。 */
    private static boolean isExamStatusCategory(String category) {
        return category != null
                && EXAM_STATUS_CATEGORIES.contains(category.trim().toLowerCase(Locale.ROOT));
    }

    private Set<String> claimNumbers(Object... values) {
        Set<String> numbers = new HashSet<>();
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            Matcher matcher = NUMBER.matcher(String.valueOf(value));
            while (matcher.find()) {
                numbers.add(normalizeText(matcher.group()));
            }
        }
        return numbers;
    }

    private String subjectLabel(Integer subject) {
        return subject == null ? "" : "科目" + subject;
    }

    private String subjectChineseLabel(Integer subject) {
        return switch (subject == null ? 0 : subject) {
            case 1 -> "科目一";
            case 4 -> "科目四";
            default -> "";
        };
    }

    private record FactRow(
            Long stableId,
            String displayName,
            Set<String> claims,
            Set<String> numbers,
            Set<String> riskClaims) {
        private boolean claimsMatch(String clause) {
            Matcher matcher = NUMBER.matcher(clause);
            while (matcher.find()) {
                if (!numbers.contains(matcher.group().toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
            Matcher subjectMatcher = SUBJECT.matcher(clause);
            while (subjectMatcher.find()) {
                if (!claims.contains(subjectMatcher.group().toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
            String normalizedClause = clause.toLowerCase(Locale.ROOT);
            for (String riskWord : RISK_WORDS) {
                if (normalizedClause.contains(riskWord)
                        && !riskClaims.contains(riskWord.toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
            for (String statusWord : STATUS_WORDS) {
                String normalizedStatusWord = statusWord.toLowerCase(Locale.ROOT);
                if (normalizedClause.contains(normalizedStatusWord)
                        && !claims.contains(normalizedStatusWord)
                        && !riskClaims.contains(normalizedStatusWord)) {
                    return false;
                }
            }
            return true;
        }
    }

    private boolean isAllowedStatus(String status, Set<String> allowed) {
        String normalizedStatus = status.toLowerCase(Locale.ROOT);
        return allowed.stream().anyMatch(token -> token.contains(normalizedStatus));
    }

    private Set<String> numberSet(String value) {
        Set<String> numbers = new HashSet<>();
        Matcher matcher = NUMBER.matcher(value == null ? "" : value);
        while (matcher.find()) {
            // 与 delivery 路径同一口径：先归一再看集合是否相等（66.0 与 66 是同一个数）。
            numbers.add(numberKey(matcher.group()));
        }
        return numbers;
    }

    /** 允许 token 集里"本来就是数字"的那些 token 的归一化键集合（Minor 3 的比较基准）。 */
    private static Set<String> allowedNumbers(Set<String> allowed) {
        Set<String> numbers = new HashSet<>();
        for (String token : allowed) {
            if (token != null && NUMBER.matcher(token).matches()) {
                numbers.add(numberKey(token));
            }
        }
        return numbers;
    }

    private boolean consumeChineseRun(String run, Set<String> allowed) {
        List<String> vocabulary = new ArrayList<>(SAFE_WORDS);
        vocabulary.addAll(allowed);
        vocabulary.sort(Comparator.comparingInt(String::length).reversed());
        int offset = 0;
        while (offset < run.length()) {
            String match = null;
            for (String token : vocabulary) {
                if (!token.isBlank() && run.startsWith(token, offset)) {
                    match = token;
                    break;
                }
            }
            if (match == null) {
                return false;
            }
            offset += match.length();
        }
        return true;
    }

    private Set<String> normalizeAllowed(Set<String> allowedTokens) {
        Set<String> normalized = new HashSet<>();
        if (allowedTokens != null) {
            for (String token : allowedTokens) {
                if (token != null && !token.isBlank()) {
                    normalized.add(token.toLowerCase(Locale.ROOT));
                }
            }
        }
        return normalized;
    }

    private String safeFallback(String fallback) {
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(fallback == null ? "" : fallback);
        return bound(safe);
    }

    private String bound(String value) {
        String normalized = value == null ? "" : value.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (normalized.codePointCount(0, normalized.length()) <= 180) {
            return normalized;
        }
        return normalized.substring(0, normalized.offsetByCodePoints(0, 180));
    }
}
