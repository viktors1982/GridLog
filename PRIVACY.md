# Privacy Policy — GridLog

**Effective Date:** December 2026  
**Package ID:** `com.gridlog.energy` (debug: `com.gridlog.energy.debug`)

## 1. Offline-First Architecture & Zero Telemetry
GridLog is designed as an **offline-first** personal home energy engineering application.

- **Zero accounts, zero cloud sync, zero analytics, zero crash-reporting SDKs, zero advertising SDKs.**
- All meter logs, dial photo URIs, spot-price tables, solar configurations, heating logs, and local LAN credentials remain strictly on your device inside Room SQLite (`gridlog_energy.db`) and DataStore Preferences (`gridlog_settings`).
- Android cloud backup and device-to-device auto-extraction are explicitly disabled (`android:allowBackup="false"`, `backup_rules.xml`, `data_extraction_rules.xml`).

## 2. Explicit Opt-In Network Permissions (OFF by Default)
GridLog declares `android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE` **solely** for two optional user-controlled features that are **strictly disabled (OFF) by default**:

1. **Keyless Estonian TSO Elering Spot-Price API (`eleringApiOptIn = false` by default)**
   - When explicitly enabled by the user and triggered, GridLog performs a read-only HTTPS `GET` request strictly to `https://dashboard.elering.ee/api/nps/price` with a UTC date range (`start`, `end`) to fetch public wholesale Nord Pool day-ahead prices (`LV`, `LT`, `EE`, `FI`).
   - No API key, no user identifier, no meter data, and no device fingerprint are ever transmitted.
2. **Local LAN Telemetry Bridge (`lanBridgeOptIn = false` by default)**
   - When explicitly enabled by the user, GridLog polls a user-configured **private local network** Shelly Gen2/3 (`/rpc/Shelly.GetStatus`) or Home Assistant (`/api/states/<entity_id>`) endpoint.
   - `LanTelemetryBridge` enforces a strict syntactic and post-DNS-resolution **RFC1918 (`10/8`, `172.16/12`, `192.168/16`), Link-Local (`169.254/16` excluding `169.254.169.254`), IPv6 ULA/Link-Local, and `.local` mDNS** allowlist, disables HTTP redirects, and blocks all public internet IPs/domains and loopback hosts.
   - Optional Home Assistant Bearer tokens are stored locally on-device and sent only to the validated private LAN host.

## 3. Local Inter-App Integrations
- **Local Photo Proof URIs:** Selected via Android's Storage Access Framework (`OpenDocument`); GridLog stores only the document URI reference locally and never uploads photos.
- **Offline `LedgerLog` CSV & Dispute Reports:** Exported on demand to app cache (`FileProvider`) and shared solely via Android's user-controlled Share Sheet.
- **Local Automation Broadcasts (`automationBroadcastsOptIn = false` by default):** Emits local Android broadcasts for Tasker / MacroDroid / Home Assistant Companion with zero internet usage.
- **LogHub Integration:** `<queries>` visibility for `com.loghub.suite` and `com.ledgerlog.finance` is used solely to launch the optional local suite updater when tapped by the user.

## 4. Data Deletion
You can erase all locally stored meters, readings, spot prices, and heating logs in 1 tap via **LAN & Settings → Clear All Data**, or by uninstalling the app.
