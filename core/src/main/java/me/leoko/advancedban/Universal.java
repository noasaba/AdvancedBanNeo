package me.leoko.advancedban;

import com.google.gson.Gson;
import me.leoko.advancedban.manager.*;
import me.leoko.advancedban.runtime.RuntimeRole;
import me.leoko.advancedban.utils.Command;
import me.leoko.advancedban.utils.PermissionManifest;
import me.leoko.advancedban.utils.InterimData;
import me.leoko.advancedban.utils.Punishment;
import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;


/**
 * This is the server independent entry point of the plugin.
 */
public class Universal {

    public static final int HTTP_TIMEOUT_MILLIS = 5_000;
    private static final List<String> DIRECT_MESSAGE_COMMANDS =
            Arrays.asList("tell", "msg", "message", "m", "t", "reply", "r", "w", "whisper", "pm");
    private static final List<String> BUILT_IN_PUBLIC_SPEECH_COMMANDS =
            Arrays.asList("me", "say", "teammsg", "tm", "tellraw");

    private static Universal instance = null;

    public static void setRedis(boolean redis) {
        Universal.redis = redis;
    }

    private final Map<String, String> ips = new ConcurrentHashMap<>();
    private MethodInterface mi;
    private LogManager logManager;
    private volatile RuntimeRole runtimeRole = RuntimeRole.STANDALONE_AUTHORITY;

    private static boolean redis = false;


    private final Gson gson = new Gson();





    /**
     * Get universal.
     *
     * @return the universal instance
     */
    public static Universal get() {
        return instance == null ? instance = new Universal() : instance;
    }

    /**
     * Initially sets up the plugin.
     *
     * @param mi the mi
     */
    public void setup(MethodInterface mi) {
        this.mi = mi;
        mi.loadFiles();
        runtimeRole = mi.getRuntimeRole();
        logManager = new LogManager();
        UpdateManager.get().setup();
        UUIDManager.get().setup();

        if (runtimeRole.isAuthority()) {
            try {
                DatabaseManager.get().setup(mi.getBoolean(mi.getConfig(), "UseMySQL", false));
                verifyAuthorityStorage(runtimeRole, DatabaseManager.get().isConnectionValid());
            } catch (Exception ex) {
                log("Failed enabling database-manager...");
                debugException(ex);
                if (runtimeRole == RuntimeRole.COORDINATOR_AUTHORITY) {
                    throw new IllegalStateException(
                            "Velocity Authority cannot start without punishment storage", ex);
                }
            }
        }

        mi.setupMetrics();
        if (runtimeRole.isAuthority()) {
            PunishmentManager.get().setup();
            IpHistoryManager.get().setup();
        }

        for (Command command : Command.values()) {
            for (String commandName : command.getNames()) {
                mi.setCommandExecutor(commandName, command.getPermission(), command.getTabCompleter());
            }
        }
        mi.registerPermissions(PermissionManifest.getPermissions());

        String upt = "You have the newest version";
        String response = getFromURL("https://api.spigotmc.org/legacy/update.php?resource=8695");
        if (response == null) {
            upt = "Failed to check for updates :(";
        } else if ((!mi.getVersion().startsWith(response))) {
            upt = "There is a new version available! [" + response + "]";
        }

        if (mi.getBoolean(mi.getConfig(), "DetailedEnableMessage", true)) {
            mi.log("\n \n&8[]=====[&7Enabling AdvancedBan&8]=====[]&r"
                    + "\n&8| &cInformation:&r"
                    + "\n&8|   &cName: &7AdvancedBan&r"
                    + "\n&8|   &cDeveloper: &7Leoko&r"
                    + "\n&8|   &cVersion: &7" + mi.getVersion() + "&r"
                    + "\n&8|   &cRole: &7" + runtimeRole + "&r"
                    + "\n&8|   &cStorage: &7" + storageDescription() + "&r"
                    + "\n&8| &cSupport:&r"
                    + "\n&8|   &cGithub: &7https://github.com/DevLeoko/AdvancedBan/issues &r"
                    + "\n&8|   &cDiscord: &7https://discord.gg/ycDG6rS &r"
                    + "\n&8| &cTwitter: &7@LeokoGar&r"
                    + "\n&8| &cUpdate:&r"
                    + "\n&8|   &7" + upt  + "&r"
                    + "\n&8[]================================[]&r\n ");
        } else {
            mi.log("&cEnabling AdvancedBan on Version &7&r" + mi.getVersion());
            mi.log("&cCoded by &7Leoko &8| &7Twitter: @LeokoGar&r");
        }
    }

