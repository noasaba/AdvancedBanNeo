package me.leoko.advancedban.utils.commands;

import me.leoko.advancedban.MethodInterface;
import me.leoko.advancedban.Universal;
import me.leoko.advancedban.manager.IpHistoryManager;
import me.leoko.advancedban.manager.IpHistoryEntry;
import me.leoko.advancedban.manager.IpHistoryManager.Account;
import me.leoko.advancedban.manager.IpHistoryManager.PathStep;
import me.leoko.advancedban.manager.IpHistoryManager.SearchResult;
import me.leoko.advancedban.manager.IpHistoryImportJob;
import me.leoko.advancedban.manager.LegacyIpHistoryImporter;
import me.leoko.advancedban.manager.DatabaseManager;
import me.leoko.advancedban.manager.DatabaseManager.IpAddressSummary;
import me.leoko.advancedban.manager.MessageManager;
import me.leoko.advancedban.manager.PunishmentManager;
import me.leoko.advancedban.manager.UUIDManager;
import me.leoko.advancedban.utils.Command;
import me.leoko.advancedban.utils.Permissionable;
import me.leoko.advancedban.utils.Punishment;
import me.leoko.advancedban.utils.PunishmentType;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Search display and explicitly confirmed account-wide bans for an IP group. */
public final class IpGroupCommandProcessor {
    public static final String SEARCH_USAGE = "§cUsage: /ipgroup <player> [page] | /ipgroup info <player> [page]"
            + " | /ipgroup ip <IP> [page] | /ipgroup list [page] | /ipgroup import [action]";
    public static final String BAN_USAGE = "§cUsage: /ipgroupban <player> <reason...> | /ipgroupban confirm <token>";
    private static final int PAGE_SIZE = 8;
    private static final long DEFAULT_CONFIRM_TTL_MILLIS = 120_000L;
    private static final Map<String, PendingBan> PENDING = new ConcurrentHashMap<>();

    private IpGroupCommandProcessor() {
    }

