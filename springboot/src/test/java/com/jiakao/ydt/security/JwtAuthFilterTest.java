package com.jiakao.ydt.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JwtAuthFilterTest {

    @AfterEach
    void clearContext() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsAUserDisabledAfterTheTokenWasIssued() throws Exception {
        JwtUtils jwtUtils = mock(JwtUtils.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        Claims tokenClaims = claims("501", "STUDENT", null);
        when(jwtUtils.parse("token")).thenReturn(tokenClaims);
        SysUser user = user(501L, "student", "STUDENT", 1L, 0);
        when(userMapper.selectById(501L)).thenReturn(user);
        JwtAuthFilter filter = new JwtAuthFilter(jwtUtils, new ObjectMapper(), userMapper, schoolMapper);
        MockHttpServletRequest request = requestWithToken();
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getContentAsString()).contains("登录已失效");
        verifyNoInteractions(chain);
    }

    @Test
    void acceptsTheCurrentDatabaseRoleAndSchoolScope() throws Exception {
        JwtUtils jwtUtils = mock(JwtUtils.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        Claims tokenClaims = claims("101", "COACH", 1L);
        when(jwtUtils.parse("token")).thenReturn(tokenClaims);
        when(userMapper.selectById(101L)).thenReturn(user(101L, "coach", "COACH", 1L, 1));
        FilterChain chain = mock(FilterChain.class);
        JwtAuthFilter filter = new JwtAuthFilter(jwtUtils, new ObjectMapper(), userMapper, schoolMapper);

        filter.doFilter(requestWithToken(), new MockHttpServletResponse(), chain);

        assertThat(SecurityUtils.requireUser().getId()).isEqualTo(101L);
        assertThat(SecurityUtils.requireUser().getRoleCode()).isEqualTo("COACH");
        verify(chain).doFilter(any(), any());
    }

    @Test
    void rejectsAStoredRoleChangedAfterTheTokenWasIssued() throws Exception {
        JwtUtils jwtUtils = mock(JwtUtils.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        Claims tokenClaims = claims("101", "STUDENT", 1L);
        when(jwtUtils.parse("token")).thenReturn(tokenClaims);
        when(userMapper.selectById(101L)).thenReturn(user(101L, "coach", "COACH", 1L, 1));
        FilterChain chain = mock(FilterChain.class);
        JwtAuthFilter filter = new JwtAuthFilter(jwtUtils, new ObjectMapper(), userMapper, schoolMapper);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(requestWithToken(), response, chain);

        assertThat(response.getContentAsString()).contains("登录已失效");
        verifyNoInteractions(chain);
    }

    private MockHttpServletRequest requestWithToken() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users");
        request.addHeader("Authorization", "Bearer token");
        return request;
    }

    private Claims claims(String subject, String role, Long schoolId) {
        Claims claims = mock(Claims.class);
        when(claims.getSubject()).thenReturn(subject);
        when(claims.get("role", String.class)).thenReturn(role);
        when(claims.get("schoolId")).thenReturn(schoolId);
        return claims;
    }

    private SysUser user(Long id, String username, String role, Long schoolId, int status) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setPassword("hash");
        user.setRoleCode(role);
        user.setSchoolId(schoolId);
        user.setStatus(status);
        return user;
    }
}
