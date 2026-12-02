package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.service.ItemRecordService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 事项记录：中心级专属的固定 5 列表格（序号/日期/事项/经办人/备注）。
 *
 * <p>四个接口全部只对 role=HQ 开放；ADMIN / DEPT 返回 {code:403}，未登录 {code:401}。
 * 权限判定与账号隔离都在 {@link ItemRecordService} 内，本类不接收任何 userId 入参。
 */
@RestController
@RequestMapping("/api/item-records")
public class ItemRecordController {

    private final ItemRecordService itemRecordService;

    public ItemRecordController(ItemRecordService itemRecordService) {
        this.itemRecordService = itemRecordService;
    }

    /** 列表：按行序升序，seq 从 1 起 */
    @GetMapping
    public Map<String, Object> list() {
        return ApiResult.ok(itemRecordService.list());
    }

    /** 新增一行（字段可全空） */
    @PostMapping
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(itemRecordService.create(body));
    }

    /** 更新某行（仅自己账号的行） */
    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable Long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(itemRecordService.update(id, body));
    }

    /** 删除某行（仅自己账号的行），剩余行重排为 1..N */
    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        itemRecordService.delete(id);
        return ApiResult.ok();
    }
}
