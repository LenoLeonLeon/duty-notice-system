package com.example.duty.service;

import com.example.duty.common.BizException;
import com.example.duty.entity.BackupMonth;
import com.example.duty.entity.BackupRecord;
import com.example.duty.repo.BackupMonthRepository;
import com.example.duty.repo.BackupRecordRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/**
 * 备份服务（契约第 7 节 + ）。
 * <ul>
 *   <li>滚动备份：{@code app.backup.rolling-interval-seconds} 一次（起默认 3600 秒/每小时），
 *       一次 mysqldump → gzip → 先写 .tmp 再原子改名覆盖 {@code backups/rolling.sql.gz}（路径与语义不变）</li>
 *   <li>三级归档：rolling 成功后<b>本地复制</b>出日份 {@code backups/<yyyy-MM>/daily-<yyyy-MM-dd>.sql.gz}
 *       与月份 {@code backups/<yyyy-MM>/monthly-<yyyy-MM>.sql.gz}，复制同样 .tmp → ATOMIC_MOVE，
 *       绝不重复 dump</li>
 *   <li>手动备份：{@code backups/<yyyy-MM>/manual-<yyyyMMddHHmmss>.sql.gz}，不覆盖</li>
 *   <li>按月留存与删除：{@code backup_month} 表，retain=1 拒删</li>
 *   <li>单线程调度器 + 共用的 {@code running} 锁，上一次未跑完则跳过/拒绝（不排队堆积）</li>
 *   <li>年度快照：backups/yearly/yyyy.sql.gz，启动时缺失则补一份，已存在不覆盖</li>
 *   <li>mysqldump 路径：app.mysql.bin → C:/mysql/mysql-8.4.6-winx64/bin → C:/mysql/bin → PATH</li>
 * </ul>
 */
@Service
public class BackupService {

    private static final Logger log = LoggerFactory.getLogger(BackupService.class);

    /** dump 超过该秒数记 WARN */
    private static final int SLOW_WARN_SECONDS = 25;
    /** 单次 dump 最长等待 */
    private static final int DUMP_TIMEOUT_SECONDS = 120;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    /** 归档月份与月份目录名：yyyy-MM */
    private static final DateTimeFormatter PERIOD_FMT = DateTimeFormatter.ofPattern("yyyy-MM");
    /** 日份日期：yyyy-MM-dd */
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final Pattern PERIOD_PATTERN = Pattern.compile("\\d{4}-(?:0[1-9]|1[0-2])");
    private static final String SQL_GZ = ".sql.gz";
    /** 月份目录名前缀 daily- / monthly- / manual-，供扫描归类用 */
    private static final String PREFIX_DAILY = "daily-";
    private static final String PREFIX_MONTHLY = "monthly-";
    private static final String PREFIX_MANUAL = "manual-";

    private final BackupRecordRepository recordRepo;
    private final BackupMonthRepository monthRepo;

    @Value("${app.backup.dir:backups}")
    private String backupDir;

    @Value("${app.backup.enabled:true}")
    private boolean enabled;

    @Value("${app.backup.rolling-interval-seconds:3600}")
    private long rollingIntervalSeconds;

    @Value("${app.mysql.bin:}")
    private String mysqlBin;

    @Value("${app.mysql.host:127.0.0.1}")
    private String host;

    @Value("${app.mysql.port:3306}")
    private String port;

    @Value("${app.mysql.user:root}")
    private String user;

    @Value("${app.mysql.password:}")
    private String password;

    @Value("${app.mysql.db:duty_db}")
    private String database;

    /** 夜间静默期起止小时（含头不含尾，[1,7) = 01:00–07:00），此区间跳过自动备份 */
    @Value("${app.schedule.quiet-start-hour:1}")
    private int quietStartHour;

    @Value("${app.schedule.quiet-end-hour:7}")
    private int quietEndHour;

    /** 静默期跳过日志的节流：每种任务（滚动/年度）同一小时内只打一次，避免每小时刷一行 */
    private final Map<String, Long> quietLogAt = new ConcurrentHashMap<>();

    /** 单线程调度器：绝不并发堆积 */
    private ScheduledExecutorService scheduler;
    /**
     * 正在执行标记：定时任务与三个对外动作（/run、/manual、/yearly）共用同一把锁，
     * 保证「上一次没跑完就跳过/拒绝本次」。
     */
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile String mysqldumpPath;
    private volatile String detectMessage = "未探测";