    public static void search(Command.CommandInput input) {
        String[] args = input.getArgs();
        if (args.length == 0) {
            MessageManager.sendMessage(input.getSender(), SEARCH_USAGE);
            return;
        }
        if ("import".equalsIgnoreCase(args[0])) {
            importCommand(input, args);
            return;
        }
        if ("info".equalsIgnoreCase(args[0])) {
            playerInfo(input, args);
            return;
        }
        if ("ip".equalsIgnoreCase(args[0])) {
            ipInfo(input, args);
            return;
        }

        int page = pageArgument(input, args, 1);
        if (page < 1) return;
        if ("list".equalsIgnoreCase(args[0])) {
            listAddresses(input.getSender(), page);
            return;
        }
        // A valid player name may also be a subcommand, for example "List".
        String playerName = args[0].regionMatches(true, 0, "player:", 0, 7) ? args[0].substring(7) : args[0];
        SearchResult result = IpHistoryManager.get().search(playerName);
        if (result.getError() != null) {
            MessageManager.sendMessage(input.getSender(), "§c" + result.getError());
            return;
        }
        if (auditEnabled()) {
            Universal.get().log("IP group search by " + safeName(input.getSender()) + " for " + playerName
                    + " returned " + result.getAccounts().size() + " accounts"
                    + (result.isTruncated() ? " (truncated)" : "") + ".");
        }
        List<Account> accounts = new ArrayList<>(result.getAccounts().values());
        int pages = Math.max(1, (accounts.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > pages) {
            MessageManager.sendMessage(input.getSender(), "§cページが範囲外です。全 " + pages + " ページです。");
            return;
        }
        MethodInterface methods = Universal.get().getMethods();
        String window = result.getSearchDays() == 0 ? "全期間" : (result.getSearchDays() + "日以内");
        MessageManager.sendMessage(input.getSender(), "§6IP関連グループ §7起点=" + playerName
                + " / accounts=" + accounts.size() + " / 範囲=" + window + " / page=" + page + "/" + pages);
        if (result.isTruncated()) {
            MessageManager.sendMessage(input.getSender(), "§c検索上限に達したため結果は不完全です。一括BANできません。");
        }
        int from = (page - 1) * PAGE_SIZE;
        int to = Math.min(accounts.size(), from + PAGE_SIZE);
        for (int i = from; i < to; i++) {
            Account account = accounts.get(i);
            List<String> path = result.getPath(account.getSubjectKey());
            int depth = Math.max(0, path.size() - 1);
            String relation = depth == 0 ? "起点" : depth == 1 ? "直接" : "間接(" + depth + "段)";
            String ban = account.getUuid() == null ? "未確認/対象外"
                    : PunishmentManager.get().getBan(account.getUuid()) == null ? "BANなし" : "BAN中";
            MessageManager.sendMessage(input.getSender(), "§e" + account.getPlayerName() + " §7[" + relation + "] "
                    + "§8UUID=" + (account.getUuid() == null ? "未確定" : account.getUuid()) + " §7" + ban);
            if (depth > 0) {
                StringBuilder route = new StringBuilder("§8経路: ");
                for (int pathIndex = 1; pathIndex < path.size(); pathIndex++) {
                    String key = path.get(pathIndex);
                    PathStep step = result.getPathStep(key);
                    Account node = result.getAccount(key);
                    Account parent = result.getAccount(step.getParent());
                    if (pathIndex > 1) {
                        route.append(" §8→ ");
                    }
                    route.append(parent == null ? step.getParent() : parent.getPlayerName())
                            .append(" -- ").append(step.getIp()).append(" --> ")
                            .append(node == null ? key : node.getPlayerName());
                }
                MessageManager.sendMessage(input.getSender(), route.toString());
            }
            int shownIps = 0;
            for (me.leoko.advancedban.manager.IpHistoryEntry entry : account.getIpEntries()) {
                if (shownIps++ == 3) {
                    MessageManager.sendMessage(input.getSender(), "§8…ほか "
                            + (account.getIpEntries().size() - 3) + " IP");
                    break;
                }
                MessageManager.sendMessage(input.getSender(), "§8IP=" + entry.getIpAddress()
                        + " first=" + date(entry.getFirstSeen()) + " last=" + date(entry.getLastSeen())
                        + " count=" + entry.getLoginCount() + " source=" + entry.getSource()
                        + " server=" + entry.getServerId());
            }
        }
        MessageManager.sendMessage(input.getSender(), "§7次ページ: /ipgroup " + args[0] + " <page>"
                + " §8| §7未確定UUIDは一括BANの対象外です。");
    }

    private static void listAddresses(Object sender, int page) {
        if (!IpHistoryManager.get().enabled()) {
            MessageManager.sendMessage(sender, "§cIP履歴が無効です。");
            return;
        }
        long offset = (page - 1L) * PAGE_SIZE;
        if (offset > Integer.MAX_VALUE - PAGE_SIZE) {
            MessageManager.sendMessage(sender, "§cページが範囲外です。");
            return;
        }
        // Fetch one extra address to decide whether a next page exists.
        List<IpAddressSummary> addresses = DatabaseManager.get().listIpAddresses((int) offset, PAGE_SIZE + 1);
        if (addresses == null) {
            MessageManager.sendMessage(sender, "§cIP一覧を取得できませんでした。");
            return;
        }
        if (auditEnabled()) {
            Universal.get().log("IP address list viewed by " + safeName(sender) + " (page " + page + ").");
        }
        if (addresses.isEmpty()) {
            MessageManager.sendMessage(sender, page == 1 ? "§eIP履歴がありません。" : "§cページが範囲外です。");
            return;
        }
        MessageManager.sendMessage(sender, "§6IP一覧 §7（最終ログイン順・" + page + "ページ目）");
        for (IpAddressSummary row : historyPage(addresses, 0)) {
            MessageManager.sendMessage(sender, "§f" + row.getAddress() + " §7" + row.getAccountCount()
                    + "アカウント §8| §7最終ログイン " + date(row.getLastSeen()));
        }
        MessageManager.sendMessage(sender, "§7詳細は /ipgroup ip <IP>"
                + (addresses.size() > PAGE_SIZE ? " §8| §7次へ /ipgroup list " + (page + 1) : ""));
    }

    private static void importCommand(Command.CommandInput input, String[] args) {
        if (!Universal.get().hasPerms(input.getSender(), "abneo.ipgroup.import")
                && !Universal.get().hasPerms(input.getSender(), "ab.ipgroup.import")) {
            MessageManager.sendMessage(input.getSender(), "General.NoPerms", true);
            return;
        }
        String action = args.length < 2 ? "start" : args[1].toLowerCase(Locale.ROOT);
        LegacyIpHistoryImporter importer = LegacyIpHistoryImporter.get();
        switch (action) {
            case "check":
                MessageManager.sendMessage(input.getSender(), importer.check()
                        ? "§a移行元DBの検査とスナップショット作成をバックグラウンドで開始しました。/ipgroup import status で確認できます。"
                        : "§c検査を開始できません。処理中か、移行元DBの設定・配置を確認してください。");
                break;
            case "start":
                MessageManager.sendMessage(input.getSender(), importer.start()
                        ? "§a確認済みスナップショットのインポートを開始しました。"
                        : "§c開始できません。先に /ipgroup import check を実行し、検査完了を確認してください。");
                break;
            case "status":
            case "report":
                showImportReport(input, importer.status(), "report".equals(action));
                break;
            case "pause":
                MessageManager.sendMessage(input.getSender(), importer.pause()
                        ? "§e次の安全なバッチ境界で一時停止します。"
                        : "§c一時停止できる処理がありません。");
                break;
            case "resume":
                MessageManager.sendMessage(input.getSender(), importer.resume()
                        ? "§a保存済みスナップショットから再開しました。"
                        : "§c再開できません。状態を確認してください。");
                break;
            case "cancel":
                MessageManager.sendMessage(input.getSender(), importer.cancel()
                        ? "§e次の安全なバッチ境界で未処理分を中止します。"
                        : "§c中止できる処理がありません。");
                break;
            default:
                MessageManager.sendMessage(input.getSender(), "§e/ipgroup import check|start|status|pause|resume|cancel|report");
                break;
        }
    }

    private static void showImportReport(Command.CommandInput input, IpHistoryImportJob job, boolean details) {
        if (job == null) {
            MessageManager.sendMessage(input.getSender(), "§eインポート記録がありません。/ipgroup import check から開始してください。");
            return;
        }
        MessageManager.sendMessage(input.getSender(), "§6IP履歴移行: §f" + job.getStatus() + " §7"
                + job.getReadCount() + "/" + job.getTotalRows() + " rows (" + job.getPercent() + "%)"
                + " / 新規=" + job.getInsertCount() + " / skip=" + job.getSkipCount()
                + " / UUID未確定=" + job.getUnresolvedCount() + " / error=" + job.getErrorCount()
                + " / conflict=" + job.getConflictCount());
        MessageManager.sendMessage(input.getSender(), "§7開始=" + date(job.getStartedAt())
                + " / 更新=" + date(job.getUpdatedAt()) + " / 最終rowid=" + job.getCursorRowId());
        if (job.getLastError() != null) MessageManager.sendMessage(input.getSender(), "§c" + job.getLastError());
        if (details) {
            for (String error : DatabaseManager.get().getIpHistoryImportErrors(job.getSourceId(), 10)) {
                MessageManager.sendMessage(input.getSender(), "§c" + error);
            }
        }
    }

    private static void playerInfo(Command.CommandInput input, String[] args) {
        if (args.length < 2) {
            MessageManager.sendMessage(input.getSender(), "§cUsage: /ipgroup info <player> [page]");
            return;
        }
        int page = pageArgument(input, args, 2);
        if (page < 1) return;
        String name = args[1];
        String uuid = IpHistoryManager.normalizeUuid(UUIDManager.get().getUUID(name.toLowerCase(Locale.ROOT)));
        DatabaseManager database = DatabaseManager.get();
        List<IpHistoryEntry> aggregate = uuid == null
                ? database.getIpHistoryByName(name, 0L) : database.getIpHistoryBySubject("uuid:" + uuid, 0L);
        long importedTotal = uuid == null
                ? database.countImportedIpHistory("LOWER(playerName)", name)
                : database.countImportedIpHistory("subjectKey", "uuid:" + uuid);
        long unresolvedTotal = uuid == null ? 0L : database.countUnresolvedImportedIpHistoryByName(name);
        if (aggregate.isEmpty() && importedTotal == 0L && unresolvedTotal == 0L) {
            MessageManager.sendMessage(input.getSender(), "§e対象プレイヤーのIP履歴がありません。");
            return;
        }
        int offset = historyOffset(input, page, Math.max(aggregate.size(), Math.max(importedTotal, unresolvedTotal)));
        if (offset < 0) return;
        List<IpHistoryEntry> imported = uuid == null
                ? database.getImportedIpHistoryByName(name, offset, PAGE_SIZE)
                : database.getImportedIpHistoryBySubject("uuid:" + uuid, offset, PAGE_SIZE);
        List<IpHistoryEntry> unresolved = uuid == null ? Collections.emptyList()
                : database.getUnresolvedImportedIpHistoryByName(name, offset, PAGE_SIZE);
        MessageManager.sendMessage(input.getSender(), "§6IP履歴 §f" + name + " §7UUID="
                + (uuid == null ? "未確定" : uuid) + " / page=" + page);
        for (IpHistoryEntry entry : historyPage(aggregate, offset)) {
            MessageManager.sendMessage(input.getSender(), "§a集計履歴 §f" + entry.getIpAddress()
                    + " §7first=" + date(entry.getFirstSeen()) + " last=" + date(entry.getLastSeen())
                    + " count=" + entry.getLoginCount() + geoDetails(entry));
        }
        for (IpHistoryEntry entry : imported) {
            MessageManager.sendMessage(input.getSender(), "§b取込原履歴 §f" + entry.getIpAddress()
                    + " §7" + date(entry.getFirstSeen()) + geoDetails(entry));
        }
        for (IpHistoryEntry entry : unresolved) {
            MessageManager.sendMessage(input.getSender(), "§e名前一致の参考旧履歴（UUID未確認・処罰対象外） §f"
                    + entry.getIpAddress() + " §7" + date(entry.getFirstSeen()) + geoDetails(entry));
        }
        MessageManager.sendMessage(input.getSender(), "§7履歴ページ: /ipgroup info " + name + " <page>");
    }

    private static void ipInfo(Command.CommandInput input, String[] args) {
        if (args.length < 2) {
            MessageManager.sendMessage(input.getSender(), "§cUsage: /ipgroup ip <IP> [page]");
            return;
        }
        String ip = IpHistoryManager.normalizeAddress(args[1]);
        if (ip == null) {
            MessageManager.sendMessage(input.getSender(), "§c有効なIPv4/IPv6アドレスを指定してください。");
            return;
        }
        int page = pageArgument(input, args, 2);
        if (page < 1) return;
        List<IpHistoryEntry> aggregate = DatabaseManager.get().getIpHistoryByAddress(ip, 0L);
        long importedTotal = DatabaseManager.get().countImportedIpHistory("ipAddress", ip);
        if (aggregate.isEmpty() && importedTotal == 0L) {
            MessageManager.sendMessage(input.getSender(), "§e指定IPの履歴がありません。");
            return;
        }
        int offset = historyOffset(input, page, Math.max(aggregate.size(), importedTotal));
        if (offset < 0) return;
        List<IpHistoryEntry> imported = DatabaseManager.get().getImportedIpHistoryByAddress(ip, offset, PAGE_SIZE);
        MessageManager.sendMessage(input.getSender(), "§6IP利用履歴 §f" + ip + " §7page=" + page);
        for (IpHistoryEntry entry : historyPage(aggregate, offset)) {
            MessageManager.sendMessage(input.getSender(), "§a集計 §f" + entry.getPlayerName() + " §7UUID="
                    + (entry.getUuid() == null ? "未確定" : entry.getUuid()) + " first=" + date(entry.getFirstSeen())
                    + " last=" + date(entry.getLastSeen()) + " count=" + entry.getLoginCount() + geoDetails(entry));
        }
        for (IpHistoryEntry entry : imported) {
            MessageManager.sendMessage(input.getSender(), "§b原履歴 §f" + entry.getPlayerName() + " §7"
                    + date(entry.getFirstSeen()) + (entry.getUuid() == null ? " UUID未確認" : " UUID=" + entry.getUuid())
                    + geoDetails(entry));
        }
        MessageManager.sendMessage(input.getSender(), "§7次ページ: /ipgroup ip " + ip + " <page>");
    }

    private static int historyOffset(Command.CommandInput input, int page, long count) {
        long offset = (page - 1L) * PAGE_SIZE;
        if (offset >= count || offset > Integer.MAX_VALUE) {
            long pages = (count - 1) / PAGE_SIZE + 1;
            MessageManager.sendMessage(input.getSender(), "§cページ範囲外です。全 " + pages + " ページです。");
            return -1;
        }
        return (int) offset;
    }

    private static <T> List<T> historyPage(List<T> entries, int offset) {
        if (offset >= entries.size()) return Collections.emptyList();
        return entries.subList(offset, offset + Math.min(PAGE_SIZE, entries.size() - offset));
    }

    private static int pageArgument(Command.CommandInput input, String[] args, int index) {
        if (args.length <= index) return 1;
        try {
            int page = Integer.parseInt(args[index]);
            if (page > 0) return page;
        } catch (NumberFormatException ignored) { }
        MessageManager.sendMessage(input.getSender(), "§cページ番号は1以上の整数で指定してください。");
        return -1;
    }

    private static String geoDetails(IpHistoryEntry entry) {
        StringBuilder details = new StringBuilder();
        append(details, "city", entry.getCity());
        append(details, "region", entry.getRegion());
        append(details, "country", entry.getCountry());
        append(details, "loc", entry.getLocation());
        append(details, "org", entry.getOrganization());
        append(details, "postal", entry.getPostal());
        append(details, "timezone", entry.getTimezone());
        return details.toString();
    }

    private static void append(StringBuilder target, String label, String value) {
        if (value != null && !value.isEmpty()) target.append(" §8").append(label).append('=').append(value);
    }

    public static void ban(Command.CommandInput input) {
        String[] args = input.getArgs();
        if (!Universal.get().getMethods().getBoolean(Universal.get().getMethods().getConfig(),
                "IPHistory.GroupBanEnabled", true)) {
            MessageManager.sendMessage(input.getSender(), "§cIPグループ一括BAN機能は設定で無効です。");
            return;
        }
        if (!Universal.get().hasPerms(input.getSender(), "ab.ban.perma")) {
            MessageManager.sendMessage(input.getSender(), "General.NoPerms", true);
            return;
        }
        if (args.length >= 2 && "confirm".equalsIgnoreCase(args[0])) {
            confirm(input, args[1]);
            return;
        }
        if (args.length < 2) {
            MessageManager.sendMessage(input.getSender(), BAN_USAGE);
            MessageManager.sendMessage(input.getSender(), "§cConfirm: /ipgroupban confirm <token>");
            return;
        }
        String reason = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
        if (reason.isEmpty() || reason.length() > 255) {
            MessageManager.sendMessage(input.getSender(), "§c理由を1～255文字で指定してください。");
            return;
        }
        SearchResult search = IpHistoryManager.get().search(args[0]);
        if (search.getError() != null) {
            MessageManager.sendMessage(input.getSender(), "§c" + search.getError());
            return;
        }
        if (search.isTruncated()) {
            MessageManager.sendMessage(input.getSender(), "§c検索結果が不完全なため一括BANを作成できません。上限または検索期間を調整してください。");
            return;
        }
        List<BanTarget> targets = new ArrayList<>();
        int unknown = 0;
        for (Account account : search.getAccounts().values()) {
            if (account.getUuid() == null) {
                unknown++;
                continue;
            }
            if (PunishmentManager.get().getBan(account.getUuid()) == null) {
                targets.add(new BanTarget(account.getPlayerName(), account.getUuid()));
            }
        }
        if (targets.isEmpty()) {
            MessageManager.sendMessage(input.getSender(), "§e新規BAN対象はありません。既BANまたはUUID未確認です。");
            return;
        }
        String token = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        long ttl = Universal.get().getMethods().getLong(Universal.get().getMethods().getConfig(),
                "IPHistory.ConfirmTtlSeconds", DEFAULT_CONFIRM_TTL_MILLIS / 1000L);
        ttl = Math.max(10L, Math.min(ttl, 600L)) * 1000L;
        String owner = ownerKey(input.getSender());
        PendingBan pending = new PendingBan(owner, reason, Universal.get().getMethods().getName(input.getSender()),
                targets, System.currentTimeMillis() + ttl);
        PENDING.put(token, pending);
        pruneExpired();
        MessageManager.sendMessage(input.getSender(), "§6一括BANプレビュー: " + targets.size()
                + " accounts / 未確定UUID除外=" + unknown);
        for (BanTarget target : targets) {
            MessageManager.sendMessage(input.getSender(), "§e- " + target.name + " §8(UUID " + target.uuid + ")");
        }
        MessageManager.sendMessage(input.getSender(), "§c理由: " + reason);
        MessageManager.sendMessage(input.getSender(), "§7対象を確認し、" + ttl / 1000
                + "秒以内に実行: §f/ipgroupban confirm " + token);
        MessageManager.sendMessage(input.getSender(), "§8確認時にもBAN権限・免除・既存BANを再チェックします。");
    }

    private static void confirm(Command.CommandInput input, String token) {
        String key = token.toUpperCase(Locale.ROOT);
        PendingBan pending = PENDING.get(key);
        if (pending == null || System.currentTimeMillis() > pending.expiresAt) {
            PENDING.remove(key);
            MessageManager.sendMessage(input.getSender(), "§c確認トークンが無効または期限切れです。再プレビューしてください。");
            return;
        }
        if (!pending.owner.equals(ownerKey(input.getSender()))) {
            MessageManager.sendMessage(input.getSender(), "General.NoPerms", true);
            return;
        }
        if (!Universal.get().hasPerms(input.getSender(), "ab.ipgroup.ban")
                || !Universal.get().hasPerms(input.getSender(), "ab.ban.perma")) {
            MessageManager.sendMessage(input.getSender(), "General.NoPerms", true);
            return;
        }
        if (!PENDING.remove(key, pending)) {
            MessageManager.sendMessage(input.getSender(), "§cこのトークンはすでに使用されています。");
            return;
        }

        int banned = 0;
        int exempt = 0;
        int already = 0;
        int failed = 0;
        for (BanTarget target : pending.targets) {
            if (isExempt(input.getSender(), target)) {
                exempt++;
                reportTarget(input, target, "免除のためスキップ");
                continue;
            }
            me.leoko.advancedban.manager.DatabaseManager.PunishmentCreationResult result =
                    Punishment.createCommandChecked(target.name, target.uuid, pending.reason,
                            pending.operator, PunishmentType.BAN, -1L, null, false);
            switch (result.getStatus()) {
                case CREATED:
                    banned++;
                    reportTarget(input, target, "BAN成功");
                    break;
                case ALREADY_ACTIVE:
                    already++;
                    reportTarget(input, target, "既にBAN中のためスキップ");
                    break;
                default:
                    failed++;
                    reportTarget(input, target, "処理失敗");
                    break;
            }
        }
        MessageManager.sendMessage(input.getSender(), "§6一括BAN結果: 成功=" + banned + " / 既BAN=" + already
                + " / 免除=" + exempt + " / 失敗=" + failed);
        if (auditEnabled()) {
            Universal.get().log("IP-group ban by " + pending.operator + ": success=" + banned
                    + ", already=" + already + ", exempt=" + exempt + ", failed=" + failed + ".");
        }
    }

    private static boolean isExempt(Object sender, BanTarget target) {
        if (Universal.get().isExemptPlayer(target.name.toLowerCase(Locale.ROOT))) {
            return true;
        }
        MethodInterface methods = Universal.get().getMethods();
        boolean online = methods.isOnline(target.name);
        Object onlinePlayer = online ? methods.getPlayer(target.name) : null;
        Permissionable offline = online ? null : methods.getOfflinePermissionPlayer(target.name);
        try {
            return PunishmentProcessor.canNotPunish(permission -> Universal.get().hasPerms(sender, permission),
                    permission -> online ? methods.hasPerms(onlinePlayer, permission)
                            : offline.hasPermission(permission), "ban");
        } finally {
            if (offline != null) {
                methods.releaseOfflinePermissionPlayer(target.name);
            }
        }
    }

    private static String ownerKey(Object sender) {
        String uuid = Universal.get().getMethods().getInternUUID(sender);
        String name = safeName(sender);
        return uuid == null || uuid.trim().isEmpty()
                ? "console:" + name.toLowerCase(Locale.ROOT)
                : "player:" + uuid.toLowerCase(Locale.ROOT);
    }

    private static String safeName(Object sender) {
        String name = Universal.get().getMethods().getName(sender);
        return name == null || name.trim().isEmpty() ? "unknown" : name.trim();
    }

    private static void reportTarget(Command.CommandInput input, BanTarget target, String result) {
        MessageManager.sendMessage(input.getSender(), "§7- " + target.name + " §8(" + target.uuid + "): §f" + result);
        if (auditEnabled()) {
            Universal.get().log("IP-group ban target " + target.name + " (" + target.uuid + "): " + result + ".");
        }
    }

    private static boolean auditEnabled() {
        MethodInterface methods = Universal.get().getMethods();
        return methods.getBoolean(methods.getConfig(), "IPHistory.AuditLog", true);
    }

    private static void pruneExpired() {
        long now = System.currentTimeMillis();
        PENDING.entrySet().removeIf(entry -> entry.getValue().expiresAt < now);
    }

    private static String date(long time) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date(time));
    }

    private static final class BanTarget {
        private final String name;
        private final String uuid;

        private BanTarget(String name, String uuid) {
            this.name = name;
            this.uuid = uuid;
        }
    }

    private static final class PendingBan {
        private final String owner;
        private final String reason;
        private final String operator;
        private final List<BanTarget> targets;
        private final long expiresAt;

        private PendingBan(String owner, String reason, String operator, List<BanTarget> targets, long expiresAt) {
            this.owner = owner;
            this.reason = reason;
            this.operator = operator;
            this.targets = Collections.unmodifiableList(new ArrayList<>(targets));
            this.expiresAt = expiresAt;
        }
    }
}
