package com.aiinterview.v2.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProfileSyncRequest(
        @NotBlank @Size(max = 36) String userId,
        @Size(max = 160) String email,
        @Size(max = 64) String nickname,
        @Size(max = 20) String role) {

    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}
