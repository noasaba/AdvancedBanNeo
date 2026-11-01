package me.leoko.advancedban;

import me.leoko.advancedban.utils.Permissionable;
import me.leoko.advancedban.utils.Punishment;
import me.leoko.advancedban.runtime.RuntimeRole;
import me.leoko.advancedban.network.protocol.AuthorityRequest;
import me.leoko.advancedban.utils.tabcompletion.TabCompleter;

import java.io.File;
import java.io.InputStreamReader;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The Method Interface is used to define universal actions which are dependent on the server software used.
 */
public interface MethodInterface {

    /**
     * Returns the local process responsibility. Legacy adapters remain
     * standalone authorities by default.
     *
     * @return this process' runtime role
     */
    default RuntimeRole getRuntimeRole() {
        return RuntimeRole.STANDALONE_AUTHORITY;
    }

    /** Whether an Agent must reject enforcement-sensitive actions while Authority state is unavailable. */
    default boolean isAgentFailClosed() {
        return true;
    }

    /** Sends an Agent operation to its Authority. Legacy adapters fail closed. */
    default boolean submitAuthorityRequest(AuthorityRequest request) {
        return false;
    }

    /**
     * Non-blocking Agent operation. Platform adapters may override this to
     * safely support API calls made from their event/main thread.
     */
    default CompletableFuture<Boolean> submitAuthorityRequestAsync(AuthorityRequest request) {
        return CompletableFuture.completedFuture(submitAuthorityRequest(request));
    }

    /** Delegates a complete built-in command before local processing. */
    default boolean submitAuthorityCommand(Object sender, String command, String[] arguments) {
        return false;
    }
    /**
     * Creates and load the different configuration files.
     */
    void loadFiles();

    /**
     * Request JSON from the <code>url</code> and extract the <code>key</code>
     *
     * @param url the url
     * @param key the key
     * @return the value corresponding to the key
     */
    String getFromUrlJson(String url, String key);

    /**
     * Get the advanced ban version.
     *
     * @return the version
     */
    String getVersion();

    /**
     * Get key from a config file at a <code>path</code>.
     *
     * @param file the file
     * @param path the path
     * @return the string [ ]
     */
    String[] getKeys(Object file, String path);

    /**
     * Get the config.yml file
     *
     * @return the config
     */
    Object getConfig();

    /**
     * Get the messages.yml file
     *
     * @return the messages
     */
    Object getMessages();

    /**
     * Get the layouts.yml file
     *
     * @return the layouts
     */
    Object getLayouts();

    /**
     * Set up metrics.
     */
    void setupMetrics();

    boolean isBungee();

    /** Stable, operator-configurable identifier attached to IP history observations. */
    default String getIpHistoryServerId() {
        return getString(getConfig(), "IPHistory.ServerID", "default");
    }

    default String getIpHistorySource() {
        return isBungee() ? "Proxy" : "Paper";
    }

    String clearFormatting(String text);

    /**
     * Get the plugin instance.
     *
     * @return the plugin
     */
    Object getPlugin();

    /**
     * Get the data folder for string punishments.
     *
     * @return the data folder
     */
    File getDataFolder();

    /**
     * Register a command name to be handled by advancedban.
     *
     * @param cmd the cmd
     * @param permission permission checked before executing the command
     * @param tabCompleter behaviour when tab completion is triggered
     */
    default void setCommandExecutor(String cmd, String permission, TabCompleter tabCompleter) {
        setCommandExecutor(cmd, tabCompleter);
    }

    /**
     * Legacy AdvancedBan 2.3.0 command registration contract.
     *
     * @param cmd the cmd
     * @param tabCompleter behaviour when tab completion is triggered
     * @deprecated implementations should override the permission-aware overload
     */
    @Deprecated
    default void setCommandExecutor(String cmd, TabCompleter tabCompleter) {
        setCommandExecutor(cmd, null, tabCompleter);
    }

