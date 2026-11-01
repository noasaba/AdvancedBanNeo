package me.leoko.advancedban.utils;

import me.leoko.advancedban.manager.DatabaseManager;

/**
 * Created by Leo on 29.07.2017.
 */
public enum SQLQuery {
    CREATE_TABLE_PUNISHMENT(
            "CREATE TABLE IF NOT EXISTS `Punishments` ("+
            "`id` int NOT NULL AUTO_INCREMENT," +
            "`name` VARCHAR(16) NULL DEFAULT NULL," +
            "`uuid` VARCHAR(35) NULL DEFAULT NULL," +
            "`reason` VARCHAR(255) NULL DEFAULT NULL," +
            "`operator` VARCHAR(16) NULL DEFAULT NULL," +
            "`punishmentType` VARCHAR(16) NULL DEFAULT NULL," +
            "`start` LONG DEFAULT NULL," +
            "`end` LONG DEFAULT NULL," +
            "`calculation` VARCHAR(50) NULL DEFAULT NULL," +
            "PRIMARY KEY (`id`))",

            "CREATE TABLE IF NOT EXISTS Punishments (" +
            "id INTEGER IDENTITY PRIMARY KEY," +
            "name VARCHAR(16)," +
            "uuid VARCHAR(35)," +
            "reason VARCHAR(255)," +
            "operator VARCHAR(16)," +
            "punishmentType VARCHAR(16)," +
            "start BIGINT," +
            "end BIGINT," +
            "calculation VARCHAR(50))"
    ),
    CREATE_TABLE_PUNISHMENT_HISTORY(
            "CREATE TABLE IF NOT EXISTS `PunishmentHistory` (" +
            "`id` int NOT NULL AUTO_INCREMENT," +
            "`name` VARCHAR(16) NULL DEFAULT NULL," +
            "`uuid` VARCHAR(35) NULL DEFAULT NULL," +
            "`reason` VARCHAR(255) NULL DEFAULT NULL," +
            "`operator` VARCHAR(16) NULL DEFAULT NULL," +
            "`punishmentType` VARCHAR(16) NULL DEFAULT NULL," +
            "`start` LONG DEFAULT NULL," +
            "`end` LONG DEFAULT NULL," +
            "`calculation` VARCHAR(50) NULL DEFAULT NULL," +
            "PRIMARY KEY (`id`))",

            "CREATE TABLE IF NOT EXISTS PunishmentHistory (" +
            "id INTEGER IDENTITY PRIMARY KEY," +
            "name VARCHAR(16)," +
            "uuid VARCHAR(35)," +
            "reason VARCHAR(255)," +
            "operator VARCHAR(16)," +
            "punishmentType VARCHAR(16)," +
            "start BIGINT," +
            "end BIGINT," +
            "calculation VARCHAR(50))"
    ),
    INSERT_PUNISHMENT(
            "INSERT INTO `Punishments` " +
            "(`name`, `uuid`, `reason`, `operator`, `punishmentType`, `start`, `end`, `calculation`) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",

            "INSERT INTO Punishments " +
            "(name, uuid, reason, operator, punishmentType, start, end, calculation) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
    ),
    INSERT_PUNISHMENT_HISTORY(
            "INSERT INTO `PunishmentHistory` " +
            "(`name`, `uuid`, `reason`, `operator`, `punishmentType`, `start`, `end`, `calculation`) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",

            "INSERT INTO PunishmentHistory " +
            "(name, uuid, reason, operator, punishmentType, start, end, calculation) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
    ),
    SELECT_EXACT_PUNISHMENT(
            "SELECT * FROM `Punishments` WHERE `uuid` = ? AND `start` = ? AND `punishmentType` = ?",
            "SELECT * FROM Punishments WHERE uuid = ? AND start = ? AND punishmentType = ?"
    ),
    DELETE_PUNISHMENT(
            "DELETE FROM `Punishments` WHERE `id` = ?",
            "DELETE FROM Punishments WHERE id = ?"
    ),
    DELETE_OLD_PUNISHMENTS(
            "DELETE FROM `Punishments` WHERE `end` <= ? AND `end` != -1",
            "DELETE FROM Punishments WHERE end <= ? AND end != -1"
    ),
    SELECT_USER_PUNISHMENTS(
            "SELECT * FROM `Punishments` WHERE `uuid` = ?",
            "SELECT * FROM Punishments WHERE uuid = ?"
    ),
    SELECT_USER_PUNISHMENTS_HISTORY(
            "SELECT * FROM `PunishmentHistory` WHERE `uuid` = ?",
            "SELECT * FROM PunishmentHistory WHERE uuid = ?"
    ),
    SELECT_USER_PUNISHMENTS_WITH_IP(
            "SELECT * FROM `Punishments` WHERE `uuid` = ? OR `uuid` = ?",
            "SELECT * FROM Punishments WHERE uuid = ? OR uuid = ?"
    ),
    SELECT_USER_PUNISHMENTS_HISTORY_WITH_IP(
            "SELECT * FROM `PunishmentHistory` WHERE `uuid` = ? OR `uuid` = ?",
            "SELECT * FROM PunishmentHistory WHERE uuid = ? OR uuid = ?"
    ),
    SELECT_USER_PUNISHMENTS_HISTORY_BY_CALCULATION(
            "SELECT * FROM `PunishmentHistory` WHERE `uuid` = ? AND `calculation` = ?",
            "SELECT * FROM PunishmentHistory WHERE uuid = ? AND calculation = ?"
    ),
    UPDATE_PUNISHMENT_REASON(
            "UPDATE `Punishments` SET `reason` = ? WHERE `id` = ?",
            "UPDATE Punishments SET reason = ? WHERE id = ?"
    ),
    SELECT_PUNISHMENT_BY_ID(
            "SELECT * FROM `Punishments` WHERE `id` = ?",
            "SELECT * FROM Punishments WHERE id = ?"
    ),
    SELECT_ALL_PUNISHMENTS(
            "SELECT * FROM `Punishments`",
            "SELECT * FROM Punishments"
    ),
    SELECT_ALL_PUNISHMENTS_HISTORY(
            "SELECT * FROM `PunishmentHistory`",
            "SELECT * FROM PunishmentHistory"
    ),
    SELECT_ALL_PUNISHMENTS_LIMIT(
            "SELECT * FROM `Punishments` ORDER BY `start` DESC LIMIT ?",
            "SELECT * FROM Punishments ORDER BY start DESC LIMIT ?"
    ),
    SELECT_ALL_PUNISHMENTS_HISTORY_LIMIT(
            "SELECT * FROM `PunishmentHistory` ORDER BY `start` DESC LIMIT ?",
            "SELECT * FROM PunishmentHistory ORDER BY start DESC LIMIT ?"
    ),
    CREATE_TABLE_IP_HISTORY(
            "CREATE TABLE IF NOT EXISTS `IPHistory` (" +
            "`subjectKey` VARCHAR(96) NOT NULL,`uuid` VARCHAR(64) NULL," +
            "`playerName` VARCHAR(64) NOT NULL,`ipAddress` VARCHAR(64) NOT NULL," +
            "`firstSeen` BIGINT NOT NULL,`lastSeen` BIGINT NOT NULL," +
            "`loginCount` BIGINT NOT NULL DEFAULT 1,`serverId` VARCHAR(128) NOT NULL," +
            "`source` VARCHAR(16) NOT NULL,`city` VARCHAR(128) NULL," +
            "`region` VARCHAR(128) NULL,`country` VARCHAR(128) NULL," +
            "`loc` VARCHAR(64) NULL,`org` VARCHAR(255) NULL," +
            "`postal` VARCHAR(32) NULL,`timezone` VARCHAR(64) NULL," +
            "PRIMARY KEY (`subjectKey`, `ipAddress`))",
            "CREATE TABLE IF NOT EXISTS IPHistory (" +
            "subjectKey VARCHAR(96) NOT NULL,uuid VARCHAR(64)," +
            "playerName VARCHAR(64) NOT NULL,ipAddress VARCHAR(64) NOT NULL," +
            "firstSeen BIGINT NOT NULL,lastSeen BIGINT NOT NULL," +
            "loginCount BIGINT DEFAULT 1 NOT NULL,serverId VARCHAR(128) NOT NULL," +
            "source VARCHAR(16) NOT NULL,city VARCHAR(128),region VARCHAR(128)," +
            "country VARCHAR(128),loc VARCHAR(64),org VARCHAR(255)," +
            "postal VARCHAR(32),timezone VARCHAR(64),PRIMARY KEY (subjectKey, ipAddress))"
    ),
    CREATE_TABLE_IP_HISTORY_IMPORTS(
            "CREATE TABLE IF NOT EXISTS `IPHistoryImports` (`importKey` VARCHAR(64) NOT NULL PRIMARY KEY)",
            "CREATE TABLE IF NOT EXISTS IPHistoryImports (importKey VARCHAR(64) NOT NULL PRIMARY KEY)"
    ),
    CREATE_TABLE_IP_HISTORY_IMPORT_JOBS(
            "CREATE TABLE IF NOT EXISTS `IPHistoryImportJobs` ("
                    + "`sourceId` VARCHAR(64) NOT NULL PRIMARY KEY,`sourcePath` VARCHAR(512) NOT NULL,"
                    + "`snapshotPath` VARCHAR(1024) NOT NULL,`status` VARCHAR(24) NOT NULL,"
                    + "`totalRows` BIGINT NOT NULL,`cursorRowId` BIGINT NOT NULL,"
                    + "`readCount` BIGINT NOT NULL,`insertCount` BIGINT NOT NULL,`skipCount` BIGINT NOT NULL,"
                    + "`errorCount` BIGINT NOT NULL,`unresolvedCount` BIGINT NOT NULL,`conflictCount` BIGINT NOT NULL,"
                    + "`startedAt` BIGINT NOT NULL,`updatedAt` BIGINT NOT NULL,`finishedAt` BIGINT NOT NULL,"
                    + "`lastError` VARCHAR(1024) NULL)",
            "CREATE TABLE IF NOT EXISTS IPHistoryImportJobs ("
                    + "sourceId VARCHAR(64) NOT NULL PRIMARY KEY,sourcePath VARCHAR(512) NOT NULL,"
                    + "snapshotPath VARCHAR(1024) NOT NULL,status VARCHAR(24) NOT NULL,"
                    + "totalRows BIGINT NOT NULL,cursorRowId BIGINT NOT NULL,"
                    + "readCount BIGINT NOT NULL,insertCount BIGINT NOT NULL,skipCount BIGINT NOT NULL,"
                    + "errorCount BIGINT NOT NULL,unresolvedCount BIGINT NOT NULL,conflictCount BIGINT NOT NULL,"
                    + "startedAt BIGINT NOT NULL,updatedAt BIGINT NOT NULL,finishedAt BIGINT NOT NULL,"
                    + "lastError VARCHAR(1024))"
    ),
    CREATE_TABLE_IP_HISTORY_IMPORT_RECORDS(
            "CREATE TABLE IF NOT EXISTS `IPHistoryImportRecords` ("
                    + "`sourceId` VARCHAR(64) NOT NULL,`recordId` VARCHAR(32) NOT NULL,"
                    + "`fingerprint` VARCHAR(64) NOT NULL,`status` VARCHAR(24) NOT NULL,"
                    + "`errorText` VARCHAR(1024) NULL,`updatedAt` BIGINT NOT NULL,"
                    + "PRIMARY KEY (`sourceId`,`recordId`))",
            "CREATE TABLE IF NOT EXISTS IPHistoryImportRecords ("
                    + "sourceId VARCHAR(64) NOT NULL,recordId VARCHAR(32) NOT NULL,"
                    + "fingerprint VARCHAR(64) NOT NULL,status VARCHAR(24) NOT NULL,"
                    + "errorText VARCHAR(1024),updatedAt BIGINT NOT NULL,PRIMARY KEY (sourceId,recordId))"
    ),
    CREATE_TABLE_IP_HISTORY_IMPORTED_OBSERVATIONS(
            "CREATE TABLE IF NOT EXISTS `IPHistoryImportedObservations` ("
                    + "`sourceId` VARCHAR(64) NOT NULL,`recordId` VARCHAR(32) NOT NULL,"
                    + "`subjectKey` VARCHAR(96) NOT NULL,`uuid` VARCHAR(64) NULL,`playerName` VARCHAR(64) NOT NULL,"
                    + "`ipAddress` VARCHAR(64) NOT NULL,`loginTime` BIGINT NOT NULL,`serverId` VARCHAR(128) NOT NULL,"
                    + "`source` VARCHAR(16) NOT NULL,`city` VARCHAR(128) NULL,`region` VARCHAR(128) NULL,"
                    + "`country` VARCHAR(128) NULL,`loc` VARCHAR(64) NULL,`org` VARCHAR(255) NULL,"
                    + "`postal` VARCHAR(32) NULL,`timezone` VARCHAR(64) NULL,`sourceTime` VARCHAR(128) NULL,"
                    + "PRIMARY KEY (`sourceId`,`recordId`))",
            "CREATE TABLE IF NOT EXISTS IPHistoryImportedObservations ("
                    + "sourceId VARCHAR(64) NOT NULL,recordId VARCHAR(32) NOT NULL,subjectKey VARCHAR(96) NOT NULL,"
                    + "uuid VARCHAR(64),playerName VARCHAR(64) NOT NULL,ipAddress VARCHAR(64) NOT NULL,"
                    + "loginTime BIGINT NOT NULL,serverId VARCHAR(128) NOT NULL,source VARCHAR(16) NOT NULL,"
                    + "city VARCHAR(128),region VARCHAR(128),country VARCHAR(128),loc VARCHAR(64),org VARCHAR(255),"
                    + "postal VARCHAR(32),timezone VARCHAR(64),sourceTime VARCHAR(128),PRIMARY KEY (sourceId,recordId))"
    );

    private String mysql;
    private String hsqldb;

    SQLQuery(String mysql, String hsqldb) {
        this.mysql = mysql;
        this.hsqldb = hsqldb;
    }

    @Override
    public String toString() {
        return DatabaseManager.get().isUseMySQL() ? mysql : hsqldb;
    }
}
