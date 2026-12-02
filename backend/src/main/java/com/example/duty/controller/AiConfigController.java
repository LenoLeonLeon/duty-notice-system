package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.entity.AiConfig;
import com.example.duty.service.AiService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 配置与连通性测试（仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/ai-config")
public class AiConfigController {

    private final AiService aiService;

    public AiConfigController(AiService aiService) {
        this.aiService = aiService;
    }

    @GetMapping
    public Map<String, Object> get() {
        AuthContext.requireAdmin();
        return ApiResult.ok(view(aiService.config()));
    }

    @PutMapping
    public Map<String, Object> update(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.requireAdmin();
        return ApiResult.ok(view(aiService.saveConfig(body)));
    }

    @PostMapping("/test")
    public Map<String, Object> test() {
        AuthContext.requireAdmin();
        return ApiResult.ok(aiService.test());
    }

    private Map<String, Object> view(AiConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("baseUrl", c.getBaseUrl());
        m.put("model", c.getModel());
        m.put("apiMode", c.getApiMode());
        m.put("timeoutSec", c.getTimeoutSec());
        m.put("enabled", Boolean.TRUE.equals(c.getEnabled()));
        m.put("updatedAt", c.getUpdatedAt() == null ? null
                : c.getUpdatedAt().format(com.example.duty.service.DateParser.OUT_FMT));
        m.put("endpoint", endpointOf(c));
        return m;
    }

    private String endpointOf(AiConfig c) {
        String base = c.getBaseUrl() == null ? "" : c.getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base.endsWith("/v1") ? base + "/chat/completions" : base + "/v1/chat/completions";
    }
}
