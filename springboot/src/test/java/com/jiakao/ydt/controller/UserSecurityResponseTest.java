package com.jiakao.ydt.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.dto.UserListVO;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UserSecurityResponseTest {

    @Test
    void serializingAUserNeverIncludesThePasswordHash() throws Exception {
        SysUser user = new SysUser();
        user.setId(1L);
        user.setUsername("admin");
        user.setPassword("$2b$10$secret-hash");

        String json = new ObjectMapper().writeValueAsString(user);

        assertThat(json).doesNotContain("password").doesNotContain("secret-hash");
    }

    @Test
    void listAllowListContainsProfileFieldsButNoPasswordField() throws Exception {
        SysUser user = new SysUser();
        user.setId(1L);
        user.setUsername("admin");
        user.setPassword("$2b$10$secret-hash");
        user.setRoleCode("ADMIN");

        String json = new ObjectMapper().writeValueAsString(UserListVO.from(user));

        assertThat(json).contains("admin", "ADMIN").doesNotContain("password", "secret-hash");
    }
}