    /**
     * Send a message to a specific player.
     *
     * @param player the player
     * @param msg    the msg
     */
    void sendMessage(Object player, String msg);

    /**
     * Get a players name.
     *
     * @param player the player
     * @return the name
     */
    String getName(Object player);

    /**
     * Get a players name based on the intern uuid fetcher.
     *
     * @param uuid the uuid
     * @return the name
     */
    String getName(String uuid);

    /**
     * Get a players ip.
     *
     * @param player the player
     * @return the ip
     */
    String getIP(Object player);

    /**
     * Get a players uuid based on the intern uuid fetcher.
     *
     * @param player the player
     * @return the intern uuid
     */
    String getInternUUID(Object player);

    /**
     * Get a players uuid based on the intern uuid fetcher.
     *
     * @param player the player
     * @return the intern uuid
     */
    String getInternUUID(String player);

    /**
     * Check if player has the given permission.
     *
     * @param player the player
     * @param perms  the perms
     * @return the boolean
     */
    boolean hasPerms(Object player, String perms);

    /**
     * Exposes the complete permission surface to platform permission managers.
     * Legacy platform adapters may safely ignore this hook.
     *
     * @param permissions permission nodes checked by AdvancedBan
     */
    default void registerPermissions(Collection<String> permissions) {
    }

    /**
     * Get a Permissionable player that can be checked for offline permissions.
     *
     * @param name the name of the user
     * @return the offline permission user
     */
    default Permissionable getOfflinePermissionPlayer(String name) {
        requestOfflinePermissionPlayer(name);
        return permission -> hasOfflinePerms(name, permission);
    }

    /**
     * Legacy AdvancedBan 2.3.0 hook for loading offline permission data.
     *
     * @param name the player's name
     * @deprecated use {@link #getOfflinePermissionPlayer(String)}
     */
    @Deprecated
    default void requestOfflinePermissionPlayer(String name) {
    }

    /**
     * Legacy AdvancedBan 2.3.0 hook for releasing offline permission data.
     *
     * @param name the player's name
     * @deprecated use {@link #getOfflinePermissionPlayer(String)}
     */
    @Deprecated
    default void releaseOfflinePermissionPlayer(String name) {
    }

    /**
     * Legacy AdvancedBan 2.3.0 offline permission query.
     *
     * @param name the player's name
     * @param perms the permission node
     * @return whether the player has the permission
     * @deprecated use {@link #getOfflinePermissionPlayer(String)}
     */
    @Deprecated
    default boolean hasOfflinePerms(String name, String perms) {
        return getOfflinePermissionPlayer(name).hasPermission(perms);
    }

    /**
     * Check whether player is online.
     *
     * @param name the name
     * @return the boolean
     */
    boolean isOnline(String name);

    /**
     * Get online player by name.
     *
     * @param name the name
     * @return the player
     */
    Object getPlayer(String name);

    /**
     * Kick a player.
     *
     * @param player the player
     * @param reason the reason
     */
    void kickPlayer(String player, String reason);

    /**
     * Get online players.
     *
     * @return the object [ ]
     */
    Object[] getOnlinePlayers();

    /**
     * Schedule async repeating task.
     *
     * @param rn the rn
     * @param l1 the l 1
     * @param l2 the l 2
     */
    void scheduleAsyncRep(Runnable rn, long l1, long l2);

    /**
     * Schedule async task.
     *
     * @param rn the rn
     * @param l1 the l 1
     */
    void scheduleAsync(Runnable rn, long l1);

    /**
     * Run async task.
     *
     * @param rn the rn
     */
    void runAsync(Runnable rn);

    /**
     * Run sync task.
     *
     * @param rn the rn
     */
    void runSync(Runnable rn);

    /**
     * (see implementation)
     *
     * @param cmd the cmd
     */
    void executeCommand(String cmd);

    /**
     * (see implementation)
     *
     * @param player the player
     * @return the boolean
     */
    boolean callChat(Object player);

