package com.jiakao.ydt.agent.graph.model;

import com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.Objects;

/**
 * 一次图运行的模型调用预算（设计 §12.1）：整条图链路共享<strong>一个</strong>
 * deadline，每次模型调用从剩余预算里扣掉实际耗时。
 *
 * <p><b>为什么需要它</b>：同步入口只有 40 秒，全量扇出按 11 次调用核算；若没有共享预算，
 * 每个专家都能各自拿着完整预算慢跑，最后一个专家之后的 final author 必然没有时间，
 * 运行会以“交付物为空”而不是“明确降级”收场。共享预算把这件事变成可预判、可断言的资源。</p>
 *
 * <p><b>契约</b>（{@code SyncLatencyBudgetTest} 逐条断言）：</p>
 * <ol>
 *   <li>每次调用的 timeout 精确等于 {@code min(25s, 剩余预算 × 0.6)}；</li>
 *   <li>该 timeout 从剩余预算扣除，调用结束后只归还<em>没用掉</em>的部分；</li>
 *   <li>算出的额度低于 {@link #MINIMUM_VIABLE_TIMEOUT}（1 秒）时直接拒绝调用
 *       （{@link com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException}）、
 *       <strong>完全不联系 provider</strong>，并把剩余预算原样留着——
 *       即“宁可拒绝一次负担不起的调用，也不要开始一次完不成的生成”。</li>
 * </ol>
 *
 * <p><b>这个门槛到底保证了什么（以及不保证什么）</b>：两条结构性事实而不是“尽量”——
 * 其一，{@code × 0.6} 这个系数保证任何一次调用最多拿走剩余预算的 60%，剩余部分始终大于
 * 那一次 timeout 本身；其二，{@link #MINIMUM_VIABLE_TIMEOUT}（1 秒）是一道门槛，
 * 剩余预算低于 {@code 1s ÷ 0.6 ≈ 1666.67ms} 时算不出可用额度、任何调用都被拒绝，
 * 因此一个专家<strong>不可能把预算耗尽到连一次调用都发起不了</strong>。</p>
 *
 * <p><b>它不保证“final author 一定拿得到一次完整生成”——这一条已由本类实现</b>：
 * {@link #withFinalAuthorReserve} 从建上下文那一刻起就把一段额度<strong>预扣</strong>给作者，
 * 专家的公式永远算不出它，只有作者本人的 {@link #reserve} 才能把它并回可用额度。
 * 门槛（{@link #MINIMUM_VIABLE_TIMEOUT}）防的是<em>耗尽</em>，预留防的是<em>抢占作者的那一段</em>。</p>
 *
 * <p><b>历史（2026-09-18 修正）</b>：这里曾写着“本类<strong>不做</strong>为 final author 预留专属额度，
 * 最后一次机会的语义是降级出口而不是预留”，而同文件 {@code reserve()} 的行内注释却写着
 * “把剩余预算原样留给 final author”。两句互斥，且当时谁都没有被实现——真实运行因此连续两次
 * 以“作者空白”降级（school 图 run 89/90：作者拿到 8~14 秒，都没产出交付物）。
 * 现在按后者实现，并按真实轨迹把预留做成<strong>按图可配</strong>的
 * {@code guardrails.finalAuthorReserveMillis}。</p>
 *
 * <p><b>线程安全</b>：预算由框架的并行分支共享，所以保留、归还与推进全部在一个监视器里完成。
 * {@code AgentTrajectoryRecorder} 的“delta 与写入原子成对”需要同一个临界区，
 * 两处都是为并行相邻的记账准备的（Task 4 遗留项）。</p>
 */
@Slf4j
public final class AgentGraphRunContext {

    /** 设计 §12.1 的同步缺省预算。 */
    public static final Duration SYNC_DEADLINE = Duration.ofSeconds(40);

