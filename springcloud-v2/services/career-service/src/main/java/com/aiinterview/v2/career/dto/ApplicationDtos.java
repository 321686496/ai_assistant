package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Application;
import jakarta.validation.constraints.NotBlank;

import java.time.Instant;

/** 申请请求/视图契约（看板核心数据）。 */
public final class ApplicationDtos {

    private ApplicationDtos() {
    }

    /** status 可选：创建即指定目标状态，缺省 WISHLIST。 */
    public record ApplicationCommand(@NotBlank String companyId, @NotBlank String positionId,
                                     String resumeId, String expectedSalary, String notes,
                                     String status) {
    }

    public record ApplicationUpdateCommand(String status, String resumeId,
                                           String expectedSalary, String notes) {
    }

    public record ApplicationView(String id, String companyId, String positionId, String resumeId,
                                  String status, String expectedSalary, String notes,
                                  Instant appliedAt, Instant createdAt, Instant updatedAt) {

        public static ApplicationView of(Application application) {
            return new ApplicationView(application.getId(), application.getCompanyId(),
                    application.getPositionId(), application.getResumeId(),
                    application.getStatus().name(), application.getExpectedSalary(),
                    application.getNotes(), application.getAppliedAt(),
                    application.getCreatedAt(), application.getUpdatedAt());
        }
    }
}
