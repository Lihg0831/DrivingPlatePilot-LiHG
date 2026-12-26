package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.AiMessage;
import com.jiakao.ydt.dto.aihistory.AiConversationListResponse;
import com.jiakao.ydt.dto.aihistory.AiConversationSummary;
import com.jiakao.ydt.dto.aihistory.AiMessagePage;
import com.jiakao.ydt.dto.aihistory.AiMessageView;
import com.jiakao.ydt.entity.BizAiConversation;
import com.jiakao.ydt.entity.BizAiMessage;
import com.jiakao.ydt.mapper.BizAiConversationMapper;
import com.jiakao.ydt.mapper.BizAiMessageMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Service
public class AiConversationService {

    private final BizAiConversationMapper conversationMapper;
    private final BizAiMessageMapper messageMapper;
    private final AiConversationStore store;
    private final AiHistoryJsonCodec jsonCodec;

    public AiConversationService(
            BizAiConversationMapper conversationMapper,
            BizAiMessageMapper messageMapper,
            AiConversationStore store,
            AiHistoryJsonCodec jsonCodec) {
        this.conversationMapper = Objects.requireNonNull(conversationMapper, "conversationMapper");
        this.messageMapper = Objects.requireNonNull(messageMapper, "messageMapper");
        this.store = Objects.requireNonNull(store, "store");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
    }

    public AiConversationSummary create(SecurityUser user) {
        return summary(store.create(user));
    }

    public AiConversationListResponse list(SecurityUser user, int page, int pageSize) {
        Owner owner = owner(user);
        int normalizedPage = Math.max(1, page);
        int normalizedPageSize = clamp(pageSize, 1, 50);
        Page<BizAiConversation> request = new Page<>(normalizedPage, normalizedPageSize);
        Page<BizAiConversation> result = conversationMapper.selectPage(
                request,
                new LambdaQueryWrapper<BizAiConversation>()
                        .eq(BizAiConversation::getUserId, owner.userId())
                        .eq(BizAiConversation::getRoleCode, owner.roleCode())
                        .orderByDesc(BizAiConversation::getUpdateTime)
                        .orderByDesc(BizAiConversation::getId));

        List<BizAiConversation> records = result == null || result.getRecords() == null
                ? List.of()
                : result.getRecords();
        List<AiConversationSummary> items = records.stream().map(this::summary).toList();
        long total = result == null ? 0L : result.getTotal();
        return new AiConversationListResponse(items, total, normalizedPage, normalizedPageSize);
    }

    public AiMessagePage messages(
            SecurityUser user,
            Long conversationId,
            Long beforeId,
            int pageSize) {
        Owner owner = owner(user);
        requireOwnedConversation(conversationId, owner);
        int normalizedPageSize = clamp(pageSize, 1, 100);

        LambdaQueryWrapper<BizAiMessage> query = ownerMessages(conversationId, owner)
                .lt(beforeId != null, BizAiMessage::getId, beforeId)
                .orderByDesc(BizAiMessage::getId)
                .last("LIMIT " + (normalizedPageSize + 1));
        List<BizAiMessage> rows = messageMapper.selectList(query);
        if (rows == null) {
            rows = List.of();
        }

        boolean hasMore = rows.size() > normalizedPageSize;
        int retainedSize = Math.min(rows.size(), normalizedPageSize);
        List<BizAiMessage> retained = new ArrayList<>(rows.subList(0, retainedSize));
        Collections.reverse(retained);
        List<AiMessageView> items = retained.stream().map(this::messageView).toList();
        Long nextBeforeId = retained.isEmpty() ? null : retained.get(0).getId();
        return new AiMessagePage(items, nextBeforeId, hasMore);
    }

    public List<AiMessage> historyForPrompt(SecurityUser user, Long conversationId) {
        Owner owner = owner(user);
        requireOwnedConversation(conversationId, owner);
        List<BizAiMessage> rows = messageMapper.selectList(ownerMessages(conversationId, owner)
                .eq(BizAiMessage::getStatus, "COMPLETED")
                .in(BizAiMessage::getMessageRole, "USER", "ASSISTANT")
                .orderByDesc(BizAiMessage::getId)
                .last("LIMIT 50"));
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }

        List<BizAiMessage> chronological = new ArrayList<>(rows);
        Collections.reverse(chronological);
        List<AiMessage> history = new ArrayList<>(chronological.size());
        for (BizAiMessage row : chronological) {
            AiMessage item = new AiMessage();
            item.setRole(externalRole(row.getMessageRole()));
            item.setContent(row.getContent());
            history.add(item);
        }
        return List.copyOf(history);
    }

    @Transactional
    public void delete(SecurityUser user, Long conversationId) {
        Owner owner = owner(user);
        requireOwnedConversation(conversationId, owner);
        store.delete(user, conversationId);
    }

    private void requireOwnedConversation(Long conversationId, Owner owner) {
        if (conversationId == null || conversationMapper.selectCount(
                ownerConversation(conversationId, owner)) != 1L) {
            throw new BusinessException("会话不存在或无权操作");
        }
    }

    private LambdaQueryWrapper<BizAiConversation> ownerConversation(
            Long conversationId,
            Owner owner) {
        return new LambdaQueryWrapper<BizAiConversation>()
                .eq(BizAiConversation::getId, conversationId)
                .eq(BizAiConversation::getUserId, owner.userId())
                .eq(BizAiConversation::getRoleCode, owner.roleCode());
    }

    private LambdaQueryWrapper<BizAiMessage> ownerMessages(Long conversationId, Owner owner) {
        return new LambdaQueryWrapper<BizAiMessage>()
                .eq(BizAiMessage::getConversationId, conversationId)
                .eq(BizAiMessage::getUserId, owner.userId())
                .eq(BizAiMessage::getRoleCode, owner.roleCode());
    }

    private AiConversationSummary summary(BizAiConversation row) {
        return new AiConversationSummary(
                row.getId(),
                row.getTitle(),
                row.getMessageCount() == null ? 0 : row.getMessageCount(),
                row.getLastMessageAt(),
                row.getCreateTime(),
                row.getUpdateTime());
    }

    private AiMessageView messageView(BizAiMessage row) {
        JsonNode sources = jsonCodec.readTree(row.getSourcesJson(), "AI 来源");
        if (sources == null || sources.isNull()) {
            sources = JsonNodeFactory.instance.arrayNode();
        }
        return new AiMessageView(
                row.getId(),
                externalRole(row.getMessageRole()),
                row.getContent(),
                row.getModel(),
                sources,
                row.getCreateTime(),
                jsonCodec.readStringList(row.getDataSourcesJson()),
                jsonCodec.readStringList(row.getSuggestionsJson()),
                jsonCodec.readCharts(row.getDataSourcesJson()),
                jsonCodec.readActionCards(row.getDataSourcesJson()));
    }

    private String externalRole(String storedRole) {
        return storedRole == null ? "" : storedRole.toLowerCase(Locale.ROOT);
    }

    private Owner owner(SecurityUser user) {
        if (user == null || user.getId() == null
                || user.getRoleCode() == null || user.getRoleCode().isBlank()) {
            throw new BusinessException("用户身份无效");
        }
        return new Owner(user.getId(), user.getRoleCode().trim().toUpperCase(Locale.ROOT));
    }

    private int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private record Owner(Long userId, String roleCode) {
    }
}
