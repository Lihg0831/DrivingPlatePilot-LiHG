package com.jiakao.ydt.chat.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryRequest;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryVO;
import com.jiakao.ydt.chat.dto.ChatReplyDraftRequest;
import com.jiakao.ydt.chat.dto.ChatReplyDraftVO;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatAiCopilotService;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * IM 智能副驾驶控制器（#8A 专业答复草稿 / #8B 群重点总结）。
 *
 * <p>独立于既有 {@code ChatConversationController}/{@code ChatMessageController}（零改动既有构造器），
 * 一律使用 {@code identityResolver.fromSecurityUser(SecurityUtils.requireUser())}（禁用 guest fallback）。</p>
 */
@RestController
@RequestMapping("/chat")
public class ChatAiCopilotController {

    private final ChatIdentityResolver identityResolver;
    private final ChatAiCopilotService copilotService;
    private final AiRequestGuard requestGuard;

    public ChatAiCopilotController(
            ChatIdentityResolver identityResolver,
            ChatAiCopilotService copilotService,
            AiRequestGuard requestGuard) {
        this.identityResolver = Objects.requireNonNull(identityResolver, "identityResolver");
        this.copilotService = Objects.requireNonNull(copilotService, "copilotService");
        this.requestGuard = Objects.requireNonNull(requestGuard, "requestGuard");
    }

    @PostMapping("/conversations/{id}/ai/reply-draft")
    @PreAuthorize("hasAnyRole('SCHOOL','COACH')")
    public R<ChatReplyDraftVO> replyDraft(
            @PathVariable Long id,
            @RequestBody(required = false) ChatReplyDraftRequest request) {
        SecurityUser user = SecurityUtils.requireUser();
        requestGuard.checkChatCopilot(user);
        ChatIdentity actor = identityResolver.fromSecurityUser(user);
        return R.ok(copilotService.draftReply(actor, id, request));
    }

    @PostMapping("/conversations/{id}/ai/group-summary")
    @PreAuthorize("isAuthenticated()")
    public R<ChatGroupSummaryVO> groupSummary(
            @PathVariable Long id,
            @RequestBody(required = false) ChatGroupSummaryRequest request) {
        SecurityUser user = SecurityUtils.requireUser();
        requestGuard.checkChatCopilot(user);
        ChatIdentity actor = identityResolver.fromSecurityUser(user);
        return R.ok(copilotService.summarizeGroup(actor, id, request));
    }
}
