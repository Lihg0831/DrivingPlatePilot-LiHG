package com.jiakao.ydt.chat.controller;

import com.jiakao.ydt.chat.dto.GuestClaimResultVO;
import com.jiakao.ydt.chat.dto.GuestSessionVO;
import com.jiakao.ydt.chat.dto.WsTicketVO;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatGuestSessionService;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.chat.ws.ChatWsTicketService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/chat")
@RequiredArgsConstructor
public class ChatGuestController {

    private final ChatGuestSessionService guestSessionService;
    private final ChatIdentityResolver identityResolver;
    private final ChatWsTicketService wsTicketService;
    @Autowired(required = false)
    private PublicRateLimitGuard publicRateLimitGuard;

    @PostMapping("/guest/session")
    public R<GuestSessionVO> createOrRenewGuestSession(HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkGuestChat(request);
        }
        String existing = request.getHeader(ChatConstants.GUEST_TOKEN_HEADER);
        String ip = ChatIdentityResolver.extractClientIp(request);
        return R.ok(guestSessionService.createOrRenew(existing, ip));
    }

    @PostMapping("/guest/claim")
    @PreAuthorize("hasRole('STUDENT')")
    public R<GuestClaimResultVO> claimGuestSessions(
            @RequestBody(required = false) Map<String, String> body,
            HttpServletRequest request) {
        String token = body != null ? body.get("guestToken") : null;
        if (token == null || token.isBlank()) {
            token = request.getHeader(ChatConstants.GUEST_TOKEN_HEADER);
        }
        return R.ok(guestSessionService.claimForStudent(SecurityUtils.requireUser(), token));
    }

    @PostMapping("/ws-ticket")
    public R<WsTicketVO> issueWsTicket(HttpServletRequest request) {
        ChatIdentity identity = identityResolver.resolveRequired(request);
        return R.ok(wsTicketService.issueTicket(identity));
    }
}
