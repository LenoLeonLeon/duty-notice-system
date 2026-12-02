package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.Json;
import com.example.duty.service.AuthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 认证接口。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(authService.login(Json.str(body, "username"), Json.str(body, "password")));
    }

    @GetMapping("/me")
    public Map<String, Object> me() {
        return ApiResult.ok(authService.me());
    }
}
