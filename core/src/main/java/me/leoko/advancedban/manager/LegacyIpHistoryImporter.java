package me.leoko.advancedban.manager;

import com.google.gson.Gson;
import me.leoko.advancedban.MethodInterface;
import me.leoko.advancedban.Universal;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Snapshots and imports iplistener rows in bounded, restart-safe background batches. */
public final class LegacyIpHistoryImporter {
    private static final LegacyIpHistoryImporter INSTANCE = new LegacyIpHistoryImporter();
    private static final List<String> REQUIRED_COLUMNS = Arrays.asList("username", "login_time", "ip_address",
            "city", "region", "country", "loc", "org", "postal", "timezone");

    private final AtomicBoolean busy = new AtomicBoolean();
    private final AtomicBoolean pauseRequested = new AtomicBoolean();
    private final AtomicBoolean cancelRequested = new AtomicBoolean();
    private volatile ExecutorService worker;

    private LegacyIpHistoryImporter() { }

    public static LegacyIpHistoryImporter get() { return INSTANCE; }

    public void setup() {
        if (!available()) return;
        IpHistoryImportJob latest = DatabaseManager.get().getLatestIpHistoryImportJob();
        if (latest != null && ("RUNNING".equals(latest.getStatus())
                || "PAUSE_REQUESTED".equals(latest.getStatus())
                || "CANCEL_REQUESTED".equals(latest.getStatus())
                || "CHECKING".equals(latest.getStatus()))) {
            latest.setStatus("PAUSED");
            latest.setLastError("再起動後に安全な位置から再開できます。");
            latest.setUpdatedAt(System.currentTimeMillis());
            DatabaseManager.get().saveIpHistoryImportJob(latest);
        }
    }

    /** Begins asynchronous integrity/schema/count inspection and a WAL-consistent SQLite backup. */
    public boolean check() {
        if (!available() || !busy.compareAndSet(false, true)) return false;
        try {
            Source source = resolveSource();
            String sourceId = sha256("iplistener-source|" + source.file.toString());
            long now = System.currentTimeMillis();
            Path snapshot = snapshotPath(source);
            IpHistoryImportJob job = new IpHistoryImportJob(sourceId, source.file.toString(), snapshot.toString(),
                    "CHECKING", 0L, Long.MIN_VALUE, 0L, 0L, 0L, 0L, 0L, 0L,
                    now, now, 0L, null);
            DatabaseManager.get().saveIpHistoryImportJob(job);
            return submit(() -> checkSnapshot(source, job));
        } catch (Exception exception) {
            busy.set(false);
            Universal.get().debugException(exception);
            return false;
        }
    }

    public boolean start() {
        IpHistoryImportJob job = DatabaseManager.get().getLatestIpHistoryImportJob();
        if (!available() || job == null || !"CHECKED".equals(job.getStatus())
                || !busy.compareAndSet(false, true)) return false;
        return prepareRun(job, false);
    }

    public boolean resume() {
        IpHistoryImportJob job = DatabaseManager.get().getLatestIpHistoryImportJob();
        if (!available() || job == null || !("PAUSED".equals(job.getStatus())
                || "FAILED".equals(job.getStatus()) || "CANCELLED".equals(job.getStatus()))
                || !busy.compareAndSet(false, true)) return false;
        return prepareRun(job, true);
    }

    private boolean prepareRun(IpHistoryImportJob job, boolean resume) {
        File snapshot = new File(job.getSnapshotPath());
        if (!snapshot.isFile()) {
            job.setStatus("FAILED");
            job.setLastError("確認済みスナップショットがありません。再度 check を実行してください。");
            job.setUpdatedAt(System.currentTimeMillis());
            DatabaseManager.get().saveIpHistoryImportJob(job);
            busy.set(false);
            return false;
        }
        pauseRequested.set(false);
        cancelRequested.set(false);
        job.setStatus("RUNNING");
        // Rescan the immutable checked snapshot on resume. Import markers make this
        // idempotent and ensure ERROR rows behind the old cursor are retried.
        job.setCursorRowId(Long.MIN_VALUE);
        job.setReadCount(0L);
        job.setInsertCount(0L);
        job.setSkipCount(0L);
        job.setErrorCount(0L);
        job.setUnresolvedCount(0L);
        job.setConflictCount(0L);
        if (!resume) {
            job.setStartedAt(System.currentTimeMillis());
        }
        job.setUpdatedAt(System.currentTimeMillis());
        job.setFinishedAt(0L);
        job.setLastError(null);
        if (!DatabaseManager.get().saveIpHistoryImportJob(job)) {
            busy.set(false);
            return false;
        }
        return submit(() -> runImport(job));
    }

