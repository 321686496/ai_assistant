package com.aiinterview.v2.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email,
        @NotBlank(message = "密码不能为空") @Size(min = 8, max = 72, message = "密码长度需在 8 到 72 位之间") String password,
        // 昵称可选：留空时服务端默认取邮箱前缀，与原版行为一致
        @Size(max = 60, message = "昵称不能超过 60 个字符") String nickname
) {
}
