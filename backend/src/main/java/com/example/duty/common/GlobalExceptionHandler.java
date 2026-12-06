package com.example.duty.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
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
     * 未映射的路径：删掉排班表接口后 {@code /api/roster/**} 不再有处理器，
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

    /**
     * 缺少必填查询参数（例如 {@code /api/export/table} 不带 {@code name}）：
     * 按 400 回答。此前它落进通用兜底变成「服务器内部错误」，会让排障误判成后端故障。
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Map<String, Object> handleMissingParam(MissingServletRequestParameterException e) {
        log.warn("缺少必填参数：{}", e.getParameterName());
        return ApiResult.error(BizException.BAD_REQUEST, "缺少必填参数：" + e.getParameterName());
    }

    /**
     * 路径存在但请求方法不支持（例如对只有 PUT/DELETE 的 {@code /api/users/{id}} 发 GET）：
     * 按 405 回答，同样不落进兜底。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("请求方法不支持：{}", e.getMethod());
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResult.error(405, "该接口不支持 " + e.getMethod() + " 请求"));
    }

    /** 路径变量/查询参数类型不符（例如 {@code /api/notices/abc}）：按 400 回答。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Map<String, Object> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("参数类型不符：{}={}", e.getName(), e.getValue());
        return ApiResult.error(BizException.BAD_REQUEST, "参数格式不对：" + e.getName());
    }

    @ExceptionHandler(Exception.class)
    public Map<String, Object> handleAny(Exception e) {
        // 只记日志，不向前端暴露内部细节
        log.error("服务器内部错误", e);
        return ApiResult.error(BizException.SERVER_ERROR, "服务器内部错误：" + e.getClass().getSimpleName());
    }
}
