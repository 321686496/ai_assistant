package com.aiinterview.v2.user.dto;

import com.aiinterview.v2.user.entity.UserProfile;

import java.time.Instant;

public record ProfileView(String id, String email, String nickname, String plan, Instant planExpiresAt,
                          int quotaMinutes, int reportCredits, int resumeParseCredits, boolean active,
                          boolean admin, Instant createdAt) {

    public static ProfileView of(UserProfile profile) {
        return new ProfileView(profile.getId(), profile.getEmail(), profile.getNickname(), profile.getPlan(),
                profile.getPlanExpiresAt(), profile.getQuotaMinutes(), profile.getReportCredits(),
                profile.getResumeParseCredits(), profile.isActive(), profile.isAdmin(), profile.getCreatedAt());
    }

    public QuotaView quota() {
        return new QuotaView(quotaMinutes, reportCredits, resumeParseCredits);
    }
}
