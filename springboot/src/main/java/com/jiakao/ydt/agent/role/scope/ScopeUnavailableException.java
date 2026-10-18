package com.jiakao.ydt.agent.role.scope;

import com.jiakao.ydt.common.exception.BusinessException;

/** Indicates that the current identity cannot establish a safe role-Agent scope. */
public final class ScopeUnavailableException extends BusinessException {

    public ScopeUnavailableException(String message) {
        super(403, "SCOPE_UNAVAILABLE: " + message);
    }
}
