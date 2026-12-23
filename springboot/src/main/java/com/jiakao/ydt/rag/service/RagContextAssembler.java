package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Converts source-backed RAG hits into bounded prompt context and response sources.
 */
@Service
public class RagContextAssembler {

    private static final List<String> KNOWLEDGE_KEYWORDS = List.of(
            "驾考", "驾驶证", "驾驶", "交通", "题目", "题库", "错题", "考试", "标志", "信号",
            "安全", "超速", "酒驾", "夜间", "高速", "让行", "灯光", "路口", "道路", "法规", "复习");

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final RagSearchService ragSearchService;

    public RagContextAssembler(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            RagSearchService ragSearchService) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.ragSearchService = Objects.requireNonNull(ragSearchService, "ragSearchService");
    }

    public RagContext assemble(String message, Integer requestedSubject) {
        Integer subject = resolveSubject(message, requestedSubject);
        if (!aiRagProperties.isEnabled()) {
            return RagContext.unavailable(subject);
        }
        if (message == null
                || message.isBlank()
                || !isSupportedSubject(subject)
                || !shouldRetrieve(message, requestedSubject, subject)) {
            return RagContext.empty(subject);
        }

        RagSearchResponse response;
        try {
            response = ragSearchService.search(new RagSearchRequest(
                    message.trim(), subject, ragProperties.getTopK()));
        } catch (RuntimeException ignored) {
            return RagContext.unavailable(subject);
        }

        return assembleFromItems(subject, response == null ? List.of() : response.items());
    }

    /**
     * Tool-initiated retrieval entry point: skips the legacy keyword heuristic
     * ({@code shouldRetrieve}) because the chat agent explicitly decided to query
     * driving-knowledge evidence, while still honoring {@code ai.rag.enabled} and
     * supported subject validation.
     */
    public RagContext assembleForTool(String message, Integer requestedSubject) {
        Integer subject = resolveSubject(message, requestedSubject);
        if (!aiRagProperties.isEnabled()) {
            return RagContext.unavailable(subject);
        }
        if (message == null || message.isBlank() || !isSupportedSubject(subject)) {
            return RagContext.empty(subject);
        }
        RagSearchResponse response;
        try {
            response = ragSearchService.search(new RagSearchRequest(
                    message.trim(), subject, ragProperties.getTopK()));
        } catch (RuntimeException ignored) {
            return RagContext.unavailable(subject);
        }
        return assembleFromItems(subject, response == null ? List.of() : response.items());
    }

    /**
     * Builds bounded prompt evidence from an already executed retrieval. Agent
     * workflows use this path so the model and the returned citations share
     * exactly the same hit list instead of performing a second search.
     */
    public RagContext assembleFromItems(Integer subject, List<RagSearchItem> items) {
        if (!aiRagProperties.isEnabled() || !isSupportedSubject(subject)) {
            return RagContext.empty(subject);
        }
        return buildContext(subject, items);
    }

    private RagContext buildContext(Integer subject, List<RagSearchItem> items) {
        if (items == null || items.isEmpty()) {
            return RagContext.empty(subject);
        }
        int maxContextChars = aiRagProperties.getMaxContextChars();
        if (maxContextChars <= 0) {
            return RagContext.empty(subject);
        }
        StringBuilder prompt = new StringBuilder();
        List<AiSource> sources = new ArrayList<>();
        int evidenceNumber = 1;
        for (RagSearchItem item : items) {
            if (item == null || item.content() == null || item.content().isBlank()) {
                continue;
            }
            boolean isDocument = "DOCUMENT".equals(item.sourceType());
            // Keep the evidence list and the requested subject aligned even
            // when a custom retriever or stale Milvus result violates scope.
            if (subject != null) {
                boolean allowed = isDocument
                        ? (item.subject() == null || Integer.valueOf(0).equals(item.subject())
                                || Objects.equals(subject, item.subject()))
                        : Objects.equals(subject, item.subject());
                if (!allowed) {
                    continue;
                }
            }
            String content = sanitizeEvidence(item.content());
            content = truncate(content, ragProperties.getContentMaxLength());
            String evidence = renderEvidence(evidenceNumber, item, content);
            int remaining = maxContextChars - prompt.length();
            if (evidence.length() > remaining) {
                String prefix = renderEvidence(evidenceNumber, item, "");
                int contentBudget = remaining - prefix.length();
                if (contentBudget <= 0) {
                    break;
                }
                content = truncate(content, contentBudget);
                evidence = renderEvidence(evidenceNumber, item, content);
            }
            if (evidence.length() > remaining) {
                break;
            }
            prompt.append(evidence);
            if (isDocument) {
                sources.add(AiSource.forDocument(
                        item.id(), item.documentId(), item.subject(),
                        item.chapter(), item.title(), item.score()));
            } else {
                sources.add(new AiSource(
                        item.id(), item.questionId(), item.subject(), item.chapter(), item.score()));
            }
            evidenceNumber++;
        }
        return sources.isEmpty()
                ? RagContext.empty(subject)
                : new RagContext(prompt.toString().trim(), subject, sources);
    }

    private Integer resolveSubject(String message, Integer requestedSubject) {
        if (requestedSubject != null) {
            return requestedSubject;
        }
        if (message == null) {
            return null;
        }
        String normalized = message.replace(" ", "");
        if (normalized.contains("科目一") || normalized.contains("科目1")) {
            return 1;
        }
        if (normalized.contains("科目四") || normalized.contains("科目4")) {
            return 4;
        }
        return null;
    }

    private boolean isSupportedSubject(Integer subject) {
        return subject == null || Integer.valueOf(1).equals(subject) || Integer.valueOf(4).equals(subject);
    }

    private boolean shouldRetrieve(String message, Integer requestedSubject, Integer resolvedSubject) {
        if (requestedSubject != null) {
            return isSupportedSubject(requestedSubject);
        }
        if (resolvedSubject != null) {
            return true;
        }
        String normalized = message.replace(" ", "");
        if (normalized.contains("科目二") || normalized.contains("科目2")
                || normalized.contains("科目三") || normalized.contains("科目3")) {
            return false;
        }
        return KNOWLEDGE_KEYWORDS.stream().anyMatch(normalized::contains);
    }

    private String truncate(String content, int maxLength) {
        if (maxLength <= 0 || content.length() <= maxLength) {
            return maxLength <= 0 ? "" : content;
        }
        return content.substring(0, maxLength);
    }

    private String renderEvidence(int evidenceNumber, RagSearchItem item, String content) {
        if ("DOCUMENT".equals(item.sourceType())) {
            return "[文档证据 " + evidenceNumber + "]\n"
                    + "sourceId: " + safe(item.id()) + '\n'
                    + "title: " + safe(item.title()) + '\n'
                    + "section: " + safe(item.chapter()) + '\n'
                    + "content:\n" + content + "\n\n";
        }
        return "[题库证据 " + evidenceNumber + "]\n"
                + "sourceId: " + safe(item.id()) + '\n'
                + "questionId: " + item.questionId() + '\n'
                + "subject: " + item.subject() + '\n'
                + "chapter: " + safe(item.chapter()) + '\n'
                + "content:\n" + content + "\n\n";
    }

    private String sanitizeEvidence(String content) {
        return content.replace("<knowledge_evidence>", "[knowledge_evidence]")
                .replace("</knowledge_evidence>", "[/knowledge_evidence]");
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    public record RagContext(
            String promptText,
            Integer subject,
            List<AiSource> sources,
            boolean ragUnavailable
    ) {

        public RagContext(String promptText, Integer subject, List<AiSource> sources) {
            this(promptText, subject, sources, false);
        }

        public RagContext {
            promptText = promptText == null ? "" : promptText;
            sources = List.copyOf(sources == null ? List.of() : sources);
        }

        public static RagContext empty(Integer subject) {
            return new RagContext("", subject, List.of(), false);
        }

        public static RagContext unavailable(Integer subject) {
            return new RagContext("", subject, List.of(), true);
        }

        public boolean hasEvidence() {
            return !sources.isEmpty();
        }
    }
}
