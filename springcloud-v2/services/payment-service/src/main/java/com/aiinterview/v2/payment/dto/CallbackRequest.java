package com.aiinterview.v2.payment.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * 支付回调入参：dummy 渠道仅需 orderId，amountCents 用于可选的金额校验。
 */
public record CallbackRequest(@JsonAlias("order_id") String orderId,
                              @JsonAlias("amount_cents") Integer amountCents) {
}
