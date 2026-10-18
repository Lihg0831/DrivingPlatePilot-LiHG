package com.jiakao.ydt.agent.role.service;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoleAgentExecutionBoundaryTest {

    @Test
    void rejectsNewWorkAfterShutdown() {
        RoleAgentExecutionBoundary boundary = new RoleAgentExecutionBoundary(1, 1);
        boundary.shutdown();

        assertThatThrownBy(() -> boundary.callWithinDeadline(
                () -> "should not run", System.nanoTime() + TimeUnit.SECONDS.toNanos(1)))
                .isInstanceOf(RoleAgentExecutionBoundary.DeadlineExceededException.class);
    }

    @Test
    void legacyFallbackUsesDaemonWorkers() {
        AtomicBoolean daemon = new AtomicBoolean();

        RoleAgentExecutionBoundary.fallback().callWithinDeadline(() -> {
            daemon.set(Thread.currentThread().isDaemon());
            return null;
        }, System.nanoTime() + TimeUnit.SECONDS.toNanos(1));

        assertThat(daemon.get()).isTrue();
    }

    @Test
    void nestedDeadlineUsesASeparateMdcAwareWorkerAndReleasesCapacity() throws Exception {
        RoleAgentExecutionBoundary boundary = new RoleAgentExecutionBoundary(1, 1);
        CountDownLatch nestedStarted = new CountDownLatch(1);
        CountDownLatch nestedInterrupted = new CountDownLatch(1);
        AtomicReference<String> outerThread = new AtomicReference<>();
        AtomicReference<String> nestedThread = new AtomicReference<>();
        AtomicReference<String> nestedRequestId = new AtomicReference<>();
        String previousRequestId = MDC.get("requestId");
        MDC.put("requestId", "boundary-test");
        try {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100);
            assertThatThrownBy(() -> boundary.callWithinDeadline(() -> {
                outerThread.set(Thread.currentThread().getName());
                return boundary.callWithinDeadline(() -> {
                    nestedThread.set(Thread.currentThread().getName());
                    nestedRequestId.set(MDC.get("requestId"));
                    nestedStarted.countDown();
                    try {
                        new CountDownLatch(1).await();
                    } catch (InterruptedException error) {
                        nestedInterrupted.countDown();
                        throw error;
                    }
                    return "unreachable";
                }, deadline);
            }, deadline)).isInstanceOf(RoleAgentExecutionBoundary.DeadlineExceededException.class);

            assertThat(nestedStarted.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(nestedInterrupted.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(nestedThread.get()).isNotEqualTo(outerThread.get());
            assertThat(nestedRequestId.get()).isEqualTo("boundary-test");
            assertThat(boundary.callWithinDeadline(() -> "independent",
                    System.nanoTime() + TimeUnit.SECONDS.toNanos(1))).isEqualTo("independent");
        } finally {
            if (previousRequestId == null) {
                MDC.remove("requestId");
            } else {
                MDC.put("requestId", previousRequestId);
            }
            boundary.shutdown();
        }
    }
}
