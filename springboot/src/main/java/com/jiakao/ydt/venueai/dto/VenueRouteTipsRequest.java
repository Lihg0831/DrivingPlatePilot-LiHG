package com.jiakao.ydt.venueai.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 考场线路 AI 避坑清单请求参数（#6A）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record VenueRouteTipsRequest(Boolean forceRefresh) {

    public boolean isForceRefresh() {
        return Boolean.TRUE.equals(forceRefresh);
    }
}
