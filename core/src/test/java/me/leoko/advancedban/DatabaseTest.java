package me.leoko.advancedban;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import me.leoko.advancedban.manager.CommandManager;
import me.leoko.advancedban.manager.DatabaseManager;
import me.leoko.advancedban.manager.IpHistoryEntry;
import me.leoko.advancedban.manager.IpHistoryManager;
import me.leoko.advancedban.manager.IpHistoryImportJob;
import me.leoko.advancedban.manager.LegacyIpHistoryImporter;
import me.leoko.advancedban.manager.PunishmentManager;
import me.leoko.advancedban.manager.TimeManager;
import me.leoko.advancedban.utils.Command;
import me.leoko.advancedban.utils.InterimData;
import me.leoko.advancedban.utils.Punishment;
import me.leoko.advancedban.utils.PunishmentType;
import me.leoko.advancedban.manager.UUIDManager;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Created by Leo on 07.08.2017.
 */

public class DatabaseTest {

    @TempDir
    public static File dataFolder;

    @BeforeAll
    public static void setupUniversal(){
        Universal.get().setup(new TestMethods(dataFolder));
    }

    @Test
    public void shouldAutomaticallyDetectDatabaseType(){
        assertFalse(DatabaseManager.get().isUseMySQL());
        assertTrue(DatabaseManager.get().isConnectionValid());
    }

    @Test
    public void ipHistoryUpsertsAndSearchesTransitiveChains() {
        DatabaseManager database = DatabaseManager.get();
        String[] names = {"ip-a", "ip-b", "ip-c", "ip-d"};
        String[] uuids = {"000000000000000000000000000000a1", "000000000000000000000000000000b2",
                "000000000000000000000000000000c3", "000000000000000000000000000000d4"};
        String[] ips = {"198.51.100.41", "198.51.100.42", "198.51.100.43"};
        for (int i = 0; i < names.length; i++) {
            UUIDManager.get().supplyKnownUUID(names[i], UUIDManager.get().fromString(uuids[i]));
        }
        try {
            long now = System.currentTimeMillis();
            assertTrue(database.recordIpHistory(ipEntry(uuids[0], names[0], ips[0], now)));
            assertTrue(database.recordIpHistory(ipEntry(uuids[1], names[1], ips[0], now)));
            assertTrue(database.recordIpHistory(ipEntry(uuids[1], names[1], ips[1], now)));
            assertTrue(database.recordIpHistory(ipEntry(uuids[2], names[2], ips[1], now)));
            assertTrue(database.recordIpHistory(ipEntry(uuids[2], names[2], ips[2], now)));
            assertTrue(database.recordIpHistory(ipEntry(uuids[3], names[3], ips[2], now)));
            assertTrue(database.recordIpHistory(ipEntry(uuids[0], names[0], ips[0], now + 1L)));

            List<IpHistoryEntry> repeated = database.getIpHistoryBySubject("uuid:" + uuids[0], 0L);
            assertEquals(2L, repeated.get(0).getLoginCount());

            IpHistoryManager.SearchResult result = IpHistoryManager.get().search(names[0]);
            assertNull(result.getError());
            assertFalse(result.isTruncated());
            assertEquals(4, result.getAccounts().size(), "A→B→C→D must be traversed transitively");
            assertEquals(4, result.getPath("uuid:" + uuids[3]).size());
        } finally {
            for (String uuid : uuids) {
                database.deleteIpHistoryBySubject("uuid:" + uuid);
            }
        }
    }