    /** 单次调用 timeout 的上限：{@code min(25s, …)} 里的 25 秒。 */
    public static final Duration MAX_TIMEOUT = Duration.ofSeconds(25);

    /** 每次调用最多拿走剩余预算的比例：{@code min(25s, 剩余预算 × 0.6)}。 */
    public static final double TIMEOUT_FACTOR = 0.6d;

    /**
     * 单次调用的<strong>最小可用 timeout</strong>（Controller 裁定，设计 §12.1）：算出来的额度低于它时
     * 这次调用根本不允许开始，直接在联系 provider 之前以
     * {@link com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException} 失败。
     *
     * <p><b>为什么是 1 秒</b>：§12.1 的意图是“宁可拒绝一次负担不起的调用，也不要开始一次完不成的生成”。
     * 1 秒是能被当作一次真实 provider 往返的最小额度，也让 brief Step 1 的场景自洽：
     * 40 秒预算里已消耗 39 秒时 {@code min(25s, 1s × 0.6) = 600ms < 1s}，因此该调用被拒、
     * provider 完全不被触碰（它看到的 timeout 为 0，满足 {@code < 1s}）。</p>
     *
     * <p>由此导出“可以开始一次调用”的最小剩余预算：{@code 1s ÷ 0.6 ≈ 1666.67ms}——
     * 低于它的预算永远算不出 ≥ 1 秒的额度，因此不会有任何调用被发起。</p>
     */
    public static final Duration MINIMUM_VIABLE_TIMEOUT = Duration.ofSeconds(1);

    private final Duration totalBudget;
    /** final author 的专属预留（从 {@link #totalBudget} 预扣）；无作者图为 {@link Duration#ZERO}。 */
    private final Duration finalAuthorReserve;
    /** 唯一有权动用 {@link #finalAuthorReserve} 的节点名；无预留时为 {@code null}。 */
    private final String finalAuthor;
    private Duration deadline;
    private Duration reserved = Duration.ZERO;
    private int callsGranted;

    private AgentGraphRunContext(Duration budget) {
        this(budget, null, Duration.ZERO);
    }

    private AgentGraphRunContext(Duration budget, String finalAuthor, Duration finalAuthorReserve) {
        if (budget == null || budget.isZero() || budget.isNegative()) {
            throw new IllegalArgumentException("运行 deadline 必须为正数: " + budget);
        }
        Duration reserve = finalAuthorReserve == null ? Duration.ZERO : finalAuthorReserve;
        this.totalBudget = budget;
        // 预留是"预扣"：普通调用可用的预算从建上下文那一刻起就不含它。
        this.deadline = budget.minus(reserve);
        this.finalAuthor = finalAuthor;
        this.finalAuthorReserve = reserve;
    }

    /** §12.1 的同步缺省预算（40 秒）。 */
    public static AgentGraphRunContext sync() {
        return of(SYNC_DEADLINE);
    }

    /** 指定整份运行预算；非正数直接失败，避免“0 秒预算”静默变成永不超时。 */
    public static AgentGraphRunContext of(Duration budget) {
        return new AgentGraphRunContext(budget);
    }

