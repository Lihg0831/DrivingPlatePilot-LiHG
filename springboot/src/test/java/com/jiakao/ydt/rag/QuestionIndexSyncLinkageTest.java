package com.jiakao.ydt.rag;

import com.jiakao.ydt.controller.QuestionController;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.rag.service.QuestionIndexMapStore;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionIndexSyncLinkageTest {

    @Test
    void updatingQuestionMarksItsRagIndexMapEntryDirty() {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        QuestionIndexMapStore mapStore = mock(QuestionIndexMapStore.class);

        BizQuestion existing = new BizQuestion();
        existing.setId(42L);
        existing.setSubject(1);
        existing.setQType(1);
        existing.setTitle("原题干");
        existing.setAnswer("A");
        when(mapper.selectById(42L)).thenReturn(existing);
        when(mapper.updateById(any(BizQuestion.class))).thenReturn(1);

        QuestionController controller = new QuestionController(mapper, queryService, mapStore);
        BizQuestion updated = new BizQuestion();
        updated.setSubject(1);
        updated.setQType(1);
        updated.setTitle("更新后的题干");
        updated.setAnswer("B");

        controller.update(42L, updated);

        verify(mapStore).markDirty(42L);
    }
}
