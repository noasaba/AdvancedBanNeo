package me.leoko.advancedban.utils;

import me.leoko.advancedban.MethodInterface;
import me.leoko.advancedban.Universal;
import me.leoko.advancedban.manager.DatabaseManager;
import me.leoko.advancedban.manager.MessageManager;
import me.leoko.advancedban.manager.PunishmentManager;
import me.leoko.advancedban.manager.TimeManager;
import me.leoko.advancedban.network.protocol.AuthorityRequest;
import me.leoko.advancedban.runtime.RuntimeRole;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Created by Leoko @ dev.skamps.eu on 30.05.2016.
 */
public class Punishment {

    private static final MethodInterface mi = Universal.get().getMethods();
    private static final AtomicBoolean EMPTY_LAYOUT_WARNING_LOGGED = new AtomicBoolean();
    private final String name, uuid, operator, calculation;
    private final long start, end;
    private final PunishmentType type;

    private String reason;
    private int id;
    private boolean silent;

    public Punishment(String name, String uuid, String reason, String operator, PunishmentType type, long start, long end, String calculation, int id) {
        this(name, uuid, reason, operator, type, start, end, calculation, id, false);
    }

    public Punishment(String name, String uuid, String reason, String operator, PunishmentType type, long start,
                      long end, String calculation, int id, boolean silent) {
        this.name = name;
        this.uuid = uuid;
        this.reason = reason;
        this.operator = operator;
        this.type = type;
        this.start = start;
        this.end = end;
        this.calculation = calculation;
        this.id = id;
        this.silent = silent;
    }

