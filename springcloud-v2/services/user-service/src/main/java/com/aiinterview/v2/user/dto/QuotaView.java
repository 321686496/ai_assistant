package com.aiinterview.v2.user.dto;

import com.aiinterview.v2.user.entity.QuotaOperation;

public record QuotaView(int minutes, int reportCredits) {

    public static QuotaView of(QuotaOperation operation) {
        return new QuotaView(operation.getBalanceMinutes(), operation.getBalanceCredits());
    }
}