    public boolean pause() {
        IpHistoryImportJob job = DatabaseManager.get().getLatestIpHistoryImportJob();
        if (job == null || !"RUNNING".equals(job.getStatus())) return false;
        pauseRequested.set(true);
        job.setStatus("PAUSE_REQUESTED");
        job.setUpdatedAt(System.currentTimeMillis());
        DatabaseManager.get().saveIpHistoryImportJob(job);
        return true;
    }

    public boolean cancel() {
        IpHistoryImportJob job = DatabaseManager.get().getLatestIpHistoryImportJob();
        if (job == null || !("RUNNING".equals(job.getStatus()) || "PAUSE_REQUESTED".equals(job.getStatus()))) {
            return false;
        }
        cancelRequested.set(true);
        job.setStatus("CANCEL_REQUESTED");
        job.setUpdatedAt(System.currentTimeMillis());
        DatabaseManager.get().saveIpHistoryImportJob(job);
        return true;
    }

    public IpHistoryImportJob status() {
        return DatabaseManager.get().getLatestIpHistoryImportJob();
    }

    public void shutdown() {
        if (busy.get()) {
            pauseRequested.set(true);
            IpHistoryImportJob job = status();
            if (job != null && ("RUNNING".equals(job.getStatus())
                    || "PAUSE_REQUESTED".equals(job.getStatus()))) {
                job.setStatus("PAUSED");
                job.setLastError("サーバー停止のため中断しました。resume で再開できます。");
                job.setUpdatedAt(System.currentTimeMillis());
                DatabaseManager.get().saveIpHistoryImportJob(job);
            }
        }
        ExecutorService active = worker;
        worker = null;
        if (active != null) active.shutdownNow();
    }

    private boolean available() {
        return IpHistoryManager.get().enabled() && Universal.get().getRuntimeRole().isAuthority();
    }

