package com.jiakao.ydt.copilot;

import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagSearchService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentRagSnippetLookupTest {

    @Test
    void returnsEmptyWithoutTrippingCircuitWhenRagDisabledOrServiceNull() {
        AiRagProperties disabled = new AiRagProperties();
        disabled.setEnabled(false);
        RagSearchService searchService = mock(RagSearchService.class);

        DocumentRagSnippetLookup lookup = new DocumentRagSnippetLookup(disabled, searchService, Clock.systemUTC(), null);
        try {
            assertThat(lookup.lookup("科目三靠边停车", 3, 2500)).isEmpty();
            assertThat(lookup.isCircuitOpen()).isFalse();
            verify(searchService, never()).search(any());
        } finally {
            lookup.destroy();
        }

        AiRagProperties enabled = new AiRagProperties();
        enabled.setEnabled(true);
        DocumentRagSnippetLookup noSvc = new DocumentRagSnippetLookup(enabled, null, Clock.systemUTC(), null);
        try {
            assertThat(noSvc.lookup("科目三", 3, 2500)).isEmpty();
            assertThat(noSvc.isCircuitOpen()).isFalse();
        } finally {
            noSvc.destroy();
        }
    }

    @Test
    void redactsAndTruncatesQueryAndReturnsAtMostTwoRedactedSnippets() {
        AiRagProperties enabled = new AiRagProperties();
        enabled.setEnabled(true);
        RagSearchService searchService = mock(RagSearchService.class);

        String longContent = "在 biz_exam_route 考试中请勿泄露 13800138000，" + "科目三重点细节。".repeat(40);
        RagSearchItem item1 = new RagSearchItem(
                "d1", null, 3, null, null, longContent, Map.of(), 0.91f,
                "DOCUMENT", 1L, "162号令科目三扣分标准", "RULE", 0);
        RagSearchItem item2 = new RagSearchItem(
                "d2", null, 0, null, null, "变更车道需提前开启转向灯满3秒", Map.of(), 0.85f,
                "DOCUMENT", 2L, "通用安全驾驶规范", "GUIDE", 0);
        RagSearchItem item3 = new RagSearchItem(
                "d3", null, 3, null, null, "第三条应被截断忽略", Map.of(), 0.70f,
                "DOCUMENT", 3L, "额外文档", "GUIDE", 0);
        when(searchService.search(any())).thenReturn(new RagSearchResponse("q", 3, 2, List.of(item1, item2, item3)));

        DocumentRagSnippetLookup lookup = new DocumentRagSnippetLookup(enabled, searchService, Clock.systemUTC(), null);
        try {
            String rawQuery = "学员手机号 13912345678 咨询 " + "科目三路线学校区域减速要点".repeat(25);
            List<DocumentSnippet> snippets = lookup.lookup(rawQuery, 3, 2500);

            ArgumentCaptor<RagSearchRequest> captor = ArgumentCaptor.forClass(RagSearchRequest.class);
            verify(searchService).search(captor.capture());
            RagSearchRequest sent = captor.getValue();
            assertThat(sent.sourceScope()).isEqualTo("DOCUMENT");
            assertThat(sent.topK()).isEqualTo(2);
            assertThat(sent.subject()).isEqualTo(3);
            assertThat(sent.query()).doesNotContain("13912345678");
            assertThat(sent.query().length()).isLessThanOrEqualTo(DocumentRagSnippetLookup.MAX_QUERY_CHARS);

            assertThat(snippets).hasSize(2);
            assertThat(snippets.get(0).title()).isEqualTo("162号令科目三扣分标准");
            assertThat(snippets.get(0).summary()).doesNotContain("13800138000");
            assertThat(snippets.get(0).summary()).doesNotContain("biz_exam_route");
            assertThat(snippets.get(0).summary().length()).isLessThanOrEqualTo(DocumentRagSnippetLookup.MAX_SNIPPET_CHARS);
        } finally {
            lookup.destroy();
        }
    }

    @Test
    void opensCircuitFor60SecondsOnTimeoutAndRecoversAfterCooldown() {
        AiRagProperties enabled = new AiRagProperties();
        enabled.setEnabled(true);
        RagSearchService searchService = mock(RagSearchService.class);

        when(searchService.search(any())).thenAnswer(inv -> {
            Thread.sleep(600);
            return new RagSearchResponse("q", null, 2, List.of());
        }).thenReturn(new RagSearchResponse("q", null, 2, List.of(
                new RagSearchItem("d1", null, 0, null, null, "恢复后的知识片段", Map.of(), 0.9f,
                        "DOCUMENT", 1L, "恢复文档", "GUIDE", 0)
        )));

        MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        DocumentRagSnippetLookup lookup = new DocumentRagSnippetLookup(enabled, searchService, clock, null);
        try {
            // First call times out at 200ms -> trips 60s circuit
            assertThat(lookup.lookup("超时测试", 3, 200)).isEmpty();
            assertThat(lookup.isCircuitOpen()).isTrue();

            // Within 60s window: short-circuits with 0 invocations
            clock.advanceSeconds(30);
            assertThat(lookup.lookup("熔断期内测试", 3, 200)).isEmpty();
            verify(searchService, times(1)).search(any());

            // After 60s cooldown: resumes and succeeds
            clock.advanceSeconds(31);
            assertThat(lookup.isCircuitOpen()).isFalse();
            List<DocumentSnippet> recovered = lookup.lookup("恢复测试", 3, 2500);
            assertThat(recovered).hasSize(1);
            assertThat(recovered.get(0).title()).isEqualTo("恢复文档");
            verify(searchService, times(2)).search(any());
        } finally {
            lookup.destroy();
        }
    }

    @Test
    void safeUtf16TruncateNeverSplitsSurrogatePair() {
        // Each emoji is 2 UTF-16 code units
        String text = "ab" + "😀😀😀";
        assertThat(text.length()).isEqualTo(8);
        String truncated = DocumentRagSnippetLookup.safeUtf16Truncate(text, 5);
        assertThat(truncated.length()).isLessThanOrEqualTo(5);
        assertThat(Character.isHighSurrogate(truncated.charAt(truncated.length() - 1))).isFalse();
        assertThat(truncated).isEqualTo("ab😀");
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(t -> t.plusSeconds(seconds));
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