    /**
     * 指定整份运行预算，并为 final author 预留一段<strong>专属</strong>额度。
     *
     * <p><b>为什么需要它</b>（2026-09-18 真实轨迹）：专家与 Supervisor 走完 17 次调用花掉 16~21 秒，
     * final author 才拿到手时只剩 8~14 秒；而作者的调用天然是本图最重的一次（要把各专家的摘要写成
     * 整份报告，prompt 最大、生成最长），于是它连续两次都没能在额度内产出交付物——运行以"作者空白"
     * 降级收场。{@code min(25s, 剩余 × 0.6)} 这条公式只保证"不发生额度耗尽"，不保证"最后一位作者
     * 拿得到一次完整生成"；本方法补的就是后者。</p>
     *
     * <p><b>语义</b>：预留从总预算里<em>预扣</em>，{@link #remaining()} 只反映非预留部分，因此普通专家
     * 无论怎么花都碰不到它；只有 {@code agent} 恰好等于 {@code finalAuthor} 的那次调用，可用额度才会
     * 重新并入预留（见 {@link #reserve}）。</p>
     *
     * @param budget             整份运行预算
     * @param finalAuthor        unique 有权动用预留的节点名
     * @param finalAuthorReserve 预留额度；必须为正且<strong>严格小于</strong>整份预算
     */
    public static AgentGraphRunContext withFinalAuthorReserve(
            Duration budget, String finalAuthor, Duration finalAuthorReserve) {
        AgentGraphRunContext context = new AgentGraphRunContext(budget);
        if (finalAuthorReserve == null || finalAuthorReserve.isZero() || finalAuthorReserve.isNegative()) {
            throw new IllegalArgumentException(
                    "final author 预留必须为正数: " + finalAuthorReserve);
        }
        if (finalAuthor == null || finalAuthor.isBlank()) {
            throw new IllegalArgumentException("final author 预留必须指明节点名");
        }
        if (finalAuthorReserve.compareTo(budget) >= 0) {
            throw new IllegalArgumentException(
                    "final author 预留必须小于整份预算，否则普通专家永远算不出可用额度: "
                            + finalAuthorReserve + " >= " + budget);
        }
        // 注意：预扣发生在构造器里（deadline = budget - reserve），这里必须传整份预算，
        // 否则预留会被减两次。
        return new AgentGraphRunContext(budget, finalAuthor, finalAuthorReserve);
    }

    /**
     * 构造一个<strong>已经消耗过一段时间</strong>的运行预算。
     *
     * <p>它是测试与重放场景的构造入口（例如“40 秒预算里已花掉 39 秒”），让这类场景一行表达，
     * 而不必先建上下文再调 {@link #advance}。<strong>生产路径只从</strong> {@link #sync()} 或
     * {@link #of} 起步，随后由 {@link #reserve}/{@link #release} 推进。</p>
     *
     * @param budget   整份运行预算
     * @param consumed 已经消耗的时间；不能为负，也不能超过整份预算
     */
    public static AgentGraphRunContext afterConsuming(Duration budget, Duration consumed) {
        Objects.requireNonNull(consumed, "consumed");
        Objects.requireNonNull(budget, "budget");
        if (consumed.isNegative() || consumed.compareTo(budget) > 0) {
            throw new IllegalArgumentException("已消耗时间必须在 [0, 整份预算] 区间内: " + consumed);
        }
        AgentGraphRunContext context = new AgentGraphRunContext(budget);
        context.advance(consumed);
        return context;
    }

    /** 本次运行的总预算（不随消耗变化）。 */
    public Duration totalBudget() {
        return totalBudget;
    }

    /**
     * final author 的专属预留额度；没有预留时为 {@link Duration#ZERO}。
     *
     * <p>它已经被从 {@link #totalBudget()} 预扣，因此
     * {@code remaining()} 与它相加才是任意一次调用理论上可用的上限。</p>
     */
    public Duration finalAuthorReserve() {
        return finalAuthorReserve;
    }

    /** 尚未被任何调用持有的预算；持有中的额度已经扣除（<strong>不含</strong> final author 预留）。 */
    public synchronized Duration remaining() {
        return deadline;
    }

    /** 此刻被在途调用持有的额度合计。 */
    public synchronized Duration reserved() {
        return reserved;
    }

    /** 已经授出过额度的调用次数（含最终失败的调用）。 */
    public synchronized int callsGranted() {
        return callsGranted;
    }

