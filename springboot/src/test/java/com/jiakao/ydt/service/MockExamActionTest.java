package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockQuestionActionRequest;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class MockExamActionTest {
    private QuestionQueryService questionQueryService;
    private BizMockExamSessionMapper sessionMapper;
    private BizQuestionActionMapper actionMapper;
    private MockExamService service;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(BizMockExamSessionMapper.class);
        actionMapper = mock(BizQuestionActionMapper.class);
        questionQueryService = mock(QuestionQueryService.class);
        service = new MockExamService(questionQueryService, mock(BizMockExamMapper.class),
                mock(BizWrongBookMapper.class), mock(SysCoachMapper.class), mock(SysStudentMapper.class),
                sessionMapper, new ObjectMapper(), actionMapper);
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(activeSession());
        when(actionMapper.upsertState(any(), any(), anyBoolean(), anyBoolean(), any())).thenReturn(1);
    }

    @Test
    void actionUpdateKeepsFavoriteAndMarkedIndependent() {
        service.updateAction(501L, request(true, false));
        service.updateAction(501L, request(false, true));

        verify(actionMapper, times(2)).upsertState(eq(501L), eq(1L), anyBoolean(), anyBoolean(), any());
    }

    @Test
    void clearingBothFlagsDeletesTheActionRow() {
        service.updateAction(501L, request(false, false));

        verify(actionMapper).delete(any(LambdaQueryWrapper.class));
        verify(actionMapper, never()).upsertState(any(), any(), anyBoolean(), anyBoolean(), any());
    }

    @Test
    void actionForQuestionOutsideSessionIsRejected() {
        MockQuestionActionRequest request = request(true, false);
        request.setQuestionId(99L);

        assertThatThrownBy(() -> service.updateAction(501L, request))
                .isInstanceOf(BusinessException.class).hasMessageContaining("题目不属于当前考试");
        verifyNoInteractions(actionMapper);
    }

    @Test
    void nullUserIdIsRejected() {
        assertThatThrownBy(() -> service.updateAction(null, request(true, false)))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(actionMapper);
    }

    @Test
    void mapperReturnsEmptyForNullUserIdWithoutQuerying() {
        BizQuestionActionMapper mapper = mock(BizQuestionActionMapper.class, CALLS_REAL_METHODS);

        assertThat(mapper.selectByUserAndQuestionIds(null, List.of(1L))).isEmpty();
        verify(mapper, never()).selectList(any());
    }

    @Test
    void studentStartLoadsActionsInOneBatchAndKeysThemByQuestionId() {
        BizQuestion first = question(1L);
        BizQuestion second = question(2L);
        when(questionQueryService.listBySubject(1)).thenReturn(List.of(first, second));
        BizQuestionAction action = new BizQuestionAction();
        action.setQuestionId(2L);
        action.setFavorite(true);
        action.setMarked(false);
        when(actionMapper.selectByUserAndQuestionIds(eq(501L), eq(List.of(1L, 2L))))
                .thenReturn(List.of(action));
        when(sessionMapper.insert(any())).thenAnswer(invocation -> {
            ((BizMockExamSession) invocation.getArgument(0)).setId(1L);
            return 1;
        });

        MockStartRequest request = new MockStartRequest();
        request.setSubject(1);
        request.setMode("SEQUENTIAL");
        request.setQuestionCount(2);
        var response = service.start(501L, request);

        assertThat(response.getActions()).containsOnlyKeys(2L);
        assertThat(response.getActions().get(2L).isFavorite()).isTrue();
        verify(actionMapper).selectByUserAndQuestionIds(501L, List.of(1L, 2L));
    }

    @Test
    void guestStartReturnsEmptyActionsWithoutQueryingActionMapper() {
        when(questionQueryService.listBySubject(1)).thenReturn(List.of(question(1L), question(2L)));
        when(sessionMapper.insert(any())).thenAnswer(invocation -> {
            ((BizMockExamSession) invocation.getArgument(0)).setId(1L);
            return 1;
        });

        MockStartRequest request = new MockStartRequest();
        request.setSubject(1);
        request.setMode("SEQUENTIAL");
        request.setQuestionCount(2);
        assertThat(service.start(null, request).getActions()).isEmpty();
        verifyNoInteractions(actionMapper);
    }

    private BizQuestion question(Long id) {
        BizQuestion question = new BizQuestion();
        question.setId(id);
        question.setSubject(1);
        question.setQType(1);
        question.setTitle("题目" + id);
        question.setAnswer("A");
        return question;
    }

    private MockQuestionActionRequest request(boolean favorite, boolean marked) {
        return new MockQuestionActionRequest("token", 1, 1L, favorite, marked);
    }

    private BizMockExamSession activeSession() {
        BizMockExamSession session = new BizMockExamSession();
        session.setSessionToken(MockExamService.hashSessionToken("token"));
        session.setUserId(501L);
        session.setSubject(1);
        session.setStatus("ACTIVE");
        session.setQuestionIdsJson("[1,2]");
        session.setExpiresAt(LocalDateTime.now().plusMinutes(20));
        return session;
    }
}
