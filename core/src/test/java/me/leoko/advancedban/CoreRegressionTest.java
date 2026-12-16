package me.leoko.advancedban;

import me.leoko.advancedban.manager.MessageManager;
import me.leoko.advancedban.manager.CommandManager;
import me.leoko.advancedban.manager.PunishmentManager;
import me.leoko.advancedban.manager.TimeManager;
import me.leoko.advancedban.manager.UUIDManager;
import me.leoko.advancedban.utils.Command;
import me.leoko.advancedban.utils.Punishment;
import me.leoko.advancedban.utils.PunishmentType;
import me.leoko.advancedban.utils.commands.PunishmentProcessor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CoreRegressionTest {
    @TempDir
    static File dataFolder;

    private static TestMethods methods;

    @BeforeAll
    static void setupUniversal() {
        methods = new TestMethods(dataFolder);
        Universal.get().setup(methods);
        methods.setStringList("Ban.Layout", java.util.Collections.singletonList("Test ban"));
        methods.setStringList("Ipban.Layout", java.util.Collections.singletonList("Test IP ban"));
    }

    @Test
    @Order(1)
    void shouldTreatMessageParametersAsLiteralText() {
        methods.setMessage("Regression.Literal", "Reason: %REASON%");

        for (String reason : Arrays.asList("$1", "$", "\\")) {
            assertEquals("Reason: " + reason,
                    assertDoesNotThrow(() -> MessageManager.getMessage("Regression.Literal", "REASON", reason)));
        }
    }

    @Test
    @Order(2)
    void shouldRequireASeparateTemporaryPunishmentDurationArgument() {
        assertFalse(Command.TEMP_BAN.validateArguments(new String[]{"foo1d"}));
        assertFalse(Command.TEMP_BAN.validateArguments(new String[]{"foo", "999999999999999999999999d"}));
    }

    @Test
    @Order(3)
    void shouldKeepAllExistingTemporaryPunishmentDurationFormats() {
        for (String duration : Arrays.asList("1w", "2d", "3h", "4m", "5s", "6mo", "#layout")) {
            assertTrue(Command.TEMP_BAN.validateArguments(new String[]{"foo", duration}));
            assertTrue(Command.TEMP_BAN.validateArguments(new String[]{"-s", "foo", duration, "reason"}));
        }
    }

    @Test
    @Order(3)
    void shouldRejectAStandaloneSilentFlagForPermanentPunishments() {
        for (Command command : Arrays.asList(Command.BAN, Command.IP_BAN, Command.MUTE,
                Command.WARN, Command.NOTE, Command.KICK)) {
            assertFalse(command.validateArguments(new String[]{"-s"}));
            assertTrue(command.validateArguments(new String[]{"target"}));
            assertTrue(command.validateArguments(new String[]{"-s", "target"}));
        }
    }

    @Test
    @Order(4)
    void shouldReturnNullForInvalidUuidStrings() {
        UUIDManager manager = UUIDManager.get();

        assertNull(assertDoesNotThrow(() -> manager.fromString(null)));
        assertNull(assertDoesNotThrow(() -> manager.fromString("not-a-uuid")));
        assertNull(assertDoesNotThrow(() -> manager.fromString("zzzzzzzz-zzzz-zzzz-zzzz-zzzzzzzzzzzz")));
        assertEquals("123e4567-e89b-12d3-a456-426614174000",
                manager.fromString("123e4567e89b12d3a456426614174000").toString());
    }

    @Test
    @Order(4)
    void shouldUseAndPersistVerifiedFloodgateLoginUuid() {
        UUID bedrockUuid = UUID.fromString("00000000-0000-0000-0009-01fa02c95a2e");
        methods.setFloodgateUuid(bedrockUuid);

        String result = Universal.get().callConnection(".BedrockPlayer", "192.0.2.12", bedrockUuid);

        assertFalse("[AdvancedBan] Failed to fetch your UUID".equals(result));
        assertEquals(bedrockUuid.toString().replace("-", ""),
                UUIDManager.get().getUUID(".BEDROCKPLAYER"));

        UUIDManager restartedCache = new UUIDManager();
        restartedCache.setup();
        assertEquals(bedrockUuid.toString().replace("-", ""),
                restartedCache.getUUID(".bedrockplayer"));
        methods.setFloodgateUuid(null);
    }

    @Test
    @Order(5)
    void shouldCalculateLargeTimeDiffUsingLongArithmetic() {
        methods.setInteger("TimeDiff", 1000);
        long before = System.currentTimeMillis() + 1000L * 60L * 60L * 1000L;
        long actual = TimeManager.getTime();
        long after = System.currentTimeMillis() + 1000L * 60L * 60L * 1000L;

        assertTrue(actual >= before && actual <= after);
        methods.setInteger("TimeDiff", 0);
    }

    @Test
    @Order(6)
    void shouldRemoveExpiredListEntriesWithoutConcurrentModification() {
        long now = TimeManager.getTime();
        new Punishment("expired-list", "expired-list", "reason", "JUnit5",
                PunishmentType.TEMP_BAN, now - 2_000, now - 1_000, null, -1).create(true);

        methods.getSentMessages().clear();
        assertTrue(CommandManager.get().executeNow("UnitTest", "banlist", new String[0]));
        assertTrue(methods.getSentMessages().stream().anyMatch(message -> message.contains("Banlist.NoEntries")));
        assertFalse(PunishmentManager.get().isBanned("expired-list"));
    }

    @Test
    @Order(7)
    void shouldHandleOversizedPageAndPunishmentIdsAsUsageErrors() {
        new Punishment("active-list", "active-list", "reason", "JUnit5",
                PunishmentType.BAN, TimeManager.getTime(), -1, null, -1).create(true);
        String oversized = "999999999999999999999999";

        assertDoesNotThrow(() -> Command.BAN_LIST.execute("UnitTest", new String[]{oversized}));
        assertDoesNotThrow(() -> Command.UN_PUNISH.execute("UnitTest", new String[]{oversized}));
        assertDoesNotThrow(() -> Command.CHANGE_REASON.execute("UnitTest", new String[]{oversized, "reason"}));
        assertTrue(methods.getSentMessages().stream().anyMatch(message -> message.contains("Banlist.Usage")));
        assertTrue(methods.getSentMessages().stream().anyMatch(message -> message.contains("UnPunish.Usage")));
        assertTrue(methods.getSentMessages().stream().anyMatch(message -> message.contains("ChangeReason.Usage")));
    }

    @Test
    @Order(8)
    void shouldTreatWarnActionReasonsAsLiteralText() {
        methods.getExecutedCommands().clear();
        for (String reason : Arrays.asList("$1", "$", "\\")) {
            assertDoesNotThrow(() -> new Punishment("warn-literal-" + reason.length(),
                    "warn-literal-" + reason, reason, "JUnit5", PunishmentType.WARNING,
                    TimeManager.getTime(), -1, null, -1).create(true));
            assertTrue(methods.getExecutedCommands().contains("broadcast " + reason));
        }
    }

    @Test
    @Order(9)
    void shouldAllowWeaklyConsistentIterationOfSharedCaches() {
        Set<Punishment> punishments = PunishmentManager.get().getLoadedPunishments(false);
        Punishment one = cachedPunishment("concurrent-one");
        Punishment two = cachedPunishment("concurrent-two");
        Punishment three = cachedPunishment("concurrent-three");
        punishments.add(one);
        punishments.add(two);
        punishments.add(three);
        Iterator<Punishment> punishmentIterator = punishments.iterator();
        assertTrue(punishmentIterator.hasNext());
        punishmentIterator.next();
        punishments.add(cachedPunishment("concurrent-four"));
        assertDoesNotThrow(() -> punishmentIterator.forEachRemaining(ignored -> { }));

        Map<String, String> ips = Universal.get().getIps();
        ips.put("one", "127.0.0.1");
        ips.put("two", "127.0.0.2");
        ips.put("three", "127.0.0.3");
        Iterator<Map.Entry<String, String>> ipIterator = ips.entrySet().iterator();
        assertTrue(ipIterator.hasNext());
        ipIterator.next();
        ips.put("four", "127.0.0.4");
        assertDoesNotThrow(() -> ipIterator.forEachRemaining(ignored -> { }));
    }

    @Test
    @Order(10)
    void shouldHonorConfiguredExemptPlayersWhileTheyAreOnline() throws Exception {
        methods.setOnline(true);
        methods.setPermissions(false);
        methods.setStringList("ExemptPlayers", Arrays.asList("ProtectedPlayer"));

        Method processExempt = PunishmentProcessor.class.getDeclaredMethod("processExempt",
                String.class, String.class, Object.class, PunishmentType.class);
        processExempt.setAccessible(true);
        boolean exempt = (boolean) processExempt.invoke(null,
                "ProtectedPlayer", "protectedplayer", "operator", PunishmentType.BAN);

        methods.setOnline(false);
        methods.setPermissions(true);
        assertTrue(exempt);
    }

    @Test
    @Order(11)
    void shouldEnforceNameKeyedTempmuteOnPaperUntilItExpires() {
        String name = "TempMutedPlayer";
        String playerUuid = UUID.randomUUID().toString();
        PunishmentManager manager = PunishmentManager.get();
        String target = "tempmutedplayer";
        try {
            String[] arguments = {name, "5m", "test"};
            assertTrue(Command.TEMP_MUTE.validateArguments(arguments));
            Command.TEMP_MUTE.execute("operator", arguments);

            Punishment persisted = manager.getMute(target);
            assertNotNull(persisted);
            manager.load(name, target, "192.0.2.14").accept();
            Punishment active = manager.getRuntimeMute(playerUuid, name);
            assertNotNull(active);
            assertEquals(PunishmentType.TEMP_MUTE, active.getType());
            assertEquals(persisted.getId(), active.getId());
            assertNull(manager.getRuntimeMute(playerUuid, "SomeoneElse"));

            methods.setInteger("TimeDiff", 1);
            assertNull(manager.getRuntimeMute(playerUuid, name));
        } finally {
            methods.setInteger("TimeDiff", 0);
            manager.invalidate(name, target, "192.0.2.14");
        }
    }

    private static Punishment cachedPunishment(String target) {
        return new Punishment(target, target, "reason", "JUnit5", PunishmentType.MUTE,
                TimeManager.getTime(), -1, null, -1);
    }

    @Test
    @Order(12)
    void legacyFloodgatePunishmentsAreEnforcedReportedAndRevokedUsingTheSameAccount() {
        String name = ".LegacyBedrock";
        String legacyKey = ".legacybedrock";
        String ip = "192.0.2.31";
        UUID bedrockId = UUID.fromString("00000000-0000-0000-0009-01fa02c95a2f");
        String uuidKey = bedrockId.toString().replace("-", "");
        long now = TimeManager.getTime();
        PunishmentManager manager = PunishmentManager.get();
        methods.setFloodgateUuid(bedrockId);
        methods.setMessage("Check.MuteReason", "Mute reason: %REASON%");
        methods.setMessage("Check.BanReason", "Ban reason: %REASON%");
        methods.setStringList("History.Entry", java.util.Collections.singletonList("History: %REASON%"));
        methods.setCheckCountry("test");
        try {
            Punishment mute = new Punishment(name, legacyKey, "old mute", "operator",
                    PunishmentType.TEMP_MUTE, now, now + 300_000L, null, -1);
            assertTrue(mute.createChecked(true));
            assertNull(Universal.get().callConnection(name, ip, bedrockId));
            assertEquals(mute.getId(), manager.getActivePunishment(uuidKey, name, PunishmentType.MUTE).getId());
            assertEquals(mute.getId(), manager.getRuntimeMute(bedrockId.toString(), name).getId());
            assertNull(manager.getActivePunishment("legacybedrock", "LegacyBedrock", PunishmentType.MUTE));
            assertTrue(CommandManager.get().executeNow("operator", "check", new String[]{name}));
            assertTrue(methods.getSentMessages().contains("Mute reason: old mute"));

            assertTrue(new Punishment(name, uuidKey, "new mute", "operator", PunishmentType.MUTE,
                    now, -1L, null, -1).createChecked(true));
            assertTrue(CommandManager.get().executeNow("operator", "unmute", new String[]{name}));
            assertNull(manager.getActivePunishment(uuidKey, name, PunishmentType.MUTE));
            assertNull(manager.getRuntimeMute(bedrockId.toString(), name));

            Punishment ban = new Punishment(name, legacyKey, "old ban", "operator", PunishmentType.BAN,
                    now, -1L, null, -1);
            assertTrue(ban.createChecked(true));
            assertEquals("Test ban", Universal.get().callConnection(name, ip, bedrockId));
            assertNull(Universal.get().callConnection("LegacyBedrock", ip, UUID.randomUUID()));
            assertTrue(CommandManager.get().executeNow("operator", "check", new String[]{name}));
            assertTrue(methods.getSentMessages().contains("Ban reason: old ban"));
            assertTrue(CommandManager.get().executeNow("operator", "unban", new String[]{name}));
            assertNull(Universal.get().callConnection(name, ip, bedrockId));
            assertEquals(3, manager.getAccountPunishments(uuidKey, name, null, false).size());
            assertTrue(CommandManager.get().executeNow("operator", "history", new String[]{name}));
            assertTrue(methods.getSentMessages().containsAll(Arrays.asList("History: old mute", "History: old ban",
                    "History: new mute")));
        } finally {
            manager.invalidate(name, uuidKey, ip);
            methods.setFloodgateUuid(null);
            methods.setCheckCountry(null);
        }
    }

    @Test
    @Order(13)
    void IPv6BanCanBeRevokedWithTheCompressedAddress() {
        String expanded = "2001:db8:0:0:0:0:3:1";
        String compressed = "2001:db8::3:1";
        assertTrue(CommandManager.get().executeNow("operator", "ipban", new String[]{compressed, "test"}));
        assertNotNull(PunishmentManager.get().getBan(expanded));
        assertEquals("Test IP ban", Universal.get().callConnection("IPv6Audit", expanded));
        assertTrue(CommandManager.get().executeNow("operator", "unban", new String[]{compressed}));
        assertNull(PunishmentManager.get().getBan(expanded));
        assertNull(Universal.get().callConnection("IPv6Audit", expanded));
    }

    @Test
    @Order(14)
    void emptyBanLayoutStillRejectsLoginWithAFallbackMessage() {
        String target = "empty-layout-ban";
        methods.setStringList("Ban.Layout", java.util.Collections.emptyList());
        Punishment ban = new Punishment(target, target, "empty layout regression", "operator",
                PunishmentType.BAN, TimeManager.getTime(), -1L, null, -1);
        assertTrue(ban.createChecked(true));

        assertEquals("§cYou are banned.", Universal.get().callConnection(target, "192.0.2.44"));
        assertTrue(PunishmentManager.get().isBanned(target), "empty presentation must not bypass the ban");
        assertTrue(ban.deleteChecked(null, false, true));
    }

    @Test
    void invalidIpGroupArgumentsShowUsage() {
        for (String command : Arrays.asList("ipgroup", "ipgroupban")) {
            methods.getSentMessages().clear();
            assertTrue(CommandManager.get().executeNow("operator", command, new String[0]));
            assertTrue(methods.getSentMessages().stream().anyMatch(message -> message.contains("/" + command + " ")));
        }
    }

    @AfterAll
    static void shutdownUniversal() {
        Universal.get().shutdown();
    }
}