    /**
     * 模拟推进：把已经花掉的时间记进预算。
     *
     * <p><b>可见性说明</b>：本方法是时间相关行为的模拟缝（测试、重放、诊断），生产运行路径
     * <strong>不调用它</strong>——生产路径靠 {@link #release} 归还“没用掉”的部分来推进预算。
     * 之所以保留 {@code public}：测试与重放代码在别的包，而把 deadline 做成可注入的时钟会
     * 让 {@link #reserve}/{@link #release} 的原子性更难保证。负数表示把预算调回更早的状态
     * （只用于构造测试场景）；常规场景请优先用 {@link #afterConsuming}。</p>
     */
    public synchronized void advance(Duration consumed) {
        Objects.requireNonNull(consumed, "consumed");
        deadline = deadline.minus(consumed);
    }

    /**
     * 调用前保留额度：{@code timeout = min(25s, 剩余预算 × 0.6)}。
     *
     * @return 授出的额度（调用方必须原样用于 {@link #release}）
     * @throws com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException 按公式算出的额度低于
     *         {@link #MINIMUM_VIABLE_TIMEOUT}（1 秒），即剩余预算低于 {@code ≈1666.67ms}
     */
    public synchronized Reservation reserve(String graphId, String agent) {
        // final author 来临时，它的专属预留重新并入可用额度；其他节点只看非预留部分。
        // 这是"作者一定有额度"的唯一实现点：预留从建上下文起就被预扣，任何专家都算不出它，
        // 因此不可能被提前花掉。
        //
        // 2026-09-18 实测修正：作者必须拿到**足额**预留，不能再被 ×0.6 打一次折。
        // 此前算的是 timeoutFor(deadline + reserve)，两处都不对——
        //   1. ×0.6 还在，15 秒预留实际只授出 9 秒；
        //   2. "deadline + reserve" 的相加从未生效：专家与作者写的是同一个 deadline，
        //      专家花掉的部分早已扣走。
        // 结果是作者仍然拿不到额度：线上 run 97 走 120 秒异步道、17 次调用、21.8 秒，
        // 交付物依旧是"未产出交付物"。预留的意义就是"这一份不会被打折"，因此这里取
        // max(公式值, 预留)，而不是把预留塞进公式。
        Duration available = isFinalAuthor(agent) ? deadline.plus(finalAuthorReserve) : deadline;
        long granted = requiredNanos(timeoutFor(available));
        if (isFinalAuthor(agent)) {
            granted = Math.max(granted, requiredNanos(finalAuthorReserve));
        }
        // 最小可用额度：这次调用本身至少要够一次真实 provider 往返；不足就拒绝调用、
        // 完全不联系 provider，并把剩余预算原样留着。
        // 拒绝不扣预算，因此后面的调用不会被一次被拒的调用提前花掉额度。
        //
        // 2026-09-18 修正（线上 run 99）：判据必须用**本次调用自己的可用额度**（上面的 available），
        // 而不是"整条运行是否还有钱"。此前这里只看这次算出的额度，语义上没错，但当时 available 对
        // 作者也仍走 ×0.6 公式、且 `deadline + reserve` 的相加从未生效，于是作者哪怕预留完好也拿不到
        // 额度；反过来若把作者的预留也算作"全局还有钱"，专家就能靠它继续跑，把预留悄悄花光。
        // 现在的分工：专家只用非预留道（不足即被拒，但这**不**会终结图——见下面 exhausted 的语义），
        // 作者用 non-reserved + 预留，且预留是每次作者调用都可动用的下限。
        if (granted < requiredNanos(MINIMUM_VIABLE_TIMEOUT)) {
            throw exhausted(graphId, agent);
        }
        Duration grantedDuration = Duration.ofNanos(granted);
        deadline = deadline.minusNanos(granted);
        reserved = reserved.plusNanos(granted);
        callsGranted++;
        return new Reservation(grantedDuration);
    }

    /** 这次调用是否有权动用 final author 预留。 */
    private boolean isFinalAuthor(String agent) {
        return finalAuthor != null && finalAuthor.equals(agent);
    }

