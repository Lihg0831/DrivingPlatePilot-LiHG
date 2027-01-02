package com.jiakao.ydt.chat.ws;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.realtime.RealtimeFanout;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class ChatRealtimeBroadcaster {

    private final ChatWsSessionRegistry sessionRegistry;
    private final BizChatParticipantMapper participantMapper;
    private final RealtimeFanout realtimeFanout;

    @Autowired
    public ChatRealtimeBroadcaster(
            ChatWsSessionRegistry sessionRegistry,
            BizChatParticipantMapper participantMapper,
            ObjectProvider<RealtimeFanout> realtimeFanoutProvider) {
        this(
                sessionRegistry,
                participantMapper,
                realtimeFanoutProvider == null ? null : realtimeFanoutProvider.getIfAvailable());
    }

    public ChatRealtimeBroadcaster(
            ChatWsSessionRegistry sessionRegistry,
            BizChatParticipantMapper participantMapper) {
        this(sessionRegistry, participantMapper, (RealtimeFanout) null);
    }

    public ChatRealtimeBroadcaster(
            ChatWsSessionRegistry sessionRegistry,
            BizChatParticipantMapper participantMapper,
            RealtimeFanout realtimeFanout) {
        this.sessionRegistry = sessionRegistry;
        this.participantMapper = participantMapper;
        this.realtimeFanout = realtimeFanout;
    }

    public void sendToIdentity(String identityKey, ChatWsFrame frame) {
        if (identityKey == null || frame == null) {
            return;
        }
        runAfterCommit(() -> {
            if (realtimeFanout != null) {
                realtimeFanout.publishChatFrame(Set.of(identityKey), frame);
            } else {
                sessionRegistry.sendToIdentity(identityKey, frame);
            }
        });
    }

    public void broadcastToIdentities(Set<String> identityKeys, ChatWsFrame frame) {
        if (identityKeys == null || identityKeys.isEmpty() || frame == null) {
            return;
        }
        Set<String> snapshot = new LinkedHashSet<>(identityKeys);
        runAfterCommit(() -> {
            if (realtimeFanout != null) {
                realtimeFanout.publishChatFrame(snapshot, frame);
                return;
            }
            for (String key : snapshot) {
                sessionRegistry.sendToIdentity(key, frame);
            }
        });
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    public void broadcastToActiveMembers(Long convId, ChatWsFrame frame, String excludeIdentityKey) {
        if (convId == null || frame == null) {
            return;
        }
        Set<String> targets = activeIdentityKeys(convId);
        if (excludeIdentityKey != null) {
            targets.remove(excludeIdentityKey);
        }
        broadcastToIdentities(targets, frame);
    }

    public Set<String> activeIdentityKeys(Long convId) {
        List<BizChatParticipant> parts = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, convId)
                .eq(BizChatParticipant::getMembershipStatus, ChatConstants.MEMBERSHIP_ACTIVE));
        Set<String> keys = new LinkedHashSet<>();
        for (BizChatParticipant p : parts) {
            keys.add(toIdentityKey(p));
        }
        return keys;
    }

    public static String toIdentityKey(BizChatParticipant p) {
        if (ParticipantType.GUEST.name().equals(p.getIdentityType())) {
            return "GUEST:" + p.getGuestSessionId();
        }
        return "USER:" + p.getUserId();
    }
}
