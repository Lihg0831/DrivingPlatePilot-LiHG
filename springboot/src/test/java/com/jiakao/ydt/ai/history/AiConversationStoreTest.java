package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.entity.BizAiConversation;
import com.jiakao.ydt.entity.BizAiMessage;
import com.jiakao.ydt.mapper.BizAiConversationMapper;
import com.jiakao.ydt.mapper.BizAiMessageMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiConversationStoreTest {

    private BizAiConversationMapper conversationMapper;
    private BizAiMessageMapper messageMapper;
    private AiConversationStore store;

    @BeforeEach
    void setUp() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "ai-store-test");
        assistant.setCurrentNamespace(AiConversationStoreTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiConversation.class);
        TableInfoHelper.initTableInfo(assistant, BizAiMessage.class);
        conversationMapper = mock(BizAiConversationMapper.class);
        messageMapper = mock(BizAiMessageMapper.class);
        store = new AiConversationStore(
                conversationMapper,
                messageMapper,
                new AiHistoryJsonCodec(new ObjectMapper()));
    }

    @Test
    void appendExchangeWritesBothRolesAndAtomicallyUpdatesMetadata() {
        BizAiConversation owned = new BizAiConversation();
        owned.setId(31L);
        owned.setUserId(7L);
        owned.setRoleCode("STUDENT");
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(owned);
        when(conversationMapper.selectOne(any())).thenReturn(owned);
        when(conversationMapper.selectOne(any())).thenReturn(owned);
        when(messageMapper.insert(any())).thenAnswer(invocation -> {
            BizAiMessage row = invocation.getArgument(0);
            row.setId("USER".equals(row.getMessageRole()) ? 101L : 102L);
            return 1;
        });
        when(conversationMapper.appendCompletedExchange(
                eq(31L), eq(7L), eq("STUDENT"), any(), any())).thenReturn(1);
        AiChatResponse response = new AiChatResponse("回答", "qwen", List.of(
                new AiSource("question:1", 1L, 1, "安全法", 0.9f)));

        var saved = store.appendExchange(user(), 31L, "turn-1", "问题🙂".repeat(30), response);

        ArgumentCaptor<BizAiMessage> rows = ArgumentCaptor.forClass(BizAiMessage.class);
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(rows.capture());
        assertThat(rows.getAllValues()).extracting(BizAiMessage::getMessageRole)
                .containsExactly("USER", "ASSISTANT");
        assertThat(rows.getAllValues().get(1).getSourcesJson()).contains("question:1");
        assertThat(saved.userMessageId()).isEqualTo(101L);
        assertThat(saved.assistantMessageId()).isEqualTo(102L);
        assertThat(saved.title().codePointCount(0, saved.title().length())).isEqualTo(40);
        verify(conversationMapper).appendCompletedExchange(
                eq(31L), eq(7L), eq("STUDENT"), eq(saved.title()), any());
    }

    @Test
    void appendExchangePersistsDataSourcesAndUpdateAssistantSuggestionsEnforcesOwnership() {
        BizAiConversation owned = conversation(0, "新对话");
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(owned);
        when(conversationMapper.selectOne(any())).thenReturn(owned);
        when(messageMapper.insert(any())).thenAnswer(invocation -> {
            BizAiMessage row = invocation.getArgument(0);
            row.setId("USER".equals(row.getMessageRole()) ? 201L : 202L);
            return 1;
        });
        when(conversationMapper.appendCompletedExchange(
                eq(31L), eq(7L), eq("STUDENT"), any(), any())).thenReturn(1);

        AiChatResponse response = new AiChatResponse("回答", "deepseek-chat");
        response.setDataSources(List.of("个人错题本", "模拟考试记录"));
        response.setSuggestions(List.of("追问1", "追问2"));

        store.appendExchange(user(), 31L, "turn-meta-1", "分析我的错题", response);

        ArgumentCaptor<BizAiMessage> rows = ArgumentCaptor.forClass(BizAiMessage.class);
        verify(messageMapper, times(2)).insert(rows.capture());
        BizAiMessage assistant = rows.getAllValues().get(1);
        assertThat(assistant.getDataSourcesJson()).contains("个人错题本").contains("模拟考试记录");
        assertThat(assistant.getSuggestionsJson()).contains("追问1").contains("追问2");

        when(messageMapper.update(eq(null), any())).thenReturn(1);
        boolean updated = store.updateAssistantSuggestions(user(), 31L, 202L, List.of("新追问A", "新追问B"));
        assertThat(updated).isTrue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BizAiMessage>> updateCaptor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(messageMapper).update(eq(null), updateCaptor.capture());
        String sql = updateCaptor.getValue().getSqlSegment();
        assertThat(sql).contains("id", "conversation_id", "user_id", "role_code", "message_role");
        assertThat(updateCaptor.getValue().getParamNameValuePairs().values())
                .contains(202L, 31L, 7L, "STUDENT", "ASSISTANT");
    }

    @Test
    void appendExchangeReturnsTheTitleActuallyPreservedByTheAtomicUpdate() {
        BizAiConversation stale = conversation(0, "新对话");
        BizAiConversation persisted = conversation(2, "第一轮标题");
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(stale);
        when(conversationMapper.selectOne(any())).thenReturn(persisted);
        when(messageMapper.insert(any())).thenReturn(1);
        when(conversationMapper.appendCompletedExchange(
                eq(31L), eq(7L), eq("STUDENT"), any(), any())).thenReturn(1);

        var saved = store.appendExchange(
                user(), 31L, "turn-1", "并发的第二轮标题", new AiChatResponse("回答", "qwen"));

        assertThat(saved.title()).isEqualTo("第一轮标题");
        verify(conversationMapper).selectOne(any());
    }

    @Test
    void appendExchangeNormalizesWhitespaceInTheFirstTitle() {
        BizAiConversation owned = conversation(0, null);
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(owned);
        when(conversationMapper.selectOne(any())).thenReturn(owned);
        when(messageMapper.insert(any())).thenReturn(1);
        when(conversationMapper.appendCompletedExchange(
                eq(31L), eq(7L), eq("STUDENT"), any(), any())).thenReturn(1);

        var saved = store.appendExchange(
                user(), 31L, "turn-1", "  A \r\n\t  B  ", new AiChatResponse("回答", "qwen"));

        assertThat(saved.title()).isEqualTo("A B");
    }

    @Test
    void springTransactionProxyRollsBackWhenSecondMessageInsertFails() {
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT"))
                .thenReturn(conversation(0, null));
        when(messageMapper.insert(any())).thenReturn(1, 0);
        PlatformTransactionManager transactionManager = transactionManager();
        TransactionStatus status = transactionStatus(transactionManager);

        assertThatThrownBy(() -> transactionalStore(transactionManager).appendExchange(
                user(), 31L, "turn-1", "问题", new AiChatResponse("回答", "qwen")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("会话消息保存失败");

        verify(transactionManager).rollback(status);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void deleteUsesOwnerScopeForMessagesAndConversation() {
        when(conversationMapper.selectCount(any())).thenReturn(1L);
        when(conversationMapper.delete(any())).thenReturn(1);

        store.delete(user(), 31L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<BizAiMessage>> messageDelete =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<BizAiConversation>> conversationDelete =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(messageMapper).delete(messageDelete.capture());
        verify(conversationMapper).delete(conversationDelete.capture());
        assertThat(messageDelete.getValue().getSqlSegment())
                .contains("conversation_id", "user_id", "role_code");
        assertThat(conversationDelete.getValue().getSqlSegment())
                .contains("id", "user_id", "role_code");
    }

    @Test
    void deleteRejectsAConversationThatDisappearsAfterOwnerCheck() {
        when(conversationMapper.selectCount(any())).thenReturn(1L);
        when(conversationMapper.delete(any())).thenReturn(0);

        assertThatThrownBy(() -> store.delete(user(), 31L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("会话不存在或无权操作");
    }

    @Test
    void springTransactionProxyRollsBackWhenConversationDeleteLosesRace() {
        when(conversationMapper.selectCount(any())).thenReturn(1L);
        when(conversationMapper.delete(any())).thenReturn(0);
        PlatformTransactionManager transactionManager = transactionManager();
        TransactionStatus status = transactionStatus(transactionManager);

        assertThatThrownBy(() -> transactionalStore(transactionManager).delete(user(), 31L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("会话不存在或无权操作");

        verify(transactionManager).rollback(status);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void completedTurnDoesNotReuseWhenTheSameOwnerTurnExistsInMultipleConversations() {
        BizAiMessage firstUser = message(101L, "USER");
        firstUser.setConversationId(31L);
        BizAiMessage firstAssistant = message(102L, "ASSISTANT");
        firstAssistant.setConversationId(31L);
        BizAiMessage secondUser = message(201L, "USER");
        secondUser.setConversationId(32L);
        BizAiMessage secondAssistant = message(202L, "ASSISTANT");
        secondAssistant.setConversationId(32L);
        when(messageMapper.selectList(any())).thenReturn(
                List.of(firstUser, firstAssistant, secondUser, secondAssistant));
        when(conversationMapper.selectOne(any())).thenReturn(conversation(0, "已有对话"));

        AiConversationStore.CompletedTurn completed = store.completedTurn(user(), "turn-1");

        assertThat(completed).isNull();
    }

    @Test
    void repeatedLogicalTurnReturnsTheExistingPairWithoutIncrementingConversation() {
        BizAiConversation owned = conversation(2, "第一轮标题");
        BizAiMessage existingUser = message(101L, "USER");
        BizAiMessage existingAssistant = message(102L, "ASSISTANT");
        existingUser.setContent("原始问题");
        existingAssistant.setContent("原始回答");
        existingUser.setStatus("COMPLETED");
        existingAssistant.setStatus("COMPLETED");
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(owned);
        when(messageMapper.selectOne(any())).thenReturn(existingUser, existingAssistant);

        var saved = store.appendExchange(
                user(), 31L, "turn-1", "重复问题", new AiChatResponse("重复回答", "qwen"));

        assertThat(saved).isEqualTo(new AiConversationStore.PersistedExchange(
                101L, 102L, "第一轮标题", "原始问题", "原始回答"));
        verify(messageMapper, never()).insert(any());
        verify(conversationMapper, never()).appendCompletedExchange(any(), any(), any(), any(), any());
    }

    @Test
    void incompleteExistingTurnIsRejectedInsteadOfBeingReportedAsIdempotentSuccess() {
        BizAiConversation owned = conversation(0, "新对话");
        BizAiMessage existingUser = message(101L, "USER");
        BizAiMessage existingAssistant = message(102L, "ASSISTANT");
        existingUser.setStatus("COMPLETED");
        existingAssistant.setStatus("FAILED");
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(owned);
        when(messageMapper.selectOne(any())).thenReturn(existingUser, existingAssistant);

        assertThatThrownBy(() -> store.appendExchange(
                user(), 31L, "turn-1", "重试问题", new AiChatResponse("回答", "qwen")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("会话消息幂等状态未完成，请重试");

        verify(messageMapper, never()).insert(any());
        verify(conversationMapper, never()).appendCompletedExchange(any(), any(), any(), any(), any());
    }

    @Test
    void nullRequestIdLegacyFixtureIsExcludedFromLogicalTurnLookup() {
        BizAiConversation owned = conversation(0, null);
        BizAiMessage legacy = message(99L, "ASSISTANT");
        legacy.setRequestId(null);
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(owned);
        when(messageMapper.selectOne(any())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            LambdaQueryWrapper<BizAiMessage> query = invocation.getArgument(0);
            assertThat(query.getSqlSegment()).contains("request_id", "IS NOT NULL");
            return null;
        });
        when(messageMapper.insert(any())).thenReturn(1);
        when(conversationMapper.appendCompletedExchange(any(), any(), any(), any(), any())).thenReturn(1);
        when(conversationMapper.selectOne(any())).thenReturn(owned);

        store.appendExchange(user(), 31L, "turn-current", "新问题", new AiChatResponse("回答", "qwen"));

        verify(messageMapper, times(2)).insert(any());
        assertThat(legacy.getRequestId()).isNull();
    }

    @Test
    void bothMessagesCarryTheSameLogicalTurn() {
        BizAiConversation owned = conversation(0, null);
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(owned);
        when(conversationMapper.selectOne(any())).thenReturn(owned);
        when(messageMapper.insert(any())).thenAnswer(invocation -> {
            BizAiMessage row = invocation.getArgument(0);
            row.setId("USER".equals(row.getMessageRole()) ? 201L : 202L);
            return 1;
        });
        when(conversationMapper.appendCompletedExchange(any(), any(), any(), any(), any())).thenReturn(1);

        store.appendExchange(user(), 31L, "turn-2", "问题", new AiChatResponse("回答", "qwen"));

        ArgumentCaptor<BizAiMessage> rows = ArgumentCaptor.forClass(BizAiMessage.class);
        verify(messageMapper, times(2)).insert(rows.capture());
        assertThat(rows.getAllValues()).extracting(BizAiMessage::getRequestId)
                .containsExactly("turn-2", "turn-2");
    }

    @Test
    void concurrentSameOwnerTurnReturnsOneExchangeAndIncrementsCountOnce() throws Exception {
        ConcurrentStoreState state = concurrentState(
                Map.of(new OwnerKey(7L, "STUDENT", 31L), conversation(0, null)));
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            when(conversationMapper.selectOwnedForUpdate(any(), any(), any())).thenAnswer(invocation -> {
                ready.countDown();
                assertThat(start.await(2, TimeUnit.SECONDS)).isTrue();
                OwnerKey key = new OwnerKey(
                        invocation.getArgument(1),
                        invocation.getArgument(2),
                        invocation.getArgument(0));
                state.setCurrentOwner(key);
                state.lock(key).lock();
                state.resetLookup();
                return state.conversation(key);
            });
            when(messageMapper.selectOne(any())).thenAnswer(invocation -> state.existingMessage());
            when(messageMapper.insert(any())).thenAnswer(invocation -> state.insert(invocation.getArgument(0)));
            when(conversationMapper.appendCompletedExchange(any(), any(), any(), any(), any()))
                    .thenAnswer(invocation -> state.complete(invocation));
            when(conversationMapper.selectOne(any())).thenAnswer(invocation -> state.conversation(
                    new OwnerKey(7L, "STUDENT", 31L)));

            Future<AiConversationStore.PersistedExchange> first = workers.submit(() ->
                    store.appendExchange(user(), 31L, "same-turn", "问题", response()));
            Future<AiConversationStore.PersistedExchange> second = workers.submit(() ->
                    store.appendExchange(user(), 31L, "same-turn", "问题", response()));
            assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            AiConversationStore.PersistedExchange firstExchange = first.get(3, TimeUnit.SECONDS);
            AiConversationStore.PersistedExchange secondExchange = second.get(3, TimeUnit.SECONDS);
            assertThat(firstExchange.userMessageId()).isEqualTo(secondExchange.userMessageId());
            assertThat(firstExchange.assistantMessageId()).isEqualTo(secondExchange.assistantMessageId());
            assertThat(firstExchange.title()).isEqualTo(secondExchange.title());
            assertThat(firstExchange.title()).isEqualTo("问题");
            assertThat(state.messageCount(new OwnerKey(7L, "STUDENT", 31L))).isEqualTo(2);
            assertThat(state.completedExchanges()).isEqualTo(1);
            assertThat(state.insertedMessages()).isEqualTo(2);
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void sameTurnIdIsIsolatedByOwner() {
        ConcurrentStoreState state = concurrentState(Map.of(
                new OwnerKey(7L, "STUDENT", 31L), conversation(0, null),
                new OwnerKey(8L, "STUDENT", 32L), conversation(0, null)));
        when(conversationMapper.selectOwnedForUpdate(any(), any(), any())).thenAnswer(invocation -> {
            OwnerKey key = new OwnerKey(invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(0));
            state.setCurrentOwner(key);
            state.lock(key).lock();
            state.resetLookup();
            return state.conversation(key);
        });
        when(messageMapper.selectOne(any())).thenAnswer(invocation -> state.existingMessage());
        when(messageMapper.insert(any())).thenAnswer(invocation -> state.insert(invocation.getArgument(0)));
        when(conversationMapper.appendCompletedExchange(any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> state.complete(invocation));
        when(conversationMapper.selectOne(any())).thenAnswer(invocation -> state.conversation(state.currentOwner()));

        store.appendExchange(user(7L, "STUDENT"), 31L, "same-turn", "用户一", response());
        store.appendExchange(user(8L, "STUDENT"), 32L, "same-turn", "用户二", response());

        assertThat(state.messageCount(new OwnerKey(7L, "STUDENT", 31L))).isEqualTo(2);
        assertThat(state.messageCount(new OwnerKey(8L, "STUDENT", 32L))).isEqualTo(2);
        assertThat(state.completedExchanges()).isEqualTo(2);
        assertThat(state.insertedMessages()).isEqualTo(4);
    }

    @Test
    void appendExchangePersistsAndRestoresActionCardsInDataSourcesEnvelope() {
        BizAiConversation owned = conversation(0, "新对话");
        when(conversationMapper.selectOwnedForUpdate(31L, 7L, "STUDENT")).thenReturn(owned);
        when(conversationMapper.selectOne(any())).thenReturn(owned);
        when(messageMapper.insert(any())).thenAnswer(invocation -> {
            BizAiMessage row = invocation.getArgument(0);
            row.setId("USER".equals(row.getMessageRole()) ? 301L : 302L);
            return 1;
        });
        when(conversationMapper.appendCompletedExchange(
                eq(31L), eq(7L), eq("STUDENT"), any(), any())).thenReturn(1);

        AiActionCardVO drillCard = AiActionCardVO.smartDrillLaunch(
                "交通信号 · AI 靶向特训", "subtitle", 1, "SMART_DRILL", "交通信号", 15, "/app/mock-exam", "去开启 AI 靶向特训");
        AiChatResponse response = new AiChatResponse("建议加强交通信号练习", "deepseek-chat");
        response.setDataSources(List.of("个人错题本"));
        response.setActionCards(List.of(drillCard));

        AiConversationStore.PersistedExchange saved = store.appendExchange(user(), 31L, "turn-card-1", "帮我练练错题", response);
        assertThat(saved.actionCards()).hasSize(1);
        assertThat(saved.actionCards().get(0).getChapter()).isEqualTo("交通信号");

        ArgumentCaptor<BizAiMessage> rows = ArgumentCaptor.forClass(BizAiMessage.class);
        verify(messageMapper, times(2)).insert(rows.capture());
        String persistedJson = rows.getAllValues().get(1).getDataSourcesJson();
        assertThat(persistedJson).contains("actionCards").contains("SMART_DRILL_LAUNCH");

        // Idempotent replay restores actionCards from persisted data_sources_json
        BizAiMessage existingUser = message(301L, "USER");
        existingUser.setContent("帮我练练错题");
        BizAiMessage existingAssistant = message(302L, "ASSISTANT");
        existingAssistant.setContent("建议加强交通信号练习");
        existingAssistant.setDataSourcesJson(persistedJson);
        when(messageMapper.selectOne(any())).thenReturn(existingUser, existingAssistant);

        AiConversationStore.PersistedExchange replayed = store.completedExchange(user(), 31L, "turn-card-1");
        assertThat(replayed).isNotNull();
        assertThat(replayed.actionCards()).hasSize(1);
        assertThat(replayed.actionCards().get(0).getType()).isEqualTo(AiActionCardVO.TYPE_SMART_DRILL_LAUNCH);
        assertThat(replayed.actionCards().get(0).getChapter()).isEqualTo("交通信号");
    }

    private BizAiMessage message(Long id, String role) {
        BizAiMessage row = new BizAiMessage();
        row.setId(id);
        row.setMessageRole(role);
        row.setRequestId("turn-1");
        row.setStatus("COMPLETED");
        return row;
    }

    private SecurityUser user() {
        return user(7L, "STUDENT");
    }

    private SecurityUser user(Long id, String roleCode) {
        return new SecurityUser(id, "user-" + id, "", roleCode, null, true);
    }

    private AiChatResponse response() {
        AiChatResponse response = new AiChatResponse("回答", "qwen");
        response.setTurnId("same-turn");
        return response;
    }

    private ConcurrentStoreState concurrentState(Map<OwnerKey, BizAiConversation> conversations) {
        return new ConcurrentStoreState(conversations);
    }

    private final class ConcurrentStoreState {
        private final Map<OwnerKey, BizAiConversation> conversations;
        private final Map<OwnerKey, ReentrantLock> locks = new ConcurrentHashMap<>();
        private final Set<String> inserted = ConcurrentHashMap.newKeySet();
        private final ThreadLocal<Integer> lookup = ThreadLocal.withInitial(() -> 0);
        private final ThreadLocal<OwnerKey> currentOwner = new ThreadLocal<>();
        private int completedExchanges;
        private int insertedMessages;

        private ConcurrentStoreState(Map<OwnerKey, BizAiConversation> conversations) {
            this.conversations = new ConcurrentHashMap<>(conversations);
        }

        private ReentrantLock lock(OwnerKey key) {
            return locks.computeIfAbsent(key, ignored -> new ReentrantLock());
        }

        private BizAiConversation conversation(OwnerKey key) {
            return conversations.get(key);
        }

        private void resetLookup() {
            lookup.set(0);
        }

        private void setCurrentOwner(OwnerKey key) {
            currentOwner.set(key);
        }

        private OwnerKey currentOwner() {
            return currentOwner.get();
        }

        private BizAiMessage existingMessage() {
            int position = lookup.get();
            lookup.set(position + 1);
            String prefix = currentOwner.get() + ":same-turn:";
            if (!inserted.contains(prefix + "USER") || !inserted.contains(prefix + "ASSISTANT")) {
                return null;
            }
            if (position == 1) {
                locks.values().forEach(lock -> {
                    if (lock.isHeldByCurrentThread()) {
                        lock.unlock();
                    }
                });
            }
            return message(position == 0 ? 101L : 102L, position == 0 ? "USER" : "ASSISTANT");
        }

        private int insert(BizAiMessage row) {
            row.setId("USER".equals(row.getMessageRole()) ? 101L : 102L);
            inserted.add(currentOwner.get() + ":same-turn:" + row.getMessageRole());
            synchronized (this) {
                insertedMessages++;
            }
            return 1;
        }

        private synchronized int complete(org.mockito.invocation.InvocationOnMock invocation) {
            OwnerKey key = new OwnerKey(invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(0));
            BizAiConversation conversation = conversations.get(key);
            conversation.setMessageCount(conversation.getMessageCount() + 2);
            conversation.setTitle(invocation.getArgument(3));
            completedExchanges++;
            lock(key).unlock();
            return 1;
        }

        private synchronized int completedExchanges() {
            return completedExchanges;
        }

        private synchronized int insertedMessages() {
            return insertedMessages;
        }

        private int messageCount(OwnerKey key) {
            return conversations.get(key).getMessageCount();
        }
    }

    private record OwnerKey(Long userId, String roleCode, Long conversationId) {
    }

    private BizAiConversation conversation(int messageCount, String title) {
        BizAiConversation row = new BizAiConversation();
        row.setId(31L);
        row.setUserId(7L);
        row.setRoleCode("STUDENT");
        row.setMessageCount(messageCount);
        row.setTitle(title);
        return row;
    }

    private PlatformTransactionManager transactionManager() {
        return mock(PlatformTransactionManager.class);
    }

    private TransactionStatus transactionStatus(PlatformTransactionManager transactionManager) {
        TransactionStatus status = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(status);
        return status;
    }

    private AiConversationStore transactionalStore(PlatformTransactionManager transactionManager) {
        TransactionInterceptor interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(transactionManager);
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource(false));
        ProxyFactory proxyFactory = new ProxyFactory(store);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(interceptor);
        return (AiConversationStore) proxyFactory.getProxy();
    }
}
