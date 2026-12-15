package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationUpdateCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationView;
import com.aiinterview.v2.career.dto.OfferDtos.OfferCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferView;
import com.aiinterview.v2.career.dto.RoundDtos.RoundCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundUpdateCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundView;
import com.aiinterview.v2.career.service.ApplicationService;
import com.aiinterview.v2.career.service.OfferService;
import com.aiinterview.v2.career.service.RoundService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/applications")
public class ApplicationController {

    private final ApplicationService applicationService;
    private final RoundService roundService;
    private final OfferService offerService;

    public ApplicationController(ApplicationService applicationService, RoundService roundService,
                                 OfferService offerService) {
        this.applicationService = applicationService;
        this.roundService = roundService;
        this.offerService = offerService;
    }

    @GetMapping
    public ApiResponse<List<ApplicationView>> list() {
        return ApiResponse.ok(applicationService.list(UserContext.requireUserId()));
    }

    @PostMapping
    public ApiResponse<ApplicationView> create(@Valid @RequestBody ApplicationCommand command) {
        return ApiResponse.ok(applicationService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/{id}")
    public ApiResponse<ApplicationView> get(@PathVariable String id) {
        return ApiResponse.ok(applicationService.get(UserContext.requireUserId(), id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<ApplicationView> update(@PathVariable String id,
                                               @RequestBody ApplicationUpdateCommand command) {
        return ApiResponse.ok(applicationService.update(UserContext.requireUserId(), id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        applicationService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    /** 新建轮次（出厂 PLANNED）。 */
    @PostMapping("/{id}/rounds")
    public ApiResponse<RoundView> createRound(@PathVariable String id,
                                              @RequestBody RoundCommand command) {
        return ApiResponse.ok(roundService.create(UserContext.requireUserId(), id, command));
    }

    @GetMapping("/{id}/rounds")
    public ApiResponse<List<RoundView>> listRounds(@PathVariable String id) {
        return ApiResponse.ok(roundService.list(UserContext.requireUserId(), id));
    }

    @GetMapping("/{id}/rounds/{roundId}")
    public ApiResponse<RoundView> getRound(@PathVariable String id, @PathVariable String roundId) {
        return ApiResponse.ok(roundService.get(UserContext.requireUserId(), id, roundId));
    }

    /** 局部更新轮次：status 走状态机（非法流转 409 ILLEGAL_TRANSITION）。 */
    @PatchMapping("/{id}/rounds/{roundId}")
    public ApiResponse<RoundView> updateRound(@PathVariable String id, @PathVariable String roundId,
                                              @RequestBody RoundUpdateCommand command) {
        return ApiResponse.ok(roundService.update(UserContext.requireUserId(), id, roundId, command));
    }

    @DeleteMapping("/{id}/rounds/{roundId}")
    public ApiResponse<Map<String, Object>> deleteRound(@PathVariable String id, @PathVariable String roundId) {
        roundService.delete(UserContext.requireUserId(), id, roundId);
        return ApiResponse.ok(Map.of("ok", true));
    }

    /** 录入 Offer（出厂 RECEIVED，挂在指定申请下）。 */
    @PostMapping("/{id}/offers")
    public ApiResponse<OfferView> createOffer(@PathVariable String id,
                                              @RequestBody OfferCommand command) {
        return ApiResponse.ok(offerService.create(UserContext.requireUserId(), id, command));
    }

    /** 该申请下的 Offer 列表（按收到时间倒序）。 */
    @GetMapping("/{id}/offers")
    public ApiResponse<List<OfferView>> listOffers(@PathVariable String id) {
        return ApiResponse.ok(offerService.list(UserContext.requireUserId(), id));
    }
}
