package com.example.duty.service;

import com.example.duty.entity.BackupRecord;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;

/**
 * 备份服务（契约第 7 节）。
 * <ul>
 *   <li>滚动备份：{@code app.backup.rolling-interval-seconds} 一次（增补 v2 §32.1 起默认 600 秒/10 分钟），
 *       mysqldump → gzip → 先写 .tmp 再原子改名覆盖 rolling.sql.gz</li>
 *   <li>单线程调度器，上一次未跑完则跳过本次（不堆积）</li>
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

    private final BackupRecordRepository recordRepo;

    @Value("${app.backup.dir:backups}")
    private String backupDir;

    @Value("${app.backup.enabled:true}")
    private boolean enabled;

    @Value("${app.backup.rolling-interval-seconds:600}")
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

    /** 增补 v2 §34.5：夜间静默期起止小时（含头不含尾，[1,7) = 01:00–07:00），此区间跳过自动备份 */
    @Value("${app.schedule.quiet-start-hour:1}")
    private int quietStartHour;

    @Value("${app.schedule.quiet-end-hour:7}")
    private int quietEndHour;

    /** 静默期跳过日志的节流：每种任务（滚动/年度）同一小时内只打一次，避免 10 分钟刷一行 */
    private final java.util.Map<String, Long> quietLogAt = new java.util.concurrent.ConcurrentHashMap<>();

    /** 单线程调度器：绝不并发堆积 */
    private ScheduledExecutorService scheduler;
    /** 正在执行标记，保证「上一次没跑完就跳过本次」 */
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile String mysqldumpPath;
    private volatile String detectMessage = "未探测";

    public BackupService(BackupRecordRepository recordRepo) {
        this.recordRepo = recordRepo;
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
        // 滚动备份：固定频率（默认 600 秒）；启动后先跑一次，便于立刻看到文件
        scheduler.scheduleAtFixedRate(this::rollingTick, 5,
                Math.max(1, rollingIntervalSeconds), TimeUnit.SECONDS);
        // 增补 v2 §34.5：启动时若正处静默期，首次滚动也会被 rollingTick 自行跳过（这里只做提示）
        if (inQuietPeriod()) {
            log.info("启动时处于夜间静默期（{}:00–{}:00），自动备份暂缓，{}:00 后按 {} 秒节奏恢复",
                    quietStartHour, quietEndHour, quietEndHour, rollingIntervalSeconds);
        }
        // 年度快照兜底：启动后 10 秒检查一次，之后每小时一次（覆盖 1 月 1 日 00:05 的场景）
        scheduler.scheduleAtFixedRate(this::yearlyTick, 10, 3600, TimeUnit.SECONDS);
        log.info("备份调度已启动：滚动间隔 {} 秒，备份目录 {}", rollingIntervalSeconds, baseDir().toAbsolutePath());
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
        try {
            ensureYearly();
        } catch (Exception e) {
            log.error("年度快照检查异常：{}", e.getMessage());
        }
    }

    // ==================== 静默期（增补 v2 §34.5） ====================

    /**
     * 当前是否处于夜间静默期：以服务器本地小时判断，边界含头不含尾
     * （默认 01:00:00 起算，07:00:00 恢复）。起止可写反以支持跨零点区间，如 22–6。
     */
    boolean inQuietPeriod() {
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

    // ==================== 对外动作 ====================

    /** 手动/滚动：覆盖 backups/rolling.sql.gz（永远只有一份）。 */
    public BackupRecord doRolling() {
        Path target = baseDir().resolve("rolling.sql.gz");
        return runDump(BackupRecord.TYPE_ROLLING, target, false, "滚动备份");
    }

    /** 年度快照：backups/yearly/yyyy.sql.gz，已存在不覆盖。 */
    public BackupRecord ensureYearly() {
        int year = LocalDateTime.now().getYear();
        Path target = baseDir().resolve("yearly").resolve(year + ".sql.gz");
        if (Files.exists(target) && sizeOf(target) > 0) {
            log.debug("年度快照已存在，不覆盖：{}", target.toAbsolutePath());
            BackupRecord rec = new BackupRecord();
            rec.setBackupType(BackupRecord.TYPE_YEARLY);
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
     */
    public BackupRecord snapshotBeforePurge() {
        Path target = baseDir().resolve("yearly")
                .resolve(LocalDateTime.now().getYear() + "-purge-" + LocalDateTime.now().format(TS) + ".sql.gz");
        BackupRecord rec = runDump(BackupRecord.TYPE_YEARLY, target, false, "清理前强制快照");
        if (!BackupRecord.STATUS_OK.equals(rec.getStatus())) {
            throw new IllegalStateException(rec.getMessage());
        }
        return rec;
    }

    /** 最近 30 条备份记录。 */
    public List<BackupRecord> recent() {
        return recordRepo.findTop30ByOrderByIdDesc();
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

    public Path rollingFile() {
        return baseDir().resolve("rolling.sql.gz");
    }

    // ==================== 核心 dump ====================

    /**
     * @param skipIfExists true 时目标已存在且非空则直接返回记录（年度快照用）
     */
    private BackupRecord runDump(String type, Path target, boolean skipIfExists, String label) {
        LocalDateTime started = LocalDateTime.now();
        BackupRecord rec = new BackupRecord();
        rec.setBackupType(type);
        rec.setFilePath(target.toAbsolutePath().toString());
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
                message = label + "成功";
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
        rec.setSizeBytes(ok ? sizeOf(target) : 0L);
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
