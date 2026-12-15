package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.service.RoundService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/rounds")
public class RoundController {

    private final RoundService roundService;

    public RoundController(RoundService roundService) {
        this.roundService = roundService;
    }

    /** 轮次前情提纲（AI，requestId 幂等，不扣配额）；roundId 全局唯一，applicationId 作为归属校验参数。 */
    @PostMapping("/{roundId}/briefing")
    public ApiResponse<Map<String, Object>> briefing(@PathVariable String roundId,
                                                     @RequestParam("applicationId") String applicationId,
                                                     @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(roundService.briefing(UserContext.requireUserId(), applicationId, roundId, requestId));
    }
}