    public BackupService(BackupRecordRepository recordRepo, BackupMonthRepository monthRepo) {
        this.recordRepo = recordRepo;
        this.monthRepo = monthRepo;
    }

    @PostConstruct
    public void init() {
        detectMysqldump();
        try {
            Files.createDirectories(baseDir());
            Files.createDirectories(baseDir().resolve("yearly"));
        } catch (IOException e) {
            log.error("创建备份目录失败：{}", e.getMessage());
        }
        if (!enabled) {
            log.warn("备份已关闭（app.backup.enabled=false）");
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "rolling-backup");
            t.setDaemon(true);
            return t;
        });
        // 滚动备份：固定频率（默认 3600 秒 = 每小时）；启动后先跑一次，便于立刻看到文件
        scheduler.scheduleAtFixedRate(this::rollingTick, 5,
                Math.max(1, rollingIntervalSeconds), TimeUnit.SECONDS);
        // 启动时若正处静默期，首次滚动也会被 rollingTick 自行跳过（这里只做提示）
        if (inQuietPeriod()) {
            log.info("启动时处于夜间静默期（{}:00–{}:00），自动备份暂缓，{}:00 后按 {} 秒节奏恢复",
                    quietStartHour, quietEndHour, quietEndHour, rollingIntervalSeconds);
        }
        // 年度快照兜底：启动后 10 秒检查一次，之后每小时一次（覆盖 1 月 1 日 00:05 的场景）
        scheduler.scheduleAtFixedRate(this::yearlyTick, 10, 3600, TimeUnit.SECONDS);
        log.info("备份调度已启动：滚动间隔 {} 秒（按日/月归档到 {}/<yyyy-MM>/），备份目录 {}",
                rollingIntervalSeconds, baseDir().getFileName(), baseDir().toAbsolutePath());
    }

    @PreDestroy
    public void shutdown() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    // ==================== 调度入口 ====================

    private void rollingTick() {
        if (inQuietPeriod()) {
            logQuietSkip("滚动备份");
            return;
        }
        if (!running.compareAndSet(false, true)) {
            log.warn("上一次备份尚未完成，跳过本次滚动备份（不排队堆积）");
            return;
        }
        try {
            doRolling();
        } catch (Exception e) {
            log.error("滚动备份异常：{}", e.getMessage());
        } finally {
            running.set(false);
        }
    }

    private void yearlyTick() {
        if (inQuietPeriod()) {
            logQuietSkip("年度快照检查");
            return;
        }
        // ：定时任务与三个对外动作共用 same running 锁，避免手动备份与年度快照同时 dump
        if (!running.compareAndSet(false, true)) {
            log.warn("上一次备份尚未完成，跳过本次年度快照检查（不排队堆积）");
            return;
        }
        try {
            ensureYearly();
        } catch (Exception e) {
            log.error("年度快照检查异常：{}", e.getMessage());
        } finally {
            running.set(false);
        }
    }

    // ==================== 静默期 ====================

    /**
     * 当前是否处于夜间静默期：以服务器本地小时判断，边界含头不含尾
     * （默认 01:00:00 起算，07:00:00 恢复）。起止可写反以支持跨零点区间，如 22–6。
     * <p>起改为 public：{@code GET /api/backups/status} 要把当刻状态如实报给界面状态条。
     * 纯计算、无 IO、无副作用。
     */
    public boolean inQuietPeriod() {
        int start = Math.floorMod(quietStartHour, 24);
        int end = Math.floorMod(quietEndHour, 24);
        if (start == end) {
            return false;
        }
        int hour = LocalDateTime.now().getHour();
        return start < end ? (hour >= start && hour < end) : (hour >= start || hour < end);
    }

    /** 静默期内的跳过日志：每种任务每小时最多一条，保证「为什么没备份」可查。 */
    private void logQuietSkip(String what) {
        long now = System.currentTimeMillis();
        Long last = quietLogAt.get(what);
        if (last != null && now - last < 3600_000L) {
            return;
        }
        quietLogAt.put(what, now);
        log.info("夜间静默期（{}:00–{}:00）内跳过{}，{}:00 后自动恢复", quietStartHour, quietEndHour, what,
                quietEndHour);
    }

    // ==================== 对外动作（共用 running 锁，） ====================

    /** POST /api/backups/run：刷新最新快照 rolling.sql.gz，并刷新当日日份与当月月份。 */
    public BackupRecord triggerRolling() {
        return exclusive(this::doRolling);
    }

    /** POST /api/backups/manual：立即 dump 一份 manual-<ts>.sql.gz，不覆盖。 */
    public BackupRecord triggerManual() {
        return exclusive(this::doManual);
    }

    /** POST /api/backups/yearly：立即存年度快照（已存在不覆盖）。 */
    public BackupRecord triggerYearly() {
        return exclusive(this::ensureYearly);
    }

    /**
     * 三个动作与定时任务共用的守卫：占用时直接拒绝（不排队堆积）。
     */
    private <T> T exclusive(Supplier<T> work) {
        if (!running.compareAndSet(false, true)) {
            throw BizException.of(BizException.CONFLICT, "上一次备份尚未完成");
        }
        try {
            return work.get();
        } finally {
            running.set(false);
        }
    }

    /**
     * 滚动备份：一次 dump 产出 rolling.sql.gz，随后<b>本地复制</b>出
     * 当日日份与当月月份（不重复 dump）。记账 1 行，file_path 指向当日日份。
     */
    private BackupRecord doRolling() {
        LocalDateTime now = LocalDateTime.now();
        String period = periodOf(now);
        Path rolling = baseDir().resolve("rolling.sql.gz");
        Path daily = baseDir().resolve(period).resolve(PREFIX_DAILY + now.format(DAY_FMT) + SQL_GZ);
        Path monthly = baseDir().resolve(period).resolve(PREFIX_MONTHLY + period + SQL_GZ);
        return runDump(BackupRecord.TYPE_ROLLING, rolling, daily, List.of(daily, monthly), false, "滚动备份");
    }

    /** 手动备份：backups/<yyyy-MM>/manual-<yyyyMMddHHmmss>.sql.gz，每次新增一份。 */
    private BackupRecord doManual() {
        LocalDateTime now = LocalDateTime.now();
        String period = periodOf(now);
        String stamp = now.format(TS);
        Path target = baseDir().resolve(period).resolve(PREFIX_MANUAL + stamp + SQL_GZ);
        // 同一秒内重复触发（例如首次立即失败）时顺延后缀，绝不覆盖已有手动备份
        for (int i = 2; Files.exists(target) && i < 100; i++) {
            target = baseDir().resolve(period).resolve(PREFIX_MANUAL + stamp + "-" + i + SQL_GZ);
        }
        return runDump(BackupRecord.TYPE_MANUAL, target, target, List.of(), false, "手动备份");
    }

    /** 年度快照：backups/yearly/yyyy.sql.gz，已存在不覆盖。 */
    private BackupRecord ensureYearly() {
        int year = LocalDateTime.now().getYear();
        Path target = baseDir().resolve("yearly").resolve(year + ".sql.gz");
        if (Files.exists(target) && sizeOf(target) > 0) {
            log.debug("年度快照已存在，不覆盖：{}", target.toAbsolutePath());
            BackupRecord rec = new BackupRecord();
            rec.setBackupType(BackupRecord.TYPE_YEARLY);
            rec.setPeriod(periodOf(LocalDateTime.now()));
            rec.setFilePath(target.toAbsolutePath().toString());
            rec.setSizeBytes(sizeOf(target));
            rec.setStatus(BackupRecord.STATUS_OK);
            rec.setMessage("已存在，未覆盖");
            rec.setStartedAt(LocalDateTime.now());
            rec.setFinishedAt(LocalDateTime.now());
            return rec;
        }
        return runDump(BackupRecord.TYPE_YEARLY, target, true, "年度快照");
    }

    /**
     * 清理前强制快照（R7）：文件名唯一、必须成功，否则抛异常让调用方拒绝删除。
     * 与三个动作不同，这里不抢 running 锁 —— 清理流程必须拿到快照才能继续（原语义不变）。
     */
    public BackupRecord snapshotBeforePurge() {
        Path target = baseDir().resolve("yearly")
                .resolve(LocalDateTime.now().getYear() + "-purge-" + LocalDateTime.now().format(TS) + SQL_GZ);
        BackupRecord rec = runDump(BackupRecord.TYPE_YEARLY, target, false, "清理前强制快照");
        if (!BackupRecord.STATUS_OK.equals(rec.getStatus())) {
            throw new IllegalStateException(rec.getMessage());
        }
        return rec;
    }

    // ==================== 记录查询====================

    /** 最近 30 条备份记录（原行为）。 */
    public List<BackupRecord> recent() {
        return recordRepo.findTop30ByOrderByIdDesc();
    }

    /** 某月记录：period 列命中，或旧记录（period 为 null）按 started_at 落在该月内。 */
    public List<BackupRecord> listByPeriod(String period) {
        String p = normalizePeriod(period);
        YearMonth ym = YearMonth.parse(p);
        LocalDateTime from = ym.atDay(1).atStartOfDay();
        LocalDateTime to = ym.plusMonths(1).atDay(1).atStartOfDay();
        return recordRepo.findByPeriodOrStartedAt(p, from, to);
    }

    // ==================== 按月留存与删除====================

    /**
     * 月份聚合：<b>以磁盘目录扫描为准</b>，retain 取自 backup_month（无记录视为 0），按 period 倒序。
     */
    public List<MonthStat> monthStats() {
        Map<String, BackupMonth> marks = new LinkedHashMap<>();
        for (BackupMonth m : monthRepo.findAll()) {
            marks.put(m.getPeriod(), m);
        }
        List<MonthStat> list = new ArrayList<>();
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(baseDir())) {
            for (Path dir : dirs) {
                String period = dir.getFileName().toString();
                if (!Files.isDirectory(dir) || !PERIOD_PATTERN.matcher(period).matches()) {
                    continue;
                }
                int dailyCount = 0;
                int manualCount = 0;
                boolean hasMonthly = false;
                long totalBytes = 0L;
                LocalDateTime last = null;
                try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*" + SQL_GZ)) {
                    for (Path f : files) {
                        String name = f.getFileName().toString();
                        if (name.startsWith(PREFIX_DAILY)) {
                            dailyCount++;
                        } else if (name.startsWith(PREFIX_MANUAL)) {
                            manualCount++;
                        } else if (name.startsWith(PREFIX_MONTHLY)) {
                            hasMonthly = true;
                        }
                        totalBytes += sizeOf(f);
                        LocalDateTime t = lastModified(f);
                        if (t != null && (last == null || t.isAfter(last))) {
                            last = t;
                        }
                    }
                }
                BackupMonth mark = marks.get(period);
                int retain = (mark != null && mark.getRetain() != null && mark.getRetain() != 0) ? 1 : 0;
                list.add(new MonthStat(period, dailyCount, hasMonthly, manualCount, totalBytes, retain, last));
            }
        } catch (IOException e) {
            log.error("扫描备份目录失败：{}", e.getMessage());
        }
        list.sort(Comparator.comparing(MonthStat::period).reversed());
        return list;
    }

    /** 设置/取消某月留存保护（retain=1 时该月不可删除）。 */
    public BackupMonth setRetain(String period, boolean retain) {
        String p = normalizePeriod(period);
        BackupMonth mark = monthRepo.findById(p).orElse(null);
        if (mark == null) {
            mark = new BackupMonth();
            mark.setPeriod(p);
        }
        mark.setRetain(retain ? 1 : 0);
        mark.setUpdatedAt(LocalDateTime.now());
        monthRepo.save(mark);
        log.info("备份月份 {} 留存标记设为 {}（1=留存保护，0=可删除）", p, mark.getRetain());
        return mark;
    }

    /**
     * 删除某月：月份目录下全部 .sql.gz + 对应 backup_record 行。
     * retain=1 拒绝；删除当月时 backups/rolling.sql.gz 保留不动（最新快照独立于月份目录）。
     */
    public DeleteResult deleteMonth(String period) {
        String p = normalizePeriod(period);
        BackupMonth mark = monthRepo.findById(p).orElse(null);
        if (mark != null && mark.getRetain() != null && mark.getRetain() != 0) {
            throw BizException.of(BizException.CONFLICT, "该月已设为留存，请先取消留存");
        }
        Path dir = baseDir().resolve(p);
        int deletedFiles = 0;
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*" + SQL_GZ)) {
                for (Path f : files) {
                    if (Files.deleteIfExists(f)) {
                        deletedFiles++;
                    }
                }
                // 目录里若还有别的残留（如中断的 .tmp），一并清掉，保证目录能删干净
                try (DirectoryStream<Path> rest = Files.newDirectoryStream(dir)) {
                    for (Path f : rest) {
                        if (Files.isRegularFile(f)) {
                            Files.deleteIfExists(f);
                        }
                    }
                }
            } catch (IOException e) {
                log.error("删除备份目录 {} 中的文件失败：{}", p, e.getMessage());
                throw BizException.of(BizException.SERVER_ERROR, "删除备份文件失败：" + e.getMessage());
            }
            try {
                Files.deleteIfExists(dir);
            } catch (IOException e) {
                log.warn("备份目录 {} 未能删除（可能仍有文件）：{}", dir.toAbsolutePath(), e.getMessage());
            }
        }
        // 只按 period 删：旧记录（period 为 null）的 file_path 指向 rolling.sql.gz / yearly/，
        // 本就不落在月份目录里，不需要另行匹配路径
        int deletedRecords = recordRepo.deleteByPeriod(p);
        log.info("备份月份 {} 已删除：文件 {} 个，记录 {} 行", p, deletedFiles, deletedRecords);
        return new DeleteResult(p, deletedFiles, deletedRecords);
    }

    /** 月份聚合结果（的字段，controller 负责按契约字段名输出）。 */
    public record MonthStat(String period, int dailyCount, boolean hasMonthly, int manualCount,
                            long totalBytes, int retain, LocalDateTime lastBackupAt) {
    }

    /** 删除结果。 */
    public record DeleteResult(String period, int deletedFiles, int deletedRecords) {
    }

    // ==================== 状态访问（只读，） ====================

    /** {@code app.backup.enabled}：备份总开关。 */
    public boolean isEnabled() {
        return enabled;
    }

    public String getMysqldumpPath() {
        return mysqldumpPath;
    }

    public String getDetectMessage() {
        return detectMessage;
    }

    public long getRollingIntervalSeconds() {
        return rollingIntervalSeconds;
    }

    /** 静默期起始小时（{@code app.schedule.quiet-start-hour}，含）。 */
    public int getQuietStartHour() {
        return quietStartHour;
    }

    /** 静默期结束小时（{@code app.schedule.quiet-end-hour}，不含）。 */
    public int getQuietEndHour() {
        return quietEndHour;
    }

    public Path rollingFile() {
        return baseDir().resolve("rolling.sql.gz");
    }

    // ==================== 核心 dump ====================

    private BackupRecord runDump(String type, Path target, boolean skipIfExists, String label) {
        return runDump(type, target, target, List.of(), skipIfExists, label);
    }

    /**
     * 一次 dump 写 target（.tmp → ATOMIC_MOVE），成功后把 target 本地复制成 mirrors（同样原子改名）。
     *
     * @param recordPath   记账 file_path 指向的文件：ROLLING 指向当日日份，其余等于 target
     * @param mirrors      归档复制目标（日份/月份）；复制失败不改变 dump 成功状态，只在 message 里标注
     * @param skipIfExists true 时目标已存在且非空则直接返回记录（年度快照用）
     */
    private BackupRecord runDump(String type, Path target, Path recordPath, List<Path> mirrors,
                                 boolean skipIfExists, String label) {
        LocalDateTime started = LocalDateTime.now();
        BackupRecord rec = new BackupRecord();
        rec.setBackupType(type);
        rec.setPeriod(periodOf(started));
        rec.setFilePath(recordPath.toAbsolutePath().toString());
        rec.setStartedAt(started);

        if (skipIfExists && Files.exists(target) && sizeOf(target) > 0) {
            rec.setStatus(BackupRecord.STATUS_OK);
            rec.setSizeBytes(sizeOf(target));
            rec.setMessage(label + "：已存在，未覆盖");
            rec.setFinishedAt(LocalDateTime.now());
            return rec;
        }

        if (mysqldumpPath == null) {
            rec.setStatus(BackupRecord.STATUS_FAIL);
            rec.setMessage(label + "失败：未找到 mysqldump（" + detectMessage + "）");
            rec.setFinishedAt(LocalDateTime.now());
            recordRepo.save(rec);
            log.error("{}失败：未找到 mysqldump，探测结果：{}", label, detectMessage);
            return rec;
        }

        Path tmp = Paths.get(target.toAbsolutePath() + ".tmp");
        StringBuilder err = new StringBuilder();
        boolean ok;
        String message;
        try {
            Files.createDirectories(target.toAbsolutePath().getParent());
            Files.deleteIfExists(tmp);
            ok = execDump(tmp, err);
            if (!ok) {
                message = label + "失败（mysqldump 退出异常）：" + tail(err.toString(), 400);
            } else if (sizeOf(tmp) <= 0) {
                ok = false;
                message = label + "失败：生成文件为空";
            } else {
                // 先写 tmp 再原子改名，保证 rolling.sql.gz 永远是一份完整文件
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
                // 归档：不重新 dump，只做本地复制（同样 .tmp → 原子改名）
                message = label + "成功" + mirror(target, mirrors);
            }
            if (!ok) {
                Files.deleteIfExists(tmp);
            }
        } catch (Exception e) {
            ok = false;
            message = label + "失败：" + e.getMessage();
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // 清理失败不影响记录
            }
        }

        long elapsed = java.time.Duration.between(started, LocalDateTime.now()).toMillis();
        rec.setSizeBytes(ok ? (Files.exists(recordPath) ? sizeOf(recordPath) : sizeOf(target)) : 0L);
        rec.setStatus(ok ? BackupRecord.STATUS_OK : BackupRecord.STATUS_FAIL);
        rec.setMessage(tail(message, 500));
        rec.setFinishedAt(LocalDateTime.now());
        recordRepo.save(rec);

        if (elapsed > SLOW_WARN_SECONDS * 1000L) {
            log.warn("{}耗时 {} ms，超过 {} 秒阈值", label, elapsed, SLOW_WARN_SECONDS);
        }
        if (ok) {
            log.info("{}完成：{}（{} 字节，{} ms）", label, target.toAbsolutePath(), rec.getSizeBytes(), elapsed);
        } else {
            log.error("{}", message);
        }
        return rec;
    }

    /**
     * 把刚写好的 dump 复制成归档文件：每份先写 .tmp 再 ATOMIC_MOVE，
     * 任何时刻都不会读到半个文件。返回追加到记录 message 的说明。
     */
    private String mirror(Path src, List<Path> mirrors) {
        if (mirrors.isEmpty()) {
            return "";
        }
        int failed = 0;
        StringBuilder note = new StringBuilder();
        for (Path dst : mirrors) {
            try {
                copyAtomic(src, dst);
            } catch (Exception e) {
                failed++;
                note.append(note.length() == 0 ? "" : "；").append(dst.getFileName()).append(" 复制失败：")
                        .append(e.getMessage());
                log.error("归档复制失败 {} → {}：{}", src.toAbsolutePath(), dst.toAbsolutePath(), e.getMessage());
            }
        }
        if (failed == 0) {
            return "（已归档拷贝 " + mirrors.size() + " 份）";
        }
        return "，但归档失败：" + tail(note.toString(), 300);
    }

    /** 原子复制：.tmp → REPLACE_EXISTING + ATOMIC_MOVE。 */
    private static void copyAtomic(Path src, Path dst) throws IOException {
        Path abs = dst.toAbsolutePath();
        Files.createDirectories(abs.getParent());
        Path tmp = Paths.get(abs + ".tmp");
        Files.deleteIfExists(tmp);
        Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING);
        Files.move(tmp, abs, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** 执行 mysqldump 并 gzip 到指定文件。 */
    private boolean execDump(Path gzTarget, StringBuilder errSink) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add(mysqldumpPath);
        cmd.add("--single-transaction");
        cmd.add("--quick");
        cmd.add("--skip-lock-tables");
        cmd.add("-h" + host);
        cmd.add("-P" + port);
        cmd.add("-u" + user);
        cmd.add("-p" + password);
        cmd.add("--default-character-set=utf8mb4");
        cmd.add(database);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(false);
        long before = System.currentTimeMillis();
        Process p = pb.start();

        // 错误流：单独线程读取并限长，避免管道写满造成死锁
        Thread errThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (errSink.length() < 1500) {
                        errSink.append(line).append('\n');
                    }
                }
            } catch (IOException ignored) {
                // 进程结束时流关闭属正常
            }
        }, "mysqldump-stderr");
        errThread.setDaemon(true);
        errThread.start();

        // 看门狗：超时强制杀掉，保证不会长期占用调度线程
        Thread watchdog = new Thread(() -> {
            try {
                if (!p.waitFor(DUMP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    log.warn("mysqldump 超过 {} 秒未结束，强制终止", DUMP_TIMEOUT_SECONDS);
                    p.destroyForcibly();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "mysqldump-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();

        try (OutputStream raw = Files.newOutputStream(gzTarget);
             BufferedOutputStream buffered = new BufferedOutputStream(raw, 1 << 16);
             GZIPOutputStream gz = new GZIPOutputStream(buffered, 1 << 16)) {
            p.getInputStream().transferTo(gz);
        }
        int exit = p.waitFor();
        errThread.join(2000);
        long elapsed = System.currentTimeMillis() - before;
        if (elapsed > SLOW_WARN_SECONDS * 1000L) {
            log.warn("mysqldump 执行 {} ms（阈值 {} 秒）", elapsed, SLOW_WARN_SECONDS);
        }
        if (exit != 0) {
            log.warn("mysqldump 退出码 {}", exit);
            return false;
        }
        return true;
    }

    // ==================== mysqldump 探测 ====================

    private void detectMysqldump() {
        List<String> tried = new ArrayList<>();
        if (mysqlBin != null && !mysqlBin.isBlank()) {
            Path p = Paths.get(mysqlBin.trim(), exeName());
            tried.add(p.toString());
            if (isExecutable(p)) {
                mysqldumpPath = p.toAbsolutePath().toString();
                detectMessage = "使用配置 app.mysql.bin：" + mysqldumpPath;
                log.info("mysqldump 探测成功（app.mysql.bin）：{}", mysqldumpPath);
                return;
            }
        }
        for (String dir : new String[]{"C:/mysql/mysql-8.4.6-winx64/bin", "C:/mysql/bin"}) {
            Path p = Paths.get(dir, exeName());
            tried.add(p.toString());
            if (isExecutable(p)) {
                mysqldumpPath = p.toAbsolutePath().toString();
                detectMessage = "自动探测：" + mysqldumpPath;
                log.info("mysqldump 探测成功：{}", mysqldumpPath);
                return;
            }
        }
        // PATH
        tried.add("PATH 中的 " + exeName());
        try {
            Process p = new ProcessBuilder(exeName(), "--version")
                    .redirectErrorStream(true).start();
            boolean done = p.waitFor(8, TimeUnit.SECONDS);
            if (done && p.exitValue() == 0) {
                mysqldumpPath = exeName();
                detectMessage = "使用 PATH 中的 mysqldump";
                log.info("mysqldump 探测成功：PATH");
                return;
            }
        } catch (Exception e) {
            log.debug("PATH 中未找到 mysqldump：{}", e.getMessage());
        }
        detectMessage = "未找到 mysqldump，已尝试：" + String.join(" ; ", tried);
        log.error("mysqldump 探测失败，备份功能不可用。{}", detectMessage);
    }

    private static String exeName() {
        return System.getProperty("os.name", "").toLowerCase().contains("win")
                ? "mysqldump.exe" : "mysqldump";
    }

    private static boolean isExecutable(Path p) {
        return Files.isRegularFile(p) && Files.isReadable(p);
    }

    // ==================== 杂项 ====================

    private Path baseDir() {
        String dir = (backupDir == null || backupDir.isBlank()) ? "backups" : backupDir.trim();
        return Paths.get(dir).toAbsolutePath().normalize();
    }

    /** 归档月份 yyyy-MM。 */
    private static String periodOf(LocalDateTime time) {
        return time.format(PERIOD_FMT);
    }

    /** 校验并规范化 {@code yyyy-MM}，格式不对按参数错误拒绝。 */
    private static String normalizePeriod(String period) {
        String p = period == null ? "" : period.trim();
        if (!PERIOD_PATTERN.matcher(p).matches()) {
            throw BizException.of(BizException.BAD_REQUEST, "月份格式应为 yyyy-MM，例如 2026-12");
        }
        return p;
    }

    private static LocalDateTime lastModified(Path p) {
        try {
            return LocalDateTime.ofInstant(Files.getLastModifiedTime(p).toInstant(), ZoneId.systemDefault());
        } catch (IOException e) {
            return null;
        }
    }

    private static long sizeOf(Path p) {
        try {
            return Files.exists(p) ? Files.size(p) : 0L;
        } catch (IOException e) {
            return 0L;
        }
    }

    private static String tail(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(t.length() - max);
    }
}
