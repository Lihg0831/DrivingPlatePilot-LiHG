package com.jiakao.ydt.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoginResponse {
    private String token;
    private UserProfileVO user;
    private String refreshToken;

    /** Backwards-compatible 2-arg constructor. */
    public LoginResponse(String token, UserProfileVO user) {
        this(token, user, null);
    }
}
