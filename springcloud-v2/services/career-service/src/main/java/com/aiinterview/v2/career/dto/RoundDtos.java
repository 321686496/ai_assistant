package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.InterviewRound;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** 轮次请求/视图契约。 */
public final class RoundDtos {

    private RoundDtos() {
    }

    /** roundType 为空时实体默认 TECH1；scheduledAt 可空（待定日程）。 */
    public record RoundCommand(String roundType, Instant scheduledAt, String locationOrLink, String notes) {
    }

    /** status 为空表示只改日程字段，不做状态流转。 */
    public record RoundUpdateCommand(String roundType, Instant scheduledAt,
                                     String locationOrLink, String notes, String status) {
    }

    /** briefing 为 AI 前情提纲 JSON 对象（未生成时为 null）。 */
    public record RoundView(String id, String applicationId, String roundType, Instant scheduledAt,
                            String locationOrLink, String status, JsonNode briefing, String notes) {

        public static RoundView of(InterviewRound round, JsonNode briefing) {
            return new RoundView(round.getId(), round.getApplicationId(), round.getRoundType(),
                    round.getScheduledAt(), round.getLocationOrLink(), round.getStatus().name(),
                    briefing, round.getNotes());
        }
    }
}
