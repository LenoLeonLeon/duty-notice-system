package com.example.duty.common;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一返回结构：{code, message, data}，code=0 表示成功。
 * HTTP 状态一律 200，业务结果由 code 表达（前端按 code 判断）。
 */
public final class ApiResult {

    private ApiResult() {
    }

    public static Map<String, Object> ok(Object data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", 0);
        m.put("message", "ok");
        m.put("data", data);
        return m;
    }

    public static Map<String, Object> ok() {
        return ok(null);
    }

    public static Map<String, Object> error(int code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("message", message == null ? "error" : message);
        m.put("data", null);
        return m;
    }
}
