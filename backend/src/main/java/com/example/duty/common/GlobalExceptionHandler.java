package com.example.duty.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

/**
 * 全局异常处理：把所有异常收敛为统一结构，绝不把堆栈抛给前端。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BizException.class)
    public Map<String, Object> handleBiz(BizException e) {
        log.warn("业务异常 code={} message={}", e.getCode(), e.getMessage());
        return ApiResult.error(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public Map<String, Object> handleIllegalArgument(IllegalArgumentException e) {
        log.warn("参数异常 message={}", e.getMessage());
        return ApiResult.error(BizException.BAD_REQUEST, e.getMessage() == null ? "参数错误" : e.getMessage());
    }

    /**
     * 未映射的路径（增补 v2 §29.4）：删掉排班表接口后 {@code /api/roster/**} 不再有处理器，
     * Spring 会抛 {@link NoResourceFoundException}。此前它落进通用兜底变成
     * 「服务器内部错误」（误导），这里明确按 404 回答，HTTP 状态也回到 404。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNoResource(NoResourceFoundException e) {
        log.warn("请求的路径不存在：{}", e.getResourcePath());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResult.error(BizException.NOT_FOUND, "接口不存在：/" + e.getResourcePath()));
    }

    @ExceptionHandler(Exception.class)
    public Map<String, Object> handleAny(Exception e) {
        // 只记日志，不向前端暴露内部细节
        log.error("服务器内部错误", e);
        return ApiResult.error(BizException.SERVER_ERROR, "服务器内部错误：" + e.getClass().getSimpleName());
    }
}
