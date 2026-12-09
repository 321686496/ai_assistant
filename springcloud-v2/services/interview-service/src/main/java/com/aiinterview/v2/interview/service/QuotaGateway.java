package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.interview.client.UserQuotaClient;
import com.aiinterview.v2.interview.client.UserQuotaClient.DebitCommand;
import com.aiinterview.v2.interview.client.UserQuotaClient.QuotaPayload;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 额度相关的远程调用封装：把远程错误统一翻译成业务异常。
 */
@Component
public class QuotaGateway {

    private static final Logger log = LoggerFactory.getLogger(QuotaGateway.class);

    private final UserQuotaClient client;

    public QuotaGateway(UserQuotaClient client) {
        this.client = client;
    }

    public void assertCanStart(String userId) {
        try {
            unwrap(client.check(userId));
        } catch (FeignException e) {
            throw translate(e, "面试额度预检失败");
        }
    }

    public QuotaPayload debit(String userId, String operationId, int minutes, int credits, String note) {
        try {
            return unwrap(client.debit(userId, new DebitCommand(operationId, minutes, credits, note)));
        } catch (FeignException e) {
            throw translate(e, "额度扣减失败");
        }
    }

    public void refund(String userId, String operationId, int minutes, int credits, String note) {
        try {
            unwrap(client.refund(userId, new DebitCommand(operationId, minutes, credits, note)));
        } catch (FeignException e) {
            log.warn("额度退款失败 userId={} operationId={}: {}", userId, operationId, e.getMessage());
        }
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            String code = error == null ? "REMOTE_ERROR" : error.code();
            String message = error == null ? "远程服务返回失败" : error.message();
            throw BusinessException.badRequest(code, message);
        }
        return response.data();
    }

    private BusinessException translate(FeignException e, String fallback) {
        int status = e.status();
        if (status == 402) {
            return BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足");
        }
        if (status == 403) {
            return BusinessException.forbidden("账号已被停用");
        }
        if (status > 0) {
            return new BusinessException(status, "USER_SERVICE_ERROR", fallback);
        }
        log.error("调用用户服务失败", e);
        return new BusinessException(503, "USER_SERVICE_UNAVAILABLE", "用户服务暂不可用");
    }
}
