package com.jiakao.ydt.chat.controller;

import com.jiakao.ydt.chat.dto.ChatContactVO;
import com.jiakao.ydt.chat.dto.ChatConversationSettingsRequest;
import com.jiakao.ydt.chat.dto.ChatConversationVO;
import com.jiakao.ydt.chat.dto.ChatMemberVO;
import com.jiakao.ydt.chat.dto.ChatMessageVO;
import com.jiakao.ydt.chat.dto.ChatSuggestionsVO;
import com.jiakao.ydt.chat.dto.GuestInquiryRequest;
import com.jiakao.ydt.chat.dto.SendMessageRequest;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatContextSuggestionService;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatGroupGovernanceService;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.service.ChatPresenceLookup;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/chat")
@RequiredArgsConstructor
public class ChatConversationController {

    private final ChatIdentityResolver identityResolver;
    private final ChatPermissionService permissionService;
    private final ChatConversationService conversationService;
    private final ChatMessageService messageService;
    private final ChatGroupGovernanceService groupGovernanceService;
    private final ChatContextSuggestionService suggestionService;
    private final ObjectProvider<ChatPresenceLookup> presenceLookupProvider;
    @Autowired(required = false)
    private PublicRateLimitGuard publicRateLimitGuard;

    @GetMapping("/contacts")
    @PreAuthorize("isAuthenticated()")
    public R<List<ChatContactVO>> listContacts(HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        ChatPresenceLookup lookup = presenceLookupProvider.getIfAvailable();
        return R.ok(permissionService.listReachableContacts(actor, lookup == null ? null : lookup::isOnline));
    }

    @GetMapping("/conversations")
    public R<List<ChatConversationVO>> listConversations(HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(conversationService.listMyConversations(actor));
    }

    @PostMapping("/conversations/direct")
    @PreAuthorize("isAuthenticated()")
    public R<ChatConversationVO> openDirect(
            @RequestBody Map<String, Long> body,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        Long targetUserId = body == null ? null : body.get("targetUserId");
        return R.ok(conversationService.openOrGetDirect(actor, targetUserId));
    }

    @PostMapping("/conversations/guest-inquiry")
    public R<ChatConversationVO> openGuestInquiry(
            @RequestBody GuestInquiryRequest req,
            HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkGuestChat(request);
        }
        ChatIdentity actor = identityResolver.resolveRequired(request);
        ChatConversationVO conv = conversationService.openOrGetGuestInquiry(
                actor, req == null ? null : req.schoolId(), req == null ? null : req.coachId());
        if (req != null && Boolean.TRUE.equals(req.sendContextCard())) {
            Map<String, Object> cardParams = new HashMap<>();
            if (req.schoolId() != null) {
                cardParams.put("schoolId", req.schoolId());
            }
            if (req.coachId() != null) {
                cardParams.put("coachId", req.coachId());
            }
            try {
                ChatMessageVO sentCard = messageService.sendMessage(actor, conv.id(), new SendMessageRequest(
                        "inq-card-" + UUID.randomUUID(),
                        ChatConstants.MSG_CARD_SCHOOL_INQUIRY,
                        null,
                        cardParams,
                        null, null, false), ChatIdentityResolver.extractClientIp(request));
                if (sentCard != null) {
                    String cardPreview = sentCard.content() != null && !sentCard.content().isBlank()
                            ? ChatMessageService.truncateCodePoints(sentCard.content(), ChatMessageService.CONV_PREVIEW_CODE_POINTS)
                            : conv.lastMsgPreview();
                    conv = new ChatConversationVO(
                            conv.id(), conv.convType(), conv.status(), conv.title(),
                            conv.peerRole(), conv.peerUserId(), conv.peerGuestSessionId(),
                            conv.peerIdentityKey(), conv.peerAvatar(), conv.schoolName(),
                            conv.schoolId(), conv.coachId(), conv.online(),
                            conv.memberRole(), conv.membershipStatus(), conv.memberCount(),
                            conv.unreadCount(), conv.mentionUnreadCount(),
                            conv.pinned(), conv.muted(), conv.announcement(),
                            sentCard.id(), cardPreview, sentCard.createTime(),
                            sentCard.id(), conv.peerLastReadMsgId()
                    );
                }
            } catch (RuntimeException ignored) {
                // Keep conversation opening non-blocking even if context card builder unavailable
            }
        }
        return R.ok(conv);
    }

    @PatchMapping("/conversations/{id}/settings")
    public R<ChatConversationVO> updateSettings(
            @PathVariable Long id,
            @RequestBody ChatConversationSettingsRequest req,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(conversationService.updateSettings(
                actor, id, req == null ? null : req.pinned(), req == null ? null : req.muted()));
    }

    @PutMapping("/conversations/{id}/announcement")
    @PreAuthorize("isAuthenticated()")
    public R<Void> updateAnnouncement(
            @PathVariable Long id,
            @RequestBody Map<String, String> body,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        groupGovernanceService.updateAnnouncement(actor, id, body == null ? null : body.get("announcement"));
        return R.ok();
    }

    @GetMapping("/conversations/{id}/essences")
    @PreAuthorize("isAuthenticated()")
    public R<List<ChatMessageVO>> listEssences(@PathVariable Long id, HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(groupGovernanceService.listPinnedEssences(actor, id));
    }

    @GetMapping("/conversations/{id}/members")
    @PreAuthorize("isAuthenticated()")
    public R<List<ChatMemberVO>> listMembers(@PathVariable Long id, HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        return R.ok(groupGovernanceService.listGroupMembers(actor, id));
    }

    @PostMapping("/conversations/{id}/suggestions")
    public R<ChatSuggestionsVO> suggestions(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Long> body,
            HttpServletRequest request) {
        ChatIdentity actor = identityResolver.resolveRequired(request);
        Long replyToMsgId = body == null ? null : body.get("replyToMsgId");
        return R.ok(suggestionService.suggest(actor, id, replyToMsgId));
    }
}