    @Test
    public void ipListGroupsAccountsAndPagesByMostRecentLogin() {
        DatabaseManager database = DatabaseManager.get();
        TestMethods methods = (TestMethods) Universal.get().getMethods();
        List<String> messages = methods.getSentMessages();
        String first = "000000000000000000000000000000f2";
        String second = "000000000000000000000000000000f3";
        String shared = "2001:db8::81";
        long now = System.currentTimeMillis();
        try {
            for (int i = 1; i <= 8; i++) {
                assertTrue(database.recordIpHistory(ipEntry(first, "One", "192.0.2." + i, now)));
            }
            assertTrue(database.recordIpHistory(ipEntry(first, "One", shared, now)));
            assertTrue(database.recordIpHistory(ipEntry(second, "List", shared, now + 1)));
            assertTrue(database.recordIpHistory(ipEntry(second, "List", shared, now + 2)));

            messages.clear();
            methods.setPermissions(false);
            assertTrue(CommandManager.get().executeNow("viewer", "ipgroup", new String[]{"list"}));
            assertEquals(1, messages.size());
            assertTrue(messages.get(0).contains("General.NoPerms"));

            methods.setPermissions(true);
            messages.clear();
            assertTrue(CommandManager.get().executeNow("operator", "ipgroup", new String[]{"list"}));
            assertTrue(messages.get(1).contains(shared));
            assertTrue(messages.get(1).contains("2アカウント"));
            assertEquals(7L, messages.stream().filter(line -> line.contains("192.0.2.")).count());
            assertTrue(messages.stream().anyMatch(line -> line.contains("/ipgroup list 2")));

            messages.clear();
            assertTrue(CommandManager.get().executeNow("operator", "ipgroup", new String[]{"LIST", "2"}));
            assertTrue(messages.get(1).contains("192.0.2.8"));
            assertFalse(messages.stream().anyMatch(line -> line.contains("/ipgroup list 3")));

            messages.clear();
            assertTrue(CommandManager.get().executeNow("operator", "ipgroup", new String[]{"player:List"}));
            assertTrue(messages.get(0).contains("起点=List"));

            for (String page : Arrays.asList("3", "536870913")) {
                messages.clear();
                assertTrue(CommandManager.get().executeNow("operator", "ipgroup", new String[]{"list", page}));
                assertTrue(messages.get(0).contains("範囲外"));
            }
        } finally {
            methods.setPermissions(true);
            database.deleteIpHistoryBySubject("uuid:" + first);
            database.deleteIpHistoryBySubject("uuid:" + second);
        }
    }

    @Test
    public void ipGroupDetailCommandsReadRecordedHistory() {
        String name = "DetailPlayer";
        String uuid = "000000000000000000000000000000f1";
        String ip = "192.0.2.81";
        UUIDManager.get().supplyKnownUUID(name, UUIDManager.get().fromString(uuid));
        DatabaseManager database = DatabaseManager.get();
        List<String> messages = ((TestMethods) Universal.get().getMethods()).getSentMessages();
        assertTrue(database.recordIpHistory(ipEntry(uuid, name, ip, System.currentTimeMillis())));
        try {
            messages.clear();
            assertTrue(CommandManager.get().executeNow("operator", "ipgroup", new String[]{"info", name}));
            assertTrue(messages.stream().anyMatch(message -> message.contains(ip)));
            messages.clear();
            assertTrue(CommandManager.get().executeNow("operator", "ipgroup", new String[]{"ip", ip, "1"}));
            assertTrue(messages.stream().anyMatch(message -> message.contains(name)));
            messages.clear();
            assertTrue(CommandManager.get().executeNow("operator", "ipgroup", new String[]{"ip", ip, "536870913"}));
            assertTrue(messages.stream().anyMatch(message -> message.contains("ページ範囲外")));
            assertFalse(messages.stream().anyMatch(message -> message.contains(name)));
            for (int i = 1; i <= 8; i++) {
                assertTrue(database.recordIpHistory(ipEntry(uuid, name, "192.0.2." + i, System.currentTimeMillis())));
            }
            messages.clear();
            assertTrue(CommandManager.get().executeNow("operator", "ipgroup", new String[]{"info", name, "2"}));
            assertEquals(1L, messages.stream().filter(message -> message.contains("192.0.2.")).count());
        } finally {
            database.deleteIpHistoryBySubject("uuid:" + uuid);
        }
    }

    @Test
    public void searchWithoutHistoryDoesNotProduceBanCandidates() {
        UUIDManager.get().supplyKnownUUID("empty-ip-user",
                UUIDManager.get().fromString("000000000000000000000000000000ee"));
        IpHistoryManager.SearchResult result = IpHistoryManager.get().search("empty-ip-user");
        assertNotNull(result.getError());
        assertTrue(result.getAccounts().isEmpty());
    }

