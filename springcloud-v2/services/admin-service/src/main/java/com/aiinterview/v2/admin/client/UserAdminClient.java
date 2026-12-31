package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.admin.dto.AdminUpdateRequest;
import com.aiinterview.v2.admin.dto.PageView;
import com.aiinterview.v2.admin.dto.ProfileView;
import com.aiinterview.v2.admin.dto.UsageLogView;
import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

/**
 * user-service 内部用户管理接口，自动携带内部令牌。
 */
@FeignClient(name = "user-service", path = "/internal/users")
public interface UserAdminClient {

    @GetMapping
    ApiResponse<PageView<ProfileView>> list(@RequestParam("keyword") String keyword,
                                            @RequestParam("page") int page,
                                            @RequestParam("size") int size);

    @GetMapping("/{id}")
    ApiResponse<ProfileView> profile(@PathVariable("id") String id);

    @PostMapping("/account-statuses")
    ApiResponse<Map<String, Boolean>> accountStatuses(@RequestBody List<String> ids);

    @PatchMapping("/{id}")
    ApiResponse<ProfileView> update(@PathVariable("id") String id, @RequestBody AdminUpdateRequest request);

    @GetMapping("/{id}/usage-logs")
    ApiResponse<List<UsageLogView>> usageLogs(@PathVariable("id") String id, @RequestParam("limit") int limit);

    @GetMapping("/stats")
    ApiResponse<Map<String, Object>> stats();

    @GetMapping("/stats/daily")
    ApiResponse<Map<String, Long>> daily(@RequestParam("start") String start, @RequestParam("end") String end);
}
