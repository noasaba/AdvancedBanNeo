package me.leoko.advancedban.manager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.leoko.advancedban.Universal;
import me.leoko.advancedban.MethodInterface;
import me.leoko.advancedban.runtime.RuntimeRole;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Stores login IP observations and resolves transitive shared-IP account groups. */
public final class IpHistoryManager {
    private static final int GEO_TIMEOUT_MILLIS = 3000;
    private static final int GEO_RESPONSE_LIMIT = 64 * 1024;
    private static final IpHistoryManager INSTANCE = new IpHistoryManager();

    private volatile ThreadPoolExecutor writes;
    private final Set<String> geoInFlight = ConcurrentHashMap.newKeySet();

    private IpHistoryManager() {
    }

    public static IpHistoryManager get() {
        return INSTANCE;
    }

    public void setup() {
        LegacyIpHistoryImporter.get().setup();
        if (!enabled() || !Universal.get().getRuntimeRole().isAuthority()) {
            return;
        }
        long retentionDays = Universal.get().getMethods().getLong(
                Universal.get().getMethods().getConfig(), "IPHistory.RetentionDays", 0L);
        if (retentionDays > 0) {
            long retentionMillis;
            try {
                retentionMillis = Math.multiplyExact(retentionDays, 86_400_000L);
                DatabaseManager.get().purgeIpHistoryBefore(Math.max(0L, System.currentTimeMillis() - retentionMillis));
            } catch (ArithmeticException ignored) {
                // Overflow means the configured window is effectively longer than representable.
            }
        }
    }

    public boolean enabled() {
        MethodInterface methods = Universal.get().getMethods();
        return methods.getBoolean(methods.getConfig(), "IPHistory.Enabled", true);
    }

    /** Called after the platform has resolved the actual socket IP and login UUID. */
    public void recordLogin(String name, String uuid, String ip, boolean trustedIdentity) {
        if (!enabled() || name == null || uuid == null || ip == null
                || Universal.get().getRuntimeRole().isAgent()) {
            return;
        }
        String address = normalizeAddress(ip);
        String normalizedUuid = normalizeUuid(uuid);
        if (address == null) {
            return;
        }
        MethodInterface methods = Universal.get().getMethods();
        String normalizedName = name.trim().toLowerCase(Locale.ROOT);
        String subject = normalizedUuid == null ? "name:" + normalizedName : "uuid:" + normalizedUuid;
        String storedUuid = normalizedUuid;
        String source = methods.getIpHistorySource();
        String serverId = methods.getIpHistoryServerId();
        long now = System.currentTimeMillis();
        IpHistoryEntry entry = new IpHistoryEntry(subject, normalizedUuid, limit(name, 64), address,
                now, now, 1L, limit(nonEmpty(serverId, "default"), 128),
                limit(nonEmpty(source, "Paper"), 16), null, null, null, null, null, null, null);
        try {
            executor().execute(() -> {
                DatabaseManager database = DatabaseManager.get();
                if (!database.recordIpHistory(entry)) {
                    return;
                }
                if (methods.getBoolean(methods.getConfig(), "IPHistory.GeoLookup.Enabled", false)
                        && !database.hasIpHistoryGeo(address) && geoInFlight.add(address)) {
                    try {
                        executor().execute(() -> lookupGeo(address));
                    } catch (RuntimeException rejected) {
                        geoInFlight.remove(address);
                    }
                }
            });
        } catch (RuntimeException ignored) {
            // History is best-effort and must never block or deny a login.
        }
    }