    private synchronized boolean submit(Runnable task) {
        if (worker == null || worker.isShutdown()) {
            worker = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "AdvancedBan-IPHistoryImport");
                thread.setDaemon(true);
                return thread;
            });
        }
        try {
            worker.execute(task);
            return true;
        } catch (RuntimeException exception) {
            busy.set(false);
            return false;
        }
    }

    private void checkSnapshot(Source source, IpHistoryImportJob job) {
        try {
            File parent = new File(job.getSnapshotPath()).getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) throw new IllegalStateException("snapshot directory creation failed");
            Class.forName("org.sqlite.JDBC");
            SQLiteConfig config = new SQLiteConfig();
            config.setReadOnly(true);
            try (Connection connection = config.createConnection("jdbc:sqlite:" + source.file.toAbsolutePath())) {
                ((SQLiteConnection) connection).getDatabase().backup("main", job.getSnapshotPath(), null);
            }
            long count;
            try (Connection connection = readOnly(job.getSnapshotPath())) {
                try (Statement statement = connection.createStatement();
                     ResultSet result = statement.executeQuery("PRAGMA integrity_check")) {
                    if (!result.next() || !"ok".equalsIgnoreCase(result.getString(1))) {
                        throw new IllegalStateException("SQLite integrity_check failed");
                    }
                }
                List<String> columns = new ArrayList<>();
                try (Statement statement = connection.createStatement();
                     ResultSet result = statement.executeQuery("PRAGMA table_info(user_logs)")) {
                    while (result.next()) columns.add(result.getString("name").toLowerCase(Locale.ROOT));
                }
                if (!columns.containsAll(REQUIRED_COLUMNS)) {
                    throw new IllegalStateException("user_logs schema missing columns: " + missing(columns));
                }
                try (Statement statement = connection.createStatement();
                     ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM user_logs")) {
                    if (!result.next()) throw new IllegalStateException("user_logs row count unavailable");
                    count = result.getLong(1);
                }
            }
            job.setStatus("CHECKED");
            job.setTotalRows(count);
            job.setCursorRowId(Long.MIN_VALUE);
            job.setUpdatedAt(System.currentTimeMillis());
            job.setLastError(null);
            if (!DatabaseManager.get().saveIpHistoryImportJob(job)) {
                throw new IllegalStateException("could not persist checked database state");
            }
            Universal.get().log("iplistener database checked: " + count + " rows, snapshot=" + job.getSnapshotPath());
        } catch (Exception exception) {
            job.setStatus("FAILED");
            job.setLastError(limit(exception.getMessage(), 1024));
            job.setUpdatedAt(System.currentTimeMillis());
            DatabaseManager.get().saveIpHistoryImportJob(job);
            Universal.get().log("iplistener database check failed: " + exception.getMessage());
            Universal.get().debugException(exception);
        } finally {
            busy.set(false);
        }
    }

    private void runImport(IpHistoryImportJob job) {
        try (Connection connection = readOnly(job.getSnapshotPath())) {
            int batchSize = Math.max(1, Math.min(10_000, Universal.get().getMethods().getInteger(
                    Universal.get().getMethods().getConfig(), "IPHistory.Import.BatchSize", 1000)));
            boolean done = false;
            while (!done) {
                if (cancelRequested.get()) {
                    finish(job, "CANCELLED", null);
                    return;
                }
                if (pauseRequested.get()) {
                    finish(job, "PAUSED", "安全なバッチ境界で停止しました。");
                    return;
                }
                List<LegacyRow> rows = readBatch(connection, job.getCursorRowId(), batchSize);
                if (rows.isEmpty()) {
                    done = true;
                    break;
                }
                for (LegacyRow row : rows) {
                    job.setReadCount(job.getReadCount() + 1L);
                    // The iplistener schema has no UUID column; every source row stays
                    // reference-only until a trusted login binds it later.
                    job.setUnresolvedCount(job.getUnresolvedCount() + 1L);
                    ImportOutcome outcome = importRow(job, row);
                    switch (outcome) {
                        case INSERTED: job.setInsertCount(job.getInsertCount() + 1L); break;
                        case SKIPPED: job.setSkipCount(job.getSkipCount() + 1L); break;
                        case ERROR: job.setErrorCount(job.getErrorCount() + 1L); break;
                        case UNRESOLVED: job.setInsertCount(job.getInsertCount() + 1L); break;
                        case CONFLICT: job.setConflictCount(job.getConflictCount() + 1L); break;
                        default: break;
                    }
                    job.setCursorRowId(row.rowId);
                }
                job.setUpdatedAt(System.currentTimeMillis());
                if (!DatabaseManager.get().saveIpHistoryImportJob(job)) {
                    finish(job, "FAILED", "進捗保存に失敗しました。resume で再開できます。");
                    return;
                }
            }
            finish(job, "COMPLETE", null);
        } catch (Exception exception) {
            finish(job, "FAILED", limit(exception.getMessage(), 1024));
            Universal.get().debugException(exception);
        } finally {
            busy.set(false);
        }
    }

    private ImportOutcome importRow(IpHistoryImportJob job, LegacyRow row) {
        String rowId = Long.toString(row.rowId);
        String fingerprint = fingerprint(row);
        DatabaseManager database = DatabaseManager.get();
        DatabaseManager.IpHistoryImportRecord previous = database.getIpHistoryImportRecord(job.getSourceId(), rowId);
        if (previous != null) {
            if (!fingerprint.equals(previous.getFingerprint())) {
                database.saveIpHistoryImportRecord(job.getSourceId(), rowId, previous.getFingerprint(),
                        "CONFLICT", "元DBの同一rowidの内容が以前の確認時から変化しました。上書きしていません。");
                return ImportOutcome.CONFLICT;
            }
            if ("IMPORTED".equals(previous.getStatus())) return ImportOutcome.SKIPPED;
            if ("SKIPPED".equals(previous.getStatus())) return ImportOutcome.SKIPPED;
            if ("CONFLICT".equals(previous.getStatus())) return ImportOutcome.CONFLICT;
            // ERROR rows are deliberately retried on resume.
        }
        String ip = IpHistoryManager.normalizeAddress(row.ip);
        long seen;
        try {
            if (row.name == null || row.name.trim().isEmpty()) throw new IllegalArgumentException("username is empty");
            if (ip == null) throw new IllegalArgumentException("invalid IP address");
            seen = parseLegacyTime(row.loginTime);
        } catch (Exception exception) {
            database.saveIpHistoryImportRecord(job.getSourceId(), rowId, fingerprint, "ERROR",
                    limit(exception.getMessage(), 1024));
            return ImportOutcome.ERROR;
        }
        String name = row.name.trim();
        String subject = "legacy:" + name.toLowerCase(Locale.ROOT);
        String oldMarker = sha256(job.getSourcePath() + "|" + row.rowId + "|" + row.name + "|" + ip + "|" + seen);
        IpHistoryEntry entry = new IpHistoryEntry(subject, null, limit(name, 64), ip, seen, seen, 1L,
                "legacy", "Legacy", limitOrNull(row.city, 128), limitOrNull(row.region, 128),
                limitOrNull(row.country, 128), limitOrNull(row.loc, 64), limitOrNull(row.org, 255),
                limitOrNull(row.postal, 32), limitOrNull(row.timezone, 64), limitOrNull(row.loginTime, 128));
        if (database.hasIpHistoryImport(oldMarker)) {
            if (!database.saveIpHistoryImportedObservation(job.getSourceId(), rowId, entry, row.loginTime)
                    || !database.saveIpHistoryImportRecord(job.getSourceId(), rowId, fingerprint, "SKIPPED",
                    "すでに旧インポート処理で登録済みです。")) return ImportOutcome.ERROR;
            return ImportOutcome.SKIPPED;
        }
        String marker = sha256(job.getSourceId() + "|" + row.rowId + "|" + fingerprint);
        boolean imported = database.importIpHistory(entry, marker);
        if (!imported && !database.hasIpHistoryImport(marker)) {
            database.saveIpHistoryImportRecord(job.getSourceId(), rowId, fingerprint, "ERROR",
                    "AdvancedBan DBへの保存に失敗しました。");
            return ImportOutcome.ERROR;
        }
        if (!database.saveIpHistoryImportedObservation(job.getSourceId(), rowId, entry, row.loginTime)
                || !database.saveIpHistoryImportRecord(job.getSourceId(), rowId, fingerprint, "IMPORTED", null)) {
            return ImportOutcome.ERROR;
        }
        return previous == null ? ImportOutcome.UNRESOLVED : ImportOutcome.INSERTED;
    }

    private void finish(IpHistoryImportJob job, String status, String error) {
        job.setStatus(status);
        job.setLastError(error);
        job.setUpdatedAt(System.currentTimeMillis());
        if ("COMPLETE".equals(status) || "CANCELLED".equals(status) || "FAILED".equals(status)) {
            job.setFinishedAt(job.getUpdatedAt());
        }
        DatabaseManager.get().saveIpHistoryImportJob(job);
    }

    private static List<LegacyRow> readBatch(Connection connection, long after, int limit) throws SQLException {
        List<LegacyRow> rows = new ArrayList<>(limit);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT rowid,username,login_time,ip_address,city,region,country,loc,org,postal,timezone "
                        + "FROM user_logs WHERE rowid>? ORDER BY rowid LIMIT ?")) {
            statement.setLong(1, after);
            statement.setInt(2, limit);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    rows.add(new LegacyRow(result.getLong("rowid"), result.getString("username"),
                            result.getString("login_time"), result.getString("ip_address"),
                            result.getString("city"), result.getString("region"), result.getString("country"),
                            result.getString("loc"), result.getString("org"), result.getString("postal"),
                            result.getString("timezone")));
                }
            }
        }
        return rows;
    }

    private Source resolveSource() throws Exception {
        File root = Universal.get().getMethods().getDataFolder().getCanonicalFile();
        MethodInterface methods = Universal.get().getMethods();
        String configured = methods.getString(methods.getConfig(), "IPHistory.LegacyDatabase", "import/iplistener.db");
        Path base = root.toPath();
        Path file = base.resolve(configured == null || configured.trim().isEmpty()
                ? "import/iplistener.db" : configured).normalize().toFile().getCanonicalFile().toPath();
        if (new File(configured == null ? "" : configured).isAbsolute() || !file.startsWith(base)) {
            throw new IllegalArgumentException("LegacyDatabase は AdvancedBan データフォルダ内の相対パスにしてください。");
        }
        if (!file.toFile().isFile()) throw new IllegalArgumentException("移行元DBがありません: " + file);
        return new Source(file);
    }

    private Path snapshotPath(Source source) throws Exception {
        MethodInterface methods = Universal.get().getMethods();
        String configured = methods.getString(methods.getConfig(), "IPHistory.Import.SnapshotDirectory", "import/snapshots");
        Path base = methods.getDataFolder().getCanonicalFile().toPath();
        Path directory = base.resolve(configured == null ? "import/snapshots" : configured)
                .normalize().toFile().getCanonicalFile().toPath();
        if (new File(configured == null ? "" : configured).isAbsolute() || !directory.startsWith(base)) {
            throw new IllegalArgumentException("SnapshotDirectory はAdvancedBanデータフォルダ内の相対パスにしてください。");
        }
        String sourceId = sha256("iplistener-source|" + source.file.toString());
        return directory.resolve(sourceId + "-" + System.currentTimeMillis() + ".db");
    }

    private static Connection readOnly(String path) throws SQLException {
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        return config.createConnection("jdbc:sqlite:" + path);
    }

    private static String missing(List<String> columns) {
        List<String> missing = new ArrayList<>(REQUIRED_COLUMNS);
        missing.removeAll(columns);
        return String.join(", ", missing);
    }

    private static String fingerprint(LegacyRow row) {
        String canonical = new Gson().toJson(Arrays.asList(row.rowId, row.name, row.loginTime, row.ip,
                row.city, row.region, row.country, row.loc, row.org, row.postal, row.timezone));
        return sha256(canonical);
    }

    private static long parseLegacyTime(String value) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException("login_time is empty");
        try { return ZonedDateTime.parse(value).toInstant().toEpochMilli(); }
        catch (RuntimeException ignored) {
            try { return Instant.parse(value).toEpochMilli(); }
            catch (RuntimeException ignoredAgain) {
                try { return LocalDateTime.parse(value).atZone(ZoneId.of("Asia/Tokyo")).toInstant().toEpochMilli(); }
                catch (RuntimeException invalid) { throw new IllegalArgumentException("invalid login_time: " + value); }
            }
        }
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte item : digest) result.append(String.format(Locale.ROOT, "%02x", item & 0xff));
            return result.toString();
        } catch (Exception exception) { throw new IllegalStateException("SHA-256 is unavailable", exception); }
    }

    private static String limit(String value, int maximum) {
        return value == null ? "unknown" : value.length() <= maximum ? value : value.substring(0, maximum);
    }

    private static String limitOrNull(String value, int maximum) {
        return value == null ? null : value.length() <= maximum ? value : value.substring(0, maximum);
    }

    private enum ImportOutcome { INSERTED, UNRESOLVED, SKIPPED, ERROR, CONFLICT }

    private static final class Source {
        private final Path file;
        private Source(Path file) { this.file = file; }
    }

    private static final class LegacyRow {
        private final long rowId;
        private final String name;
        private final String loginTime;
        private final String ip;
        private final String city;
        private final String region;
        private final String country;
        private final String loc;
        private final String org;
        private final String postal;
        private final String timezone;

        private LegacyRow(long rowId, String name, String loginTime, String ip, String city, String region,
                          String country, String loc, String org, String postal, String timezone) {
            this.rowId = rowId;
            this.name = name;
            this.loginTime = loginTime;
            this.ip = ip;
            this.city = city;
            this.region = region;
            this.country = country;
            this.loc = loc;
            this.org = org;
            this.postal = postal;
            this.timezone = timezone;
        }
    }
}
