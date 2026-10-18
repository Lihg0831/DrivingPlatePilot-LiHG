package com.jiakao.ydt.controller;

import com.jiakao.ydt.ai.history.AiConversationService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.aihistory.AiConversationListResponse;
import com.jiakao.ydt.dto.aihistory.AiConversationSummary;
import com.jiakao.ydt.dto.aihistory.AiMessagePage;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/ai/conversations")
public class AiConversationController {

    private final AiConversationService service;

    public AiConversationController(AiConversationService service) {
        this.service = service;
    }

    @PostMapping
    public R<AiConversationSummary> create() {
        return R.ok(service.create(SecurityUtils.requireUser()));
    }

    @GetMapping
    public R<AiConversationListResponse> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return R.ok(service.list(SecurityUtils.requireUser(), page, pageSize));
    }

    @GetMapping("/{id}/messages")
    public R<AiMessagePage> messages(
            @PathVariable Long id,
            @RequestParam(required = false) Long beforeId,
            @RequestParam(defaultValue = "50") int pageSize) {
        return R.ok(service.messages(SecurityUtils.requireUser(), id, beforeId, pageSize));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        service.delete(SecurityUtils.requireUser(), id);
        return R.ok();
    }
}
