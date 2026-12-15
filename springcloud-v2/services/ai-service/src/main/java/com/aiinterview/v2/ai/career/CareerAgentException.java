package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.error.BusinessException;

/**
 * career 组 Agent 执行失败（未配置密钥/模型不可用/产出不可解析/输入为空）。
 * 状态固定 422：内部 AI 端点永不 5xx；422 使调用方（career-service CareerAiGateway）
 * 的 Feign 抛 FeignException，从而走 generated=false + 配额退款降级路径
 * （career 侧退款以异常为触发条件，200 + data=null 不会退款）。
 * 经 common-web GlobalExceptionHandler 渲染为
 * {"success":false,"data":null,"error":{"code":...,"message":...}}，
 * 与计划① AiCareerClient javadoc「data 返回 null 并由 error.code/message 说明」逐字一致。
 */
public class CareerAgentException extends BusinessException {

    public CareerAgentException(String code, String message) {
        super(422, code, message);
    }
}
