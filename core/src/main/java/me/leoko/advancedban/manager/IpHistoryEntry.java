package me.leoko.advancedban.manager;

/** A persisted account/IP association, aggregated by account and address. */
public final class IpHistoryEntry {
    private final String subjectKey;
    private final String uuid;
    private final String playerName;
    private final String ipAddress;
    private final long firstSeen;
    private final long lastSeen;
    private final long loginCount;
    private final String serverId;
    private final String source;
    private final String city;
    private final String region;
    private final String country;
    private final String location;
    private final String organization;
    private final String postal;
    private final String timezone;
    private final String sourceTime;

    public IpHistoryEntry(String subjectKey, String uuid, String playerName, String ipAddress,
                          long firstSeen, long lastSeen, long loginCount, String serverId, String source,
                          String city, String region, String country, String location,
                          String organization, String postal, String timezone) {
        this(subjectKey, uuid, playerName, ipAddress, firstSeen, lastSeen, loginCount, serverId, source,
                city, region, country, location, organization, postal, timezone, null);
    }

    public IpHistoryEntry(String subjectKey, String uuid, String playerName, String ipAddress,
                          long firstSeen, long lastSeen, long loginCount, String serverId, String source,
                          String city, String region, String country, String location,
                          String organization, String postal, String timezone, String sourceTime) {
        this.subjectKey = subjectKey;
        this.uuid = uuid;
        this.playerName = playerName;
        this.ipAddress = ipAddress;
        this.firstSeen = firstSeen;
        this.lastSeen = lastSeen;
        this.loginCount = loginCount;
        this.serverId = serverId;
        this.source = source;
        this.city = city;
        this.region = region;
        this.country = country;
        this.location = location;
        this.organization = organization;
        this.postal = postal;
        this.timezone = timezone;
        this.sourceTime = sourceTime;
    }

    public String getSubjectKey() { return subjectKey; }
    public String getUuid() { return uuid; }
    public String getPlayerName() { return playerName; }
    public String getIpAddress() { return ipAddress; }
    public long getFirstSeen() { return firstSeen; }
    public long getLastSeen() { return lastSeen; }
    public long getLoginCount() { return loginCount; }
    public String getServerId() { return serverId; }
    public String getSource() { return source; }
    public String getCity() { return city; }
    public String getRegion() { return region; }
    public String getCountry() { return country; }
    public String getLocation() { return location; }
    public String getOrganization() { return organization; }
    public String getPostal() { return postal; }
    public String getTimezone() { return timezone; }
    public String getSourceTime() { return sourceTime; }

    public boolean hasGeoData() {
        return city != null || region != null || country != null || location != null
                || organization != null || postal != null || timezone != null;
    }
}
