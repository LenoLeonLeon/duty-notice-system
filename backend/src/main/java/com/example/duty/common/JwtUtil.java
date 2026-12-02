package com.example.duty.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 手写 JWT（HMAC-SHA256），不引第三方 JWT 库。
 * payload 含 userId / role / orgId / exp。
 */
@Component
public class JwtUtil {

    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();
    private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";

    private final byte[] key;
    private final long expireSeconds;
    private final ObjectMapper mapper = new ObjectMapper();

    public JwtUtil(@Value("${app.jwt.secret}") String secret,
                   @Value("${app.jwt.expire-hours:12}") long expireHours) {
        this.key = secret.getBytes(StandardCharsets.UTF_8);
        this.expireSeconds = expireHours * 3600L;
    }

    /** 生成 token。 */
    public String create(Long userId, String role, Long orgId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("role", role);
        payload.put("orgId", orgId);
        payload.put("exp", System.currentTimeMillis() / 1000 + expireSeconds);
        String body = ENC.encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8))
                + "." + ENC.encodeToString(mapper.writeValueAsBytes(payload));
        return body + "." + ENC.encodeToString(sign(body));
    }

    /**
     * 校验 token。
     *
     * @return 校验通过返回 payload，否则返回 null
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> verify(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            String body = parts[0] + "." + parts[1];
            byte[] expected = sign(body);
            byte[] actual = DEC.decode(parts[2]);
            if (!MessageDigest.isEqual(expected, actual)) {
                return null;
            }
            Map<String, Object> payload = mapper.readValue(
                    new String(DEC.decode(parts[1]), StandardCharsets.UTF_8), Map.class);
            Object exp = payload.get("exp");
            long expSec = exp instanceof Number n ? n.longValue() : 0L;
            if (expSec <= System.currentTimeMillis() / 1000) {
                return null;
            }
            return payload;
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("JWT 签名失败", e);
        }
    }
}
