package com.aiinterview.v2.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * accessToken 是规范字段；token 为兼容部分客户端保留的别名。
 */
public record AuthResponse(String accessToken, UserView user) {

    @JsonProperty("token")
    public String token() {
        return accessToken;
    }
}
