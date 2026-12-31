package com.aiinterview.v2.common.security;

import com.aiinterview.v2.common.error.BusinessException;

import java.util.Set;

/**
 * 当前请求的用户身份，由 IdentityFilter 写入、请求结束后清理。
 */
public final class UserContext {

    public record CurrentUser(String userId, String role, Set<AdminPermission> permissions) {
        public CurrentUser(String userId, String role) {
            this(userId, role, Set.of());
        }

        public CurrentUser {
            permissions = Set.copyOf(permissions);
        }

        public boolean isAdmin() {
            return "ADMIN".equalsIgnoreCase(role);
        }

        public boolean has(AdminPermission permission) {
            return isAdmin() || (permission.assignable() && permissions.contains(permission));
        }
    }

    private static final ThreadLocal<CurrentUser> HOLDER = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(CurrentUser user) {
        HOLDER.set(user);
    }

    public static CurrentUser get() {
        return HOLDER.get();
    }

    public static String userIdOrNull() {
        CurrentUser user = HOLDER.get();
        return user == null ? null : user.userId();
    }

    public static String requireUserId() {
        CurrentUser user = HOLDER.get();
        if (user == null) {
            throw com.aiinterview.v2.common.error.BusinessException.unauthorized("请先登录");
        }
        return user.userId();
    }

    public static void requirePermission(AdminPermission permission) {
        requireUserId();
        if (!HOLDER.get().has(permission)) {
            throw BusinessException.forbidden("没有执行此操作所需的后台权限");
        }
    }

    public static void requireAdmin() {
        CurrentUser user = HOLDER.get();
        if (user == null) {
            throw com.aiinterview.v2.common.error.BusinessException.unauthorized("请先登录");
        }
        if (!user.isAdmin()) {
            throw com.aiinterview.v2.common.error.BusinessException.forbidden("需要管理员权限");
        }
    }

    public static void clear() {
        HOLDER.remove();
    }
}
