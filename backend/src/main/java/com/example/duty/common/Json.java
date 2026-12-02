package com.example.duty.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 请求体读取工具：请求体统一按 Map 接收，支持字段别名，缺字段返回 null。
 * 这样前端字段命名略有差异也不会 400，读取失败由业务层给出明确提示。
 */
public final class Json {

    private Json() {
    }

    public static Object raw(Map<String, Object> body, String... keys) {
        if (body == null) {
            return null;
        }
        for (String k : keys) {
            if (body.containsKey(k)) {
                Object v = body.get(k);
                if (v != null) {
                    return v;
                }
            }
        }
        return null;
    }

    public static String str(Map<String, Object> body, String... keys) {
        Object v = raw(body, keys);
        if (v == null) {
            return null;
        }
        return String.valueOf(v);
    }

    /** 取字符串，null/空白返回默认值。 */
    public static String strOr(Map<String, Object> body, String def, String... keys) {
        String s = str(body, keys);
        return (s == null || s.isBlank()) ? def : s;
    }

    public static Long lng(Map<String, Object> body, String... keys) {
        Object v = raw(body, keys);
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            String s = String.valueOf(v).trim();
            return s.isEmpty() ? null : Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw new BizException(BizException.BAD_REQUEST, "字段「" + keys[0] + "」应为数字，实际为：" + v);
        }
    }

    public static Integer integer(Map<String, Object> body, String... keys) {
        Long l = lng(body, keys);
        return l == null ? null : l.intValue();
    }

    public static Boolean bool(Map<String, Object> body, String... keys) {
        Object v = raw(body, keys);
        if (v == null) {
            return null;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(v).trim().toLowerCase();
        return "1".equals(s) || "true".equals(s) || "yes".equals(s);
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> maps(Map<String, Object> body, String... keys) {
        Object v = raw(body, keys);
        if (v == null) {
            return List.of();
        }
        if (!(v instanceof List<?> list)) {
            throw new BizException(BizException.BAD_REQUEST, "字段「" + keys[0] + "」应为数组");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : list) {
            if (o instanceof Map<?, ?> m) {
                out.add((Map<String, Object>) m);
            }
        }
        return out;
    }

    public static List<Long> longs(Map<String, Object> body, String... keys) {
        Object v = raw(body, keys);
        if (v == null) {
            return new ArrayList<>();
        }
        List<Long> out = new ArrayList<>();
        if (v instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Number n) {
                    out.add(n.longValue());
                } else if (o != null && !String.valueOf(o).isBlank()) {
                    try {
                        out.add(Long.parseLong(String.valueOf(o).trim()));
                    } catch (NumberFormatException ignored) {
                        // 忽略非法元素
                    }
                }
            }
        } else if (v instanceof Number n) {
            out.add(n.longValue());
        } else {
            for (String part : String.valueOf(v).split(",")) {
                if (!part.isBlank()) {
                    try {
                        out.add(Long.parseLong(part.trim()));
                    } catch (NumberFormatException ignored) {
                        // 忽略
                    }
                }
            }
        }
        return out;
    }
}
