package com.jiakao.ydt.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * IM 驾校/教练 AI 专业答复草稿请求（#8A）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatReplyDraftRequest(
        Long replyToMsgId,
        String tone,
        String hint) {
}
