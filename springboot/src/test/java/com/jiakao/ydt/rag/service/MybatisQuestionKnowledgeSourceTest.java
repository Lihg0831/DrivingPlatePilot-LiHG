package com.jiakao.ydt.rag.service;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisQuestionKnowledgeSourceTest {

    @BeforeAll
    static void initializeMybatisMetadata() {
        if (TableInfoHelper.getTableInfo(BizQuestion.class) == null) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new Configuration(), "rag-test"), BizQuestion.class);
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void loadsBothSupportedSubjectsInAscendingQuestionOrder() {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of());
        MybatisQuestionKnowledgeSource source = new MybatisQuestionKnowledgeSource(mapper);

        source.findAll(null);

        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<BizQuestion>> captor =
                org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(mapper).selectList(captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment().toLowerCase(Locale.ROOT);
        assertThat(sqlSegment).contains("subject in", "order by id asc");
    }

    @Test
    void rejectsUnsupportedSubjectBeforeQueryingMapper() {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        MybatisQuestionKnowledgeSource source = new MybatisQuestionKnowledgeSource(mapper);

        assertThatThrownBy(() -> source.findAll(2))
                .isInstanceOf(BusinessException.class)
                .hasMessage("subject 只能是 1 或 4");

        verifyNoInteractions(mapper);
    }
}
