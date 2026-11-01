package me.leoko.advancedban.manager;

/** Durable state and counters for one configured legacy SQLite source. */
public final class IpHistoryImportJob {
    private final String sourceId;
    private String sourcePath;
    private String snapshotPath;
    private String status;
    private long totalRows;
    private long cursorRowId;
    private long readCount;
    private long insertCount;
    private long skipCount;
    private long errorCount;
    private long unresolvedCount;
    private long conflictCount;
    private long startedAt;
    private long updatedAt;
    private long finishedAt;
    private String lastError;

    public IpHistoryImportJob(String sourceId, String sourcePath, String snapshotPath, String status,
                              long totalRows, long cursorRowId, long readCount, long insertCount,
                              long skipCount, long errorCount, long unresolvedCount, long conflictCount,
                              long startedAt, long updatedAt, long finishedAt, String lastError) {
        this.sourceId = sourceId;
        this.sourcePath = sourcePath;
        this.snapshotPath = snapshotPath;
        this.status = status;
        this.totalRows = totalRows;
        this.cursorRowId = cursorRowId;
        this.readCount = readCount;
        this.insertCount = insertCount;
        this.skipCount = skipCount;
        this.errorCount = errorCount;
        this.unresolvedCount = unresolvedCount;
        this.conflictCount = conflictCount;
        this.startedAt = startedAt;
        this.updatedAt = updatedAt;
        this.finishedAt = finishedAt;
        this.lastError = lastError;
    }

    public String getSourceId() { return sourceId; }
    public String getSourcePath() { return sourcePath; }
    public String getSnapshotPath() { return snapshotPath; }
    public String getStatus() { return status; }
    public long getTotalRows() { return totalRows; }
    public long getCursorRowId() { return cursorRowId; }
    public long getReadCount() { return readCount; }
    public long getInsertCount() { return insertCount; }
    public long getSkipCount() { return skipCount; }
    public long getErrorCount() { return errorCount; }
    public long getUnresolvedCount() { return unresolvedCount; }
    public long getConflictCount() { return conflictCount; }
    public long getStartedAt() { return startedAt; }
    public long getUpdatedAt() { return updatedAt; }
    public long getFinishedAt() { return finishedAt; }
    public String getLastError() { return lastError; }

    public void setSourcePath(String value) { sourcePath = value; }
    public void setSnapshotPath(String value) { snapshotPath = value; }
    public void setStatus(String value) { status = value; }
    public void setTotalRows(long value) { totalRows = value; }
    public void setCursorRowId(long value) { cursorRowId = value; }
    public void setReadCount(long value) { readCount = value; }
    public void setInsertCount(long value) { insertCount = value; }
    public void setSkipCount(long value) { skipCount = value; }
    public void setErrorCount(long value) { errorCount = value; }
    public void setUnresolvedCount(long value) { unresolvedCount = value; }
    public void setConflictCount(long value) { conflictCount = value; }
    public void setStartedAt(long value) { startedAt = value; }
    public void setUpdatedAt(long value) { updatedAt = value; }
    public void setFinishedAt(long value) { finishedAt = value; }
    public void setLastError(String value) { lastError = value; }

    public int getPercent() {
        if (totalRows <= 0L) return "COMPLETE".equals(status) ? 100 : 0;
        return (int) Math.min(100d, readCount * 100d / totalRows);
    }
}
