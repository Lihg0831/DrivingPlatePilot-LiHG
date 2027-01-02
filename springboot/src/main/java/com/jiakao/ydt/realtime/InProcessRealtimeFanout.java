package com.jiakao.ydt.realtime;

import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.alert.sse.AlertSseHub;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.ws.ChatWsSessionRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 进程内直推默认实现：在单机或 Redis 不可用时零延迟、零报错投递本地连接。
 */
@Component
public class InProcessRealtimeFanout implements RealtimeFanout {

    private final ChatWsSessionRegistry sessionRegistry;
    private final AlertSseHub alertSseHub;

    @Autowired
    public InProcessRealtimeFanout(
            ObjectProvider<ChatWsSessionRegistry> sessionRegistryProvider,
            ObjectProvider<AlertSseHub> alertSseHubProvider) {
        this(
                sessionRegistryProvider == null ? null : sessionRegistryProvider.getIfAvailable(),
                alertSseHubProvider == null ? null : alertSseHubProvider.getIfAvailable());
    }

    public InProcessRealtimeFanout(ChatWsSessionRegistry sessionRegistry, AlertSseHub alertSseHub) {
        this.sessionRegistry = sessionRegistry;
        this.alertSseHub = alertSseHub;
    }

    @Override
    public void publishChatFrame(Set<String> identityKeys, ChatWsFrame frame) {
        if (sessionRegistry == null || identityKeys == null || identityKeys.isEmpty() || frame == null) {
            return;
        }
        for (String key : identityKeys) {
            if (key != null && !key.isBlank()) {
                sessionRegistry.sendToIdentity(key, frame);
            }
        }
    }

    @Override
    public void publishEvictIdentity(String identityKey, String reason) {
        if (sessionRegistry == null || identityKey == null || identityKey.isBlank()) {
            return;
        }
        sessionRegistry.evictLocalIdentity(identityKey, reason);
    }

    @Override
    public void publishAlertNew(Long recipientUserId, BizAlertNotification notification) {
        if (alertSseHub == null || recipientUserId == null || notification == null) {
            return;
        }
        alertSseHub.publishAlert(recipientUserId, notification);
    }

    @Override
    public void publishAlertUnread(Long recipientUserId, long unreadCount, long highUnreadCount) {
        if (alertSseHub == null || recipientUserId == null) {
            return;
        }
        alertSseHub.publishUnreadCount(recipientUserId, unreadCount, highUnreadCount);
    }
}
