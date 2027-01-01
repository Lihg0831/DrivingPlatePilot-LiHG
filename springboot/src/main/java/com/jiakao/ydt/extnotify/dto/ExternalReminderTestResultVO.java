package com.jiakao.ydt.extnotify.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 手动测试站外提醒结果。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExternalReminderTestResultVO {

    /** SENT / DEGRADED_DEV_LOG / FAILED */
    private String status;

    private String message;

    private List<ChannelDeliveryItem> results;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChannelDeliveryItem {
        private String channelType;
        private String targetMasked;
        private String status;
        private String message;
    }
}
