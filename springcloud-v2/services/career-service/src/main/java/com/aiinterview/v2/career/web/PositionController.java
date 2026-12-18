package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.CompanyDtos.PositionView;
import com.aiinterview.v2.career.dto.PositionDtos.PositionCommand;
import com.aiinterview.v2.career.dto.PositionDtos.PositionUpdateCommand;
import com.aiinterview.v2.career.service.PositionService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/positions")
public class PositionController {

    private final PositionService positionService;

    public PositionController(PositionService positionService) {
        this.positionService = positionService;
    }

    @GetMapping
    public ApiResponse<List<PositionView>> list() {
        return ApiResponse.ok(positionService.list(UserContext.requireUserId()));
    }

    @PostMapping
    public ApiResponse<PositionView> create(@Valid @RequestBody PositionCommand command) {
        return ApiResponse.ok(positionService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/{id}")
    public ApiResponse<PositionView> get(@PathVariable String id) {
        return ApiResponse.ok(positionService.get(UserContext.requireUserId(), id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<PositionView> update(@PathVariable String id,
                                           @RequestBody PositionUpdateCommand command) {
        return ApiResponse.ok(positionService.update(UserContext.requireUserId(), id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        positionService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    /**
     * JD 分析（计划一 Task 11 定义、原实现遗漏，由计划五职位页消费）：
     * AI 失败仍 HTTP 200 返回 generated=false + error，可凭 requestId 重试。
     */
    @PostMapping("/{id}/analyze")
    public ApiResponse<Map<String, Object>> analyze(@PathVariable String id,
                                                    @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(positionService.analyze(UserContext.requireUserId(), id, requestId));
    }
}