    private void lookupGeo(String ip) {
        HttpURLConnection connection = null;
        try {
            String encoded = URLEncoder.encode(ip, "UTF-8").replace("+", "%20");
            connection = (HttpURLConnection) new URL("https://ipinfo.io/" + encoded + "/json").openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(GEO_TIMEOUT_MILLIS);
            connection.setReadTimeout(GEO_TIMEOUT_MILLIS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            try (InputStream stream = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                StringBuilder json = new StringBuilder();
                char[] buffer = new char[1024];
                int read;
                while ((read = reader.read(buffer)) >= 0) {
                    if (json.length() + read > GEO_RESPONSE_LIMIT) {
                        throw new IllegalArgumentException("Geo response too large");
                    }
                    json.append(buffer, 0, read);
                }
                JsonElement parsed = new JsonParser().parse(json.toString());
                if (!parsed.isJsonObject()) {
                    return;
                }
                JsonObject object = parsed.getAsJsonObject();
                IpHistoryEntry geo = new IpHistoryEntry("", null, "", ip, 0L, 0L, 1L,
                        "", "", jsonValue(object, "city", 128), jsonValue(object, "region", 128),
                        jsonValue(object, "country", 128), jsonValue(object, "loc", 64),
                        jsonValue(object, "org", 255), jsonValue(object, "postal", 32),
                        jsonValue(object, "timezone", 64));
                DatabaseManager.get().updateIpHistoryGeo(ip, geo);
            }
        } catch (Exception exception) {
            Universal.get().debug("Optional IP geolocation lookup failed.");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
            geoInFlight.remove(ip);
        }
    }

    private static String jsonValue(JsonObject object, String key, int maximum) {
        JsonElement value = object.get(key);
        return value == null || value.isJsonNull() || !value.isJsonPrimitive()
                ? null : limit(value.getAsString(), maximum);
    }

    public SearchResult search(String playerName) {
        if (!enabled() || !Universal.get().getRuntimeRole().isAuthority()) {
            return SearchResult.error("IP履歴はAuthority側でのみ検索できます。");
        }
        if (playerName == null || playerName.trim().isEmpty()) {
            return SearchResult.error("プレイヤー名を指定してください。");
        }
        long cutoff = searchCutoff();
        String uuid = normalizeUuid(UUIDManager.get().getUUID(playerName.toLowerCase(Locale.ROOT)));
        List<IpHistoryEntry> named = DatabaseManager.get().getIpHistoryByName(playerName.trim(), cutoff);
        Set<String> startKeys = new LinkedHashSet<>();
        if (uuid != null) {
            String uuidSubject = "uuid:" + uuid;
            if (!DatabaseManager.get().getIpHistoryBySubject(uuidSubject, cutoff).isEmpty()) {
                startKeys.add(uuidSubject);
            }
            // Same-name legacy imports remain distinct reference-only graph nodes.
            for (IpHistoryEntry entry : named) {
                if (entry.getSubjectKey().startsWith("legacy:")) {
                    startKeys.add(entry.getSubjectKey());
                }
            }
        } else {
            for (IpHistoryEntry entry : named) {
                startKeys.add(entry.getSubjectKey());
            }
            if (startKeys.size() > 1) {
                return SearchResult.error("同名の履歴が複数UUIDに紐づいています。UUIDを指定できるオンライン名で再検索してください。");
            }
        }
        if (startKeys.isEmpty()) {
            return SearchResult.error("対象プレイヤーのIP履歴が見つかりません。");
        }

        int maximum = Math.max(1, Universal.get().getMethods().getInteger(
                Universal.get().getMethods().getConfig(), "IPHistory.MaxAccounts", 1000));
        LinkedHashMap<String, Account> accounts = new LinkedHashMap<>();
        Map<String, PathStep> paths = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        for (String start : startKeys) {
            Account account = new Account(start);
            if (!named.isEmpty() && uuid == null) {
                account.addAll(named);
            }
            accounts.put(start, account);
            queue.addLast(start);
        }
        String root = startKeys.iterator().next();
        boolean chainSearch = Universal.get().getMethods().getBoolean(
                Universal.get().getMethods().getConfig(), "IPHistory.ChainSearch", true);
        boolean truncated = false;
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            Account account = accounts.get(current);
            // Always load the full account history. Newly discovered nodes already
            // have the shared-IP row attached, but that row is only one edge in a chain.
            account.addAll(DatabaseManager.get().getIpHistoryBySubject(current, cutoff));
            for (IpHistoryEntry ownEntry : account.getEntries()) {
                List<IpHistoryEntry> matches = DatabaseManager.get().getIpHistoryByAddress(
                        ownEntry.getIpAddress(), cutoff);
                for (IpHistoryEntry match : matches) {
                    String other = match.getSubjectKey();
                    if (other.equals(current)) {
                        continue;
                    }
                    if (!accounts.containsKey(other)) {
                        if (accounts.size() >= maximum) {
                            truncated = true;
                            continue;
                        }
                        Account discovered = new Account(other);
                        discovered.add(match);
                        accounts.put(other, discovered);
                        paths.put(other, new PathStep(current, ownEntry.getIpAddress(),
                                Math.min(ownEntry.getFirstSeen(), match.getFirstSeen()),
                                Math.max(ownEntry.getLastSeen(), match.getLastSeen())));
                        if (chainSearch) {
                            queue.addLast(other);
                        }
                    } else {
                        accounts.get(other).add(match);
                    }
                }
            }
        }
        for (Account account : accounts.values()) {
            account.finish();
        }
        return new SearchResult(root, accounts, paths, truncated, searchDays());
    }

    private long searchCutoff() {
        long days = searchDays();
        if (days <= 0) {
            return 0L;
        }
        try {
            return Math.max(0L, System.currentTimeMillis() - Math.multiplyExact(days, 86_400_000L));
        } catch (ArithmeticException ignored) {
            return 0L;
        }
    }

    private long searchDays() {
        return Math.max(0L, Universal.get().getMethods().getLong(
                Universal.get().getMethods().getConfig(), "IPHistory.SearchDays", 0L));
    }

