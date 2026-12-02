package com.example.duty.common;

/**
 * 业务异常：携带业务码，由全局异常处理器转成 {code,message,data} 返回。
 */
public class BizException extends RuntimeException {

    /** 未登录 / token 无效 */
    public static final int UNAUTHORIZED = 401;
    /** 无权限 */
    public static final int FORBIDDEN = 403;
    /** 参数错误 */
    public static final int BAD_REQUEST = 400;
    /** 资源不存在 */
    public static final int NOT_FOUND = 404;
    /** 状态不允许该操作 */
    public static final int CONFLICT = 409;
    /** 清理被安全规则拒绝 */
    public static final int PURGE_REFUSED = 4001;
    /** 内部错误 */
    public static final int SERVER_ERROR = 500;

    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    public static BizException of(int code, String message) {
        return new BizException(code, message);
    }
}
