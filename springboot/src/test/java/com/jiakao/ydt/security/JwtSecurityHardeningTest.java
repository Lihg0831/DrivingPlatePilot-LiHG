package com.jiakao.ydt.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SPEC-02A FR-2A-11 / §14.1 / AC-2A-10:
 * Verifies JWT_SECRET fail-fast (<32 bytes or blank refuses startup, no padSecret, no secret leak in message),
 * tv (token_version) claim generation & revocation enforcement in JwtAuthFilter.
 */
class JwtSecurityHardeningTest {

    private static final String STRONG_SECRET = "test-strong-jwt-secret-key-at-least-32-bytes-long";

    @Test
    void rejectsBlankOrWeakSecretWithoutLeakingSecretText() {
        assertThatThrownBy(() -> new JwtUtils("", 120))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");

        assertThatThrownBy(() -> new JwtUtils("short-secret-12345", 120))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32")
                .hasMessageNotContaining("short-secret-12345");
    }

    @Test
    void embedsTokenVersionAndRevokesTokensWithStaleTv() throws Exception {
        JwtUtils jwtUtils = new JwtUtils(STRONG_SECRET, 120);
        String tokenV0 = jwtUtils.createToken(10L, "STUDENT", 1L, 0);
        Claims claims = jwtUtils.parse(tokenV0);
        assertThat(claims.get("tv", Integer.class)).isEqualTo(0);

        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysUser user = new SysUser();
        user.setId(10L);
        user.setUsername("stu10");
        user.setRoleCode("STUDENT");
        user.setSchoolId(1L);
        user.setStatus(1);
        user.setTokenVersion(1); // User's token_version was bumped -> tokenV0 must be rejected!
        when(userMapper.selectById(10L)).thenReturn(user);

        JwtAuthFilter filter = new JwtAuthFilter(jwtUtils, new ObjectMapper(), userMapper, schoolMapper);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Bearer " + tokenV0);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        SecurityContextHolder.clearContext();
        filter.doFilterInternal(req, resp, chain);

        assertThat(resp.getContentAsString()).contains("\"code\":401");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // Token with matching tv=1 succeeds
        String tokenV1 = jwtUtils.createToken(10L, "STUDENT", 1L, 1);
        MockHttpServletRequest req2 = new MockHttpServletRequest();
        req2.addHeader("Authorization", "Bearer " + tokenV1);
        MockHttpServletResponse resp2 = new MockHttpServletResponse();
        filter.doFilterInternal(req2, resp2, new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        SecurityContextHolder.clearContext();
    }
}
