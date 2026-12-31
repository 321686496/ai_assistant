package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.service.AdminAccessService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.AdminPermission;
import com.aiinterview.v2.common.security.UserContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
public class AdminAccessController {
    private static final String RBAC = ApiPaths.ADMIN + "/rbac";
    private static final String ROLE_CODE = "[A-Z][A-Z0-9_]{1,39}";
    private final AdminAccessService service;

    public AdminAccessController(AdminAccessService service) {
        this.service = service;
    }

    public record RoleCommand(@NotBlank @Size(max = 80) String name, @Size(max = 300) String description,
                              @NotNull @Size(max = 30) List<@NotBlank @Size(max = 64) String> permissions) {}
    public record MemberCommand(@NotNull @Size(max = 30) List<@Pattern(regexp = ROLE_CODE) @NotNull String> roles) {}

    @GetMapping(RBAC + "/me")
    public ResponseEntity<ApiResponse<AdminAccessService.Access>> me() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(service.access(UserContext.requireUserId())));
    }

    // Only reachable on the service network, protected by the existing internal-token filter.
    @GetMapping("/internal/admin/access/{userId}")
    public ApiResponse<AdminAccessService.Access> resolve(@PathVariable String userId) {
        return ApiResponse.ok(service.access(userId));
    }

    @GetMapping(RBAC + "/permissions")
    public ApiResponse<List<AdminAccessService.Permission>> permissions() {
        requireManager();
        return ApiResponse.ok(service.catalog());
    }

    @GetMapping(RBAC + "/roles")
    public ApiResponse<List<AdminAccessService.Role>> roles() {
        requireManager();
        return ApiResponse.ok(service.roles());
    }

    @PostMapping(RBAC + "/roles/{code:[A-Z][A-Z0-9_]+}")
    public ApiResponse<Void> create(@PathVariable String code, @Valid @RequestBody RoleCommand command) {
        return save(code, command, true);
    }

    @PutMapping(RBAC + "/roles/{code:[A-Z][A-Z0-9_]+}")
    public ApiResponse<Void> update(@PathVariable String code, @Valid @RequestBody RoleCommand command) {
        return save(code, command, false);
    }

    private ApiResponse<Void> save(String code, RoleCommand command, boolean create) {
        requireManager();
        if (!code.matches(ROLE_CODE)) throw com.aiinterview.v2.common.error.BusinessException.badRequest("INVALID_ROLE", "角色编码须为 2–40 位大写字母、数字或下划线，并以字母开头");
        service.saveRole(UserContext.requireUserId(), code, command.name(), command.description(), command.permissions(), create);
        return ApiResponse.ok(null);
    }

    @DeleteMapping(RBAC + "/roles/{code}")
    public ApiResponse<Void> delete(@PathVariable String code) {
        requireManager();
        service.deleteRole(UserContext.requireUserId(), code);
        return ApiResponse.ok(null);
    }

    @GetMapping(RBAC + "/members")
    public ApiResponse<AdminAccessService.Slice<AdminAccessService.Member>> members(
            @RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireManager();
        return ApiResponse.ok(service.members(keyword, Math.max(0, page), boundedSize(size)));
    }

    @PutMapping(RBAC + "/members/{userId}")
    public ApiResponse<Void> assign(@PathVariable String userId, @Valid @RequestBody MemberCommand command) {
        requireManager();
        service.assignRoles(UserContext.requireUserId(), userId, command.roles());
        return ApiResponse.ok(null);
    }

    @GetMapping(RBAC + "/audit")
    public ApiResponse<AdminAccessService.Slice<AdminAccessService.Audit>> audit(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        requireManager();
        return ApiResponse.ok(service.audit(Math.max(0, page), boundedSize(size)));
    }

    private void requireManager() {
        UserContext.requirePermission(AdminPermission.RBAC_MANAGE);
        if (!service.access(UserContext.requireUserId()).superAdmin()) {
            throw com.aiinterview.v2.common.error.BusinessException.forbidden("仅超级管理员可管理角色与权限");
        }
    }

    private static int boundedSize(int size) { return Math.min(100, Math.max(1, size)); }
}