    /**
     * Shutdown.
     */
    public void shutdown() {
        IpHistoryManager.get().shutdown();
        if (runtimeRole.isAuthority()) {
            DatabaseManager.get().shutdown();
        }

        if (mi.getBoolean(mi.getConfig(), "DetailedDisableMessage", true)) {
            mi.log("\n \n&8[]=====[&7Disabling AdvancedBan&8]=====[]"
                    + "\n&8| &cInformation:"
                    + "\n&8|   &cName: &7AdvancedBan"
                    + "\n&8|   &cDeveloper: &7Leoko"
                    + "\n&8|   &cVersion: &7" + getMethods().getVersion()
                    + "\n&8|   &cRole: &7" + runtimeRole
                    + "\n&8|   &cStorage: &7" + storageDescription()
                    + "\n&8| &cSupport:"
                    + "\n&8|   &cGithub: &7https://github.com/DevLeoko/AdvancedBan/issues"
                    + "\n&8|   &cDiscord: &7https://discord.gg/ycDG6rS"
                    + "\n&8| &cTwitter: &7@LeokoGar"
                    + "\n&8[]================================[]&r\n ");
        } else {
            mi.log("&cDisabling AdvancedBan on Version &7" + getMethods().getVersion());
            mi.log("&cCoded by Leoko &8| &7Twitter: @LeokoGar");
        }
    }

    /**
     * Gets methods.
     *
     * @return the methods
     */
    public MethodInterface getMethods() {
        return mi;
    }

    public RuntimeRole getRuntimeRole() {
        return runtimeRole;
    }

    /**
     * Updates Agent health without allowing a process to cross the authority
     * boundary after bootstrap.
     *
     * @param next AGENT or AGENT_DEGRADED
     */
    public synchronized void updateAgentRole(RuntimeRole next) {
        if (!runtimeRole.isAgent() || next == null || !next.isAgent()) {
            throw new IllegalStateException("Runtime authority role cannot change after bootstrap");
        }
        runtimeRole = next;
    }

    private String storageDescription() {
        if (!runtimeRole.isAuthority()) {
            return "Agent runtime state (no local punishment database)";
        }
        return DatabaseManager.get().isUseMySQL() ? "MySQL (external)" : "HSQLDB (local)";
    }

    /**
     * Is bungee boolean.
     *
     * @return the boolean
     */
    public boolean isBungee() {
        return mi.isBungee();
    }

    public Map<String, String> getIps() {
        return ips;
    }

    public static boolean isRedis() {
        return redis;
    }

    public Gson getGson() {
        return gson;
    }

    /**
     * Gets from url.
     *
     * @param surl the surl
     * @return the from url
     */
    public String getFromURL(String surl) {
        String response = null;
        try {
            URLConnection connection = new URL(surl).openConnection();
            connection.setConnectTimeout(HTTP_TIMEOUT_MILLIS);
            connection.setReadTimeout(HTTP_TIMEOUT_MILLIS);
            try (Scanner scanner = new Scanner(connection.getInputStream())) {
                if (scanner.hasNext()) {
                    response = scanner.next();
                }
            }
        } catch (IOException exc) {
            debug("!! Failed to connect to URL: " + surl);
        }
        return response;
    }

