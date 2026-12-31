package com.aiinterview.v2.common.security;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** Stable permission codes shared by the access catalog and backend endpoints. */
public enum AdminPermission {
    OVERVIEW_READ("平台概览", "查看平台指标、服务和求职管道统计"),
    USERS_READ("用户管理", "查看用户、配额及用量记录"),
    USERS_WRITE("用户管理", "调整方案、配额和普通账号状态"),
    PLANS_READ("会员方案", "查看全部会员方案"),
    PLANS_WRITE("会员方案", "维护会员方案及上下架"),
    SCENARIOS_READ("面试场景", "查看全部面试场景"),
    SCENARIOS_WRITE("面试场景", "维护面试场景及上下架"),
    REPORTS_READ("复盘报告", "按面试查询用户的复盘报告"),
    CONFIG_READ("系统配置", "查看系统配置"),
    CONFIG_WRITE("系统配置", "修改系统配置"),
    AI_READ("AI 配置", "查看模型配置组"),
    AI_WRITE("AI 配置", "修改、启用或测试模型配置组"),
    TOOLS_READ("智能体工具", "查看智能体工具配置"),
    TOOLS_WRITE("智能体工具", "修改、启停或测试智能体工具"),
    KNOWLEDGE_READ("全局知识库", "查看全局知识库管理列表"),
    KNOWLEDGE_WRITE("全局知识库", "维护文档、Wiki 和索引"),
    QUESTIONS_READ("题库管理", "查看题库及统计"),
    QUESTIONS_WRITE("题库管理", "维护题目及发布状态"),
    COMPANIES_READ("公共公司字典", "查看公共公司管理列表"),
    COMPANIES_WRITE("公共公司字典", "维护公共公司"),
    RBAC_MANAGE("角色与权限", "管理角色、授权及审计（仅超级管理员）");

    private final String group;
    private final String label;

    AdminPermission(String group, String label) {
        this.group = group;
        this.label = label;
    }

    public String code() { return name().toLowerCase(Locale.ROOT).replace('_', '.'); }
    public String group() { return group; }
    public String label() { return label; }
    public boolean assignable() {
        // These operations touch integration credentials, outbound network configuration or sensitive personal reports.
        return switch (this) {
            case AI_READ, AI_WRITE, TOOLS_READ, TOOLS_WRITE, REPORTS_READ, RBAC_MANAGE -> false;
            default -> true;
        };
    }

    public static Optional<AdminPermission> fromCode(String code) {
        return Arrays.stream(values()).filter(permission -> permission.code().equals(code)).findFirst();
    }
}
