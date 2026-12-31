package com.aiinterview.v2.common.security;

/**
 * 网关与服务之间传递身份的请求头。
 */
public final class SecurityHeaders {

    /** 网关验签后写入的用户 ID。 */
    public static final String USER_ID = "X-User-Id";
    /** 网关验签后写入的用户角色。 */
    public static final String USER_ROLE = "X-User-Role";
    /** 网关实时查询并签名传递的后台权限代码，逗号分隔。 */
    public static final String USER_PERMISSIONS = "X-User-Permissions";
    /** 签名时间戳，单位秒，用于限制重放窗口。 */
    public static final String USER_TIMESTAMP = "X-User-Timestamp";
    /** 网关对 userId、role、timestamp 的 HMAC 签名。 */
    public static final String USER_SIGNATURE = "X-User-Signature";
    /** 全链路追踪 ID。 */
    public static final String REQUEST_ID = "X-Request-Id";
    /** 服务间内部调用凭证。 */
    public static final String INTERNAL_TOKEN = "X-Internal-Token";

    private SecurityHeaders() {
    }
}
