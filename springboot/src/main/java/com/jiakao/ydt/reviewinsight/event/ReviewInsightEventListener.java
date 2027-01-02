package com.jiakao.ydt.reviewinsight.event;

import com.jiakao.ydt.alert.event.CoachReviewSubmittedEvent;
import com.jiakao.ydt.observability.TraceMdcSupport;
import com.jiakao.ydt.reviewinsight.config.ReviewInsightProperties;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 评价提交后事务提交监听器：异步触发对应驾校、教练与全平台口碑缓存增量刷新。
 */
@Component
public class ReviewInsightEventListener {

    private static final Logger log = LoggerFactory.getLogger(ReviewInsightEventListener.class);

    private final ReviewInsightService reviewInsightService;
    private final ReviewInsightProperties properties;
    private final Executor executor;
    private final ThreadPoolExecutor ownedPool;

    @Autowired
    public ReviewInsightEventListener(
            ReviewInsightService reviewInsightService,
            ReviewInsightProperties properties) {
        this.reviewInsightService = Objects.requireNonNull(reviewInsightService, "reviewInsightService");
        this.properties = Objects.requireNonNull(properties, "properties");
        AtomicInteger seq = new AtomicInteger(1);
        this.ownedPool = new ThreadPoolExecutor(
                1, 2, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(64),
                r -> {
                    Thread t = new Thread(r, "review-insight-event-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.DiscardOldestPolicy());
        this.executor = this.ownedPool;
    }

    /** 仅供单元测试注入同步执行器。 */
    public ReviewInsightEventListener(
            ReviewInsightService reviewInsightService,
            ReviewInsightProperties properties,
            Executor executor) {
        this.reviewInsightService = Objects.requireNonNull(reviewInsightService, "reviewInsightService");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.executor = executor == null ? Runnable::run : executor;
        this.ownedPool = null;
    }

    @PreDestroy
    public void destroy() {
        if (ownedPool != null) {
            ownedPool.shutdownNow();
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCoachReviewSubmitted(CoachReviewSubmittedEvent event) {
        if (event == null || !properties.isEnabled()) {
            return;
        }
        try {
            executor.execute(TraceMdcSupport.wrap(() -> {
                try {
                    reviewInsightService.handleReviewSubmitted(event);
                } catch (Throwable ex) {
                    log.warn("review_insight_event_failed reviewId={} errorType={}",
                            event.reviewId(), ex.getClass().getSimpleName());
                }
            }));
        } catch (Throwable ex) {
            log.warn("review_insight_event_submit_failed errorType={}", ex.getClass().getSimpleName());
        }
    }
}
