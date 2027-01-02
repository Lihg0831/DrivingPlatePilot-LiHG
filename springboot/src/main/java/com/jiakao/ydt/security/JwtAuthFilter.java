package com.jiakao.ydt.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.observability.ApiEnvelopeMetricsFilter;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Parses JWTs and revalidates the current user authorization state on every
 * request. A signed token is not sufficient after disable/role/school changes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtUtils jwtUtils;
    private final ObjectMapper objectMapper;
    private final SysUserMapper userMapper;
    private final SysSchoolMapper schoolMapper;

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (StringUtils.hasText(header) && header.startsWith("Bearer ")) {
            SecurityContextHolder.clearContext();
            String token = header.substring(7).trim();
            try {
                Claims claims = jwtUtils.parse(token);
                SecurityUser principal = loadCurrentPrincipal(claims);
                var auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
                SecurityContextHolder.getContext().setAuthentication(auth);
            } catch (ExpiredJwtException e) {
                writeJson(request, response, ResultCode.UNAUTHORIZED.getCode(), "登录已过期，请重新登录");
                return;
            } catch (JwtException | IllegalArgumentException e) {
                writeJson(request, response, ResultCode.UNAUTHORIZED.getCode(), "登录已失效，请重新登录");
                return;
            } catch (RuntimeException e) {
                // A database outage must fail closed, but it must remain visible
                // in logs instead of being silently treated as an anonymous call.
                log.error("JWT 实时状态校验失败，拒绝放行", e);
                writeJson(request, response, ResultCode.UNAUTHORIZED.getCode(), "登录状态校验失败，请稍后重试");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private SecurityUser loadCurrentPrincipal(Claims claims) {
        String subject = claims.getSubject();
        if (!StringUtils.hasText(subject)) {
            throw new IllegalArgumentException("JWT subject is missing");
        }
        Long userId = Long.valueOf(subject);
        String tokenRole = claims.get("role", String.class);
        Long tokenSchoolId = claimLong(claims.get("schoolId"));
        int tokenVersion = claimInt(claims.get(JwtUtils.CLAIM_TOKEN_VERSION));
        SysUser current = userMapper.selectById(userId);
        if (current == null || !Objects.equals(current.getStatus(), 1)) {
            throw new IllegalArgumentException("User is missing or disabled");
        }
        int currentTokenVersion = current.getTokenVersion() == null ? 0 : current.getTokenVersion();
        if (tokenVersion != currentTokenVersion) {
            throw new IllegalArgumentException("JWT token_version is revoked");
        }
        if (!StringUtils.hasText(current.getRoleCode()) || !StringUtils.hasText(tokenRole)
                || !current.getRoleCode().equalsIgnoreCase(tokenRole)) {
            throw new IllegalArgumentException("JWT role is stale");
        }
        Long currentSchoolId = resolveCurrentSchoolId(current);
        if (!Objects.equals(currentSchoolId, tokenSchoolId)) {
            throw new IllegalArgumentException("JWT school scope is stale");
        }

        SecurityUser principal = new SecurityUser();
        principal.setId(current.getId());
        principal.setUsername(current.getUsername());
        principal.setPassword(current.getPassword());
        principal.setRoleCode(current.getRoleCode());
        principal.setSchoolId(currentSchoolId);
        principal.setEnabled(true);
        return principal;
    }

    private Long resolveCurrentSchoolId(SysUser user) {
        if (Roles.ADMIN.equalsIgnoreCase(user.getRoleCode())) {
            return null;
        }
        if (Roles.SCHOOL.equalsIgnoreCase(user.getRoleCode())) {
            SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                    .eq(SysSchool::getUserId, user.getId()));
            return school == null ? user.getSchoolId() : school.getId();
        }
        return user.getSchoolId();
    }

    private int claimInt(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String string && StringUtils.hasText(string)) {
            return Integer.parseInt(string.trim());
        }
        throw new IllegalArgumentException("Invalid tv claim");
    }

    private Long claimLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String string && StringUtils.hasText(string)) {
            return Long.valueOf(string);
        }
        throw new IllegalArgumentException("Invalid schoolId claim");
    }

    private void writeJson(
            HttpServletRequest request,
            HttpServletResponse response,
            int code,
            String message) throws IOException {
        request.setAttribute(ApiEnvelopeMetricsFilter.ATTR_R_CODE, code);
        response.setStatus(HttpServletResponse.SC_OK);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(R.fail(code, message)));
    }
}