    @Test
    public void legacyIpListenerImportIsReadOnlyAndIdempotent() throws Exception {
        File importDirectory = new File(dataFolder, "import");
        assertTrue(importDirectory.mkdirs() || importDirectory.isDirectory());
        File legacyFile = new File(importDirectory, "iplistener.db");
        Class.forName("org.sqlite.JDBC");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + legacyFile);
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE user_logs (username TEXT, login_time TEXT, ip_address TEXT,"
                    + " city TEXT, region TEXT, country TEXT, loc TEXT, org TEXT, postal TEXT, timezone TEXT)");
            statement.execute("INSERT INTO user_logs VALUES ('LegacyPlayer', '2026-01-02T03:04:05Z',"
                    + "'203.0.113.89', 'Tokyo', 'Tokyo', 'JP', '35.6,139.6', 'Example ISP', '100-0001', 'Asia/Tokyo')");
        }

        LegacyIpHistoryImporter importer = LegacyIpHistoryImporter.get();
        assertTrue(importer.check());
        IpHistoryImportJob checked = awaitImportStatus("CHECKED");
        assertEquals(1L, checked.getTotalRows());
        assertTrue(importer.start());
        IpHistoryImportJob first = awaitImportStatus("COMPLETE");
        try {
            assertEquals(1L, first.getInsertCount());
            assertEquals(1L, first.getUnresolvedCount());
            assertTrue(legacyFile.length() > 0L, "the source database must remain intact");
            List<IpHistoryEntry> imported = DatabaseManager.get()
                    .getIpHistoryBySubject("legacy:legacyplayer", 0L);
            assertEquals(1, imported.size());
            assertEquals("203.0.113.89", imported.get(0).getIpAddress());
            assertEquals("Legacy", imported.get(0).getSource());
            assertEquals("Tokyo", imported.get(0).getCity());
            List<IpHistoryEntry> importedRows = DatabaseManager.get()
                    .getImportedIpHistoryByName("LegacyPlayer", 0, 10);
            assertEquals(1, importedRows.size());
            assertEquals("2026-01-02T03:04:05Z", importedRows.get(0).getSourceTime(),
                    "the original iplistener timestamp representation must be retained");

            assertTrue(importer.check());
            awaitImportStatus("CHECKED");
            assertTrue(importer.start());
            IpHistoryImportJob second = awaitImportStatus("COMPLETE");
            assertEquals(1L, second.getSkipCount(), "repeat import must be idempotent");
        } finally {
            DatabaseManager.get().deleteIpHistoryBySubject("legacy:legacyplayer");
        }
    }

    private static IpHistoryImportJob awaitImportStatus(String expected) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        IpHistoryImportJob job;
        do {
            job = LegacyIpHistoryImporter.get().status();
            if (job != null && expected.equals(job.getStatus())) return job;
            Thread.sleep(20L);
        } while (System.nanoTime() < deadline);
        assertNotNull(job, "import job should be persisted");
        assertEquals(expected, job.getStatus(), "import should reach requested terminal status");
        return job;
    }

    private static IpHistoryEntry ipEntry(String uuid, String name, String ip, long time) {
        return new IpHistoryEntry("uuid:" + uuid, uuid, name, ip, time, time, 1L,
                "test", "Paper", null, null, null, null, null, null, null);
    }

    @Test
    public void shutdownIsSafeWhenDataSourceSetupFailed() {
        assertDoesNotThrow(() -> new DatabaseManager().shutdown());
    }

    @Test
    public void legacyIpBanColumnsAreExpandedForIpv6Addresses() throws Exception {
        DatabaseManager manager = DatabaseManager.get();
        Field dataSourceField = DatabaseManager.class.getDeclaredField("dataSource");
        dataSourceField.setAccessible(true);
        com.zaxxer.hikari.HikariDataSource dataSource =
                (com.zaxxer.hikari.HikariDataSource) dataSourceField.get(manager);

        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE Punishments ALTER COLUMN uuid SET DATA TYPE VARCHAR(35)");
            statement.execute("ALTER TABLE PunishmentHistory ALTER COLUMN uuid SET DATA TYPE VARCHAR(35)");
        }

        Method migration = DatabaseManager.class.getDeclaredMethod("ensureIpAddressColumnCapacity");
        migration.setAccessible(true);
        migration.invoke(manager);

        try (Connection connection = dataSource.getConnection()) {
            assertEquals(45, columnSize(connection, "PUNISHMENTS", "UUID"));
            assertEquals(45, columnSize(connection, "PUNISHMENTHISTORY", "UUID"));
        }
    }

    private static int columnSize(Connection connection, String table, String column) throws Exception {
        try (ResultSet columns = connection.getMetaData().getColumns(
                connection.getCatalog(), null, table, column)) {
            assertTrue(columns.next(), "expected schema column " + table + "." + column);
            return columns.getInt("COLUMN_SIZE");
        }
    }

    @Test
    public void punishmentWritesAreTransactionalAndReportSetupFailure() {
        Punishment punishment = new Punishment("database-user", "database-user", "reason", "JUnit5",
                PunishmentType.BAN, TimeManager.getTime(), -1, null, -1);
        assertTrue(punishment.createChecked(true));
        assertTrue(punishment.getId() >= 0);

        assertNull(new DatabaseManager().createPunishment(false,
                "failed-user", "failed-user", "reason", "JUnit5", "BAN",
                TimeManager.getTime(), -1L, null));
    }

    @Test
    public void floodgateUuidStillMatchesLegacyOfflineNamePunishments() {
        String legacyNameUuid = ".legacybed";
        Punishment legacyPunishment = new Punishment(".LegacyBed", legacyNameUuid,
                "legacy record", "JUnit5", PunishmentType.BAN, TimeManager.getTime(), -1,
                null, -1);
        assertTrue(legacyPunishment.createChecked(true));

        InterimData loaded = PunishmentManager.get().load(".LegacyBed",
                "0000000000000000000901fa02c95a2e", "203.0.113.51");

        assertNotNull(loaded);
        assertNotNull(loaded.getBan(), "old name-keyed ban must survive Floodgate UUID resolution");
        assertEquals(legacyNameUuid, loaded.getBan().getUuid());
    }

    @Test
    public void commandMuteDoesNotDuplicateAnActiveLegacyNamePunishment() {
        String name = ".LegacyMuted";
        String targetUuid = "00000000000000000000000000000902";
        String legacyNameKey = name.toLowerCase(java.util.Locale.ROOT);
        Punishment legacyMute = new Punishment(name, legacyNameKey, "legacy mute", "JUnit5",
                PunishmentType.MUTE, TimeManager.getTime(), -1, null, -1);
        assertTrue(legacyMute.createChecked(true));

        DatabaseManager.PunishmentCreationResult result = Punishment.createCommandChecked(
                name, targetUuid, "duplicate attempt", "JUnit5", PunishmentType.MUTE,
                -1L, null, true);

        assertEquals(DatabaseManager.PunishmentCreationResult.Status.ALREADY_ACTIVE, result.getStatus());
        List<Punishment> accountMutes = PunishmentManager.get().getAccountPunishments(
                targetUuid, name, PunishmentType.MUTE, true);
        assertEquals(1, accountMutes.size(), "the legacy mute must remain the only active account mute");
        assertEquals(legacyNameKey, accountMutes.get(0).getUuid());
        assertTrue(PunishmentManager.get().getPunishments(targetUuid, PunishmentType.MUTE, true).isEmpty(),
                "a duplicate UUID-keyed mute must not be persisted");
    }

    @Test
    public void failedUpdatesDoNotMutatePunishmentOrCache() throws Exception {
        DatabaseManager manager = DatabaseManager.get();
        Field dataSource = DatabaseManager.class.getDeclaredField("dataSource");
        dataSource.setAccessible(true);
        Object activeDataSource = dataSource.get(manager);

        Punishment punishment = new Punishment("checked-user", "checked-user", "original", "JUnit5",
                PunishmentType.BAN, TimeManager.getTime(), -1, null, 99);
        me.leoko.advancedban.manager.PunishmentManager.get().getLoadedPunishments(false).add(punishment);
        try {
            dataSource.set(manager, null);
            assertFalse(punishment.updateReasonChecked("changed"));
            assertEquals("original", punishment.getReason());
            assertFalse(punishment.deleteChecked("JUnit5", false, true));
            assertTrue(me.leoko.advancedban.manager.PunishmentManager.get()
                    .getLoadedPunishments(false).contains(punishment));
        } finally {
            dataSource.set(manager, activeDataSource);
            me.leoko.advancedban.manager.PunishmentManager.get().getLoadedPunishments(false).remove(punishment);
        }
    }

    @Test
    public void missingDatabaseRowsAreNotReportedAsUpdated() {
        Punishment punishment = new Punishment("missing-row", "missing-row", "original", "JUnit5",
                PunishmentType.BAN, TimeManager.getTime(), -1, null, Integer.MAX_VALUE);

        assertFalse(punishment.updateReasonChecked("changed"));
        assertEquals("original", punishment.getReason());
        assertFalse(punishment.deleteChecked("JUnit5", false, true));
    }

    @Test
    public void failedExpiryDeleteKeepsCachedPunishmentConsistent() throws Exception {
        DatabaseManager manager = DatabaseManager.get();
        Field dataSource = DatabaseManager.class.getDeclaredField("dataSource");
        dataSource.setAccessible(true);
        Object activeDataSource = dataSource.get(manager);

        String uuid = "expired-delete-failure";
        Punishment punishment = new Punishment("expired-user", uuid, "reason", "JUnit5",
                PunishmentType.TEMP_BAN, TimeManager.getTime() - 2_000L,
                TimeManager.getTime() - 1_000L, null, 100);
        new InterimData(uuid, "expired-user", null,
                Collections.singleton(punishment), Collections.emptySet()).accept();
        try {
            dataSource.set(manager, null);
            assertTrue(PunishmentManager.get().getPunishments(uuid, PunishmentType.BAN, true).isEmpty());
            assertNull(PunishmentManager.get().getPunishment(100));
            assertTrue(PunishmentManager.get().getLoadedPunishments(false).contains(punishment),
                    "cache must remain so database cleanup can be retried");
        } finally {
            dataSource.set(manager, activeDataSource);
            PunishmentManager.get().getLoadedPunishments(false).remove(punishment);
            PunishmentManager.get().discard("expired-user");
        }
    }

    @Test
    public void removalClearsEveryCachedCopyOfTheSameDatabaseRow() {
        Punishment first = new Punishment("duplicate-user", "duplicate-user", "first", "JUnit5",
                PunishmentType.MUTE, TimeManager.getTime(), -1, null, 101);
        Punishment second = new Punishment("duplicate-user", "duplicate-user", "second", "JUnit5",
                PunishmentType.MUTE, TimeManager.getTime(), -1, null, 101);
        PunishmentManager.get().getLoadedPunishments(false).add(first);
        PunishmentManager.get().getLoadedPunishments(false).add(second);

        PunishmentManager.get().removeLoadedPunishment(101);

        assertFalse(PunishmentManager.get().getLoadedPunishments(false).contains(first));
        assertFalse(PunishmentManager.get().getLoadedPunishments(false).contains(second));
        assertDoesNotThrow(() -> PunishmentManager.get().discard(null));
    }

    @Test
    public void massDeleteRollsBackWhenAnyPunishmentIsMissing() {
        Punishment punishment = new Punishment("rollback-user", "rollback-user", "reason", "JUnit5",
                PunishmentType.WARNING, TimeManager.getTime(), -1, null, -1);
        assertTrue(punishment.createChecked(true));

        assertFalse(DatabaseManager.get().deletePunishmentsAtomically(
                Arrays.asList(punishment.getId(), Integer.MAX_VALUE)));
        assertTrue(PunishmentManager.get().getPunishment(punishment.getId()) != null,
                "the first delete must be rolled back");

        assertTrue(punishment.deleteChecked(null, false, true));
    }

    @Test
    public void massDeleteCommitsAllPunishmentsTogether() {
        String target = "mass-clear-user";
        Punishment first = new Punishment(target, target, "first", "JUnit5",
                PunishmentType.WARNING, TimeManager.getTime(), -1, null, -1);
        Punishment second = new Punishment(target, target, "second", "JUnit5",
                PunishmentType.WARNING, TimeManager.getTime(), -1, null, -1);
        assertTrue(first.createChecked(true));
        assertTrue(second.createChecked(true));

        List<Punishment> warnings = PunishmentManager.get().getWarns(target);
        assertEquals(2, warnings.size());
        assertTrue(Punishment.deleteAllChecked(warnings, "JUnit5", true, true));
        assertTrue(PunishmentManager.get().getWarns(target).isEmpty());
    }

    @Test
    public void concurrentCommandsCreateOnlyOneActiveBan() throws Exception {
        String target = "race-ban-user";
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> executeBan(start, target));
            Future<?> second = executor.submit(() -> executeBan(start, target));
            start.countDown();
            first.get();
            second.get();

            List<Punishment> active = PunishmentManager.get().getPunishments(target, PunishmentType.BAN, true);
            assertEquals(1, active.size());
            assertTrue(active.get(0).deleteChecked(null, false, true));
        } finally {
            executor.shutdownNow();
        }
    }

    private static void executeBan(CountDownLatch start, String target) {
        try {
            start.await();
            Command.BAN.execute("JUnit5", new String[]{"-s", target, "reason"});
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    @AfterAll
    public static void shutdownUniversal(){
        Universal.get().shutdown();
    }
}
