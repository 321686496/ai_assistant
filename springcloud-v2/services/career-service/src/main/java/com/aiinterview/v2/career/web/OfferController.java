package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.OfferDtos.OfferCompareCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferUpdateCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferView;
import com.aiinterview.v2.career.service.OfferService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Offer 独立端点。GET/PATCH/accept 需定位所属申请：applicationId 作为 query param
 * （前端从看板上下文携带），服务端以 applicationId + offerId 双键校验归属。
 */
@RestController
@RequestMapping(ApiPaths.CAREER + "/offers")
public class OfferController {

    private final OfferService offerService;

    public OfferController(OfferService offerService) {
        this.offerService = offerService;
    }

    @GetMapping("/{id}")
    public ApiResponse<OfferView> get(@PathVariable String id,
                                      @RequestParam("applicationId") String applicationId) {
        return ApiResponse.ok(offerService.get(UserContext.requireUserId(), applicationId, id));
    }

    /** 局部更新：status 走状态机（仅 DECLINED/EXPIRED 等流转；ACCEPTED 请调 accept）。 */
    @PatchMapping("/{id}")
    public ApiResponse<OfferView> update(@PathVariable String id,
                                         @RequestParam("applicationId") String applicationId,
                                         @RequestBody OfferUpdateCommand command) {
        return ApiResponse.ok(offerService.update(UserContext.requireUserId(), applicationId, id, command));
    }

    /** 多 Offer 对比（AI，扣 offerCompare 配额，结果不落库）。 */
    @PostMapping("/compare")
    public ApiResponse<Map<String, Object>> compare(@RequestBody OfferCompareCommand command,
                                                    @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(offerService.compare(UserContext.requireUserId(),
                command.offerIds(), command.preference(), requestId));
    }

    /** 接受 Offer（联动申请置 ACCEPTED 并生成入职计划）。 */
    @PostMapping("/{id}/accept")
    public ApiResponse<Map<String, Object>> accept(@PathVariable String id,
                                                   @RequestParam("applicationId") String applicationId,
                                                   @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(offerService.accept(UserContext.requireUserId(), applicationId, id, requestId));
    }
}
