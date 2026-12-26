package com.jiakao.ydt.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.chat.entity.BizChatGuestSession;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ChatIdentityResolver {

    private final SysUserMapper userMapper;
    private final SysSchoolMapper schoolMapper;
    private final ChatGuestSessionService guestSessionService;

    public ChatIdentity resolveRequired(HttpServletRequest request) {
        SecurityUser su = SecurityUtils.currentUser();
        if (su != null) {
            return fromSecurityUser(su);
        }
        String guestToken = request == null ? null : request.getHeader(ChatConstants.GUEST_TOKEN_HEADER);
        if (guestToken != null && !guestToken.isBlank()) {
            BizChatGuestSession gs = guestSessionService.validateToken(guestToken.trim());
            return ChatIdentity.guest(gs.getId(), gs.getDisplayName());
        }
        throw new BusinessException(401, "请先登录或开启在线咨询会话");
    }

    public ChatIdentity fromSecurityUser(SecurityUser su) {
        if (su == null) {
            throw new BusinessException(401, "请先登录");
        }
        SysUser user = userMapper.selectById(su.getId());
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            throw new BusinessException(401, "账号不存在或已停用");
        }
        String displayName = (user.getNickname() != null && !user.getNickname().isBlank())
                ? user.getNickname().trim()
                : user.getUsername();
        Long schoolId = user.getSchoolId();
        if (Roles.SCHOOL.equals(user.getRoleCode())) {
            SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                    .eq(SysSchool::getUserId, user.getId()));
            if (school != null) {
                schoolId = school.getId();
                if (school.getShortName() != null && !school.getShortName().isBlank()) {
                    displayName = school.getShortName().trim();
                } else if (school.getName() != null && !school.getName().isBlank()) {
                    displayName = school.getName().trim();
                }
            }
        }
        return ChatIdentity.user(user.getId(), user.getRoleCode(), schoolId, displayName);
    }

    public static String extractClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remote = request.getRemoteAddr();
        if (isTrustedProxy(remote)) {
            String xff = request.getHeader("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                int comma = xff.indexOf(',');
                String first = (comma > 0 ? xff.substring(0, comma) : xff).trim();
                if (!first.isEmpty()) {
                    return first;
                }
            }
        }
        return remote == null || remote.isBlank() ? "unknown" : remote;
    }

    private static boolean isTrustedProxy(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return false;
        }
        String ip = remoteAddr.trim();
        if ("127.0.0.1".equals(ip) || "::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip)
                || ip.startsWith("10.") || ip.startsWith("192.168.")) {
            return true;
        }
        if (ip.startsWith("172.")) {
            String[] parts = ip.split("\\.");
            if (parts.length >= 2) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
        }
        return false;
    }
}