    public static void create(String name, String target, String reason, String operator, PunishmentType type, Long end,
                              String calculation, boolean silent) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            createCheckedAsync(name, target, reason, operator, type, end, calculation, silent);
        } else {
            createChecked(name, target, reason, operator, type, end, calculation, silent);
        }
    }

    /** Non-blocking Agent-safe variant of the legacy public creation API. */
    public static CompletableFuture<Boolean> createCheckedAsync(
            String name, String target, String reason, String operator, PunishmentType type,
            Long end, String calculation, boolean silent) {
        Punishment punishment = new Punishment(name, target, reason, operator,
                end == -1 ? type.getPermanent() : type, TimeManager.getTime(), end, calculation, -1);
        if (Universal.get().getRuntimeRole().isAgent()) {
            return punishment.submitCreateAsync(silent);
        }
        return CompletableFuture.completedFuture(punishment.createChecked(silent));
    }

    public static boolean createChecked(String name, String target, String reason, String operator, PunishmentType type,
                                        Long end, String calculation, boolean silent) {
        return new Punishment(name, target, reason, operator, end == -1 ? type.getPermanent() : type,
                TimeManager.getTime(), end, calculation, -1).createChecked(silent);
    }

    /**
     * Command-only creation path that performs the duplicate check and write
     * atomically while retaining the public 2.3.0 create API semantics.
     */
    public static DatabaseManager.PunishmentCreationResult createCommandChecked(
            String name, String target, String reason, String operator, PunishmentType type,
            Long end, String calculation, boolean silent) {
        Punishment punishment = new Punishment(name, target, reason, operator,
                end == -1 ? type.getPermanent() : type, TimeManager.getTime(), end, calculation, -1);
        return punishment.createCommandChecked(silent);
    }

    public String getReason() {
        return (reason == null ? mi.getString(mi.getConfig(), "DefaultReason", "none") : reason).replaceAll("'", "");
    }

    public String getHexId() {
        return Integer.toHexString(id).toUpperCase();
    }

    public String getDate(long date) {
        SimpleDateFormat format = new SimpleDateFormat(mi.getString(mi.getConfig(), "DateFormat", "dd.MM.yyyy-HH:mm"));
        return format.format(new Date(date));
    }

    public void create() {
        create(false);
    }

    public void create(boolean silent) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            createCheckedAsync(silent);
        } else {
            createChecked(silent);
        }
    }

    /** Non-blocking Agent-safe creation for an existing punishment object. */
    public CompletableFuture<Boolean> createCheckedAsync(boolean silent) {
        return Universal.get().getRuntimeRole().isAgent()
                ? submitCreateAsync(silent)
                : CompletableFuture.completedFuture(createChecked(silent));
    }

    public boolean createChecked(boolean silent) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            return submitCreate(silent);
        }
        if (!validateForCreation()) {
            return false;
        }

        this.silent = silent;

        final int cWarnings = getType().getBasic() == PunishmentType.WARNING ? (PunishmentManager.get().getCurrentWarns(getUuid()) + 1) : 0;

        DatabaseManager.PunishmentCreationResult result = DatabaseManager.get().createPunishmentWithHistory(
                getType() == PunishmentType.KICK,
                getName(), getUuid(), getReason(), getOperator(), getType().name(),
                getStart(), getEnd(), getCalculation());
        if (result.getStatus() != DatabaseManager.PunishmentCreationResult.Status.CREATED) {
            logCreationFailure();
            return false;
        }
        id = result.getId();
        completeCreation(silent, cWarnings, result.getHistoryId());
        return true;
    }

    private DatabaseManager.PunishmentCreationResult createCommandChecked(boolean silent) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            return submitCreate(silent)
                    ? DatabaseManager.PunishmentCreationResult.created(-1)
                    : DatabaseManager.PunishmentCreationResult.failed();
        }
        if (!validateForCreation()) {
            return DatabaseManager.PunishmentCreationResult.failed();
        }

        PunishmentType basicType = getType().getBasic();
        if (basicType != PunishmentType.BAN && basicType != PunishmentType.MUTE) {
            return createChecked(silent)
                    ? DatabaseManager.PunishmentCreationResult.created(getId())
                    : DatabaseManager.PunishmentCreationResult.failed();
        }

        this.silent = silent;
        String legacyTarget = getType().isIpOrientated() || getName() == null
                ? null
                : getName().toLowerCase(Locale.ROOT);
        if (legacyTarget != null && legacyTarget.equals(getUuid())) {
            legacyTarget = null;
        }
        DatabaseManager.PunishmentCreationResult result = DatabaseManager.get().createPunishmentIfAbsent(
                getType() == PunishmentType.KICK, getUuid(), legacyTarget, basicType, TimeManager.getTime(),
                getName(), getUuid(), getReason(), getOperator(), getType().name(),
                getStart(), getEnd(), getCalculation());
        if (result.getStatus() == DatabaseManager.PunishmentCreationResult.Status.CREATED) {
            id = result.getId();
            completeCreation(silent, 0, result.getHistoryId());
        } else if (result.getStatus() == DatabaseManager.PunishmentCreationResult.Status.FAILED) {
            logCreationFailure();
        }
        return result;
    }

    private boolean validateForCreation() {
        if (id != -1) {
            Universal.get().log("!! Failed! AB tried to overwrite the punishment:");
            Universal.get().log("!! Failed at: " + toString());
            return false;
        }

        if (uuid == null) {
            Universal.get().log("!! Failed! AB has not saved the " + getType().getName() + " because there is no fetched UUID");
            Universal.get().log("!! Failed at: " + toString());
            return false;
        }
        return true;
    }

    private void logCreationFailure() {
        Universal.get().log("!! Failed to save punishment; no notification or action was emitted.");
        Universal.get().log("!! Failed at: " + toString());
    }

    private void completeCreation(boolean silent, int cWarnings, int historyId) {
        Punishment historyEntry = new Punishment(name, uuid, getReason(), operator, type,
                start, end, calculation, historyId, silent);
        PunishmentManager.get().addLoadedPunishment(this, false, historyEntry);

        if (!silent) {
            runPostCommit("announce punishment", () -> announce(cWarnings));
        }

        runPostCommit("apply punishment to an online player", () -> {
            if (mi.isOnline(getName())) {
                final Object player = mi.getPlayer(getName());

                if (getType().getBasic() == PunishmentType.BAN || getType() == PunishmentType.KICK) {
                    mi.runSync(() -> mi.kickPlayer(getName(), getLayoutBSN()));
                } else if (player != null) {
                    PunishmentManager.get().addLoadedPunishment(this, true, historyEntry);
                    if (getType().getBasic() != PunishmentType.NOTE) {
                        for (String str : getLayout()) {
                            mi.sendMessage(player, str);
                        }
                    }
                }
            }
        });

        runPostCommit("publish punishment update", () -> mi.publishPunishmentUpdate(getName(), getUuid()));
        runPostCommit("call punishment event", () -> mi.callPunishmentEvent(this));

        if (getType().getBasic() == PunishmentType.WARNING) {
            String cmd = null;
            for (int i = 1; i <= cWarnings; i++) {
                if (mi.contains(mi.getConfig(), "WarnActions." + i)) {
                    cmd = mi.getString(mi.getConfig(), "WarnActions." + i);
                }
            }
            if (cmd != null) {
                final String finalCmd = cmd.replace("%PLAYER%", getName()).replace("%COUNT%", cWarnings + "").replace("%REASON%", getReason());
                runPostCommit("schedule warning action", () -> mi.runSync(() -> {
                    runPostCommit("execute warning action", () -> {
                        mi.executeCommand(finalCmd);
                        Universal.get().log("Executing command: " + finalCmd);
                    });
                }));
            }
        }
    }

    public void updateReason(String reason) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            updateReasonCheckedAsync(reason);
        } else {
            updateReasonChecked(reason);
        }
    }

    /** Non-blocking Agent-safe reason update. */
    public CompletableFuture<Boolean> updateReasonCheckedAsync(String reason) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            return mi.submitAuthorityRequestAsync(apiRequest(AuthorityRequest.Action.UPDATE_REASON,
                    Arrays.asList(String.valueOf(id), reason))).thenApply(updated -> {
                        if (updated) {
                            this.reason = reason;
                        }
                        return updated;
                    });
        }
        return CompletableFuture.completedFuture(updateReasonChecked(reason));
    }

    public boolean updateReasonChecked(String reason) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            boolean updated = mi.submitAuthorityRequest(apiRequest(AuthorityRequest.Action.UPDATE_REASON,
                    Arrays.asList(String.valueOf(id), reason)));
            if (updated) {
                this.reason = reason;
            }
            return updated;
        }
        if (id == -1 || !DatabaseManager.get().executeStatementChecked(SQLQuery.UPDATE_PUNISHMENT_REASON, reason, id)) {
            return false;
        }
        this.reason = reason;
        runPostCommit("publish punishment reason update", () ->
                Universal.get().getMethods().publishPunishmentUpdate(getName(), getUuid()));
        return true;
    }

    private void announce(int cWarnings) {
        List<String> notification = MessageManager.getLayout(mi.getMessages(),
                getType().getName() + ".Notification",
                "OPERATOR", getOperator(),
                "PREFIX", mi.getBoolean(mi.getConfig(), "Disable Prefix", false) ? "" : MessageManager.getMessage("General.Prefix"),
                "DURATION", getDuration(true),
                "REASON", getReason(),
                "NAME", getName(),
                "ID", String.valueOf(id),
                "HEXID", getHexId(),
                "DATE", getDate(start),
                "COUNT", cWarnings + "");

        mi.notify("ab.notify." + getType().getName(), notification);
    }

    public void delete() {
        delete(null, false, true);
    }

    public void delete(String who, boolean massClear, boolean removeCache) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            deleteCheckedAsync(who, massClear, removeCache);
        } else {
            deleteChecked(who, massClear, removeCache);
        }
    }

    /** Non-blocking Agent-safe deletion. */
    public CompletableFuture<Boolean> deleteCheckedAsync(String who, boolean massClear, boolean removeCache) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            return mi.submitAuthorityRequestAsync(apiRequest(AuthorityRequest.Action.DELETE, Arrays.asList(
                    String.valueOf(id), who == null ? "" : who,
                    String.valueOf(massClear), String.valueOf(removeCache))));
        }
        return CompletableFuture.completedFuture(deleteChecked(who, massClear, removeCache));
    }

    public boolean deleteChecked(String who, boolean massClear, boolean removeCache) {
        if (Universal.get().getRuntimeRole().isAgent()) {
            return mi.submitAuthorityRequest(apiRequest(AuthorityRequest.Action.DELETE, Arrays.asList(
                    String.valueOf(id), who == null ? "" : who,
                    String.valueOf(massClear), String.valueOf(removeCache))));
        }
        if (getType() == PunishmentType.KICK) {
            Universal.get().log("!! Failed deleting! You are not able to delete Kicks!");
            return false;
        }

        if (id == -1) {
            Universal.get().log("!! Failed deleting! The Punishment is not created yet!");
            Universal.get().log("!! Failed at: " + toString());
            return false;
        }

        if (!DatabaseManager.get().executeStatementChecked(SQLQuery.DELETE_PUNISHMENT, getId())) {
            Universal.get().log("!! Failed deleting punishment from the database; cache and events were left unchanged.");
            return false;
        }

        completeDeletion(who, massClear, removeCache);
        return true;
    }

    /**
     * Deletes every supplied punishment in one database transaction and only
     * then updates caches, notifications, and existing revoke events.
     */
    public static boolean deleteAllChecked(List<Punishment> punishments, String who,
                                           boolean massClear, boolean removeCache) {
        if (punishments == null || punishments.isEmpty()) {
            return false;
        }

        List<Integer> ids = new ArrayList<>(punishments.size());
        for (Punishment punishment : punishments) {
            if (punishment == null || punishment.getType() == PunishmentType.KICK || punishment.getId() == -1) {
                return false;
            }
            ids.add(punishment.getId());
        }

        if (Universal.get().getRuntimeRole().isAgent()) {
            List<String> encodedIds = new ArrayList<>(ids.size() + 2);
            encodedIds.add(String.valueOf(massClear));
            encodedIds.add(String.valueOf(removeCache));
            for (Integer id : ids) {
                encodedIds.add(String.valueOf(id));
            }
            return Universal.get().getMethods().submitAuthorityRequest(new AuthorityRequest(
                    UUID.randomUUID(), AuthorityRequest.Action.DELETE_ALL,
                    AuthorityRequest.SenderKind.API, "", who == null ? "" : who, encodedIds));
        }

        if (!DatabaseManager.get().deletePunishmentsAtomically(ids)) {
            return false;
        }
        boolean publishEach = Universal.get().getRuntimeRole() != RuntimeRole.COORDINATOR_AUTHORITY;
        for (Punishment punishment : punishments) {
            punishment.completeDeletion(who, massClear, removeCache, publishEach);
        }
        if (!publishEach) {
            Universal.get().getMethods().publishPunishmentUpdate("", "");
        }
        return true;
    }

    /** Non-blocking Agent-safe bulk deletion. */
    public static CompletableFuture<Boolean> deleteAllCheckedAsync(List<Punishment> punishments, String who,
                                                                    boolean massClear, boolean removeCache) {
        if (!Universal.get().getRuntimeRole().isAgent()) {
            return CompletableFuture.completedFuture(
                    deleteAllChecked(punishments, who, massClear, removeCache));
        }
        if (punishments == null || punishments.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        List<String> encodedIds = new ArrayList<>(punishments.size() + 2);
        encodedIds.add(String.valueOf(massClear));
        encodedIds.add(String.valueOf(removeCache));
        for (Punishment punishment : punishments) {
            if (punishment == null || punishment.getType() == PunishmentType.KICK || punishment.getId() == -1) {
                return CompletableFuture.completedFuture(false);
            }
            encodedIds.add(String.valueOf(punishment.getId()));
        }
        return Universal.get().getMethods().submitAuthorityRequestAsync(new AuthorityRequest(
                UUID.randomUUID(), AuthorityRequest.Action.DELETE_ALL,
                AuthorityRequest.SenderKind.API, "", who == null ? "" : who, encodedIds));
    }

    private void completeDeletion(String who, boolean massClear, boolean removeCache) {
        completeDeletion(who, massClear, removeCache, true);
    }

    private void completeDeletion(String who, boolean massClear, boolean removeCache, boolean publish) {
        if (removeCache) {
            PunishmentManager.get().removeLoadedPunishment(getId());
        }

        if (who != null) {
            runPostCommit("announce punishment revocation", () -> {
                String message = MessageManager.getMessage("Un" + getType().getBasic().getConfSection("Notification"),
                        true, "OPERATOR", who, "NAME", getName());
                mi.notify("ab.undoNotify." + getType().getBasic().getName(), Collections.singletonList(message));
                Universal.get().debug(who + " is deleting a punishment");
            });
        }

        runPostCommit("log punishment revocation", () -> Universal.get().debug(
                "Deleted punishment " + getId() + " from " + getName() + " punishment reason: " + getReason()));
        if (publish) {
            runPostCommit("publish punishment update", () -> mi.publishPunishmentUpdate(getName(), getUuid()));
        }
        runPostCommit("call punishment revocation event", () -> mi.callRevokePunishmentEvent(this, massClear));
    }

    private void runPostCommit(String action, Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException exception) {
            Universal.get().log("A post-commit action failed while trying to " + action + '.');
            Universal.get().debugException(exception);
        }
    }

    private boolean submitCreate(boolean requestedSilent) {
        return mi.submitAuthorityRequest(apiRequest(AuthorityRequest.Action.CREATE, Arrays.asList(
                getName(), getUuid(), reason == null ? "" : reason, getOperator(), getType().name(),
                String.valueOf(getEnd()), getCalculation() == null ? "" : getCalculation(),
                String.valueOf(requestedSilent))));
    }

    private CompletableFuture<Boolean> submitCreateAsync(boolean requestedSilent) {
        return mi.submitAuthorityRequestAsync(apiRequest(AuthorityRequest.Action.CREATE, Arrays.asList(
                getName(), getUuid(), reason == null ? "" : reason, getOperator(), getType().name(),
                String.valueOf(getEnd()), getCalculation() == null ? "" : getCalculation(),
                String.valueOf(requestedSilent))));
    }

    private AuthorityRequest apiRequest(AuthorityRequest.Action action, List<String> values) {
        return new AuthorityRequest(UUID.randomUUID(), action, AuthorityRequest.SenderKind.API,
                "", getOperator(), values);
    }

    public List<String> getLayout() {
        boolean isLayout = getReason().startsWith("@") || getReason().startsWith("~");

        return MessageManager.getLayout(
                isLayout ? mi.getLayouts() : mi.getMessages(),
                isLayout ? "Message." + getReason().split(" ")[0].substring(1) : getType().getName() + ".Layout",
                "OPERATOR", getOperator(),
                "PREFIX", mi.getBoolean(mi.getConfig(), "Disable Prefix", false) ? "" : MessageManager.getMessage("General.Prefix"),
                "DURATION", getDuration(false),
                "REASON", isLayout ? (getReason().split(" ").length < 2 ? "" : getReason().substring(getReason().split(" ")[0].length() + 1)) : getReason(),
                "HEXID", getHexId(),
                "ID", String.valueOf(id),
                "DATE", getDate(start),
                "COUNT", getType().getBasic() == PunishmentType.WARNING ? (PunishmentManager.get().getCurrentWarns(getUuid()) + 1) + "" : "0");
    }

    public String getDuration(boolean fromStart) {
        String duration = "permanent";
        if (getType().isTemp()) {
            long diff = ceilDiv(getEnd() - (fromStart ? start : TimeManager.getTime()), 1000L);
            if (diff > 60 * 60 * 24) {
                duration = MessageManager.getMessage("General.TimeLayoutD", getDurationParameter("D", diff / 60 / 60 / 24 + "", "H", diff / 60 / 60 % 24 + "", "M", diff / 60 % 60 + "", "S", diff % 60 + ""));
            } else if (diff > 60 * 60) {
                duration = MessageManager.getMessage("General.TimeLayoutH", getDurationParameter("H", diff / 60 / 60 + "", "M", diff / 60 % 60 + "", "S", diff % 60 + ""));
            } else if (diff > 60) {
                duration = MessageManager.getMessage("General.TimeLayoutM", getDurationParameter("M", diff / 60 + "", "S", diff % 60 + ""));
            } else {
                duration = MessageManager.getMessage("General.TimeLayoutS", getDurationParameter("S", diff + ""));
            }
        }
        return duration;
    }

    long ceilDiv(long x, long y) {
        return -Math.floorDiv(-x, y);
    }

    private String[] getDurationParameter(String... parameter) {
        int length = parameter.length;
        String[] newParameter = new String[length * 2];
        for (int i = 0; i < length; i += 2) {
            String name = parameter[i];
            String count = parameter[i + 1];

            newParameter[i] = name;
            newParameter[i + 1] = count;
            newParameter[length + i] = name + name;
            newParameter[length + i + 1] = (count.length() <= 1 ? "0" : "") + count;
        }

        return newParameter;
    }

    public String getLayoutBSN() {
        List<String> layout = getLayout();
        boolean hasContent = layout.stream().anyMatch(str -> str != null && !str.isEmpty());
        if (!hasContent) {
            if (EMPTY_LAYOUT_WARNING_LOGGED.compareAndSet(false, true)) {
                Universal.get().log("The active punishment layout is empty; using a fallback enforcement message.");
            }
            return getType().getBasic() == PunishmentType.KICK
                    ? "§cYou were kicked."
                    : "§cYou are banned.";
        }

        StringBuilder msg = new StringBuilder();
        for (int i = 0; i < layout.size(); i++) {
            if (i > 0) {
                msg.append('\n');
            }
            String line = layout.get(i);
            if (line != null) {
                msg.append(line);
            }
        }
        return msg.toString();
    }

    public boolean isExpired() {
        return getType().isTemp() && getEnd() <= TimeManager.getTime();
    }

    public String getName() {
        return this.name;
    }

    public String getUuid() {
        return this.uuid;
    }

    public String getOperator() {
        return this.operator;
    }

    public boolean isSilent() {
        return silent;
    }

    public String getCalculation() {
        return this.calculation;
    }

    public long getStart() {
        return this.start;
    }

    public long getEnd() {
        return this.end;
    }

    public PunishmentType getType() {
        return this.type;
    }

    public int getId() {
        return this.id;
    }

    public String toString() {
        return "Punishment(name=" + this.getName() + ", uuid=" + this.getUuid() + ", operator=" + this.getOperator() + ", calculation=" + this.getCalculation() + ", start=" + this.getStart() + ", end=" + this.getEnd() + ", type=" + this.getType() + ", reason=" + this.getReason() + ", id=" + this.getId() + ")";
    }
}