    public void shutdown() {
        LegacyIpHistoryImporter.get().shutdown();
        ThreadPoolExecutor active = writes;
        writes = null;
        if (active == null) {
            return;
        }
        active.shutdown();
        try {
            active.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        active.shutdownNow();
    }

    private synchronized ThreadPoolExecutor executor() {
        if (writes == null || writes.isShutdown()) {
            writes = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(2048), task -> {
                        Thread thread = new Thread(task, "AdvancedBan-IPHistory");
                        thread.setDaemon(true);
                        return thread;
                    }, new ThreadPoolExecutor.DiscardPolicy());
        }
        return writes;
    }

    public static String normalizeUuid(String uuid) {
        if (uuid == null) {
            return null;
        }
        String normalized = uuid.replace("-", "").toLowerCase(Locale.ROOT);
        return normalized.matches("[0-9a-f]{32}") ? normalized : null;
    }

    public static String normalizeAddress(String address) {
        if (address == null) {
            return null;
        }
        String normalized = address.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        if (normalized.length() > 128 || normalized.isEmpty()
                || !(normalized.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")
                || normalized.matches("[0-9a-f:.%]+"))) {
            return null;
        }
        return normalized;
    }

    private static String nonEmpty(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private static String limit(String value, int max) {
        return value == null ? "" : value.length() <= max ? value : value.substring(0, max);
    }

    private static String limitOrNull(String value, int max) {
        return value == null ? null : limit(value, max);
    }

    public static final class SearchResult {
        private final String root;
        private final LinkedHashMap<String, Account> accounts;
        private final Map<String, PathStep> paths;
        private final boolean truncated;
        private final long searchDays;
        private final String error;

        private SearchResult(String root, LinkedHashMap<String, Account> accounts,
                             Map<String, PathStep> paths, boolean truncated, long searchDays) {
            this.root = root;
            this.accounts = accounts;
            this.paths = paths;
            this.truncated = truncated;
            this.searchDays = searchDays;
            this.error = null;
        }

        private SearchResult(String error) {
            this.root = null;
            this.accounts = new LinkedHashMap<>();
            this.paths = Collections.emptyMap();
            this.truncated = false;
            this.searchDays = 0;
            this.error = error;
        }

        public static SearchResult error(String error) { return new SearchResult(error); }
        public String getRoot() { return root; }
        public Map<String, Account> getAccounts() { return Collections.unmodifiableMap(accounts); }
        public Account getAccount(String key) { return accounts.get(key); }
        public boolean isTruncated() { return truncated; }
        public long getSearchDays() { return searchDays; }
        public String getError() { return error; }

        public List<String> getPath(String key) {
            List<String> path = new ArrayList<>();
            String current = key;
            Set<String> visited = new HashSet<>();
            while (current != null && visited.add(current)) {
                path.add(current);
                PathStep step = paths.get(current);
                current = step == null ? null : step.parent;
            }
            Collections.reverse(path);
            return path;
        }

        public PathStep getPathStep(String key) { return paths.get(key); }
    }

    public static final class Account {
        private final String subjectKey;
        private String uuid;
        private String playerName;
        private final Map<String, IpHistoryEntry> entries = new LinkedHashMap<>();

        private Account(String subjectKey) { this.subjectKey = subjectKey; }

        private void addAll(List<IpHistoryEntry> records) {
            for (IpHistoryEntry entry : records) {
                add(entry);
            }
        }

        private void add(IpHistoryEntry entry) {
            if (entry == null) {
                return;
            }
            IpHistoryEntry previous = entries.get(entry.getIpAddress());
            if (previous == null || entry.getLastSeen() > previous.getLastSeen()) {
                entries.put(entry.getIpAddress(), entry);
            }
            if (entry.getUuid() != null) {
                uuid = entry.getUuid();
            }
            if (playerName == null || entry.getLastSeen() >= latestSeen()) {
                playerName = entry.getPlayerName();
            }
        }

        private void finish() {
            if (playerName == null) {
                playerName = subjectKey;
            }
        }

        private long latestSeen() {
            long latest = Long.MIN_VALUE;
            for (IpHistoryEntry entry : entries.values()) {
                latest = Math.max(latest, entry.getLastSeen());
            }
            return latest;
        }

        private List<IpHistoryEntry> getEntries() { return new ArrayList<>(entries.values()); }
        public String getSubjectKey() { return subjectKey; }
        public String getUuid() { return uuid; }
        public String getPlayerName() { return playerName; }
        public List<IpHistoryEntry> getIpEntries() { return Collections.unmodifiableList(getEntries()); }
        public boolean isUuidKnown() { return uuid != null; }
    }

    public static final class PathStep {
        private final String parent;
        private final String ip;
        private final long firstSeen;
        private final long lastSeen;

        private PathStep(String parent, String ip, long firstSeen, long lastSeen) {
            this.parent = parent;
            this.ip = ip;
            this.firstSeen = firstSeen;
            this.lastSeen = lastSeen;
        }

        public String getParent() { return parent; }
        public String getIp() { return ip; }
        public long getFirstSeen() { return firstSeen; }
        public long getLastSeen() { return lastSeen; }
    }

}
