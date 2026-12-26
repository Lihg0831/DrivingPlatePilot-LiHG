package com.jiakao.ydt.copilot.service;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagSearchService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 共享文档知识库（DOCUMENT 集合）有界超时 + 60 秒熔断检索器，供 #6A 与 #8A 复用。
 *
 * <p>调用前先判断 {@code aiRagProperties.isEnabled() && ragSearchService != null}，
 * 未启用时 0 分配直接返空且不误触熔断；查询词先脱敏截断至 {@code <= 200} 字符后再送往向量检索；
 * 超时或异常立即 {@code cancel(true)}、恢复中断位并进入 60 秒熔断窗口。</p>
 */
@Component
public class DocumentRagSnippetLookup {

    private static final Logger log = LoggerFactory.getLogger(DocumentRagSnippetLookup.class);
    public static final long DEFAULT_TIMEOUT_MS = 2_500L;
    public static final long CIRCUIT_OPEN_SECONDS = 60L;
    public static final int MAX_QUERY_CHARS = 200;
    public static final int MAX_SNIPPETS = 2;
    public static final int MAX_SNIPPET_CHARS = 260;
    private static final int MAX_TITLE_CHARS = 64;

    @Nullable
    private final AiRagProperties aiRagProperties;
    @Nullable
    private final RagSearchService ragSearchService;
    private final Clock clock;
    private final ExecutorService executor;
    private final boolean ownsExecutor;
    private volatile Instant circuitOpenUntil = Instant.EPOCH;

    @Autowired
    public DocumentRagSnippetLookup(
            ObjectProvider<AiRagProperties> aiRagPropertiesProvider,
            ObjectProvider<RagSearchService> ragSearchServiceProvider) {
        this(
                aiRagPropertiesProvider == null ? null : aiRagPropertiesProvider.getIfAvailable(),
                ragSearchServiceProvider == null ? null : ragSearchServiceProvider.getIfAvailable(),
                Clock.systemUTC(),
                null);
    }

    public DocumentRagSnippetLookup(
            @Nullable AiRagProperties aiRagProperties,
            @Nullable RagSearchService ragSearchService,
            @Nullable Clock clock,
            @Nullable ExecutorService executor) {
        this.aiRagProperties = aiRagProperties;
        this.ragSearchService = ragSearchService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        if (executor != null) {
            this.executor = executor;
            this.ownsExecutor = false;
        } else {
            AtomicInteger seq = new AtomicInteger(1);
            this.executor = new ThreadPoolExecutor(
                    2,
                    4,
                    30L,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(16),
                    r -> {
                        Thread t = new Thread(r, "doc-rag-lookup-" + seq.getAndIncrement());
                        t.setDaemon(true);
                        return t;
                    },
                    new ThreadPoolExecutor.AbortPolicy());
            this.ownsExecutor = true;
        }
    }

    @PreDestroy
    public void destroy() {
        if (ownsExecutor) {
            executor.shutdownNow();
        }
    }

    public List<DocumentSnippet> lookup(String rawQuery, @Nullable Integer subject, long timeoutMs) {
        if (aiRagProperties == null || !aiRagProperties.isEnabled() || ragSearchService == null) {
            return List.of();
        }
        if (rawQuery == null || rawQuery.isBlank()) {
            return List.of();
        }
        Instant now = clock.instant();
        if (now.isBefore(circuitOpenUntil)) {
            return List.of();
        }

        String safeQuery = sanitizeAndTruncate(rawQuery, MAX_QUERY_CHARS);
        if (safeQuery.isEmpty()) {
            return List.of();
        }

        Integer normalizedSubject = normalizeSubject(subject);
        long effectiveTimeoutMs = Math.max(200L, Math.min(5_000L, timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS));

        Future<RagSearchResponse> future = null;
        try {
            future = executor.submit(() -> ragSearchService.search(
                    new RagSearchRequest(safeQuery, normalizedSubject, MAX_SNIPPETS, "DOCUMENT", null)));
            RagSearchResponse response = future.get(effectiveTimeoutMs, TimeUnit.MILLISECONDS);
            return extractSnippets(response);
        } catch (TimeoutException ex) {
            if (future != null) {
                future.cancel(true);
            }
            tripCircuit("timeout");
            return List.of();
        } catch (InterruptedException ex) {
            if (future != null) {
                future.cancel(true);
            }
            Thread.currentThread().interrupt();
            tripCircuit("interrupted");
            return List.of();
        } catch (ExecutionException | RuntimeException ex) {
            if (future != null) {
                future.cancel(true);
            }
            Throwable cause = ex instanceof ExecutionException && ex.getCause() != null ? ex.getCause() : ex;
            tripCircuit(cause.getClass().getSimpleName());
            return List.of();
        }
    }

    public boolean isCircuitOpen() {
        return clock.instant().isBefore(circuitOpenUntil);
    }

    private void tripCircuit(String reason) {
        circuitOpenUntil = clock.instant().plus(Duration.ofSeconds(CIRCUIT_OPEN_SECONDS));
        log.debug("document_rag_lookup_circuit_opened reason={} cooldownSeconds={}", reason, CIRCUIT_OPEN_SECONDS);
    }

    private List<DocumentSnippet> extractSnippets(@Nullable RagSearchResponse response) {
        if (response == null || response.items() == null || response.items().isEmpty()) {
            return List.of();
        }
        List<DocumentSnippet> snippets = new ArrayList<>(MAX_SNIPPETS);
        Set<String> seen = new LinkedHashSet<>();
        for (RagSearchItem item : response.items()) {
            if (item == null) {
                continue;
            }
            String summary = sanitizeAndTruncate(item.content(), MAX_SNIPPET_CHARS);
            if (summary.isEmpty()) {
                continue;
            }
            String title = sanitizeAndTruncate(item.title(), MAX_TITLE_CHARS);
            if (title.isEmpty()) {
                title = "驾考知识库文档";
            }
            String dedupKey = title + "|" + summary;
            if (!seen.add(dedupKey)) {
                continue;
            }
            snippets.add(new DocumentSnippet(title, summary));
            if (snippets.size() >= MAX_SNIPPETS) {
                break;
            }
        }
        return List.copyOf(snippets);
    }

    @Nullable
    private static Integer normalizeSubject(@Nullable Integer subject) {
        if (subject == null) {
            return null;
        }
        return (subject >= 0 && subject <= 4) ? subject : null;
    }

    private static String sanitizeAndTruncate(@Nullable String raw, int maxChars) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(raw));
        String compact = redacted.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
        if (compact.isEmpty()) {
            return "";
        }
        return safeUtf16Truncate(compact, maxChars);
    }

    public static String safeUtf16Truncate(String text, int maxUtf16Length) {
        if (text == null || maxUtf16Length <= 0) {
            return "";
        }
        if (text.length() <= maxUtf16Length) {
            return text;
        }
        int end = maxUtf16Length;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return end <= 0 ? "" : text.substring(0, end);
    }

    public record DocumentSnippet(String title, String summary) {
        public DocumentSnippet {
            title = Objects.requireNonNullElse(title, "驾考知识库文档");
            summary = Objects.requireNonNullElse(summary, "");
        }
    }
}
