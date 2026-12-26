package com.jiakao.ydt.examai.dto;

import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.examai.service.QuestionSimilarityService;

/**
 * Preview of a similar variant question. Deliberately excludes {@code answer} and {@code analysis}.
 */
public record SimilarQuestionPreviewVO(
        Long id,
        String title,
        String chapter,
        Integer subject,
        String matchSource
) {
    public static SimilarQuestionPreviewVO from(QuestionSimilarityService.SimilarMatch match) {
        BizQuestion q = match.question();
        String chapter = ChapterNameNormalizer.normalize(q.getChapter());
        if (chapter == null) {
            chapter = q.getChapter() == null || q.getChapter().isBlank() ? "综合考点" : q.getChapter().trim();
        }
        return new SimilarQuestionPreviewVO(
                q.getId(),
                q.getTitle(),
                chapter,
                q.getSubject(),
                match.matchSource());
    }
}