    /**
     * 调用结束后归还<em>没用掉</em>的额度。
     *
     * <p>归还量是 {@code granted - consumed}：失败的调用不归还（它已经吃掉了自己那段时间），
     * 因此“provider 卡住”不会让预算凭空回来。</p>
     */
    public synchronized void release(Reservation reservation, Duration consumed) {
        Objects.requireNonNull(reservation, "reservation");
        long granted = requiredNanos(reservation.granted());
        long spent = consumed == null || consumed.isNegative() ? 0L : Math.min(requiredNanos(consumed), granted);
        long unused = granted - spent;
        reserved = reserved.minusNanos(granted);
        if (reserved.isNegative()) {
            reserved = Duration.ZERO;
        }
        deadline = deadline.plusNanos(unused);
    }

    /** 按 §12.1 的公式计算 timeout：{@code min(25s, remaining × 0.6)}。 */
    public static Duration timeoutFor(Duration remaining) {
        Objects.requireNonNull(remaining, "remaining");
        if (remaining.isNegative()) {
            return Duration.ZERO;
        }
        Duration scaled = Duration.ofNanos((long) (remaining.toNanos() * TIMEOUT_FACTOR));
        return scaled.compareTo(MAX_TIMEOUT) > 0 ? MAX_TIMEOUT : scaled;
    }

    /**
     * 这个节点理论上最多能拿到多长的单次等待窗口（**上限口径**，不预留、不消耗预算）。
     *
     * <p>它只用于一件事：给 provider 的 HTTP 客户端设定一个不小于调用方的等待窗口，
     * 让"是我们主动放弃"与"传输层自己先断了"不再混在一起。</p>
     *
     * <p><b>为什么 final author 与专家不同（2026-09-18 实测）</b>：作者的一次调用要写完整份报告，
     * 实测需要 30 秒以上，而 {@link #MAX_TIMEOUT} 的 25 秒上限把它和"读一次档案"这种廉价调用
     * 一视同仁——线上 runs 123/124/125 全部表现为"作者拿到 25 秒窗口、provider 没写完就被放弃"。
     * 作者本来就握有专属预留，因此它的等待窗口上限取 {@code max(25s, 预留)}。</p>
     */
    public synchronized Duration maxWaitWindow(String agent) {
        if (!isFinalAuthor(agent)) {
            return MAX_TIMEOUT;
        }
        return finalAuthorReserve.compareTo(MAX_TIMEOUT) > 0 ? finalAuthorReserve : MAX_TIMEOUT;
    }

    private DeadlineExceededException exhausted(String graphId, String agent) {
        // 2026-09-18：拒绝时把**记账状态**写进日志。线上反复出现"墙钟只跑了 47 秒、其中模型时间
        // 17 秒，预算却报 0ms"的形状，而异常只带一个 remaining，无法判断时间到底花在哪：
        // 是额度被授出后从未归还（reserved 大），还是真的消耗掉了（reserved 小）。
        // 这两个数一对比就能定位，因此在这里留下它们——日志只写数值，不含任何业务文本。
        log.warn("ai_agent_run_budget_exhausted graph={} agent={} remaining={}ms reserved={}ms"
                        + " grantedCalls={} totalBudget={}ms reserveForAuthor={}ms",
                graphId, agent, deadline.toMillis(), reserved.toMillis(), callsGranted,
                totalBudget.toMillis(), finalAuthorReserve.toMillis());
        return new DeadlineExceededException(graphId, agent, deadline, MINIMUM_VIABLE_TIMEOUT);
    }

    /** 纳秒表示；{@link Duration#toNanos()} 在溢出时抛 ArithmeticException，这里直接暴露。 */
    private static long requiredNanos(Duration duration) {
        return duration.toNanos();
    }

    /** 已授出、尚未归还的额度。 */
    public record Reservation(Duration granted) {

        public Reservation {
            Objects.requireNonNull(granted, "granted");
        }
    }
}
