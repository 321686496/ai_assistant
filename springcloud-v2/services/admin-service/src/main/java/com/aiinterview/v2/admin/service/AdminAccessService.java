package com.aiinterview.v2.admin.service;

import com.aiinterview.v2.admin.client.AuthAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.AdminPermission;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

@Service
public class AdminAccessService {
    private static final String SUPER_ADMIN = "SUPER_ADMIN";
    private final NamedParameterJdbcTemplate db;
    private final ObjectMapper json;
    private final AuthAdminClient accounts;
    private final UserAdminClient users;

    public AdminAccessService(NamedParameterJdbcTemplate db, ObjectMapper json, AuthAdminClient accounts, UserAdminClient users) {
        this.db = db;
        this.json = json;
        this.accounts = accounts;
        this.users = users;
    }

    public record Access(boolean superAdmin, List<String> permissions, List<String> roles) {}
    public record Permission(String code, String group, String label, boolean assignable) {}
    public record Role(String code, String name, String description, boolean system,
                       List<String> permissions, long memberCount) {}
    public record Member(String id, String email, String nickname, boolean active, boolean superAdmin,
                         List<String> roles) {}
    public record Audit(long id, String actorId, String action, String target, String before, String after, String createdAt) {}
    public record Slice<T>(List<T> items, long total) {}

    public Access access(String userId) {
        var account = accounts.account(userId).data();
        if (account == null || !statuses(List.of(userId)).getOrDefault(userId, false)) {
            return new Access(false, List.of(), List.of());
        }
        if (account.superAdmin()) return new Access(true, allPermissions(), List.of(SUPER_ADMIN));
        var rows = db.query("""
                select m.role_code, rp.permission_code from admin.rbac_user_role m
                left join admin.rbac_role_permission rp on rp.role_code = m.role_code
                where m.user_id = :id
                """, Map.of("id", userId), (rs, i) -> new AccessRow(rs.getString(1), rs.getString(2)));
        var codes = EnumSet.noneOf(AdminPermission.class);
        var roles = new TreeSet<String>();
        for (var row : rows) {
            if (row.roleCode() != null) roles.add(row.roleCode());
            AdminPermission.fromCode(row.permissionCode()).filter(AdminPermission::assignable).ifPresent(codes::add);
        }
        for (var permission : List.copyOf(codes)) {
            if (permission.code().endsWith(".write")) {
                AdminPermission.fromCode(permission.code().replace(".write", ".read")).ifPresent(codes::add);
            }
        }
        return new Access(false, codes.stream().map(AdminPermission::code).toList(), List.copyOf(roles));
    }

    private record AccessRow(String roleCode, String permissionCode) {}

    public List<Permission> catalog() {
        return Arrays.stream(AdminPermission.values())
                .map(p -> new Permission(p.code(), p.group(), p.label(), p.assignable())).toList();
    }

    public List<Role> roles() {
        var permissions = db.query("select role_code, permission_code from admin.rbac_role_permission order by permission_code",
                rs -> {
                    var result = new HashMap<String, List<String>>();
                    while (rs.next()) result.computeIfAbsent(rs.getString(1), key -> new ArrayList<>()).add(rs.getString(2));
                    return result;
                });
        var roles = new ArrayList<Role>();
        long admins = accounts.superAdminCount().data();
        roles.add(new Role(SUPER_ADMIN, "超级管理员", "沿用现有管理员账号，不可在此编辑或分配", true, allPermissions(), admins));
        roles.addAll(db.query("""
                select r.code, r.name, r.description, (select count(*) from admin.rbac_user_role m
                    where m.role_code = r.code) member_count from admin.rbac_role r order by r.code
                """, (rs, i) -> new Role(rs.getString(1), rs.getString(2), rs.getString(3), false,
                permissions.getOrDefault(rs.getString(1), List.of()), rs.getLong(4))));
        return roles;
    }

    public Slice<Member> members(String keyword, int page, int size) {
        var accountPage = accounts.list(keyword, page, size).data();
        var rows = accountPage.items();
        if (rows.isEmpty()) return new Slice<>(List.of(), accountPage.total());
        var ids = rows.stream().map(AuthAdminClient.Account::id).toList();
        var statuses = statuses(ids);
        var assignments = db.query("select user_id, role_code from admin.rbac_user_role where user_id in (:ids) order by role_code",
                Map.of("ids", ids), rs -> {
                    var result = new HashMap<String, List<String>>();
                    while (rs.next()) result.computeIfAbsent(rs.getString(1), key -> new ArrayList<>()).add(rs.getString(2));
                    return result;
                });
        return new Slice<>(rows.stream().map(row -> new Member(row.id(), row.email(), row.nickname(),
                statuses.getOrDefault(row.id(), false), row.superAdmin(),
                row.superAdmin() ? List.of(SUPER_ADMIN) : assignments.getOrDefault(row.id(), List.of()))).toList(), accountPage.total());
    }

    @Transactional
    public void saveRole(String actor, String code, String name, String description, List<String> permissions, boolean create) {
        lockAndRequireSuperAdmin(actor);
        requireEditable(code);
        Set<String> selected = new TreeSet<>();
        for (String permission : permissions) {
            if (AdminPermission.fromCode(permission).filter(AdminPermission::assignable).isEmpty()) {
                throw BusinessException.badRequest("INVALID_PERMISSION", "包含未知或不可分配的权限");
            }
            selected.add(permission);
        }
        Role before = roles().stream().filter(role -> role.code().equals(code)).findFirst().orElse(null);
        if (create && before != null) throw BusinessException.conflict("ROLE_EXISTS", "角色编码已存在");
        if (!create && before == null) throw BusinessException.notFound("ROLE_NOT_FOUND", "角色不存在");
        var args = Map.of("code", code, "name", name.strip(), "description", description == null ? "" : description.strip());
        if (create) db.update("insert into admin.rbac_role(code, name, description) values (:code, :name, :description)", args);
        else db.update("update admin.rbac_role set name = :name, description = :description where code = :code", args);
        db.update("delete from admin.rbac_role_permission where role_code = :code", args);
        for (String permission : selected) {
            db.update("insert into admin.rbac_role_permission values (:code, :permission)", Map.of("code", code, "permission", permission));
        }
        audit(actor, create ? "ROLE_CREATED" : "ROLE_UPDATED", code, before,
                new Role(code, name.strip(), (String) args.get("description"), false, List.copyOf(selected), before == null ? 0 : before.memberCount()));
    }

