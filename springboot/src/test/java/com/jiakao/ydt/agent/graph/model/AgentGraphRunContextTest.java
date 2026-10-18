package com.jiakao.ydt.agent.graph.model;

import com.jiakao.ydt.agent.graph.runtime.DeadlineExceededException;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AgentGraphRunContext} 的预算记账合同：保留 → 消耗 → 归还，以及 1 秒最小可用额度门槛。
 *
 * <p>{@code SyncLatencyBudgetTest} 从模型调用侧断言同一套行为；这里直接从上下文侧锁定
 * 保留/归还的算术与 {@link AgentGraphRunContext#afterConsuming} 这个测试构造入口。</p>
 */
class AgentGraphRunContextTest {

    private static final Duration BUDGET = Duration.ofSeconds(40);

    @Test
    void reserveGrantsSixtyPercentAndReleaseRefundsOnlyTheUnusedPart() {
        AgentGraphRunContext context = AgentGraphRunContext.of(BUDGET);

        AgentGraphRunContext.Reservation reservation = context.reserve("graph", "expert");

        // min(25s, 40s × 0.6) = 24s
        assertThat(reservation.granted()).isEqualTo(Duration.ofSeconds(24));
        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(16));
        assertThat(context.reserved()).isEqualTo(Duration.ofSeconds(24));

        // 只花掉 4 秒：归还 20 秒，最终剩余 36 秒。
        context.release(reservation, Duration.ofSeconds(4));

        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(36));
        assertThat(context.reserved()).isZero();
        assertThat(context.callsGranted()).isEqualTo(1);
    }

    @Test
    void aFailedCallKeepsItsWholeGrant() {
        AgentGraphRunContext context = AgentGraphRunContext.of(BUDGET);
        AgentGraphRunContext.Reservation reservation = context.reserve("graph", "expert");

        // 失败路径由 TracedChatModel 用 granted 作为 consumed 归还：整份额度都算消耗掉。
        context.release(reservation, reservation.granted());

        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(16));
        assertThat(context.reserved()).isZero();
    }

    @Test
    void refusedCallsDoNotDeductBudgetAndNeverTouchTheProvider() {
        AgentGraphRunContext context = AgentGraphRunContext.afterConsuming(BUDGET, Duration.ofMillis(39_167));

        assertThat(context.remaining()).isEqualTo(Duration.ofMillis(833));
        assertThatThrownBy(() -> context.reserve("graph", "expert"))
                .isInstanceOf(DeadlineExceededException.class)
                .satisfies(failure -> assertThat(((DeadlineExceededException) failure).remaining())
                        .isEqualTo(Duration.ofMillis(833)));

        assertThat(context.remaining())
                .as("被拒的保留不扣预算：额度原样留给 final author")
                .isEqualTo(Duration.ofMillis(833));
        assertThat(context.callsGranted())
                .as("被拒的调用不计入已授出次数")
                .isZero();
    }

    @Test
    void afterConsumingRejectsValuesOutsideTheBudget() {
        assertThatThrownBy(() -> AgentGraphRunContext.afterConsuming(BUDGET, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentGraphRunContext.afterConsuming(BUDGET, Duration.ofSeconds(41)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(AgentGraphRunContext.afterConsuming(BUDGET, BUDGET).remaining()).isZero();
    }

    @Test
    void advanceIsTheExplicitSimulationSeamAndSupportsGoingBack() {
        AgentGraphRunContext context = AgentGraphRunContext.of(BUDGET);

        context.advance(Duration.ofSeconds(30));
        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(10));

        context.advance(Duration.ofSeconds(-30));
        assertThat(context.remaining()).isEqualTo(BUDGET);
        assertThat(context.totalBudget())
                .as("总预算不随消耗变化")
                .isEqualTo(BUDGET);
    }

    @Test
    void nonPositiveBudgetIsRejectedInsteadOfBecomingNeverTimeout() {
        assertThatThrownBy(() -> AgentGraphRunContext.of(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentGraphRunContext.of(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------
    // 2026-09-18：final author 专属预留（设计 §12.1「预算不足时优先保证 final author 的一次完整生成」）
    //
    // 真实轨迹（school 图 run 89/90）：专家与路由把 40 秒花到 16~21 秒处，作者才拿到手，只剩 8~14 秒；
    // 而作者的调用天然最重（要写整份报告），两次都没产出交付物。下面三条把"作者一定有额度"钉成算术。
    // ------------------------------------------------------------------

    /** 预留从总预算里预先扣掉：普通专家永远看不到它。 */
    @Test
    void theFinalAuthorReserveIsCarvedOutOfTheBudgetAndInvisibleToExperts() {
        AgentGraphRunContext context = AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, "t9_author", Duration.ofSeconds(15));

        assertThat(context.remaining())
                .as("普通调用可用的只有 40s - 15s 预留")
                .isEqualTo(Duration.ofSeconds(25));
        assertThat(context.finalAuthorReserve())
                .as("预留额度可被查询，用于诊断与护栏")
                .isEqualTo(Duration.ofSeconds(15));
    }

    /** 专家最多只能花到 60% 上限：{@code min(25s, 25s × 0.6) = 15s}。 */
    @Test
    void expertsCanOnlySpendTheNonReservedPart() {
        AgentGraphRunContext context = AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, "t9_author", Duration.ofSeconds(15));

        AgentGraphRunContext.Reservation reservation = context.reserve("graph", "t9_expert");

        assertThat(reservation.granted()).isEqualTo(Duration.ofSeconds(15));
        assertThat(context.remaining())
                .as("专家之后仍然剩 10s 非预留预算")
                .isEqualTo(Duration.ofSeconds(10));
    }

    /** 作者来临时，预留重新并入可用额度——这是本机制存在的唯一理由。 */
    @Test
    void theFinalAuthorCanSpendItsOwnReserveWhenTheRestIsGone() {
        AgentGraphRunContext context = AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, "t9_author", Duration.ofSeconds(15));
        AgentGraphRunContext.Reservation expert = context.reserve("graph", "t9_expert");
        context.release(expert, Duration.ofSeconds(15));

        assertThat(context.remaining()).isEqualTo(Duration.ofSeconds(10));

        AgentGraphRunContext.Reservation author = context.reserve("graph", "t9_author");

        assertThat(author.granted())
                .as("作者可用 = 非预留 10s + 预留 15s = 25s，再取 60%")
                .isEqualTo(Duration.ofSeconds(15));
    }

    /**
     * <strong>2026-09-18 实测缺陷</strong>：作者的预留必须<strong>足额</strong>授出，
     * 不能被 {@code × 0.6} 再打一次折。
     *
     * <p>此前 {@code reserve()} 对作者算的是 {@code timeoutFor(deadline + reserve)}
     * ——既然后面那个 {@code × 0.6} 还在，15 秒的"预留"实际只能授出 9 秒。而
     * {@code deadline + reserve} 这个"相加"也从未真正生效：专家和作者写的是同一个
     * {@code deadline}，专家花掉的那部分早就从 deadline 里扣走了。于是"作者一定有额度"
     * 这句承诺在算术上是空的——线上 run 97 用 120 秒的异步道、17 次调用、21.8 秒，
     * 作者依然拿不到可用额度。</p>
     */
    @Test
    void theFinalAuthorIsGrantedItsFullReserveNotSixtyPercentOfIt() {
        // 只留 15 秒给作者（预算 20 秒、预留 15 秒 → 非预留 5 秒）：
        // 此时公式算出的额度是 min(25s, 20s × 0.6) = 12 秒，低于预留，因此必须补足到 15 秒。
        AgentGraphRunContext context = AgentGraphRunContext.withFinalAuthorReserve(
                Duration.ofSeconds(20), "t9_author", Duration.ofSeconds(15));

        AgentGraphRunContext.Reservation author = context.reserve("graph", "t9_author");

        assertThat(author.granted())
                .as("预留是下限：公式给的 12 秒不足 15 秒时必须补足到 15 秒")
                .isEqualTo(Duration.ofSeconds(15));
    }

    /**
     * 公式给出更多时用公式：预留只是<strong>下限</strong>，不是上限。
     *
     * <p>注意作者看到的是"非预留剩余 + 预留"＝整份预算（{@code 35s + 5s = 40s}），因此公式给出
     * {@code min(25s, 40s × 0.6) = 24s}。这条断言锁住"预留不会反过来压低作者的额度"——
     * 早期实现把 {@code deadline + reserve} 塞进公式又乘 0.6，才会出现"15 秒预留给 9 秒"。</p>
     */
    @Test
    void theFinalAuthorStillGetsMoreThanTheReserveWhenTheFormulaAllowsIt() {
        AgentGraphRunContext context = AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, "t9_author", Duration.ofSeconds(5));

        AgentGraphRunContext.Reservation author = context.reserve("graph", "t9_author");

        assertThat(author.granted())
                .as("min(25s, (35s + 5s) × 0.6) = 24 秒 > 5 秒预留，因此用公式值")
                .isEqualTo(Duration.ofSeconds(24));
    }

    /**
     * 共享道空、但作者预留完好的分工：专家的调用被拒，而<strong>作者仍然拿得到足额预留</strong>。
     *
     * <p>这条断言锁住的是"预留不会被专家悄悄花光"：拒绝不扣预算，因此一次被拒的专家调用不会
     * 影响作者后面能拿到多少。</p>
     *
     * <p><b>已知缺口（未修，需要单独决策）</b>：被拒的调用抛 {@code DeadlineExceededException}，
     * 而 {@code AgentGraphRegistry.degradeAfterAbort} 会把它归类成 {@code maxDeadline} 并
     * <strong>终止整张图</strong>。因此"共享道见底"仍然会让作者轮不到——线上 run 99 就是这样：
     * 护栏在 Supervisor 的路由调用上触发，轨迹里没有 {@code operations_author} 的任何事件。
     * 要真正让作者总是有机会，需要把"单次调用被拒"与"整条运行耗尽"分开表达（例如让被拒的
     * 非作者调用返回空回复、图继续走到作者），那是出口层的语义变更，不在本次范围内。</p>
     */
    @Test
    void aDrainedSharedBudgetRefusesExpertsButStillPaysTheAuthor() {
        // 预算 20 秒、预留 15 秒 → 非预留 5 秒；把它全部花光。
        AgentGraphRunContext context = AgentGraphRunContext.withFinalAuthorReserve(
                Duration.ofSeconds(20), "t9_author", Duration.ofSeconds(15));
        context.advance(context.remaining());

        assertThat(context.remaining()).isZero();
        assertThatThrownBy(() -> context.reserve("graph", "t9_expert"))
                .as("共享道空了，专家这一次发不出调用")
                .isInstanceOf(DeadlineExceededException.class);
        assertThat(context.reserve("graph", "t9_author").granted())
                .as("被拒的调用不扣预算，因此作者仍拿得到足额预留")
                .isEqualTo(Duration.ofSeconds(15));
    }

    /** 没有预留时，行为与今天逐字相同（存量测试不受影响）。 */
    @Test
    void withoutAReserveTheArithmeticIsUnchanged() {
        AgentGraphRunContext context = AgentGraphRunContext.of(BUDGET);

        assertThat(context.finalAuthorReserve()).isZero();
        assertThat(context.reserve("graph", "t9_author").granted()).isEqualTo(Duration.ofSeconds(24));
    }

    /**
     * 坏预留必须在建预算时就失败：预留 ≥ 整份预算会让普通调用永远算不出额度（40 秒预算配 40 秒预留
     * ＝ 专家一次都发不出调用），那是一个静默的"图完全跑不动"，不能留到运行时才发现。
     */
    @Test
    void aReserveThatWouldStarveEveryOtherCallIsRejected() {
        assertThatThrownBy(() -> AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, "t9_author", BUDGET))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, "t9_author", Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, "t9_author", Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, "  ", Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentGraphRunContext.withFinalAuthorReserve(
                BUDGET, null, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
