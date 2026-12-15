package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Offer;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/** Offer 请求/视图契约。 */
public final class OfferDtos {

    private OfferDtos() {
    }

    /** receivedAt 为空时实体回落当前时间；deadlineAt 可空（无截止）。 */
    public record OfferCommand(String baseSalary, String bonus, String equity, String benefits,
                               String location, Instant receivedAt, Instant deadlineAt) {
    }

    /** status 为空表示只改薪酬字段，不做状态流转（ACCEPTED 必须走 accept 端点）。 */
    public record OfferUpdateCommand(String baseSalary, String bonus, String equity, String benefits,
                                     String location, Instant deadlineAt, String status) {
    }

    /** preference 为用户偏好（首版简单表单，如 {"priority":"薪资","notes":"..."}）。 */
    public record OfferCompareCommand(List<String> offerIds, JsonNode preference) {
    }

    public record OfferView(String id, String applicationId, String baseSalary, String bonus,
                            String equity, String benefits, String location,
                            Instant receivedAt, Instant deadlineAt, String status) {

        public static OfferView of(Offer offer) {
            return new OfferView(offer.getId(), offer.getApplicationId(), offer.getBaseSalary(),
                    offer.getBonus(), offer.getEquity(), offer.getBenefits(), offer.getLocation(),
                    offer.getReceivedAt(), offer.getDeadlineAt(), offer.getStatus().name());
        }
    }
}
