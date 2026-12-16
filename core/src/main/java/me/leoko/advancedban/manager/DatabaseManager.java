package me.leoko.advancedban.manager;

import com.zaxxer.hikari.HikariDataSource;
import me.leoko.advancedban.Universal;
import me.leoko.advancedban.utils.DynamicDataSource;
import me.leoko.advancedban.utils.PunishmentType;
import me.leoko.advancedban.utils.SQLQuery;

import javax.sql.rowset.CachedRowSet;
import javax.sql.rowset.RowSetFactory;
import javax.sql.rowset.RowSetProvider;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * The Database Manager is used to interact directly with the database is use.<br>
 * Will automatically direct the requests to either MySQL or HSQLDB.
 * <br><br>
 * Looking to request {@link me.leoko.advancedban.utils.Punishment Punishments} from the Database?
 * Use {@link PunishmentManager#getPunishments(SQLQuery, Object...)} or
 * {@link PunishmentManager#getPunishmentFromResultSet(ResultSet)} for already parsed data.
 */
public class DatabaseManager {

    private HikariDataSource dataSource;
    private boolean useMySQL;

    private RowSetFactory factory;
    private final Object[] punishmentCreationLocks = new Object[64];
    
    private static DatabaseManager instance = null;

    public DatabaseManager() {
        for (int i = 0; i < punishmentCreationLocks.length; i++) {
            punishmentCreationLocks[i] = new Object();
        }
    }

    /**
     * Get the instance of the command manager
     *
     * @return the database manager instance
     */
    public static synchronized DatabaseManager get() {
        return instance == null ? instance = new DatabaseManager() : instance;
    }

    /**
     * Initially connects to the database and sets up the required tables of they don't already exist.
     *
     * @param useMySQLServer whether to preferably use MySQL (uses HSQLDB as fallback)
     */
    public void setup(boolean useMySQLServer) {
        if (!authorityAccessAllowed()) {
            Universal.get().log("Refused to initialize punishment storage on an Agent node.");
            return;
        }
        useMySQL = useMySQLServer;

        try {
            dataSource = new DynamicDataSource(useMySQL).generateDataSource();
        } catch (ClassNotFoundException ex) {
            Universal.get().log("§cERROR: Failed to configure data source!");
            Universal.get().debug(ex.getMessage());
            return;
        }

        executeStatement(SQLQuery.CREATE_TABLE_PUNISHMENT);
        executeStatement(SQLQuery.CREATE_TABLE_PUNISHMENT_HISTORY);
        executeStatement(SQLQuery.CREATE_TABLE_IP_HISTORY);
        executeStatement(SQLQuery.CREATE_TABLE_IP_HISTORY_IMPORTS);
        executeStatement(SQLQuery.CREATE_TABLE_IP_HISTORY_IMPORT_JOBS);
        executeStatement(SQLQuery.CREATE_TABLE_IP_HISTORY_IMPORT_RECORDS);
        executeStatement(SQLQuery.CREATE_TABLE_IP_HISTORY_IMPORTED_OBSERVATIONS);
        ensureImportedObservationSourceTimeColumn();
        ensureIpAddressColumnCapacity();
    }

    /** Expands legacy UUID columns so they can also hold full IPv6 addresses. */
    private void ensureIpAddressColumnCapacity() {
        HikariDataSource activeDataSource = dataSource;
        if (activeDataSource == null) {
            return;
        }
        try (Connection connection = activeDataSource.getConnection()) {
            ensureColumnCapacity(connection, "Punishments", "uuid");
            ensureColumnCapacity(connection, "PunishmentHistory", "uuid");
        } catch (SQLException | RuntimeException exception) {
            Universal.get().log("Could not expand AdvancedBan UUID columns for IPv6 addresses; IPv6 IP bans may fail.");
            Universal.get().debugException(exception);
        }
    }

    private void ensureColumnCapacity(Connection connection, String table, String column) throws SQLException {
        int size = getColumnSize(connection.getMetaData(), connection.getCatalog(), table, column);
        if (size >= 45) {
            return;
        }
        String statement = useMySQL
                ? "ALTER TABLE `" + table + "` MODIFY COLUMN `" + column + "` VARCHAR(45) NULL DEFAULT NULL"
                : "ALTER TABLE " + table + " ALTER COLUMN " + column + " SET DATA TYPE VARCHAR(45)";
        try (PreparedStatement alter = connection.prepareStatement(statement)) {
            alter.executeUpdate();
        }
    }

    private int getColumnSize(DatabaseMetaData metadata, String catalog, String table, String column)
            throws SQLException {
        String[] tableNames = {table, table.toUpperCase(Locale.ROOT), table.toLowerCase(Locale.ROOT)};
        String[] columnNames = {column, column.toUpperCase(Locale.ROOT), column.toLowerCase(Locale.ROOT)};
        for (String tableName : tableNames) {
            for (String columnName : columnNames) {
                try (ResultSet columns = metadata.getColumns(catalog, null, tableName, columnName)) {
                    if (columns.next()) {
                        return columns.getInt("COLUMN_SIZE");
                    }
                }
            }
        }
        throw new SQLException("Could not find " + table + "." + column + " after schema initialization");
    }

    /**
     * Shuts down the HSQLDB if used.
     */
    public synchronized void shutdown() {
        HikariDataSource activeDataSource = dataSource;
        if (activeDataSource == null) {
            return;
        }
        dataSource = null;

        if (!useMySQL) {
            try(Connection connection = activeDataSource.getConnection(); final PreparedStatement statement = connection.prepareStatement("SHUTDOWN")){
                statement.execute();
            }catch (SQLException exc){
                Universal.get().log("An unexpected error has occurred turning off the database");
                Universal.get().debugException(exc);
            }
        }

        activeDataSource.close();
    }
    
    private CachedRowSet createCachedRowSet() throws SQLException {
    	if (factory == null) {
    		factory = RowSetProvider.newFactory();
    	}
    	return factory.createCachedRowSet();
    }

    /**
     * Execute a sql statement without any results.
     *
     * @param sql        the sql statement
     * @param parameters the parameters
     */
    public void executeStatement(SQLQuery sql, Object... parameters) {
        if (!authorityAccessAllowed()) {
            return;
        }
        executeStatement(sql, false, parameters);
    }

    /**
     * Executes an update and reports whether it reached the database.
     * The legacy void method remains available for API compatibility.
     */
    public synchronized boolean executeStatementChecked(SQLQuery sql, Object... parameters) {
        if (!authorityAccessAllowed() || dataSource == null) {
            return false;
        }
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            setParameters(statement, parameters);
            return statement.executeUpdate() > 0;
        } catch (SQLException | RuntimeException exception) {
            Universal.get().log("An unexpected error has occurred updating the database");
            Universal.get().debugException(exception);
            return false;
        }
    }

    /**
     * Execute a sql statement.
     *
     * @param sql        the sql statement
     * @param parameters the parameters
     * @return the result set
     */
    public ResultSet executeResultStatement(SQLQuery sql, Object... parameters) {
        if (!authorityAccessAllowed()) {
            return null;
        }
        return executeStatement(sql, true, parameters);
    }

    /**
     * Persists a punishment and its history entry in one transaction.
     *
     * @return the active punishment id, {@code -1} for a successfully stored
     *         kick, or {@code null} when nothing was committed
     */
    public synchronized Integer createPunishment(boolean kick, Object... parameters) {
        PunishmentCreationResult result = createPunishmentWithHistory(kick, parameters);
        return result.getStatus() == PunishmentCreationResult.Status.CREATED ? result.getId() : null;
    }

    public synchronized PunishmentCreationResult createPunishmentWithHistory(boolean kick, Object... parameters) {
        if (!authorityAccessAllowed() || dataSource == null) {
            return PunishmentCreationResult.failed();
        }

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                PunishmentCreationResult result = persistPunishment(connection, kick, parameters);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                throw exception;
            }
        } catch (SQLException | RuntimeException exception) {
            Universal.get().log("An unexpected error has occurred saving a punishment in the database");
            Universal.get().debugException(exception);
            return PunishmentCreationResult.failed();
        }
    }

    /**
     * Checks and creates a command-level BAN/MUTE using one database connection.
     * MySQL advisory locks extend the operation to other upgraded proxy
     * instances without changing the 2.3.0 schema.
     */
    public PunishmentCreationResult createPunishmentIfAbsent(boolean kick, String target,
                                                              PunishmentType type, long now,
                                                              Object... parameters) {
        return createPunishmentIfAbsent(kick, target, null, type, now, parameters);
    }

    /**
     * Checks and creates a command-level account BAN/MUTE while also checking
     * a pre-UUID player-name key left by older AdvancedBan versions.
     */
    public PunishmentCreationResult createPunishmentIfAbsent(boolean kick, String target,
                                                              String legacyTarget, PunishmentType type, long now,
                                                              Object... parameters) {
        HikariDataSource activeDataSource = dataSource;
        if (!authorityAccessAllowed() || activeDataSource == null || target == null || type == null) {
            return PunishmentCreationResult.failed();
        }
        String lockName = "advancedban:" + type.getBasic().name() + ':' + target;
        Object localLock = punishmentCreationLocks[(lockName.hashCode() & Integer.MAX_VALUE)
                % punishmentCreationLocks.length];
        synchronized (localLock) {
            Connection connection = null;
            boolean mysqlLockAcquired = false;
            try {
                connection = activeDataSource.getConnection();
                if (useMySQL) {
                    try (PreparedStatement acquire = connection.prepareStatement("SELECT GET_LOCK(?, 10)")) {
                        acquire.setString(1, lockName);
                        try (ResultSet result = acquire.executeQuery()) {
                            if (!result.next() || result.getInt(1) != 1) {
                                Universal.get().log("Timed out waiting for the punishment creation lock.");
                                return PunishmentCreationResult.failed();
                            }
                            mysqlLockAcquired = true;
                        }
                    }
                }

                connection.setAutoCommit(false);
                try {
                    if (hasActivePunishment(connection, target, legacyTarget, type.getBasic(), now)) {
                        connection.rollback();
                        return PunishmentCreationResult.alreadyActive();
                    }
                    PunishmentCreationResult result = persistPunishment(connection, kick, parameters);
                    connection.commit();
                    return result;
                } catch (SQLException | RuntimeException exception) {
                    rollback(connection, exception);
                    throw exception;
                }
            } catch (SQLException | RuntimeException exception) {
                Universal.get().log("An unexpected error has occurred creating a locked punishment");
                Universal.get().debugException(exception);
                return PunishmentCreationResult.failed();
            } finally {
                if (connection != null) {
                    if (mysqlLockAcquired && !releaseMysqlLock(connection, lockName)) {
                        try {
                            activeDataSource.evictConnection(connection);
                        } catch (RuntimeException exception) {
                            Universal.get().debugException(exception);
                        }
                    }
                    try {
                        connection.close();
                    } catch (SQLException exception) {
                        Universal.get().debugSqlException(exception);
                    }
                }
            }
        }
    }

    private PunishmentCreationResult persistPunishment(Connection connection, boolean kick, Object... parameters) throws SQLException {
        // Kicks only insert history, so the two tables have independent ID sequences.
        int historyId;
        try (PreparedStatement history = connection.prepareStatement(
                SQLQuery.INSERT_PUNISHMENT_HISTORY.toString(), Statement.RETURN_GENERATED_KEYS)) {
            setParameters(history, parameters);
            history.executeUpdate();
            try (ResultSet keys = history.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("Inserted punishment history ID was unavailable");
                }
                historyId = keys.getInt(1);
            }
        }

        int punishmentId = -1;
        if (!kick) {
            try (PreparedStatement current = connection.prepareStatement(
                    SQLQuery.INSERT_PUNISHMENT.toString(), Statement.RETURN_GENERATED_KEYS)) {
                setParameters(current, parameters);
                current.executeUpdate();
                try (ResultSet keys = current.getGeneratedKeys()) {
                    if (keys.next()) {
                        punishmentId = keys.getInt(1);
                    }
                }
            }

            if (punishmentId == -1) {
                try (PreparedStatement select = connection.prepareStatement(SQLQuery.SELECT_EXACT_PUNISHMENT.toString())) {
                    select.setObject(1, parameters[1]);
                    select.setObject(2, parameters[5]);
                    select.setObject(3, parameters[4]);
                    try (ResultSet result = select.executeQuery()) {
                        if (!result.next()) {
                            throw new SQLException("Inserted punishment could not be read back");
                        }
                        punishmentId = result.getInt("id");
                    }
                }
            }
        }
        return new PunishmentCreationResult(PunishmentCreationResult.Status.CREATED, punishmentId, historyId);
    }

    private boolean hasActivePunishment(Connection connection, String target, String legacyTarget,
                                        PunishmentType type, long now) throws SQLException {
        String types = type == PunishmentType.BAN
                ? "('BAN','TEMP_BAN','IP_BAN','TEMP_IP_BAN')"
                : "('MUTE','TEMP_MUTE')";
        String table = useMySQL ? "`Punishments`" : "Punishments";
        String uuidColumn = useMySQL ? "`uuid`" : "uuid";
        String punishmentTypeColumn = useMySQL ? "`punishmentType`" : "punishmentType";
        String endColumn = useMySQL ? "`end`" : "end";
        boolean hasLegacyTarget = legacyTarget != null && !legacyTarget.equals(target);
        String targetCondition = hasLegacyTarget ? uuidColumn + " IN (?, ?)" : uuidColumn + " = ?";
        String query = "SELECT id FROM " + table
                + " WHERE " + targetCondition + " AND " + punishmentTypeColumn + " IN " + types
                + " AND (" + endColumn + " = -1 OR " + endColumn + " > ?)";
        try (PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setString(1, target);
            if (hasLegacyTarget) {
                statement.setString(2, legacyTarget);
                statement.setLong(3, now);
            } else {
                statement.setLong(2, now);
            }
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    private boolean releaseMysqlLock(Connection connection, String lockName) {
        try (PreparedStatement release = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
            release.setString(1, lockName);
            try (ResultSet result = release.executeQuery()) {
                return result.next() && result.getInt(1) == 1;
            }
        } catch (SQLException exception) {
            Universal.get().debugSqlException(exception);
            return false;
        }
    }

    private static void rollback(Connection connection, Exception exception) {
        try {
            connection.rollback();
        } catch (SQLException rollbackException) {
            exception.addSuppressed(rollbackException);
        }
    }

    public static final class PunishmentCreationResult {
        public enum Status {
            CREATED,
            ALREADY_ACTIVE,
            FAILED
        }

        private final Status status;
        private final int id;
        private final int historyId;

        private PunishmentCreationResult(Status status, int id, int historyId) {
            this.status = status;
            this.id = id;
            this.historyId = historyId;
        }

        public static PunishmentCreationResult created(int id) {
            return new PunishmentCreationResult(Status.CREATED, id, -1);
        }

        public static PunishmentCreationResult alreadyActive() {
            return new PunishmentCreationResult(Status.ALREADY_ACTIVE, -1, -1);
        }

        public static PunishmentCreationResult failed() {
            return new PunishmentCreationResult(Status.FAILED, -1, -1);
        }

        public Status getStatus() {
            return status;
        }

        public int getId() {
            return id;
        }

        public int getHistoryId() {
            return historyId;
        }
    }

    /**
     * Deletes a group of current punishments as one transaction.
     * No cache or event state is changed by this method.
     */
    public synchronized boolean deletePunishmentsAtomically(Collection<Integer> ids) {
        if (!authorityAccessAllowed() || dataSource == null || ids == null || ids.isEmpty()) {
            return false;
        }

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(SQLQuery.DELETE_PUNISHMENT.toString())) {
                for (Integer id : ids) {
                    if (id == null) {
                        throw new SQLException("Punishment id must not be null");
                    }
                    statement.setInt(1, id);
                    if (statement.executeUpdate() != 1) {
                        throw new SQLException("Punishment " + id + " was not deleted");
                    }
                }
                connection.commit();
                return true;
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                throw exception;
            }
        } catch (SQLException | RuntimeException exception) {
            Universal.get().log("An unexpected error has occurred deleting punishments from the database");
            Universal.get().debugException(exception);
            return false;
        }
    }

    /** Store a login observation, aggregating it by stable account key and exact IP. */
    public synchronized boolean recordIpHistory(IpHistoryEntry entry) {
        return mergeIpHistory(entry, false, null);
    }

    /** Import one legacy row exactly once. The marker and merged observation commit atomically. */
    public synchronized boolean importIpHistory(IpHistoryEntry entry, String importKey) {
        return mergeIpHistory(entry, true, importKey);
    }

    public synchronized boolean hasIpHistoryImport(String importKey) {
        if (!authorityAccessAllowed() || dataSource == null || importKey == null) {
            return false;
        }
        String imports = useMySQL ? "`IPHistoryImports`" : "IPHistoryImports";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT importKey FROM " + imports + " WHERE importKey=?")) {
            statement.setString(1, importKey);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        } catch (SQLException exception) {
            return false;
        }
    }

    private boolean mergeIpHistory(IpHistoryEntry entry, boolean imported, String importKey) {
        if (!authorityAccessAllowed() || dataSource == null || entry == null
                || entry.getSubjectKey() == null || entry.getSubjectKey().length() > 96
                || entry.getPlayerName() == null || entry.getPlayerName().length() > 64
                || entry.getIpAddress() == null || entry.getIpAddress().length() > 64
                || entry.getServerId() == null || entry.getServerId().length() > 128
                || entry.getSource() == null || entry.getSource().length() > 16
                || entry.getLoginCount() < 1 || imported && (importKey == null || importKey.length() > 64)) {
            return false;
        }
        String table = useMySQL ? "`IPHistory`" : "IPHistory";
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                if (imported) {
                    String imports = useMySQL ? "`IPHistoryImports`" : "IPHistoryImports";
                    String marker = useMySQL ? "`importKey`" : "importKey";
                    try (PreparedStatement exists = connection.prepareStatement(
                            "SELECT " + marker + " FROM " + imports + " WHERE " + marker + " = ?")) {
                        exists.setString(1, importKey);
                        try (ResultSet result = exists.executeQuery()) {
                            if (result.next()) {
                                connection.rollback();
                                return false;
                            }
                        }
                    }
                    try (PreparedStatement insertMarker = connection.prepareStatement(
                            "INSERT INTO " + imports + " (" + marker + ") VALUES (?)")) {
                        insertMarker.setString(1, importKey);
                        insertMarker.executeUpdate();
                    }
                }

                String subject = useMySQL ? "`subjectKey`" : "subjectKey";
                String address = useMySQL ? "`ipAddress`" : "ipAddress";
                long firstSeen = entry.getFirstSeen();
                long lastSeen = entry.getLastSeen();
                long loginCount = entry.getLoginCount();
                try (PreparedStatement select = connection.prepareStatement(
                        "SELECT firstSeen, lastSeen, loginCount FROM " + table + " WHERE "
                                + subject + " = ? AND " + address + " = ?")) {
                    select.setString(1, entry.getSubjectKey());
                    select.setString(2, entry.getIpAddress());
                    try (ResultSet result = select.executeQuery()) {
                        if (result.next()) {
                            firstSeen = Math.min(firstSeen, result.getLong("firstSeen"));
                            lastSeen = Math.max(lastSeen, result.getLong("lastSeen"));
                            loginCount = Math.addExact(loginCount, result.getLong("loginCount"));
                            String update = "UPDATE " + table + " SET uuid=?, playerName=?, firstSeen=?, lastSeen=?,"
                                    + " loginCount=?, serverId=?, source=?, city=COALESCE(?, city),"
                                    + " region=COALESCE(?, region), country=COALESCE(?, country),"
                                    + " loc=COALESCE(?, loc), org=COALESCE(?, org), postal=COALESCE(?, postal),"
                                    + " timezone=COALESCE(?, timezone) WHERE " + subject + "=? AND " + address + "=?";
                            try (PreparedStatement statement = connection.prepareStatement(update)) {
                                bindIpHistoryUpdate(statement, entry, firstSeen, lastSeen, loginCount);
                                statement.setString(15, entry.getSubjectKey());
                                statement.setString(16, entry.getIpAddress());
                                statement.executeUpdate();
                            }
                            connection.commit();
                            return true;
                        }
                    }
                }
                String insert = "INSERT INTO " + table + " (subjectKey,uuid,playerName,ipAddress,firstSeen,lastSeen,"
                        + "loginCount,serverId,source,city,region,country,loc,org,postal,timezone)"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
                try (PreparedStatement statement = connection.prepareStatement(insert)) {
                    statement.setString(1, entry.getSubjectKey());
                    statement.setString(2, entry.getUuid());
                    statement.setString(3, entry.getPlayerName());
                    statement.setString(4, entry.getIpAddress());
                    statement.setLong(5, firstSeen);
                    statement.setLong(6, lastSeen);
                    statement.setLong(7, loginCount);
                    statement.setString(8, entry.getServerId());
                    statement.setString(9, entry.getSource());
                    statement.setString(10, entry.getCity());
                    statement.setString(11, entry.getRegion());
                    statement.setString(12, entry.getCountry());
                    statement.setString(13, entry.getLocation());
                    statement.setString(14, entry.getOrganization());
                    statement.setString(15, entry.getPostal());
                    statement.setString(16, entry.getTimezone());
                    statement.executeUpdate();
                }
                connection.commit();
                return true;
            } catch (SQLException | RuntimeException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                throw exception;
            }
        } catch (SQLException | RuntimeException exception) {
            Universal.get().log("An IP history database operation failed.");
            Universal.get().debugException(exception);
            return false;
        }
    }

    private static void bindIpHistoryUpdate(PreparedStatement statement, IpHistoryEntry entry,
                                            long firstSeen, long lastSeen, long loginCount) throws SQLException {
        statement.setString(1, entry.getUuid());
        statement.setString(2, entry.getPlayerName());
        statement.setLong(3, firstSeen);
        statement.setLong(4, lastSeen);
        statement.setLong(5, loginCount);
        statement.setString(6, entry.getServerId());
        statement.setString(7, entry.getSource());
        statement.setString(8, entry.getCity());
        statement.setString(9, entry.getRegion());
        statement.setString(10, entry.getCountry());
        statement.setString(11, entry.getLocation());
        statement.setString(12, entry.getOrganization());
        statement.setString(13, entry.getPostal());
        statement.setString(14, entry.getTimezone());
    }

    public synchronized List<IpHistoryEntry> getIpHistoryBySubject(String subjectKey, long since) {
        return selectIpHistory("subjectKey = ? AND lastSeen >= ?", subjectKey, since);
    }

    public synchronized List<IpHistoryEntry> getIpHistoryByAddress(String ipAddress, long since) {
        return selectIpHistory("ipAddress = ? AND lastSeen >= ?", ipAddress, since);
    }

    /** Each (subjectKey, ipAddress) pair has one row, even after repeated logins. */
    public synchronized List<IpAddressSummary> listIpAddresses(int offset, int limit) {
        if (!authorityAccessAllowed() || dataSource == null) {
            return null;
        }
        String table = useMySQL ? "`IPHistory`" : "IPHistory";
        String sql = "SELECT ipAddress, COUNT(*), MAX(lastSeen) FROM " + table
                + " WHERE lastSeen >= ? GROUP BY ipAddress"
                + " ORDER BY MAX(lastSeen) DESC, ipAddress ASC LIMIT ? OFFSET ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, IpHistoryManager.get().searchCutoff());
            statement.setInt(2, limit);
            statement.setInt(3, offset);
            try (ResultSet result = statement.executeQuery()) {
                List<IpAddressSummary> addresses = new ArrayList<>();
                while (result.next()) {
                    addresses.add(new IpAddressSummary(result.getString(1), result.getLong(2), result.getLong(3)));
                }
                return addresses;
            }
        } catch (SQLException exception) {
            Universal.get().log("Failed to list recorded IP addresses.");
            Universal.get().debugException(exception);
            return null;
        }
    }

    public static final class IpAddressSummary {
        private final String address;
        private final long accountCount;
        private final long lastSeen;

        private IpAddressSummary(String address, long accountCount, long lastSeen) {
            this.address = address;
            this.accountCount = accountCount;
            this.lastSeen = lastSeen;
        }

        public String getAddress() { return address; }
        public long getAccountCount() { return accountCount; }
        public long getLastSeen() { return lastSeen; }
    }

    public synchronized List<IpHistoryEntry> getIpHistoryByName(String name, long since) {
        return selectIpHistory("LOWER(playerName) = LOWER(?) AND lastSeen >= ?", name, since);
    }

    private List<IpHistoryEntry> selectIpHistory(String where, Object... parameters) {
        if (!authorityAccessAllowed() || dataSource == null) {
            return new ArrayList<>();
        }
        String table = useMySQL ? "`IPHistory`" : "IPHistory";
        String sql = "SELECT subjectKey,uuid,playerName,ipAddress,firstSeen,lastSeen,loginCount,serverId,source,"
                + "city,region,country,loc,org,postal,timezone FROM " + table + " WHERE " + where;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            setParameters(statement, parameters);
            try (ResultSet result = statement.executeQuery()) {
                List<IpHistoryEntry> rows = new ArrayList<>();
                while (result.next()) {
                    rows.add(new IpHistoryEntry(result.getString("subjectKey"), result.getString("uuid"),
                            result.getString("playerName"), result.getString("ipAddress"),
                            result.getLong("firstSeen"), result.getLong("lastSeen"),
                            result.getLong("loginCount"), result.getString("serverId"),
                            result.getString("source"), result.getString("city"),
                            result.getString("region"), result.getString("country"),
                            result.getString("loc"), result.getString("org"),
                            result.getString("postal"), result.getString("timezone")));
                }
                return rows;
            }
        } catch (SQLException | RuntimeException exception) {
            Universal.get().log("An IP history database query failed.");
            Universal.get().debugException(exception);
            return new ArrayList<>();
        }
    }

    public synchronized boolean updateIpHistoryGeo(String ipAddress, IpHistoryEntry geo) {
        if (!authorityAccessAllowed() || dataSource == null || ipAddress == null || geo == null) {
            return false;
        }
        String table = useMySQL ? "`IPHistory`" : "IPHistory";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("UPDATE " + table
                     + " SET city=?,region=?,country=?,loc=?,org=?,postal=?,timezone=? WHERE ipAddress=?")) {
            statement.setString(1, geo.getCity());
            statement.setString(2, geo.getRegion());
            statement.setString(3, geo.getCountry());
            statement.setString(4, geo.getLocation());
            statement.setString(5, geo.getOrganization());
            statement.setString(6, geo.getPostal());
            statement.setString(7, geo.getTimezone());
            statement.setString(8, ipAddress);
            statement.executeUpdate();
            return true;
        } catch (SQLException exception) {
            Universal.get().log("An IP history GeoIP update failed.");
            Universal.get().debugException(exception);
            return false;
        }
    }

    public synchronized boolean hasIpHistoryGeo(String ipAddress) {
        if (!authorityAccessAllowed() || dataSource == null || ipAddress == null) {
            return false;
        }
        String table = useMySQL ? "`IPHistory`" : "IPHistory";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT ipAddress FROM " + table
                     + " WHERE ipAddress=? AND (country IS NOT NULL OR loc IS NOT NULL)")) {
            statement.setString(1, ipAddress);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        } catch (SQLException exception) {
            return false;
        }
    }

    public synchronized boolean purgeIpHistoryBefore(long cutoff) {
        if (!authorityAccessAllowed() || dataSource == null) {
            return false;
        }
        String table = useMySQL ? "`IPHistory`" : "IPHistory";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("DELETE FROM " + table + " WHERE lastSeen < ?")) {
            statement.setLong(1, cutoff);
            statement.executeUpdate();
            return true;
        } catch (SQLException exception) {
            Universal.get().log("An IP history retention cleanup failed.");
            Universal.get().debugException(exception);
            return false;
        }
    }

    public synchronized boolean deleteIpHistoryBySubject(String subjectKey) {
        if (!authorityAccessAllowed() || dataSource == null || subjectKey == null) {
            return false;
        }
        String table = useMySQL ? "`IPHistory`" : "IPHistory";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "DELETE FROM " + table + " WHERE subjectKey=?")) {
            statement.setString(1, subjectKey);
            statement.executeUpdate();
            return true;
        } catch (SQLException exception) {
            Universal.get().log("Could not clean up resolved legacy IP history.");
            Universal.get().debugException(exception);
            return false;
        }
    }

    public synchronized boolean saveIpHistoryImportJob(IpHistoryImportJob job) {
        if (!authorityAccessAllowed() || dataSource == null || job == null
                || job.getSourceId() == null || job.getSourceId().length() > 64
                || job.getSourcePath() == null || job.getSourcePath().length() > 512
                || job.getSnapshotPath() == null || job.getSnapshotPath().length() > 1024
                || job.getStatus() == null || job.getLastError() != null && job.getLastError().length() > 1024) {
            return false;
        }
        String selectSql = "SELECT sourceId FROM IPHistoryImportJobs WHERE sourceId=?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement select = connection.prepareStatement(selectSql)) {
            select.setString(1, job.getSourceId());
            boolean exists;
            try (ResultSet result = select.executeQuery()) {
                exists = result.next();
            }
            String sql = exists
                    ? "UPDATE IPHistoryImportJobs SET sourcePath=?,snapshotPath=?,status=?,totalRows=?,cursorRowId=?"
                    + ",readCount=?,insertCount=?,skipCount=?,errorCount=?,unresolvedCount=?,conflictCount=?"
                    + ",startedAt=?,updatedAt=?,finishedAt=?,lastError=? WHERE sourceId=?"
                    : "INSERT INTO IPHistoryImportJobs (sourcePath,snapshotPath,status,totalRows,cursorRowId,readCount"
                    + ",insertCount,skipCount,errorCount,unresolvedCount,conflictCount,startedAt,updatedAt,finishedAt"
                    + ",lastError,sourceId) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                bindImportJob(statement, job);
                statement.executeUpdate();
                return true;
            }
        } catch (SQLException exception) {
            Universal.get().log("An IP history import progress write failed.");
            Universal.get().debugException(exception);
            return false;
        }
    }

    private static void bindImportJob(PreparedStatement statement, IpHistoryImportJob job) throws SQLException {
        statement.setString(1, job.getSourcePath());
        statement.setString(2, job.getSnapshotPath());
        statement.setString(3, job.getStatus());
        statement.setLong(4, job.getTotalRows());
        statement.setLong(5, job.getCursorRowId());
        statement.setLong(6, job.getReadCount());
        statement.setLong(7, job.getInsertCount());
        statement.setLong(8, job.getSkipCount());
        statement.setLong(9, job.getErrorCount());
        statement.setLong(10, job.getUnresolvedCount());
        statement.setLong(11, job.getConflictCount());
        statement.setLong(12, job.getStartedAt());
        statement.setLong(13, job.getUpdatedAt());
        statement.setLong(14, job.getFinishedAt());
        statement.setString(15, job.getLastError());
        statement.setString(16, job.getSourceId());
    }

    public synchronized IpHistoryImportJob getIpHistoryImportJob(String sourceId) {
        if (!authorityAccessAllowed() || dataSource == null || sourceId == null) return null;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT * FROM IPHistoryImportJobs WHERE sourceId=?")) {
            statement.setString(1, sourceId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? readIpHistoryImportJob(result) : null;
            }
        } catch (SQLException exception) {
            Universal.get().log("An IP history import progress query failed.");
            Universal.get().debugException(exception);
            return null;
        }
    }

    public synchronized IpHistoryImportJob getLatestIpHistoryImportJob() {
        if (!authorityAccessAllowed() || dataSource == null) return null;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT * FROM IPHistoryImportJobs ORDER BY updatedAt DESC")) {
            statement.setMaxRows(1);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? readIpHistoryImportJob(result) : null;
            }
        } catch (SQLException exception) {
            Universal.get().log("An IP history import progress query failed.");
            Universal.get().debugException(exception);
            return null;
        }
    }

    private static IpHistoryImportJob readIpHistoryImportJob(ResultSet result) throws SQLException {
        return new IpHistoryImportJob(result.getString("sourceId"), result.getString("sourcePath"),
                result.getString("snapshotPath"), result.getString("status"), result.getLong("totalRows"),
                result.getLong("cursorRowId"), result.getLong("readCount"), result.getLong("insertCount"),
                result.getLong("skipCount"), result.getLong("errorCount"), result.getLong("unresolvedCount"),
                result.getLong("conflictCount"), result.getLong("startedAt"), result.getLong("updatedAt"),
                result.getLong("finishedAt"), result.getString("lastError"));
    }

    public synchronized IpHistoryImportRecord getIpHistoryImportRecord(String sourceId, String recordId) {
        if (!authorityAccessAllowed() || dataSource == null || sourceId == null || recordId == null) return null;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT fingerprint,status,errorText FROM IPHistoryImportRecords WHERE sourceId=? AND recordId=?")) {
            statement.setString(1, sourceId);
            statement.setString(2, recordId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new IpHistoryImportRecord(result.getString("fingerprint"),
                        result.getString("status"), result.getString("errorText")) : null;
            }
        } catch (SQLException exception) {
            Universal.get().log("An IP history import record query failed.");
            Universal.get().debugException(exception);
            return null;
        }
    }

    public synchronized boolean saveIpHistoryImportRecord(String sourceId, String recordId,
                                                           String fingerprint, String status, String error) {
        if (!authorityAccessAllowed() || dataSource == null || sourceId == null || sourceId.length() > 64
                || recordId == null || recordId.length() > 32 || fingerprint == null || fingerprint.length() > 64
                || status == null || status.length() > 24 || error != null && error.length() > 1024) return false;
        IpHistoryImportRecord existing = getIpHistoryImportRecord(sourceId, recordId);
        String sql = existing == null
                ? "INSERT INTO IPHistoryImportRecords (sourceId,recordId,fingerprint,status,errorText,updatedAt) VALUES (?,?,?,?,?,?)"
                : "UPDATE IPHistoryImportRecords SET fingerprint=?,status=?,errorText=?,updatedAt=? WHERE sourceId=? AND recordId=?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            long now = System.currentTimeMillis();
            if (existing == null) {
                statement.setString(1, sourceId);
                statement.setString(2, recordId);
                statement.setString(3, fingerprint);
                statement.setString(4, status);
                statement.setString(5, error);
                statement.setLong(6, now);
            } else {
                statement.setString(1, fingerprint);
                statement.setString(2, status);
                statement.setString(3, error);
                statement.setLong(4, now);
                statement.setString(5, sourceId);
                statement.setString(6, recordId);
            }
            statement.executeUpdate();
            return true;
        } catch (SQLException exception) {
            Universal.get().log("An IP history import record write failed.");
            Universal.get().debugException(exception);
            return false;
        }
    }

    public synchronized List<String> getIpHistoryImportErrors(String sourceId, int maximum) {
        List<String> errors = new ArrayList<>();
        if (!authorityAccessAllowed() || dataSource == null || sourceId == null || maximum < 1) return errors;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT recordId,status,errorText FROM IPHistoryImportRecords "
                             + "WHERE sourceId=? AND status IN ('ERROR','CONFLICT') ORDER BY updatedAt DESC")) {
            statement.setString(1, sourceId);
            statement.setMaxRows(maximum);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    errors.add("rowid=" + result.getString("recordId") + " [" + result.getString("status")
                            + "] " + result.getString("errorText"));
                }
            }
        } catch (SQLException exception) {
            Universal.get().log("An IP history import error report query failed.");
            Universal.get().debugException(exception);
        }
        return errors;
    }

    /** Keeps the complete source observation separately from the group-search aggregate. */
    public synchronized boolean saveIpHistoryImportedObservation(String sourceId, String recordId,
                                                                   IpHistoryEntry entry) {
        return saveIpHistoryImportedObservation(sourceId, recordId, entry, entry == null ? null : entry.getSourceTime());
    }

    public synchronized boolean saveIpHistoryImportedObservation(String sourceId, String recordId,
                                                                   IpHistoryEntry entry, String sourceTime) {
        if (!authorityAccessAllowed() || dataSource == null || sourceId == null || sourceId.length() > 64
                || recordId == null || recordId.length() > 32 || entry == null) return false;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement exists = connection.prepareStatement(
                     "SELECT recordId FROM IPHistoryImportedObservations WHERE sourceId=? AND recordId=?")) {
            exists.setString(1, sourceId);
            exists.setString(2, recordId);
            try (ResultSet result = exists.executeQuery()) {
                if (result.next()) return true;
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO IPHistoryImportedObservations (sourceId,recordId,subjectKey,uuid,playerName,ipAddress,"
                            + "loginTime,serverId,source,city,region,country,loc,org,postal,timezone,sourceTime)"
                            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                insert.setString(1, sourceId);
                insert.setString(2, recordId);
                insert.setString(3, entry.getSubjectKey());
                insert.setString(4, entry.getUuid());
                insert.setString(5, entry.getPlayerName());
                insert.setString(6, entry.getIpAddress());
                insert.setLong(7, entry.getFirstSeen());
                insert.setString(8, entry.getServerId());
                insert.setString(9, entry.getSource());
                insert.setString(10, entry.getCity());
                insert.setString(11, entry.getRegion());
                insert.setString(12, entry.getCountry());
                insert.setString(13, entry.getLocation());
                insert.setString(14, entry.getOrganization());
                insert.setString(15, entry.getPostal());
                insert.setString(16, entry.getTimezone());
                insert.setString(17, sourceTime);
                insert.executeUpdate();
                return true;
            }
        } catch (SQLException exception) {
            Universal.get().log("An imported IP history observation could not be saved.");
            Universal.get().debugException(exception);
            return false;
        }
    }

    private void ensureImportedObservationSourceTimeColumn() {
        if (!authorityAccessAllowed() || dataSource == null) return;
        try (Connection connection = dataSource.getConnection()) {
            boolean found = false;
            try (ResultSet columns = connection.getMetaData().getColumns(null, null,
                    "IPHistoryImportedObservations", "sourceTime")) {
                found = columns.next();
            }
            if (!found) {
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("ALTER TABLE IPHistoryImportedObservations ADD COLUMN sourceTime VARCHAR(128)");
                }
            }
        } catch (SQLException exception) {
            // Some drivers uppercase unquoted table names in metadata; try case-insensitive lookup first.
            try (Connection connection = dataSource.getConnection(); ResultSet columns = connection.getMetaData()
                    .getColumns(null, null, "%", "%")) {
                while (columns.next()) {
                    if ("IPHistoryImportedObservations".equalsIgnoreCase(columns.getString("TABLE_NAME"))
                            && "sourceTime".equalsIgnoreCase(columns.getString("COLUMN_NAME"))) return;
                }
            } catch (SQLException ignored) { }
            Universal.get().log("Could not ensure imported IP source timestamp storage.");
            Universal.get().debugException(exception);
        }
    }

    /** Rebinds legacy observations only after the platform supplied a trusted UUID. */
    public synchronized boolean bindImportedIpHistorySubject(String legacySubject, String uuidSubject,
                                                              String uuid) {
        if (!authorityAccessAllowed() || dataSource == null || legacySubject == null || uuidSubject == null
                || uuid == null) return false;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE IPHistoryImportedObservations SET subjectKey=?,uuid=? WHERE subjectKey=?")) {
            statement.setString(1, uuidSubject);
            statement.setString(2, uuid);
            statement.setString(3, legacySubject);
            statement.executeUpdate();
            return true;
        } catch (SQLException exception) {
            Universal.get().log("Could not bind trusted UUID to imported IP observations.");
            Universal.get().debugException(exception);
            return false;
        }
    }

    public synchronized List<IpHistoryEntry> getImportedIpHistoryBySubject(String subjectKey, int offset, int limit) {
        return selectImportedIpHistory("subjectKey=?", offset, limit, subjectKey);
    }

    public synchronized List<IpHistoryEntry> getImportedIpHistoryByName(String name, int offset, int limit) {
        return selectImportedIpHistory("LOWER(playerName)=LOWER(?)", offset, limit, name);
    }

    public synchronized List<IpHistoryEntry> getImportedIpHistoryByAddress(String address, int offset, int limit) {
        return selectImportedIpHistory("ipAddress=?", offset, limit, address);
    }

    public synchronized long countImportedIpHistory(String whereField, String value) {
        if (!authorityAccessAllowed() || dataSource == null || value == null
                || !("subjectKey".equals(whereField) || "LOWER(playerName)".equals(whereField)
                || "ipAddress".equals(whereField))) return 0L;
        String where = "LOWER(playerName)".equals(whereField) ? "LOWER(playerName)=LOWER(?)" : whereField + "=?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM IPHistoryImportedObservations WHERE " + where)) {
            statement.setString(1, value);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getLong(1) : 0L;
            }
        } catch (SQLException exception) {
            Universal.get().log("An imported IP history count query failed.");
            Universal.get().debugException(exception);
            return 0L;
        }
    }

    public synchronized List<IpHistoryEntry> getUnresolvedImportedIpHistoryByName(String name, int offset, int limit) {
        return selectImportedIpHistory("LOWER(playerName)=LOWER(?) AND uuid IS NULL", offset, limit, name);
    }

    public synchronized long countUnresolvedImportedIpHistoryByName(String name) {
        if (!authorityAccessAllowed() || dataSource == null || name == null) return 0L;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM IPHistoryImportedObservations WHERE LOWER(playerName)=LOWER(?) AND uuid IS NULL")) {
            statement.setString(1, name);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getLong(1) : 0L;
            }
        } catch (SQLException exception) {
            Universal.get().log("An unresolved imported history count query failed.");
            Universal.get().debugException(exception);
            return 0L;
        }
    }

    private List<IpHistoryEntry> selectImportedIpHistory(String where, int offset, int limit, Object... parameters) {
        List<IpHistoryEntry> rows = new ArrayList<>();
        if (!authorityAccessAllowed() || dataSource == null || offset < 0 || limit < 1) return rows;
        String sql = "SELECT subjectKey,uuid,playerName,ipAddress,loginTime,serverId,source,city,region,country,loc,org,postal,timezone,sourceTime "
                + "FROM IPHistoryImportedObservations WHERE " + where + " ORDER BY loginTime DESC LIMIT ? OFFSET ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            setParameters(statement, parameters);
            statement.setInt(parameters.length + 1, limit);
            statement.setInt(parameters.length + 2, offset);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    long time = result.getLong("loginTime");
                    rows.add(new IpHistoryEntry(result.getString("subjectKey"), result.getString("uuid"),
                            result.getString("playerName"), result.getString("ipAddress"), time, time, 1L,
                            result.getString("serverId"), result.getString("source"), result.getString("city"),
                            result.getString("region"), result.getString("country"), result.getString("loc"),
                            result.getString("org"), result.getString("postal"), result.getString("timezone"),
                            result.getString("sourceTime")));
                }
            }
        } catch (SQLException exception) {
            Universal.get().log("An imported IP history query failed.");
            Universal.get().debugException(exception);
        }
        return rows;
    }

    public static final class IpHistoryImportRecord {
        private final String fingerprint;
        private final String status;
        private final String error;

        private IpHistoryImportRecord(String fingerprint, String status, String error) {
            this.fingerprint = fingerprint;
            this.status = status;
            this.error = error;
        }

        public String getFingerprint() { return fingerprint; }
        public String getStatus() { return status; }
        public String getError() { return error; }
    }

    private ResultSet executeStatement(SQLQuery sql, boolean result, Object... parameters) {
        return executeStatement(sql.toString(), result, parameters);
    }

    private synchronized ResultSet executeStatement(String sql, boolean result, Object... parameters) {
    	try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {

    		for (int i = 0; i < parameters.length; i++) {
    			statement.setObject(i + 1, parameters[i]);
    		}

    		if (result) {
    			CachedRowSet results = createCachedRowSet();
    			results.populate(statement.executeQuery());
    			return results;
    		}
   			statement.execute();
    	} catch (SQLException ex) {
    		Universal.get().log(
   					"An unexpected error has occurred executing an Statement in the database\n"
   							+ "Please check the plugins/AdvancedBan/logs/latest.log file and report this "
    						+ "error in: https://github.com/DevLeoko/AdvancedBan/issues"
    				);
    		Universal.get().debug("Query: \n" + sql);
    		Universal.get().debugSqlException(ex);
       	} catch (NullPointerException ex) {
            Universal.get().log(
                    "An unexpected error has occurred connecting to the database\n"
                            + "Check if your MySQL data is correct and if your MySQL-Server is online\n"
                            + "Please check the plugins/AdvancedBan/logs/latest.log file and report this "
                            + "error in: https://github.com/DevLeoko/AdvancedBan/issues"
            );
            Universal.get().debugException(ex);
        }
        return null;
    }

    private static void setParameters(PreparedStatement statement, Object... parameters) throws SQLException {
        for (int i = 0; i < parameters.length; i++) {
            statement.setObject(i + 1, parameters[i]);
        }
    }

    /**
     * Check whether there is a valid connection to the database.
     *
     * @return whether there is a valid connection
     */
    public boolean isConnectionValid() {
        return authorityAccessAllowed() && dataSource != null && dataSource.isRunning();
    }

    /**
     * Check whether MySQL is actually used.
     *
     * @return whether MySQL is used
     */
    public boolean isUseMySQL() {
        return useMySQL;
    }

    private boolean authorityAccessAllowed() {
        return Universal.get().getRuntimeRole().isAuthority();
    }
}
