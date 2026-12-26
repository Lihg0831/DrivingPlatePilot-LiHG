package com.jiakao.ydt.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * IM 固定业务群 AI 群重点总结请求（#8B）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatGroupSummaryRequest(
        Integer limit,
        Boolean forceRefresh) {

    public boolean isForceRefresh() {
        return Boolean.TRUE.equals(forceRefresh);
    }
}
