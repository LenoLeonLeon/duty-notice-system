package com.example.duty.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 一次性下载票据。
 *
 * <p>浏览器原生下载（以及 IDM / 迅雷这类下载管理器接管下载）时**无法携带 Authorization 头**，
 * 所以导出接口额外接受 `?ticket=<票据>`：票据由已登录管理员调用
 * `POST /api/export/ticket` 换取，**一次性、120 秒过期、只绑定 userId**。
 *
 * <p>不是通用鉴权手段：只在没有 Bearer 头时作为兜底，且每次使用即销毁。
 */
@Component
public class DownloadTicketStore {

    private static final Logger log = LoggerFactory.getLogger(DownloadTicketStore.class);

    /** 票据有效期：120 秒（够浏览器发起下载，过了也不可惜）。 */
    public static final long TTL_MS = 120_000L;

    private record Ticket(Long userId, long expiresAt) {
    }

    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();

    public String issue(Long userId) {
        String ticket = UUID.randomUUID().toString().replace("-", "");
        tickets.put(ticket, new Ticket(userId, System.currentTimeMillis() + TTL_MS));
        purgeExpired();
        return ticket;
    }

    /** 取用票据：无论成败都销毁（一次性）。返回 null 表示无效/过期。 */
    public Long consume(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return null;
        }
        Ticket t = tickets.remove(ticket.trim());
        if (t == null) {
            return null;
        }
        if (t.expiresAt() < System.currentTimeMillis()) {
            log.debug("下载票据已过期");
            return null;
        }
        return t.userId();
    }

    private void purgeExpired() {
        long now = System.currentTimeMillis();
        tickets.entrySet().removeIf(e -> e.getValue().expiresAt() < now);
    }
}
