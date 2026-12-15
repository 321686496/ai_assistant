package com.aiinterview.v2.career.dto;

import jakarta.validation.constraints.NotBlank;

/** 职位请求契约；创建时 title 必填，其余可空。 */
public final class PositionDtos {

    private PositionDtos() {
    }

    public record PositionCommand(String companyId, @NotBlank String title, String jdText, String sourceUrl) {
    }

    public record PositionUpdateCommand(String title, String jdText, String sourceUrl,
                                        String companyId, String status) {
    }
}
