# IP history and related-account groups

IP history is an administrator-invoked investigation aid. A shared address is
evidence of a connection, not proof that accounts belong to the same person.
The feature never issues an IP ban and never automatically bans a related
account.

## Where records are written

Only an AdvancedBan Neo Authority writes history. A Velocity Authority records
the client address seen by the proxy. Paper Agents do not record the proxy's
backend address, preventing duplicate and misleading observations. A standalone
Paper server records its own client address. The feature reuses AdvancedBan's
configured database and does not need a separate database.

## Configuration

The following settings are in `config.yml`:

```yaml
IPHistory:
  Enabled: true
  ServerID: default
  RetentionDays: 0
  SearchDays: 0
  ChainSearch: true
  MaxAccounts: 1000
  GroupBanEnabled: true
  ConfirmTtlSeconds: 120
  AuditLog: true
  GeoLookup:
    Enabled: false
  LegacyDatabase: import/iplistener.db
```

`RetentionDays: 0` and `SearchDays: 0` mean all available history. Retention
cleanup runs on startup. `MaxAccounts` truncates large searches; truncated
results are labeled incomplete and cannot be used for group-ban confirmation.
Set a distinct `ServerID` per recording server. Geo lookup is optional and off
by default; enabling it sends observed IP addresses to ipinfo.io.

## Commands and permissions

- `/ipgroup <player> [page]` — inspect the reachable group and the IP/time
  evidence. For names matching subcommands, use `/ipgroup player:List`, for
  example. Requires `ab.ipgroup.view`.
- `/ipgroup list [page]` — list eight recorded IP addresses per page, most recent
  login first. Each row shows the last login and the number of distinct account
  keys seen at that address within `IPHistory.SearchDays`. Repeated logins by
  the same account count once. Requires `ab.ipgroup.view`.
- `/ipgroup ip <IP> [page]` — show accounts recorded at an IPv4 or IPv6 address.
  Requires `ab.ipgroup.view`.
- `/ipgroup info <player> [page]` — show the player's recorded IP addresses
  and imported login history. Requires `ab.ipgroup.view`.
- `/ipgroup import check|start|status|pause|resume|cancel|report` — inspect and
  control the legacy import. It reads `import/iplistener.db` by default and
  requires `ab.ipgroup.import`.
- `/ipgroupban <player> <reason...>` — create a preview, without banning.
- `/ipgroupban confirm <token>` — apply normal permanent account BANs to the
  exact UUID list in that preview. Requires `ab.ipgroup.ban` and the existing
  `ab.ban.perma` permission. Existing exemptions and active BANs are rechecked.

Confirmation tokens are bound to the issuing sender, single-use, and expire
after `ConfirmTtlSeconds` (clamped to 10–600 seconds). The preview is a snapshot:
accounts discovered later are not added. Names with no verified UUID remain
visible as reference-only and are never group-ban targets. An incomplete search
cannot be confirmed.

## Legacy import

Copy `iplistener.db` into `plugins/AdvancedBan/import/iplistener.db` (or set
`IPHistory.LegacyDatabase`) and run `/ipgroup import check`, then `start`. The importer reads the
`user_logs` table in query-only mode and stores each source row once. It imports
the recorded name, IP, timestamp, and available GeoIP columns. UUIDs are not
inferred from names. The original SQLite database is not modified. Remove the
copied file after verifying the import if it is no longer needed.
