package com.jiakao.ydt.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * MyBatis-backed question source. MySQL remains the runtime source of truth;
 * Excel imports reach the index only after they have been persisted here.
 */
@Component
public class MybatisQuestionKnowledgeSource implements QuestionKnowledgeSource {

    private static final List<Integer> SUPPORTED_SUBJECTS = List.of(1, 4);

    private final BizQuestionMapper questionMapper;

    public MybatisQuestionKnowledgeSource(BizQuestionMapper questionMapper) {
        this.questionMapper = questionMapper;
    }

    @Override
    public List<BizQuestion> findAll(Integer subject) {
        validateSubject(subject);

        LambdaQueryWrapper<BizQuestion> query = new LambdaQueryWrapper<>();
        if (subject == null) {
            query.in(BizQuestion::getSubject, SUPPORTED_SUBJECTS);
        } else {
            query.eq(BizQuestion::getSubject, subject);
        }
        query.orderByAsc(BizQuestion::getId);
        return questionMapper.selectList(query);
    }

    private void validateSubject(Integer subject) {
        if (subject != null && !SUPPORTED_SUBJECTS.contains(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
    }
}
