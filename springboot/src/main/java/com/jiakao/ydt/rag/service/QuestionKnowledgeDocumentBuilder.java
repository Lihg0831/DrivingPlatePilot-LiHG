package com.jiakao.ydt.rag.service;

import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.service.QuestionQueryService;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Converts one question row into a stable, source-backed RAG document.
 */
@Component
public class QuestionKnowledgeDocumentBuilder {

    public KnowledgeDocument build(BizQuestion question) {
        if (question == null) {
            throw new IllegalArgumentException("question is required");
        }
        if (question.getId() == null) {
            throw new IllegalArgumentException("question.id is required");
        }
        if (isBlank(question.getTitle())) {
            throw new IllegalArgumentException("question.title is required");
        }
        if (isBlank(question.getAnswer())) {
            throw new IllegalArgumentException("question.answer is required");
        }

        String content = buildContent(question);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("sourceType", "biz_question");
        metadata.put("sourceTable", "biz_question");
        metadata.put("questionId", question.getId());
        metadata.put("subject", question.getSubject());
        metadata.put("qType", question.getQType());
        if (!isBlank(question.getChapter())) {
            metadata.put("chapter", question.getChapter().trim());
        }
        metadata.put("licenseTypes", resolveLicenseTypes(question.getLicenseTypes()));
        String normalizedRegion = QuestionQueryService.normalizeRegionCodeValue(question.getRegionCode());
        metadata.put("regionCode", normalizedRegion != null ? normalizedRegion : "ALL");
        metadata.put("contentHash", sha256(content));

        return new KnowledgeDocument(
                "question:" + question.getId(),
                question.getId(),
                question.getSubject(),
                question.getQType(),
                trimToNull(question.getChapter()),
                content,
                metadata
        );
    }

    private String buildContent(BizQuestion question) {
        StringBuilder content = new StringBuilder();
        appendLine(content, "[驾考题库]");
        appendLine(content, "科目：" + subjectLabel(question.getSubject()));
        appendLine(content, "题型：" + questionTypeLabel(question.getQType()));
        appendLineIfPresent(content, "章节：", question.getChapter());
        appendLine(content, "题目：" + question.getTitle().trim());

        String options = options(question);
        appendLineIfPresent(content, "选项：", options);
        appendLine(content, "答案：" + question.getAnswer().trim().toUpperCase());
        appendLineIfPresent(content, "解析：", question.getAnalysis());
        return content.toString().trim();
    }

    private String options(BizQuestion question) {
        StringJoiner joiner = new StringJoiner("；");
        addOption(joiner, "A", question.getOptionA());
        addOption(joiner, "B", question.getOptionB());
        addOption(joiner, "C", question.getOptionC());
        addOption(joiner, "D", question.getOptionD());
        return joiner.toString();
    }

    private void addOption(StringJoiner joiner, String label, String value) {
        if (!isBlank(value)) {
            joiner.add(label + ". " + value.trim());
        }
    }

    private void appendLine(StringBuilder builder, String value) {
        builder.append(value).append('\n');
    }

    private void appendLineIfPresent(StringBuilder builder, String label, String value) {
        if (!isBlank(value)) {
            appendLine(builder, label + value.trim());
        }
    }

    private String subjectLabel(Integer subject) {
        if (Integer.valueOf(1).equals(subject)) {
            return "科目一";
        }
        if (Integer.valueOf(4).equals(subject)) {
            return "科目四";
        }
        throw new IllegalArgumentException("question.subject must be 1 or 4");
    }

    private String questionTypeLabel(Integer qType) {
        if (Integer.valueOf(1).equals(qType)) {
            return "单选";
        }
        if (Integer.valueOf(2).equals(qType)) {
            return "判断";
        }
        if (Integer.valueOf(3).equals(qType)) {
            return "多选";
        }
        throw new IllegalArgumentException("question.qType must be 1, 2 or 3");
    }

    private String sha256(String content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private List<String> resolveLicenseTypes(String rawLicenseTypes) {
        if (isBlank(rawLicenseTypes)) {
            return List.of("C1", "C2");
        }
        Set<String> tokens = QuestionQueryService.parseLicenseTokenSet(rawLicenseTypes);
        if (tokens.isEmpty()) {
            return List.of("C1", "C2");
        }
        return List.copyOf(tokens);
    }

    private String trimToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