    @Transactional
    public void deleteRole(String actor, String code) {
        lockAndRequireSuperAdmin(actor);
        requireEditable(code);
        var before = roles().stream().filter(role -> role.code().equals(code)).findFirst()
                .orElseThrow(() -> BusinessException.notFound("ROLE_NOT_FOUND", "角色不存在"));
        if (before.memberCount() > 0) throw BusinessException.conflict("ROLE_IN_USE", "请先解除该角色的所有用户授权");
        db.update("delete from admin.rbac_role where code = :code", Map.of("code", code));
        audit(actor, "ROLE_DELETED", code, before, null);
    }

    @Transactional
    public void assignRoles(String actor, String userId, List<String> codes) {
        lockAndRequireSuperAdmin(actor);
        Member user = member(userId);
        if (user.superAdmin()) throw BusinessException.forbidden("不能在此变更超级管理员角色");
        if (!user.active() && !codes.isEmpty()) throw BusinessException.conflict("USER_DISABLED", "停用账号只能清空角色，不能授予角色");
        var selected = new TreeSet<String>();
        for (String code : codes) {
            requireEditable(code);
            if (!Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from admin.rbac_role where code = :code)",
                    Map.of("code", code), Boolean.class))) {
                throw BusinessException.badRequest("UNKNOWN_ROLE", "包含不存在的角色");
            }
            selected.add(code);
        }
        var args = Map.of("id", userId);
        var before = db.queryForList("select role_code from admin.rbac_user_role where user_id = :id order by role_code", args, String.class);
        if (before.equals(List.copyOf(selected))) return;
        db.update("delete from admin.rbac_user_role where user_id = :id", args);
        for (String code : selected) {
            db.update("insert into admin.rbac_user_role values (:id, :code)", Map.of("id", userId, "code", code));
        }
        audit(actor, "MEMBER_ROLES_CHANGED", userId, before, selected);
    }

    /** Serialize account-activation changes with role assignments. */
    @Transactional
    public <T> T changeAccountStatus(String actor, String target, boolean active, java.util.function.Supplier<T> update) {
        lock();
        var actorAccess = access(actor);
        if (!actorAccess.permissions().contains(AdminPermission.USERS_WRITE.code())) {
            throw BusinessException.forbidden("没有调整用户状态的权限");
        }
        var targetAccess = member(target);
        boolean actorIsSuperAdmin = actorAccess.superAdmin();
        if (targetAccess.superAdmin() && (!active || !actorIsSuperAdmin)) {
            throw BusinessException.forbidden("不能停用超级管理员；仅超级管理员可恢复已有停用账号");
        }
        if (!actorIsSuperAdmin && Boolean.TRUE.equals(db.queryForObject(
                "select exists(select 1 from admin.rbac_user_role where user_id = :id)", Map.of("id", target), Boolean.class))) {
            throw BusinessException.forbidden("仅超级管理员可变更已分配后台角色的账号状态");
        }
        return update.get();
    }

    public Slice<Audit> audit(int page, int size) {
        var items = db.query("""
                select id, actor_id, action, target_key, before_value, after_value, created_at
                from admin.rbac_audit order by id desc limit :size offset :offset
                """, Map.of("size", size, "offset", (long) page * size), (rs, i) ->
                new Audit(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getObject(7, java.time.OffsetDateTime.class).toString()));
        return new Slice<>(items, db.getJdbcTemplate().queryForObject("select count(*) from admin.rbac_audit", Long.class));
    }

    private Member member(String userId) {
        var account = accounts.account(userId).data();
        if (account == null) throw BusinessException.notFound("USER_NOT_FOUND", "用户不存在");
        return new Member(account.id(), account.email(), account.nickname(),
                statuses(List.of(userId)).getOrDefault(userId, false), account.superAdmin(), List.of());
    }

    private Map<String, Boolean> statuses(List<String> ids) {
        return users.accountStatuses(ids).data();
    }

    private static List<String> allPermissions() {
        return Arrays.stream(AdminPermission.values()).map(AdminPermission::code).toList();
    }

    private static void requireEditable(String code) {
        if (SUPER_ADMIN.equals(code) || "ADMIN".equals(code)) throw BusinessException.forbidden("系统角色不可编辑或分配");
    }

    private void lock() {
        db.getJdbcTemplate().queryForObject("select id from admin.rbac_write_lock where id = 1 for update", Integer.class);
    }

    private void lockAndRequireSuperAdmin(String actor) {
        lock();
        if (!access(actor).superAdmin()) throw BusinessException.forbidden("仅超级管理员可管理角色与权限");
    }

    private void audit(String actor, String action, String target, Object before, Object after) {
        try {
            db.update("""
                    insert into admin.rbac_audit(actor_id, action, target_key, before_value, after_value)
                    values (:actor, :action, :target, :before, :after)
                    """, Map.of("actor", actor, "action", action, "target", target,
                    "before", json.writeValueAsString(before), "after", json.writeValueAsString(after)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("写入权限审计失败", e);
        }
    }
}
