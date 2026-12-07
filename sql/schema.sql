-- ============================================================
-- Duty Notice System · database bootstrap
--
-- You only need to create the DATABASE here. Every table is created
-- automatically on first start (JPA ddl-auto=update), and the seed
-- data (4 organization units + 5 accounts) is inserted at the same time.
--
-- Usage: mysql -uroot -p < sql/schema.sql
-- ============================================================

CREATE DATABASE IF NOT EXISTS duty_db
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;

-- Verify: should list one row, duty_db
SHOW DATABASES LIKE 'duty_db';
