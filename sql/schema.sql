-- ============================================================
-- 值班通知系统 · 建库脚本
-- 说明：只需建【库】，8 张表由程序首次启动自动创建
--       同时会自动写入 4 个组织和 5 个账号
-- 执行：mysql -uroot -p你的密码 < 建库.sql
-- ============================================================

CREATE DATABASE IF NOT EXISTS duty_db
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;

-- 确认结果（应看到一行 duty_db）
SHOW DATABASES LIKE 'duty_db';
