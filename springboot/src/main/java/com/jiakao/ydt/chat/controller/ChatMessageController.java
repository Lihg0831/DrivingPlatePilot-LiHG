package com.jiakao.ydt.chat.controller;

import com.jiakao.ydt.chat.dto.ChatMessageVO;
import com.jiakao.ydt.chat.dto.ForwardMessageRequest;
import com.jiakao.ydt.chat.dto.GroupReadDetailVO;
import com.jiakao.ydt.chat.dto.PinnedEssenceToggleVO;
import com.jiakao.ydt.chat.dto.ReactionSummaryVO;
import com.jiakao.ydt.chat.dto.ReadReceiptVO;
import com.jiakao.ydt.chat.dto.SendMessageRequest;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatGroupGovernanceService;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.common.R;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/chat")
@RequiredArgsConstructor
public class ChatMessageController {

    private final ChatIdentityResolver identityResolver;
    private final ChatMessageService messageService;
    private final ChatGroupGovernanceService groupGovernanceService;

    @GetMapping("/conversations/{id}/messages")
    public R<List<ChatMessageVO>> listMessages(
            @PathVariable Long id,
            @RequestParam(required = false) Long beforeId,
            @RequestParam(required = false) Long afterId,
            @RequestParam(defaultValue = "30") int limit,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(messageService.listMessages(actor, id, beforeId, afterId, limit));
    }

    @GetMapping("/conversations/{id}/messages/around/{msgId}")
    public R<List<ChatMessageVO>> listAround(
            @PathVariable Long id,
            @PathVariable Long msgId,
            @RequestParam(defaultValue = "15") int radius,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(messageService.listMessagesAround(actor, id, msgId, radius));
    }

    @GetMapping("/conversations/{id}/messages/search")
    public R<List<ChatMessageVO>> searchMessages(
            @PathVariable Long id,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long senderUserId,
            @RequestParam(defaultValue = "false") boolean cardsOnly,
            @RequestParam(defaultValue = "30") int limit,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(messageService.searchMessages(actor, id, keyword, senderUserId, cardsOnly, limit));
    }

    @PostMapping("/conversations/{id}/messages")
    public R<ChatMessageVO> sendMessage(
            @PathVariable Long id,
            @RequestBody SendMessageRequest req,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(messageService.sendMessage(actor, id, req, ChatIdentityResolver.extractClientIp(request)));
    }

    @PostMapping("/messages/{msgId}/recall")
    public R<Void> recall(@PathVariable Long msgId, HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        messageService.recallMessage(actor, msgId);
        return R.ok();
    }

    @PostMapping("/messages/{msgId}/reactions/toggle")
    public R<List<ReactionSummaryVO>> toggleReaction(
            @PathVariable Long msgId,
            @RequestBody Map<String, String> body,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        String emoji = body == null ? null : body.get("emoji");
        return R.ok(messageService.toggleReaction(actor, msgId, emoji));
    }

    @PostMapping("/conversations/{id}/read")
    public R<ReadReceiptVO> markRead(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Long> body,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        Long lastReadMsgId = body == null ? null : body.get("lastReadMsgId");
        return R.ok(messageService.markRead(actor, id, lastReadMsgId));
    }

    @GetMapping("/messages/{msgId}/read-details")
    @PreAuthorize("isAuthenticated()")
    public R<GroupReadDetailVO> groupReadDetails(@PathVariable Long msgId, HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(messageService.getGroupReadDetails(actor, msgId));
    }

    @PostMapping("/messages/{msgId}/essence/toggle")
    @PreAuthorize("isAuthenticated()")
    public R<PinnedEssenceToggleVO> toggleEssence(@PathVariable Long msgId, HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(groupGovernanceService.togglePinnedEssence(actor, msgId));
    }

    @PostMapping("/messages/{msgId}/forward")
    @PreAuthorize("isAuthenticated()")
    public R<List<ChatMessageVO>> forward(
            @PathVariable Long msgId,
            @RequestBody ForwardMessageRequest req,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(messageService.forwardMessage(
                actor, msgId, req == null ? null : req.targetConversationIds(),
                ChatIdentityResolver.extractClientIp(request)));
    }
}
