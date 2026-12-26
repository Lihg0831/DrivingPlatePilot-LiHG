package com.jiakao.ydt.coachai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 教练学员抽屉 AI 带教备课卡请求（#7B）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record StudentPrepCardRequest(Boolean forceRefresh) {

    public boolean isForceRefresh() {
        return Boolean.TRUE.equals(forceRefresh);
    }
}
