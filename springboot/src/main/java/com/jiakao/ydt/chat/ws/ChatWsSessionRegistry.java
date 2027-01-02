package com.jiakao.ydt.chat.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.service.ChatPresenceLookup;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.realtime.RealtimeFanout;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Spring 原生 WebSocket 进程内多标签页会话注册表：
 * 支持同一用户/游客多标签页同步推送、10 秒离线防闪断宽限以及账号停用立即踢线。
 */
@Slf4j
@Component
public class ChatWsSessionRegistry implements ChatSessionEvictor, ChatPresenceLookup {

    public static final long DEFAULT_OFFLINE_GRACE_MS = 10_000L;

    private final ObjectMapper objectMapper;
    private final long offlineGraceMs;
    private final ScheduledExecutorService scheduler;

    private final Map<String, Set<WebSocketSession>> sessionsByIdentity = new ConcurrentHashMap<>();
    private final Map<String, Object> sessionSendLocks = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> pendingOfflineTasks = new ConcurrentHashMap<>();
    private final Set<String> onlineIdentities = ConcurrentHashMap.newKeySet();
    private volatile ObjectProvider<RealtimeFanout> realtimeFanoutProvider;

    @Autowired
    public ChatWsSessionRegistry(ObjectMapper objectMapper) {
        this(objectMapper, DEFAULT_OFFLINE_GRACE_MS);
    }

    @Autowired(required = false)
    void setRealtimeFanoutProvider(ObjectProvider<RealtimeFanout> realtimeFanoutProvider) {
        this.realtimeFanoutProvider = realtimeFanoutProvider;
    }

    public ChatWsSessionRegistry(ObjectMapper objectMapper, long offlineGraceMs) {
        this.objectMapper = objectMapper;
        this.offlineGraceMs = Math.max(0L, offlineGraceMs);
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "chat-ws-presence-grace");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 注册连接；若从离线切为在线则返回 true（供广播 PRESENCE_CHANGED）。
     */
    public boolean register(ChatIdentity identity, WebSocketSession session) {
        String key = identity.identityKey();
        ScheduledFuture<?> pending = pendingOfflineTasks.remove(key);
        if (pending != null) {
            pending.cancel(false);
        }
        sessionsByIdentity.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(session);
        sessionSendLocks.putIfAbsent(session.getId(), new Object());
        return onlineIdentities.add(key);
    }

    /**
     * 注销连接；无剩余连接时按宽限期延迟标记离线并回调 onOffline。
     */
    public void unregister(ChatIdentity identity, WebSocketSession session, Consumer<String> onOffline) {
        if (identity == null || session == null) {
            return;
        }
        String key = identity.identityKey();
        sessionSendLocks.remove(session.getId());
        Set<WebSocketSession> set = sessionsByIdentity.get(key);
        if (set != null) {
            set.remove(session);
            if (!set.isEmpty()) {
                return;
            }
            sessionsByIdentity.remove(key, set);
        }
        if (offlineGraceMs == 0L) {
            markOfflineNow(key, onOffline);
            return;
        }
        ScheduledFuture<?> prev = pendingOfflineTasks.put(key, scheduler.schedule(() -> {
            pendingOfflineTasks.remove(key);
            Set<WebSocketSession> current = sessionsByIdentity.get(key);
            if (current == null || current.isEmpty()) {
                markOfflineNow(key, onOffline);
            }
        }, offlineGraceMs, TimeUnit.MILLISECONDS));
        if (prev != null) {
            prev.cancel(false);
        }
    }

    private void markOfflineNow(String identityKey, Consumer<String> onOffline) {
        if (onlineIdentities.remove(identityKey) && onOffline != null) {
            try {
                onOffline.accept(identityKey);
            } catch (RuntimeException ex) {
                log.debug("chat_ws_presence_offline_callback_error key={} err={}", identityKey, ex.getMessage());
            }
        }
    }

    @Override
    public boolean isOnline(String identityKey) {
        return identityKey != null && onlineIdentities.contains(identityKey);
    }

    @Override
    public void evictIdentity(String identityKey, String reason) {
        if (identityKey == null) {
            return;
        }
        ObjectProvider<RealtimeFanout> provider = this.realtimeFanoutProvider;
        RealtimeFanout fanout = provider == null ? null : provider.getIfAvailable();
        if (fanout != null) {
            fanout.publishEvictIdentity(identityKey, reason);
            return;
        }
        evictLocalIdentity(identityKey, reason);
    }

    public void evictLocalIdentity(String identityKey, String reason) {
        if (identityKey == null) {
            return;
        }
        ScheduledFuture<?> pending = pendingOfflineTasks.remove(identityKey);
        if (pending != null) {
            pending.cancel(false);
        }
        onlineIdentities.remove(identityKey);
        Set<WebSocketSession> sessions = sessionsByIdentity.remove(identityKey);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        CloseStatus status = new CloseStatus(4001, reason == null ? "会话已失效" : reason);
        for (WebSocketSession s : List.copyOf(sessions)) {
            sessionSendLocks.remove(s.getId());
            try {
                if (s.isOpen()) {
                    s.close(status);
                }
            } catch (IOException | RuntimeException ignored) {
            }
        }
    }

    public void sendToIdentity(String identityKey, ChatWsFrame frame) {
        if (identityKey == null || frame == null) {
            return;
        }
        Set<WebSocketSession> sessions = sessionsByIdentity.get(identityKey);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(frame);
        } catch (IOException ex) {
            log.warn("chat_ws_serialize_failed type={} err={}", frame.type(), ex.getMessage());
            return;
        }
        TextMessage msg = new TextMessage(json);
        for (WebSocketSession s : List.copyOf(sessions)) {
            sendRaw(s, msg);
        }
    }

    public void sendToSession(WebSocketSession session, ChatWsFrame frame) {
        if (session == null || frame == null || !session.isOpen()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(frame);
            sendRaw(session, new TextMessage(json));
        } catch (IOException ex) {
            log.debug("chat_ws_send_single_failed sessionId={} err={}", session.getId(), ex.getMessage());
        }
    }

    private void sendRaw(WebSocketSession session, TextMessage message) {
        Object lock = sessionSendLocks.computeIfAbsent(session.getId(), k -> new Object());
        synchronized (lock) {
            if (!session.isOpen()) {
                return;
            }
            try {
                session.sendMessage(message);
            } catch (IOException | RuntimeException ex) {
                log.debug("chat_ws_send_failed sessionId={} err={}", session.getId(), ex.getMessage());
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
        for (String key : List.copyOf(sessionsByIdentity.keySet())) {
            evictLocalIdentity(key, "服务关闭");
        }
    }
}
