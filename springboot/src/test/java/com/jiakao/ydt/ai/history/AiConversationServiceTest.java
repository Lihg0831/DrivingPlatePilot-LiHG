package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAiConversation;
import com.jiakao.ydt.entity.BizAiMessage;
import com.jiakao.ydt.mapper.BizAiConversationMapper;
import com.jiakao.ydt.mapper.BizAiMessageMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiConversationServiceTest {

    private BizAiConversationMapper conversationMapper;
    private BizAiMessageMapper messageMapper;
    private AiConversationStore store;
    private AiConversationService service;

    @BeforeAll
    static void initializeMappings() {
        var configuration = new MybatisConfiguration();
        var assistant = new MapperBuilderAssistant(configuration, "ai-conversation-test");
        assistant.setCurrentNamespace(AiConversationServiceTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiConversation.class);
        TableInfoHelper.initTableInfo(assistant, BizAiMessage.class);
    }

    @BeforeEach
    void setUp() {
        conversationMapper = mock(BizAiConversationMapper.class);
        messageMapper = mock(BizAiMessageMapper.class);
        store = mock(AiConversationStore.class);
        service = new AiConversationService(
                conversationMapper,
                messageMapper,
                store,
                new AiHistoryJsonCodec(new ObjectMapper()));
    }

    @Test
    void listAlwaysScopesByCurrentUserAndRoleAndClampsPageSize() {
        Page<BizAiConversation> resultPage = new Page<>(1, 50);
        resultPage.setRecords(List.of());
        when(conversationMapper.selectPage(any(), any())).thenReturn(resultPage);

        service.list(user(7L, "student"), 0, 999);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<BizAiConversation>> query =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        ArgumentCaptor<Page<BizAiConversation>> page = ArgumentCaptor.forClass(Page.class);
        verify(conversationMapper).selectPage(page.capture(), query.capture());
        assertThat(page.getValue().getCurrent()).isEqualTo(1);
        assertThat(page.getValue().getSize()).isEqualTo(50);
        assertThat(query.getValue().getSqlSegment())
                .contains("user_id", "role_code", "update_time");
        assertThat(query.getValue().getParamNameValuePairs()).containsValue("STUDENT");
    }

    @Test
    void messagePageUsesOwnerBeforeIdAndReturnsDisplayOrder() {
        when(conversationMapper.selectCount(any())).thenReturn(1L);
        BizAiMessage newest = message(12L, "ASSISTANT", "回答");
        BizAiMessage older = message(11L, "USER", "问题");
        BizAiMessage extra = message(10L, "ASSISTANT", "更早回答");
        when(messageMapper.selectList(any())).thenReturn(List.of(newest, older, extra));

        var page = service.messages(user(7L, "STUDENT"), 31L, 99L, 2);

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(messageMapper).selectList(query.capture());
        assertThat(query.getValue().getSqlSegment())
                .contains("conversation_id", "user_id", "role_code", "id")
                .contains("LIMIT 3");
        assertThat(page.items()).extracting(item -> item.id()).containsExactly(11L, 12L);
        assertThat(page.nextBeforeId()).isEqualTo(11L);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.items().get(0).role()).isEqualTo("user");
        assertThat(page.items().get(0).sources()).isEmpty();
    }

    @Test
    void messagePageReadsDataSourcesAndSuggestionsAndMapsLegacyNullOrBrokenJsonToEmptyLists() {
        when(conversationMapper.selectCount(any())).thenReturn(1L);
        BizAiMessage modern = message(22L, "ASSISTANT", "新版回答");
        modern.setDataSourcesJson("[\"个人错题本\",\"模拟考试记录\"]");
        modern.setSuggestionsJson("[\"看看我的薄弱章节\",\"再做一组巩固练习\"]");
        BizAiMessage legacy = message(21L, "ASSISTANT", "旧历史回答");
        legacy.setDataSourcesJson(null);
        legacy.setSuggestionsJson(null);
        BizAiMessage corrupted = message(20L, "ASSISTANT", "损坏JSON容错");
        corrupted.setDataSourcesJson("{not-an-array");
        corrupted.setSuggestionsJson("broken-json");
        when(messageMapper.selectList(any())).thenReturn(List.of(modern, legacy, corrupted));

        var page = service.messages(user(7L, "STUDENT"), 31L, null, 20);

        assertThat(page.items()).hasSize(3);
        assertThat(page.items().get(0).dataSources()).isEmpty();
        assertThat(page.items().get(0).suggestions()).isEmpty();
        assertThat(page.items().get(1).dataSources()).isEmpty();
        assertThat(page.items().get(1).suggestions()).isEmpty();
        assertThat(page.items().get(2).dataSources()).containsExactly("个人错题本", "模拟考试记录");
        assertThat(page.items().get(2).suggestions()).containsExactly("看看我的薄弱章节", "再做一组巩固练习");
        assertThat(page.items().get(2).actionCards()).isEmpty();
    }

    @Test
    void messagePageRestoresPersistedActionCardsFromEnvelope() {
        when(conversationMapper.selectCount(any())).thenReturn(1L);
        BizAiMessage msg = message(30L, "ASSISTANT", "已为你准备靶向特训");
        msg.setDataSourcesJson("{\"labels\":[\"个人错题本\"],\"actionCards\":[{\"type\":\"SMART_DRILL_LAUNCH\",\"title\":\"交通信号 · AI 靶向特训\",\"subject\":1,\"mode\":\"SMART_DRILL\",\"chapter\":\"交通信号\",\"questionCount\":15,\"routePath\":\"/app/mock-exam\",\"buttonLabel\":\"去开启 AI 靶向特训\"}]}");
        when(messageMapper.selectList(any())).thenReturn(List.of(msg));

        var page = service.messages(user(7L, "STUDENT"), 31L, null, 20);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).dataSources()).containsExactly("个人错题本");
        assertThat(page.items().get(0).actionCards()).hasSize(1);
        assertThat(page.items().get(0).actionCards().get(0).getChapter()).isEqualTo("交通信号");
    }

    @Test
    void promptHistoryUsesOnlyCompletedUserAndAssistantRows() {
        when(conversationMapper.selectCount(any())).thenReturn(1L);
        when(messageMapper.selectList(any())).thenReturn(List.of(
                message(2L, "ASSISTANT", "数据库回答"),
                message(1L, "USER", "数据库问题")));

        var history = service.historyForPrompt(user(7L, "STUDENT"), 31L);

        assertThat(history).extracting(item -> item.getRole()).containsExactly("user", "assistant");
        assertThat(history).extracting(item -> item.getContent())
                .containsExactly("数据库问题", "数据库回答");
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(messageMapper).selectList(query.capture());
        assertThat(query.getValue().getSqlSegment())
                .contains("status", "message_role", "LIMIT 50");
    }

    @Test
    void deleteDoesNotRevealOrDeleteAnotherOwnersConversation() {
        when(conversationMapper.selectCount(any())).thenReturn(0L);

        assertThatThrownBy(() -> service.delete(user(8L, "STUDENT"), 31L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("会话不存在或无权操作");
        verify(store, never()).delete(any(), any());
    }

    private SecurityUser user(Long id, String role) {
        return new SecurityUser(id, "user", "", role, null, true);
    }

    private BizAiMessage message(Long id, String role, String content) {
        BizAiMessage row = new BizAiMessage();
        row.setId(id);
        row.setConversationId(31L);
        row.setUserId(7L);
        row.setRoleCode("STUDENT");
        row.setMessageRole(role);
        row.setContent(content);
        row.setStatus("COMPLETED");
        row.setCreateTime(LocalDateTime.of(2026, 7, 29, 10, 0).plusMinutes(id));
        return row;
    }
}
