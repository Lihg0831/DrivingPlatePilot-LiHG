package com.jiakao.ydt.realtime;

import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.chat.model.ChatWsFrame;

import java.util.Set;

/**
 * 跨节点实时推送扇出 SPI（覆盖 WebSocket IM 帧、强制踢线与站内预警/提醒 SSE）。
 */
public interface RealtimeFanout {

    void publishChatFrame(Set<String> identityKeys, ChatWsFrame frame);

    void publishEvictIdentity(String identityKey, String reason);

    void publishAlertNew(Long recipientUserId, BizAlertNotification notification);

    void publishAlertUnread(Long recipientUserId, long unreadCount, long highUnreadCount);
}
