package com.example.duty.service;

import com.example.duty.common.PersonTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 启动期结构升级。
 *
 * <p>Hibernate 的 {@code ddl-auto=update} 只会加列，不会回填、也不会补 NOT NULL / 默认值，
 * 而 {@code notice.notice_date} 要求 DATE NOT NULL 且存量按 {@code DATE(created_at)} 回填。
 * 这里在实体建表之后、种子数据之前把这件事做完，幂等：已经做过的再次启动是空转。
 */
@Service
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SchemaUpgradeService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaUpgradeService.class);

    private final JdbcTemplate jdbc;

    public SchemaUpgradeService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            upgradeNoticeDate();
        } catch (RuntimeException e) {
            // 结构升级失败不能让整个应用起不来：业务层写入时一定会带 notice_date
            log.error("notice.notice_date 结构升级失败：{}", e.getMessage(), e);
        }
        try {
            upgradeNoticeScope();
        } catch (RuntimeException e) {
            log.error("notice.scope 结构升级失败：{}", e.getMessage(), e);
        }
        try {
            upgradePersonStatusReview();
        } catch (RuntimeException e) {
            log.error("person_status.review_status 结构升级失败：{}", e.getMessage(), e);
        }
        try {
            upgradePersonType();
        } catch (RuntimeException e) {
            log.error("person.person_type 结构升级失败：{}", e.getMessage(), e);
        }
        try {
            upgradePersonStatusBacked();
        } catch (RuntimeException e) {
            log.error("person_status.backed 结构升级失败：{}", e.getMessage(), e);
        }
        try {
            upgradeRoutineTaskDueRule();
        } catch (RuntimeException e) {
            log.error("routine_task.due_rule 结构升级失败：{}", e.getMessage(), e);
        }
        try {
            upgradeRemarkToAnnotation();
        } catch (RuntimeException e) {
            log.error("notice_remark → notice_annotation 数据迁移失败：{}", e.getMessage(), e);
        }
    }

    /**
     * 批注合一的数据迁移：{@code notice_remark} 的每一行迁入 {@code notice_annotation}。
     *
     * <p>补 {@code org_id}（该 user 当前 {@code org_id}）与 {@code level}（组织推导：
     * 根组织或 level=2 → {@code HQ}；组织名含「技术组」→ {@code TECH}；其余 → {@code DEPT}），
     * 原 {@code created_at/updated_at/content/display_name/org_name} 原样保留。
     *
     * <p><b>跳过中心级作者</b>：{@code role in ('ADMIN','HQ')} 的 remark 行不迁移
     * （中心级以 {@code notice.note} 为准，避免同一中心级出现两条），跳过的条数单独打日志。
     *
     * <p><b>幂等</b>：单条 {@code insert ... select ... where not exists}，
     * 「annotation 已有同键行」的来源行不参与插入 —— 第一次跑完每条 remark 都有了同键行，
     * 第二次执行命中 0 行，是空转（外加 {@code uk_notice_annotation_notice_user} 唯一约束兜底）。
     *
     * <p>迁移后 {@code notice_remark} 不再读写，表保留不删（/）。
     */
    private void upgradeRemarkToAnnotation() {
        if (!tableExists("notice_remark")) {
            log.info("notice_remark 表尚不存在，跳过批注合一迁移");
            return;
        }
        if (!tableExists("notice_annotation")) {
            log.info("notice_annotation 表尚不存在，跳过批注合一迁移");
            return;
        }
        Integer skipped = jdbc.queryForObject(
                "select count(*) from notice_remark r "
                        + "left join sys_user u on u.id = r.user_id "
                        + "where coalesce(u.role, '') in ('ADMIN','HQ')", Integer.class);
        int migrated = jdbc.update(
                "insert into notice_annotation "
                        + "(notice_id, user_id, org_name, org_id, display_name, `level`, content, created_at, updated_at) "
                        + "select r.notice_id, r.user_id, r.org_name, u.org_id, r.display_name, "
                        + "  case when o.parent_id is null or o.level = 2 then 'HQ' "
                        + "       when o.name like '%技术组%' then 'TECH' "
                        + "       else 'DEPT' end, "
                        + "  r.content, r.created_at, r.updated_at "
                        + "from notice_remark r "
                        + "left join sys_user u on u.id = r.user_id "
                        + "left join org o on o.id = u.org_id "
                        + "where coalesce(u.role, '') not in ('ADMIN','HQ') "
                        + "  and not exists ("
                        + "  select 1 from notice_annotation a "
                        + "  where a.notice_id = r.notice_id and a.user_id = r.user_id)");
        if (migrated > 0) {
            log.warn("notice_remark → notice_annotation 迁移 {} 条（，补 org_id/level）", migrated);
        } else {
            log.info("notice_remark → notice_annotation 无待迁移行（幂等空转，）");
        }
        if (skipped != null && skipped > 0) {
            log.warn("notice_remark 中作者为 ADMIN/HQ 的 {} 条按 跳过不迁移（中心级以 note 为准）",
                    skipped);
        }
    }

    /**
     * routine_task.due_rule：补 {@code varchar(16)} 可空列。
     *
     * <p>不回填：存量行 {@code due_rule} 保持空，业务层按「空 → 退回旧 due_date」兼容，
     * 所以这一步只加列，不动一行数据。
     */
    private void upgradeRoutineTaskDueRule() {
        if (!tableExists("routine_task")) {
            log.info("routine_task 表尚不存在，跳过 due_rule 字段升级");
            return;
        }
        if (!columnExists("routine_task", "due_rule")) {
            jdbc.execute("alter table routine_task add column due_rule varchar(16) null");
            log.warn("routine_task 表缺少 due_rule，已补列");
            return;
        }
        log.info("routine_task.due_rule 已存在，无需变更");
    }

    /**
     * person.person_type：补列 → 存量按「部职别」关键字回填一次。
     *
     * <p>幂等：回填只针对 {@code person_type} 仍为空的行，命中即写，下次启动已无可写行；
     * 未命中的（如「文书」「测试岗」）保持 null（未分类），手工改过的值不会被覆盖。
     */
    private void upgradePersonType() {
        if (!tableExists("person")) {
            log.info("person 表尚不存在，跳过人员类别字段升级");
            return;
        }
        if (!columnExists("person", "person_type")) {
            jdbc.execute("alter table person add column person_type varchar(16) null");
            log.warn("person 表缺少 person_type，已补列");
        }
        List<java.util.Map<String, Object>> rows = jdbc.queryForList(
                "select id, position from person "
                        + "where (person_type is null or person_type = '') "
                        + "and position is not null and position <> ''");
        int filled = 0;
        for (java.util.Map<String, Object> row : rows) {
            String inferred = PersonTypes.infer(String.valueOf(row.get("position")));
            if (inferred == null) {
                continue;
            }
            filled += jdbc.update("update person set person_type = ? where id = ?",
                    inferred, row.get("id"));
        }
        if (filled > 0) {
            log.warn("person.person_type 存量按部职别回填 {} 条", filled);
        }
    }

    /**
     * person_status 的审核流字段：补列 → 存量一律回填 APPROVED。
     *
     * <p>存量记录是审核流上线前录入的，回填 APPROVED 才能保证「别的单位也能看到」这一旧行为不变；
     * 业务层对 null 同样按 APPROVED 兜底，两处口径一致。
     */
    private void upgradePersonStatusReview() {
        if (!tableExists("person_status")) {
            log.info("person_status 表尚不存在，跳过审核流字段升级");
            return;
        }
        if (!columnExists("person_status", "review_status")) {
            jdbc.execute("alter table person_status add column review_status varchar(16) null");
            log.warn("person_status 表缺少 review_status，已补列");
        }
        if (!columnExists("person_status", "reviewed_by")) {
            jdbc.execute("alter table person_status add column reviewed_by bigint null");
            log.warn("person_status 表缺少 reviewed_by，已补列");
        }
        if (!columnExists("person_status", "reviewed_at")) {
            jdbc.execute("alter table person_status add column reviewed_at datetime(6) null");
            log.warn("person_status 表缺少 reviewed_at，已补列");
        }
        if (!columnExists("person_status", "review_note")) {
            jdbc.execute("alter table person_status add column review_note varchar(255) null");
            log.warn("person_status 表缺少 review_note，已补列");
        }
        int filled = jdbc.update(
                "update person_status set review_status = 'APPROVED' "
                        + "where review_status is null or review_status = ''");
        if (filled > 0) {
            log.warn("person_status.review_status 存量回填 {} 条为 APPROVED", filled);
        }
    }

    /**
     * person_status 的归队确认字段：补 backed / backed_at / backed_by，
     * 存量一律回填 {@code backed=0}（历史记录默认「未归队确认」，才能留在默认列表里）。
     * ddl-auto=update 通常已建列，这里幂等兜底，供已建表的老库升级。
     */
    private void upgradePersonStatusBacked() {
        if (!tableExists("person_status")) {
            log.info("person_status 表尚不存在，跳过归队确认字段升级");
            return;
        }
        if (!columnExists("person_status", "backed")) {
            jdbc.execute("alter table person_status add column backed tinyint(1) not null default 0");
            log.warn("person_status 表缺少 backed，已补列");
        }
        if (!columnExists("person_status", "backed_at")) {
            jdbc.execute("alter table person_status add column backed_at datetime(6) null");
            log.warn("person_status 表缺少 backed_at，已补列");
        }
        if (!columnExists("person_status", "backed_by")) {
            jdbc.execute("alter table person_status add column backed_by bigint null");
            log.warn("person_status 表缺少 backed_by，已补列");
        }
        int filled = jdbc.update("update person_status set backed = 0 where backed is null");
        if (filled > 0) {
            log.warn("person_status.backed 存量回填 {} 条为 0（未归队）", filled);
        }
    }

    /** notice.scope：补列 → 存量一律回填 SHARED。 */
    private void upgradeNoticeScope() {
        if (!tableExists("notice")) {
            log.info("notice 表尚不存在，跳过 notice.scope 升级");
            return;
        }
        if (!columnExists("notice", "scope")) {
            jdbc.execute("alter table notice add column scope varchar(10) null");
            log.warn("notice 表缺少 scope，已补列");
        }
        int filled = jdbc.update("update notice set scope = 'SHARED' where scope is null or scope = ''");
        if (filled > 0) {
            log.warn("notice.scope 存量回填 {} 条为 SHARED", filled);
        }
    }

    /** notice.notice_date：补列 → 存量按 created_at 回填 → 补 NOT NULL / 默认当天。 */
    private void upgradeNoticeDate() {
        if (!tableExists("notice")) {
            log.info("notice 表尚不存在，跳过 notice_date 升级");
            return;
        }
        if (!columnExists("notice", "notice_date")) {
            jdbc.execute("alter table notice add column notice_date date null");
            log.warn("notice 表缺少 notice_date，已补列（下一步回填存量）");
        }
        // 存量回填：现有行一律按真实提交时间的那一天，绝不统一成今天
        int filled = jdbc.update(
                "update notice set notice_date = date(created_at) where notice_date is null and created_at is not null");
        int fallback = jdbc.update(
                "update notice set notice_date = curdate() where notice_date is null");
        if (filled + fallback > 0) {
            log.warn("notice.notice_date 存量回填 {} 条（按 created_at），{} 条无 created_at 回落今天",
                    filled, fallback);
        }
        Boolean nullable = jdbc.query(
                "select is_nullable from information_schema.columns "
                        + "where table_schema = database() and table_name = 'notice' and column_name = 'notice_date'",
                rs -> rs.next() ? "YES".equalsIgnoreCase(rs.getString(1)) : null);
        if (!Boolean.TRUE.equals(nullable)) {
            log.info("notice.notice_date 已是 NOT NULL，无需变更");
            return;
        }
        try {
            jdbc.execute("alter table notice modify notice_date date not null default (curdate())");
        } catch (RuntimeException e) {
            // 老版本 MySQL 不支持表达式默认值，退化为纯 NOT NULL
            jdbc.execute("alter table notice modify notice_date date not null");
            log.warn("表达式默认值不被支持，已退化为 NOT NULL：{}", e.getMessage());
        }
        log.info("notice.notice_date 已补齐为 DATE NOT NULL DEFAULT 当天");
    }

    private boolean tableExists(String table) {
        List<String> rows = jdbc.queryForList(
                "select table_name from information_schema.tables "
                        + "where table_schema = database() and table_name = ?", String.class, table);
        return !rows.isEmpty();
    }

    private boolean columnExists(String table, String column) {
        List<String> rows = jdbc.queryForList(
                "select column_name from information_schema.columns "
                        + "where table_schema = database() and table_name = ? and column_name = ?",
                String.class, table, column);
        return !rows.isEmpty();
    }
}
