package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import com.jiakao.ydt.entity.BizAiConversation;
import com.jiakao.ydt.entity.BizAiMessage;
import com.jiakao.ydt.mapper.BizAiConversationMapper;
import com.jiakao.ydt.mapper.BizAiMessageMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class AiConversationStore {

    private static final String DEFAULT_TITLE = "新对话";
    private static final String COMPLETED = "COMPLETED";

    private final BizAiConversationMapper conversationMapper;
    private final BizAiMessageMapper messageMapper;
    private final AiHistoryJsonCodec jsonCodec;

    public AiConversationStore(
            BizAiConversationMapper conversationMapper,
            BizAiMessageMapper messageMapper,
            AiHistoryJsonCodec jsonCodec) {
        this.conversationMapper = Objects.requireNonNull(conversationMapper, "conversationMapper");
        this.messageMapper = Objects.requireNonNull(messageMapper, "messageMapper");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
    }

    @Transactional
    public BizAiConversation create(SecurityUser user) {
        Long userId = requireUserId(user);
        String roleCode = requireRoleCode(user);
        LocalDateTime now = LocalDateTime.now();

        BizAiConversation row = new BizAiConversation();
        row.setUserId(userId);
        row.setRoleCode(roleCode);
        row.setTitle(DEFAULT_TITLE);
        row.setMessageCount(0);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        if (conversationMapper.insert(row) != 1) {
            throw new BusinessException("会话创建失败");
        }
        return row;
    }

    @Transactional
    public PersistedExchange appendExchange(
            SecurityUser user,
            Long conversationId,
            String turnId,
            String question,
            AiChatResponse response) {
        Long userId = requireUserId(user);
        String roleCode = requireRoleCode(user);
        String logicalTurnId = requireTurnId(turnId);
        BizAiConversation conversation = conversationMapper.selectOwnedForUpdate(
                conversationId, userId, roleCode);
        if (conversation == null) {
            throw new BusinessException("会话不存在或无权操作");
        }
        if (response == null) {
            throw new BusinessException("AI 回复不能为空");
        }

        BizAiMessage existingUser = messageByTurn(
                conversationId, userId, roleCode, logicalTurnId, "USER");
        BizAiMessage existingAssistant = messageByTurn(
                conversationId, userId, roleCode, logicalTurnId, "ASSISTANT");
        if (existingUser != null && existingAssistant != null) {
            if (COMPLETED.equalsIgnoreCase(existingUser.getStatus())
                    && COMPLETED.equalsIgnoreCase(existingAssistant.getStatus())) {
                return new PersistedExchange(
                        existingUser.getId(), existingAssistant.getId(), currentTitle(conversation),
                        existingUser.getContent(), existingAssistant.getContent(),
                        jsonCodec.readStringList(existingAssistant.getDataSourcesJson()),
                        jsonCodec.readStringList(existingAssistant.getSuggestionsJson()),
                        jsonCodec.readCharts(existingAssistant.getDataSourcesJson()),
                        jsonCodec.readActionCards(existingAssistant.getDataSourcesJson()));
            }
            throw new BusinessException("会话消息幂等状态未完成，请重试");
        }
        if (existingUser != null || existingAssistant != null) {
            throw new BusinessException("会话消息幂等状态未完成，请重试");
        }

        LocalDateTime completedAt = LocalDateTime.now();
        BizAiMessage userMessage = message(
                conversationId, userId, roleCode, "USER",
                question == null ? "" : question, logicalTurnId, completedAt);
        if (messageMapper.insert(userMessage) != 1) {
            throw new BusinessException("会话消息保存失败");
        }

        BizAiMessage assistantMessage = message(
                conversationId, userId, roleCode, "ASSISTANT",
                response.getReply() == null ? "" : response.getReply(), logicalTurnId, completedAt);
        assistantMessage.setModel(response.getModel());
        assistantMessage.setSourcesJson(jsonCodec.writeSources(
                response.getSources() == null ? List.of() : response.getSources()));
        assistantMessage.setDataSourcesJson(jsonCodec.writeDataSourcesMetadata(
                response.getDataSources(), response.getCharts(), response.getActionCards(), 16_384, "AI 数据依据"));
        assistantMessage.setSuggestionsJson(jsonCodec.writeStringList(
                response.getSuggestions(), 4096, "AI 推荐追问"));
        if (messageMapper.insert(assistantMessage) != 1) {
            throw new BusinessException("会话消息保存失败");
        }

        String proposedTitle = titleFrom(question);
        if (conversationMapper.appendCompletedExchange(
                conversationId, userId, roleCode, proposedTitle, completedAt) != 1) {
            throw new BusinessException("会话保存失败");
        }
        BizAiConversation updated = ownedConversation(conversationId, userId, roleCode);
        if (updated == null) {
            throw new BusinessException("会话保存失败");
        }
        return new PersistedExchange(
                userMessage.getId(), assistantMessage.getId(), currentTitle(updated, proposedTitle),
                userMessage.getContent(), assistantMessage.getContent(),
                response.getDataSources(), response.getSuggestions(), response.getCharts(), response.getActionCards());
    }

    @Transactional
    PersistedExchange completedExchange(SecurityUser user, Long conversationId, String turnId) {
        Long userId = requireUserId(user);
        String roleCode = requireRoleCode(user);
        String logicalTurnId = requireTurnId(turnId);
        BizAiConversation conversation = conversationMapper.selectOwnedForUpdate(
                conversationId, userId, roleCode);
        if (conversation == null) {
            throw new BusinessException("会话不存在或无权操作");
        }
        BizAiMessage existingUser = messageByTurn(conversationId, userId, roleCode, logicalTurnId, "USER");
        BizAiMessage existingAssistant = messageByTurn(conversationId, userId, roleCode, logicalTurnId, "ASSISTANT");
        if (existingUser == null || existingAssistant == null
                || !COMPLETED.equalsIgnoreCase(existingUser.getStatus())
                || !COMPLETED.equalsIgnoreCase(existingAssistant.getStatus())) {
            return null;
        }
        return new PersistedExchange(existingUser.getId(), existingAssistant.getId(),
                currentTitle(conversation), existingUser.getContent(), existingAssistant.getContent(),
                jsonCodec.readStringList(existingAssistant.getDataSourcesJson()),
                jsonCodec.readStringList(existingAssistant.getSuggestionsJson()),
                jsonCodec.readCharts(existingAssistant.getDataSourcesJson()),
                jsonCodec.readActionCards(existingAssistant.getDataSourcesJson()));
    }

    /**
     * Finds a completed first-turn exchange when the original request did not
     * yet have a conversation id. Recovery is only safe when the owner has one
     * completed conversation for the logical turn; an ambiguous match is left
     * unrecovered so a request cannot inherit another conversation's reply.
     */
    @Transactional(readOnly = true)
    CompletedTurn completedTurn(SecurityUser user, String turnId) {
        Long userId = requireUserId(user);
        String roleCode = requireRoleCode(user);
        String logicalTurnId = requireTurnId(turnId);
        List<BizAiMessage> rows = messageMapper.selectList(new LambdaQueryWrapper<BizAiMessage>()
                .eq(BizAiMessage::getUserId, userId)
                .eq(BizAiMessage::getRoleCode, roleCode)
                .eq(BizAiMessage::getRequestId, logicalTurnId)
                .in(BizAiMessage::getMessageRole, List.of("USER", "ASSISTANT"))
                .eq(BizAiMessage::getStatus, COMPLETED)
                .orderByDesc(BizAiMessage::getConversationId)
                .orderByDesc(BizAiMessage::getId));
        if (rows == null || rows.isEmpty()) {
            return null;
        }

        Map<Long, BizAiMessage> userMessages = new LinkedHashMap<>();
        Map<Long, BizAiMessage> assistantMessages = new LinkedHashMap<>();
        for (BizAiMessage row : rows) {
            if (row == null || row.getConversationId() == null) {
                continue;
            }
            if ("USER".equalsIgnoreCase(row.getMessageRole())) {
                userMessages.putIfAbsent(row.getConversationId(), row);
            } else if ("ASSISTANT".equalsIgnoreCase(row.getMessageRole())) {
                assistantMessages.putIfAbsent(row.getConversationId(), row);
            }
        }
        CompletedTurn match = null;
        for (Map.Entry<Long, BizAiMessage> entry : userMessages.entrySet()) {
            BizAiMessage assistant = assistantMessages.get(entry.getKey());
            if (assistant == null) {
                continue;
            }
            BizAiConversation conversation = ownedConversation(entry.getKey(), userId, roleCode);
            if (conversation == null) {
                continue;
            }
            BizAiMessage userMessage = entry.getValue();
            CompletedTurn candidate = new CompletedTurn(entry.getKey(), new PersistedExchange(
                    userMessage.getId(), assistant.getId(), currentTitle(conversation),
                    userMessage.getContent(), assistant.getContent(),
                    jsonCodec.readStringList(assistant.getDataSourcesJson()),
                    jsonCodec.readStringList(assistant.getSuggestionsJson()),
                    jsonCodec.readCharts(assistant.getDataSourcesJson()),
                    jsonCodec.readActionCards(assistant.getDataSourcesJson())));
            if (match != null) {
                return null;
            }
            match = candidate;
        }
        return match;
    }

    /**
     * Compatibility overload for direct callers that predate logical turn ids.
     * It never falls back to the transport request id; a response turn id is used
     * when available and otherwise a fresh bounded id is generated.
     */
    @Transactional
    public PersistedExchange appendExchange(
            SecurityUser user,
            Long conversationId,
            String question,
            AiChatResponse response) {
        String turnId = response == null ? null : response.getTurnId();
        if (turnId == null || turnId.isBlank()) {
            turnId = "legacy-" + UUID.randomUUID();
        }
        return appendExchange(user, conversationId, turnId, question, response);
    }

    private BizAiMessage messageByTurn(
            Long conversationId,
            Long userId,
            String roleCode,
            String turnId,
            String messageRole) {
        return messageMapper.selectOne(new LambdaQueryWrapper<BizAiMessage>()
                .eq(BizAiMessage::getConversationId, conversationId)
                .eq(BizAiMessage::getUserId, userId)
                .eq(BizAiMessage::getRoleCode, roleCode)
                .isNotNull(BizAiMessage::getRequestId)
                .eq(BizAiMessage::getRequestId, turnId)
                .eq(BizAiMessage::getMessageRole, messageRole));
    }

    private String currentTitle(BizAiConversation conversation) {
        return currentTitle(conversation, DEFAULT_TITLE);
    }

    private String currentTitle(BizAiConversation conversation, String fallback) {
        return conversation.getTitle() == null || conversation.getTitle().isBlank()
                ? fallback
                : conversation.getTitle();
    }

    private String requireTurnId(String turnId) {
        if (turnId == null || turnId.isBlank() || turnId.length() > 64) {
            throw new BusinessException("逻辑轮次标识无效");
        }
        return turnId;
    }

    /**
     * Best-effort update of dynamic follow-up suggestions on a persisted assistant message.
     * Strictly scoped by (id, conversationId, userId, roleCode, messageRole='ASSISTANT').
     */
    @Transactional
    public boolean updateAssistantSuggestions(
            SecurityUser user,
            Long conversationId,
            Long assistantMessageId,
            List<String> suggestions) {
        if (user == null || user.getId() == null || conversationId == null || assistantMessageId == null) {
            return false;
        }
        String roleCode = requireRoleCode(user);
        String json = jsonCodec.writeStringList(suggestions, 4096, "AI 推荐追问");
        if (json == null) {
            return false;
        }
        LambdaUpdateWrapper<BizAiMessage> update = new LambdaUpdateWrapper<BizAiMessage>()
                .eq(BizAiMessage::getId, assistantMessageId)
                .eq(BizAiMessage::getConversationId, conversationId)
                .eq(BizAiMessage::getUserId, user.getId())
                .eq(BizAiMessage::getRoleCode, roleCode)
                .eq(BizAiMessage::getMessageRole, "ASSISTANT")
                .eq(BizAiMessage::getStatus, COMPLETED)
                .set(BizAiMessage::getSuggestionsJson, json);
        return messageMapper.update(null, update) == 1;
    }

    @Transactional
    public void delete(SecurityUser user, Long conversationId) {
        Long userId = requireUserId(user);
        String roleCode = requireRoleCode(user);
        if (conversationId == null
                || conversationMapper.selectCount(ownerConversation(conversationId, userId, roleCode)) != 1L) {
            throw new BusinessException("会话不存在或无权操作");
        }

        messageMapper.delete(new LambdaQueryWrapper<BizAiMessage>()
                .eq(BizAiMessage::getConversationId, conversationId)
                .eq(BizAiMessage::getUserId, userId)
                .eq(BizAiMessage::getRoleCode, roleCode));
        if (conversationMapper.delete(ownerConversation(conversationId, userId, roleCode)) != 1) {
            throw new BusinessException("会话不存在或无权操作");
        }
    }

    private BizAiConversation ownedConversation(Long conversationId, Long userId, String roleCode) {
        if (conversationId == null) {
            return null;
        }
        return conversationMapper.selectOne(ownerConversation(conversationId, userId, roleCode));
    }

    private LambdaQueryWrapper<BizAiConversation> ownerConversation(
            Long conversationId,
            Long userId,
            String roleCode) {
        return new LambdaQueryWrapper<BizAiConversation>()
                .eq(BizAiConversation::getId, conversationId)
                .eq(BizAiConversation::getUserId, userId)
                .eq(BizAiConversation::getRoleCode, roleCode);
    }

    private BizAiMessage message(
            Long conversationId,
            Long userId,
            String roleCode,
            String messageRole,
            String content,
            String turnId,
            LocalDateTime createTime) {
        BizAiMessage row = new BizAiMessage();
        row.setConversationId(conversationId);
        row.setUserId(userId);
        row.setRoleCode(roleCode);
        row.setMessageRole(messageRole);
        row.setContent(content);
        row.setRequestId(turnId);
        row.setStatus(COMPLETED);
        row.setCreateTime(createTime);
        return row;
    }

    private Long requireUserId(SecurityUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException("用户身份无效");
        }
        return user.getId();
    }

    private String requireRoleCode(SecurityUser user) {
        if (user == null || user.getRoleCode() == null || user.getRoleCode().isBlank()) {
            throw new BusinessException("用户身份无效");
        }
        return user.getRoleCode().trim().toUpperCase(Locale.ROOT);
    }

    private String titleFrom(String message) {
        if (message == null) {
            return DEFAULT_TITLE;
        }
        String normalized = message.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (normalized.isEmpty()) {
            return DEFAULT_TITLE;
        }
        int codePoints = Math.min(40, normalized.codePointCount(0, normalized.length()));
        return normalized.substring(0, normalized.offsetByCodePoints(0, codePoints));
    }

    public record PersistedExchange(Long userMessageId, Long assistantMessageId, String title,
                                    String question, String reply,
                                    List<String> dataSources, List<String> suggestions,
                                    List<AiReviewTrendVO> charts,
                                    List<AiActionCardVO> actionCards) {
        public PersistedExchange {
            dataSources = List.copyOf(dataSources == null ? List.of() : dataSources);
            suggestions = List.copyOf(suggestions == null ? List.of() : suggestions);
            charts = List.copyOf(charts == null ? List.of() : charts);
            actionCards = List.copyOf(actionCards == null ? List.of() : actionCards);
        }

        public PersistedExchange(Long userMessageId, Long assistantMessageId, String title,
                                 String question, String reply,
                                 List<String> dataSources, List<String> suggestions,
                                 List<AiReviewTrendVO> charts) {
            this(userMessageId, assistantMessageId, title, question, reply,
                    dataSources, suggestions, charts, List.of());
        }

        public PersistedExchange(Long userMessageId, Long assistantMessageId, String title,
                                 String question, String reply,
                                 List<String> dataSources, List<String> suggestions) {
            this(userMessageId, assistantMessageId, title, question, reply,
                    dataSources, suggestions, List.of(), List.of());
        }

        public PersistedExchange(Long userMessageId, Long assistantMessageId, String title) {
            this(userMessageId, assistantMessageId, title, null, null,
                    List.of(), List.of(), List.of(), List.of());
        }

        public PersistedExchange(Long userMessageId, Long assistantMessageId, String title,
                                 String question, String reply) {
            this(userMessageId, assistantMessageId, title, question, reply,
                    List.of(), List.of(), List.of(), List.of());
        }
    }

    public record CompletedTurn(Long conversationId, PersistedExchange exchange) {
    }
}