    /**
     * (see implementation)
     *
     * @param player the player
     * @param cmd    the cmd
     * @return the boolean
     */
    boolean callCMD(Object player, String cmd);

    /**
     * Get MySQL.yml file.
     *
     * @return the my sql file
     */
    Object getMySQLFile();

    /**
     * Parse json string and retrieve value at given key.
     *
     * @param json the json
     * @param key  the key
     * @return the string
     */
    String parseJSON(InputStreamReader json, String key);

    /**
     * Parse json string and retrieve value at given key.
     *
     * @param json the json
     * @param key  the key
     * @return the string
     */
    String parseJSON(String json, String key);

    /**
     * Get boolean at the given path from the given file.
     *
     * @param file the file
     * @param path the path
     * @return the boolean
     */
    Boolean getBoolean(Object file, String path);

    /**
     * Get string at the given path from the given file.
     *
     * @param file the file
     * @param path the path
     * @return the string
     */
    String getString(Object file, String path);

    /**
     * Get long at the given path from the given file.
     *
     * @param file the file
     * @param path the path
     * @return the long
     */
    Long getLong(Object file, String path);

    /**
     * Get integer at the given path from the given file.
     *
     * @param file the file
     * @param path the path
     * @return the integer
     */
    Integer getInteger(Object file, String path);

    /**
     * Get string list at the given path from the given file.
     *
     * @param file the file
     * @param path the path
     * @return the string list
     */
    List<String> getStringList(Object file, String path);

    /**
     * Get boolean at the given path from the given file or default if not present.
     *
     * @param file the file
     * @param path the path
     * @param def  the def
     * @return the boolean
     */
    boolean getBoolean(Object file, String path, boolean def);

    /**
     * Get string at the given path from the given file or default if not present.
     *
     * @param file the file
     * @param path the path
     * @param def  the def
     * @return the string
     */
    String getString(Object file, String path, String def);

    /**
     * Get long at the given path from the given file or default if not present.
     *
     * @param file the file
     * @param path the path
     * @param def  the def
     * @return the long
     */
    long getLong(Object file, String path, long def);

    /**
     * Get integer at the given path from the given file or default if not present.
     *
     * @param file the file
     * @param path the path
     * @param def  the def
     * @return the integer
     */
    int getInteger(Object file, String path, int def);

    /**
     * Check whether file contains given path.
     *
     * @param file the file
     * @param path the path
     * @return the boolean
     */
    boolean contains(Object file, String path);

    /**
     * Get file name.
     *
     * @param file the file
     * @return the file name
     */
    String getFileName(Object file);

    /**
     * Call punishment event.
     *
     * @param punishment the punishment
     */
    void callPunishmentEvent(Punishment punishment);

    /**
     * Call revoke punishment event.
     *
     * @param punishment the punishment
     * @param massClear  the mass clear
     */
    void callRevokePunishmentEvent(Punishment punishment, boolean massClear);

    /**
     * Check whether server is in online mode.
     * Should indicate whether the intern uuid fetcher is going to work.
     *
     * @return the boolean
     */
    boolean isOnlineMode();

    /** Whether Floodgate confirms that this login UUID belongs to a Bedrock player. */
    default boolean isFloodgatePlayer(UUID uuid) {
        return false;
    }

    /**
     * Broadcast a message to every user with the given permission.
     *
     * @param perm         the perm
     * @param notification the notification
     */
    void notify(String perm, List<String> notification);

    /**
     * Publishes a committed punishment change to other runtime instances.
     * Platforms without a configured transport keep the legacy local-only
     * behavior through this no-op default.
     *
     * @param name target player name
     * @param uuid target UUID or IP key
     */
    default void publishPunishmentUpdate(String name, String uuid) {
    }

    /**
     * Log a message.
     *
     * @param msg the msg
     */
    void log(String msg);

    /**
     * Whether this instance is used for unit testing.
     *
     * @return the boolean
     */
    boolean isUnitTesting();
}
