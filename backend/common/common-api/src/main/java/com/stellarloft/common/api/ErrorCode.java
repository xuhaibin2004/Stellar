package com.stellarloft.common.api;

/**
 * 业务错误码表（与前端 ApiResponse / PageResult 的类型约定保持一致）。
 * 约定分段：1xxxx 通用 / 2xxxx 用户与资源 / 3xxxx 上传与频控 / 50000 服务器内部错误。
 *
 * <p>本类位于 common-api（零框架依赖）：只保存 HTTP 状态码的<b>数值</b>，
 * 由 common-web 的 {@code GlobalExceptionHandler} 直接交给 {@code ResponseEntity.status(int)}。
 * 这样契约模块不必为一个枚举值引入 spring-web，Feign 客户端与网关也能保持轻量。
 */
public enum ErrorCode {

    SUCCESS(0, 200, "ok"),

    // ===== 通用 =====
    VALIDATION_FAILED(10001, 400, "参数校验失败"),
    BAD_CREDENTIALS(10002, 401, "账号或密码错误"),
    UNAUTHORIZED(10003, 401, "登录态无效或已过期"),
    FORBIDDEN(10004, 403, "无权限"),
    ACCOUNT_DISABLED(10005, 403, "账号已被禁用或封禁"),

    /** 治理域轮次新增：禁言只限制内容创作，浏览与点赞收藏仍可用 */
    ACCOUNT_MUTED(10006, 403, "账号已被禁言"),

    /** 两步验证轮次新增：TOTP 错误 / 重放 / 恢复码已用 / 格式不符，统一不区分原因 */
    TWO_FACTOR_INVALID(10007, 401, "验证码不正确或已失效"),

    /** 管理员账号安全轮次新增：被强制两步验证的用户不能自行关闭（需管理员重置或撤销强制） */
    TWO_FACTOR_ENFORCED(10008, 409, "账号已启用强制两步验证，不能自行关闭"),

    /** 第三方 OAuth 登录新增：state 无效 / 过期 / 重放 / 授权码无效 */
    OAUTH_AUTH_FAILED(10009, 401, "第三方授权验证失败，请重新登录"),

    // ===== 用户与资源 =====
    USERNAME_EXISTS(20001, 409, "用户名已存在"),
    EMAIL_EXISTS(20002, 409, "邮箱已注册"),
    PHONE_EXISTS(20003, 409, "手机号已注册"),
    NOT_FOUND(20004, 404, "资源不存在"),
    STATE_NOT_ALLOWED(20005, 409, "当前状态不支持该操作"),

    /** 治理域轮次新增：同一用户对同一目标已有待处理举报 */
    DUPLICATE_REPORT(20006, 409, "你已举报过该内容，请等待处理"),

    /** 审核运营轮次新增：唯一键冲突（板块 slug、标签名） */
    DUPLICATE_RESOURCE(20007, 409, "资源已存在"),

    /** 账号安全轮次新增：一次性令牌无效 / 已用 / 已过期 / 用途不符 */
    INVALID_TOKEN(20008, 400, "链接无效或已过期"),

    /** 邮箱未验证：注销与两步验证等安全操作要求已验证邮箱 */
    EMAIL_NOT_VERIFIED(20011, 403, "请先验证邮箱"),

    /**
     * 注册邮箱验证码不正确 / 已过期 / 尝试次数过多：对外不区分三者，避免成为猜码提示。
     * 与 10007（两步验证码）刻意分开，前端可据此定位到注册表单而不是 2FA 弹窗。
     */
    REGISTER_CODE_INVALID(20012, 400, "验证码不正确或已过期"),

    /** 第三方 OAuth 登录新增：该第三方账号已绑定其他用户 */
    OAUTH_ALREADY_BOUND(20009, 409, "该第三方账号已绑定其他用户"),

    /** 第三方 OAuth 登录新增：第三方邮箱命中已有本地账号，拒绝静默合并（防账号接管） */
    OAUTH_EMAIL_CONFLICT(20010, 409, "该第三方账号邮箱已注册，请使用原账号登录后再绑定"),

    // ===== 上传与频控 =====
    INVALID_UPLOAD(30001, 400, "上传文件不合法"),
    TOO_MANY_REQUESTS(30002, 429, "请求过于频繁，请稍后再试"),

    // ===== 兜底 =====
    INTERNAL_ERROR(50000, 500, "服务器内部错误"),

    /** 第三方 OAuth 登录新增：第三方平台不可用 / 超时 / 响应异常 */
    OAUTH_PROVIDER_ERROR(50001, 502, "第三方登录服务暂时不可用，请稍后再试");

    private final int code;
    private final int httpStatus;
    private final String message;

    ErrorCode(int code, int httpStatus, String message) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    /**
     * 按业务码反查枚举（跨服务调用把远程 {@code ApiResponse.code} 还原成本地异常用）。
     *
     * <p>未知码一律返回 {@link #INTERNAL_ERROR}：调用方拿到的是「上游给了个我不认识的失败」，
     * 不能当成成功，也不该把未知码原样透传给前端。
     */
    public static ErrorCode of(int code) {
        for (ErrorCode value : values()) {
            if (value.code == code) {
                return value;
            }
        }
        return INTERNAL_ERROR;
    }

    /** HTTP 状态码数值（如 400 / 401 / 409），供 ResponseEntity.status(int) 直接使用 */
    public int getHttpStatus() {
        return httpStatus;
    }

    public String getMessage() {
        return message;
    }
}