    /**
     * Is mute command boolean.
     *
     * @param cmd the cmd
     * @return the boolean
     */
    public boolean isMuteCommand(String cmd) {
        return isMuteCommand(cmd, getMethods().getStringList(getMethods().getConfig(), "MuteCommands"));
    }

    /**
     * Visible for testing. Do not use this. Please use {@link #isMuteCommand(String)}.
     * 
     * @param cmd          the command
     * @param muteCommands the mute commands from the config
     * @return true if the command matched any of the mute commands.
     */
    boolean isMuteCommand(String cmd, List<String> muteCommands) {
        String[] words = cmd.trim().split("\\s+");
        // Handle commands with colons
        if (words[0].indexOf(':') != -1) {
            words[0] = words[0].split(":", 2)[1];
        }
        if (DIRECT_MESSAGE_COMMANDS.contains(words[0].toLowerCase(Locale.ROOT))) {
            return true;
        }
        if (BUILT_IN_PUBLIC_SPEECH_COMMANDS.contains(words[0].toLowerCase(Locale.ROOT))) {
            return true;
        }
        for (String muteCommand : muteCommands) {
            if (muteCommandMatches(words, muteCommand)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Visible for testing. Do not use this.
     * 
     * @param commandWords the command run by a player, separated into its words
     * @param muteCommand a mute command from the config
     * @return true if they match, false otherwise
     */
    boolean muteCommandMatches(String[] commandWords, String muteCommand) {
        // Basic equality check
        if (commandWords[0].equalsIgnoreCase(muteCommand)) {
            return true;
        }
        // Advanced equality check
        // Essentially a case-insensitive "startsWith" for arrays
        if (muteCommand.indexOf(' ') != -1) {
            String[] muteCommandWords = muteCommand.split(" ");
            if (muteCommandWords.length > commandWords.length) {
                return false;
            }
            for (int n = 0; n < muteCommandWords.length; n++) {
                if (!muteCommandWords[n].equalsIgnoreCase(commandWords[n])) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Is exempt player boolean.
     *
     * @param name the name
     * @return the boolean
     */
    public boolean isExemptPlayer(String name) {
        List<String> exempt = getMethods().getStringList(getMethods().getConfig(), "ExemptPlayers");
        if (exempt != null) {
            for (String str : exempt) {
                if (name.equalsIgnoreCase(str)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Broadcast leoko boolean.
     *
     * @return the boolean
     */
    public boolean broadcastLeoko() {
        File readme = new File(getMethods().getDataFolder(), "readme.txt");
        if (!readme.exists()) {
            return true;
        }
        try {
            if (Files.readAllLines(Paths.get(readme.getPath()), Charset.defaultCharset()).get(0).equalsIgnoreCase("I don't want that there will be any message when the dev of this plugin joins the server! I want this even though the plugin is 100% free and the join-message is the only reward for the Dev :(")) {
                return false;
            }
        } catch (IOException ignore) {
        }
        return true;
    }

    /**
     * Call connection string.
     *
     * @param name the name
     * @param ip   the ip
     * @return the string
     */
    public String callConnection(String name, String ip) {
        return callConnection(name, ip, null);
    }

    /**
     * Checks a login using the UUID supplied by the platform's authenticated login event.
     * Offline-mode identities keep their legacy name key on both sides of a Velocity
     * network; online, forwarded, and Floodgate-verified identities use the platform UUID.
     */
    public String callConnection(String name, String ip, UUID loginUuid) {
        String platformName = name;
        name = name.toLowerCase(Locale.ROOT);
        boolean forwardedIdentity = runtimeRole.isAgent() && !isOfflineModeUuid(platformName, loginUuid);
        boolean trustedLoginUuid = loginUuid != null && (forwardedIdentity
                || UUIDManager.get().isOnlineMode() || mi.isFloodgatePlayer(loginUuid));
        String uuid;
        if (trustedLoginUuid) {
            UUIDManager.get().supplyKnownUUID(name, loginUuid);
            uuid = loginUuid.toString().replace("-", "");
        } else {
            uuid = UUIDManager.get().getUUID(name);
        }
        if (uuid == null) return "[AdvancedBan] Failed to fetch your UUID";

        if (ip != null) {
            getIps().remove(name);
            getIps().put(name, ip);
        }

        InterimData interimData = PunishmentManager.get().load(name, uuid, ip);

        if (interimData == null) {
            if (mustLockdownOnStorageFailure()) {
                return "[AdvancedBan] Failed to load player data!";
            } else {
                return null;
            }
        }

        Punishment pt = interimData.getBan();

        if (pt == null) {
            IpHistoryManager.get().recordLogin(platformName, uuid, ip, trustedLoginUuid);
            if (!runtimeRole.isAgent()) {
                interimData.accept();
            }
            return null;
        }

        return pt.getLayoutBSN();
    }

    static boolean isOfflineModeUuid(String name, UUID uuid) {
        return name != null && uuid != null && uuid.equals(UUID.nameUUIDFromBytes(
                ("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)));
    }

    private boolean mustLockdownOnStorageFailure() {
        // A coordinator is the sole network authority; allowing login after a
        // failed DB read would make every backend snapshot silently fail open.
        return runtimeRole == RuntimeRole.COORDINATOR_AUTHORITY
                || getMethods().getBoolean(mi.getConfig(), "LockdownOnError", true);
    }

    static void verifyAuthorityStorage(RuntimeRole role, boolean connectionValid) {
        if (role == RuntimeRole.COORDINATOR_AUTHORITY && !connectionValid) {
            throw new IllegalStateException("Coordinator Authority storage is unavailable");
        }
    }

    /**
     * Has perms boolean.
     *
     * @param player the player
     * @param perms  the perms
     * @return the boolean
     */
    public boolean hasPerms(Object player, String perms) {
        if (mi.hasPerms(player, perms)) {
            return true;
        }

        if (mi.getBoolean(mi.getConfig(), "EnableAllPermissionNodes", false)) {
            while (perms.contains(".")) {
                perms = perms.substring(0, perms.lastIndexOf('.'));
                if (mi.hasPerms(player, perms + ".all")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Log.
     *
     * @param msg the msg
     */
    public void log(String msg) {
        mi.log("§8[§cAdvancedBan§8] §7" + msg);
        debugToFile(msg);
    }

    /**
     * Debug.
     *
     * @param msg the msg
     */
    public void debug(Object msg) {
        if (mi.getBoolean(mi.getConfig(), "Debug", false)) {
            mi.log("§8[§cAdvancedBan§8] §cDebug: §7" + msg.toString());
        }
        debugToFile(msg);
    }

    public void debugException(Exception exc) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        exc.printStackTrace(pw);
        debug(sw.toString());
    }

    /**
     * Debug.
     *
     * @param ex the ex
     */
    public void debugSqlException(SQLException ex) {
        if (mi.getBoolean(mi.getConfig(), "Debug", false)) {
            debug("§7An error has occurred with the database, the error code is: '" + ex.getErrorCode() + "'");
            debug("§7The state of the sql is: " + ex.getSQLState());
            debug("§7Error message: " + ex.getMessage());
        }
        debugException(ex);
    }

    private void debugToFile(Object msg) {
        File debugFile = new File(mi.getDataFolder(), "logs/latest.log");
        if (!debugFile.exists()) {
            try {
                debugFile.createNewFile();
            } catch (IOException ex) {
                System.out.print("An error has occurred creating the 'latest.log' file again, check your server.");
                System.out.print("Error message" + ex.getMessage());
            }
        } else {
            logManager.checkLastLog(false);
        }
        try {
            FileUtils.writeStringToFile(debugFile, "[" + new SimpleDateFormat("HH:mm:ss").format(System.currentTimeMillis()) + "] " + mi.clearFormatting(msg.toString()) + "\n", "UTF8", true);
        } catch (IOException ex) {
            System.out.print("An error has occurred writing to 'latest.log' file.");
            System.out.print(ex.getMessage());
        }
    }
}
