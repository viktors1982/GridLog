# GridLog v1.0.0 — Research, Physics & System Design

## 1. Architectural Overview
GridLog follows the **Log Suite** offline-first Clean Architecture pattern with zero third-party networking or charting SDKs:

- **`com.gridlog.energy.data.local`**: Room SQLite 2.7.1 (`WAL` journal mode, `exportSchema = true`, version 1 schema exported to `app/schemas/`), consisting of 4 normalized tables:
  1. `meters` — property, meter metadata, odometer `dialDigits`, unit tariff, and fixed monthly fee.
  2. `meter_readings` — chronological readings with `FOREIGN KEY(meterId) REFERENCES meters(id) ON DELETE CASCADE`, meter-swap fields (`isMeterSwap`, `oldMeterFinalReading`, `newMeterSerial`), and local `photoUri`.
  3. `spot_price_slots` — unique index on `(biddingZone, startEpochSec)` supporting both 15-minute MTU (`durationMinutes = 15`) and legacy 60-minute hourly (`durationMinutes = 60`) wholesale prices (`spotEurPerMwh`).
  4. `heating_logs` — heating period duration, mean outdoor temperature (`°C`), electrical input (`kWh`), and thermal output (`kWh_th`).
- **`com.gridlog.energy.data.prefs`**: Jetpack DataStore Preferences storing tariff parameters, solar geometry, heating fuel tariffs, theme mode, and strict opt-in toggles (`eleringApiOptIn = false`, `lanBridgeOptIn = false`, `automationBroadcastsOptIn = false`).
- **`com.gridlog.energy.domain`**: Pure-Kotlin deterministic engineering engines testable on the JVM with zero Android dependencies.
- **`com.gridlog.energy.ui` / `widget` / `service` / `util`**: Material 3 OLED Pure Black (`#000000`) + Solar Orange (`#F97316`) UI, custom Compose Canvas visualizations, Glance widget, `1080×1350` PNG Story Card renderer, and local Tasker broadcast emitter.

---

## 2. Scientific & Engineering Formulations

### 2.1 Multi-Utility Meter Continuity & Dispute Integrity (`UtilityMeterEngine`)
1. **Odometer Dial Rollover**:
   For a mechanical meter with $d \in [1, 12]$ integer digits, modulus $M = 10^d$. When $R_t < R_{t-1}$ and both lie in $[0, M)$:
   $$\Delta = (M - R_{t-1}) + R_t$$
   Example ($d = 5$): $99999 \to 00042 \implies (100000 - 99999) + 42 = 43.0$.
2. **Physical Meter Swap Continuity**:
   When a reading is marked `isMeterSwap = true` with `oldMeterFinalReading` $R_{\text{final}}$ and new meter initial reading $R_{\text{new}}$:
   - Step delta closes the old meter from $R_{t-1} \to R_{\text{final}}$ (applying rollover if $R_{\text{final}} < R_{t-1}$).
   - Subsequent reading $R_{t+1}$ subtracts $R_{\text{new}}$, ensuring zero discontinuity or negative spikes.
3. **Silent Leak / Standby Spike Detector**:
   Given chronological intervals $i = 1 \dots n$ ($n \ge 4$), historical baseline median $m = \operatorname{median}(r_1 \dots r_{n-2})$ is compared against the latest 2 consecutive intervals $(r_{n-1}, r_n)$. An alert fires only when **all** recent intervals exceed $k \cdot m$ ($k = 1.35$ for water, $1.40$ for electricity/gas) AND absolute daily excess exceeds the utility noise floor ($0.05\text{ m}^3/\text{day}$ water, $1.0\text{ kWh/day}$ electricity), eliminating single-day false positives.
4. **SHA-256 Hash-Chained Billing Dispute Audit**:
   Each reading row $i$ computes:
   $$H_i = \operatorname{SHA-256}(H_{i-1} \mid \text{serial} \mid \text{dateIso} \mid \text{tsMs} \mid R_i \mid \text{isSwap} \mid R_{\text{final}} \mid \text{isRollover} \mid \Delta_i \mid \text{photoUri} \mid \text{notes})$$
   starting from $H_0 = \text{"GRIDLOG-GENESIS-V1"}$, sealed by $H_{\text{root}} = \operatorname{SHA-256}(\text{"ROOT"} \mid \text{serial} \mid n \mid H_n)$.

### 2.2 15-Minute EU SDAC Spot-Price Optimizer (`SpotTariffEngine`)
- **MTU Normalization**: Elering API payloads are auto-classified via the median positive inter-timestamp step (`900 s → 15 m`, `1800 s → 30 m`, `3600 s → 60 m`) and expanded into uniform 15-minute sub-buckets for load-window optimization, handling mixed 60m→15m transition boundaries without distortion.
- **Total Retail Price Breakdown**:
  $$p_{\text{spot}} = \frac{P_{\text{MWh}}}{1000}, \quad B_{\text{tax}} = \begin{cases} p_{\text{spot}} + m + g & \text{(net VAT base)} \\ \max(0, p_{\text{spot}}) + m + g & \text{(floored spot VAT)} \end{cases}$$
  $$p_{\text{total}} = p_{\text{spot}} + m + g + B_{\text{tax}} \cdot \frac{\text{VAT}\%}{100}$$
- **Strict Contiguous Window Search**: Slides across contiguous 900-second buckets ($t_k - t_{k-1} = 900\text{ s}$) for any load duration $D \in [15, 720]\text{ min}$ and power $P_{\text{kW}}$, preventing windows from silently bridging missing data gaps.

### 2.3 Clear-Sky Solar PV GTI Physics (`SolarPvEngine`)
- **Solar Geometry**: NOAA fractional-year solar declination $\delta$, equation of time $\text{EoT}$, true solar time, zenith $\theta_z$, and azimuth $\phi_s$.
- **Irradiance**: Extraterrestrial irradiance $G_0 = 1361\,(1 + 0.033\cos(2\pi N / 365))$, Kasten-Young (1989) air mass $AM$, Meinel clear-sky $\text{DNI} = G_0 \cdot 0.7^{AM^{0.678}}$, Rayleigh/aerosol $\text{DHI} = 0.11 G_0 \cos\theta_z$, and isotropic tilted transposition:
  $$\text{GTI} = \text{DNI}\max(0, \cos\theta_i) + \text{DHI}\frac{1 + \cos\beta}{2} + \text{GHI}\,\rho\frac{1 - \cos\beta}{2}$$
- **Timezone Independence**: Daily clear-sky energy integrates 96 quarter-hour UTC steps using exact longitude $\lambda$, guaranteeing identical yields regardless of device timezone.

### 2.4 Heating Degree Days & Heat-Pump SCOP (`HeatPumpCopEngine`)
- $\text{HDD} = \sum \max(0, T_{\text{base}} - T_{\text{out,mean}}) \cdot d_{\text{period}}$.
- Energy-weighted Seasonal COP: $\text{SCOP} = \frac{\sum Q_{\text{th}}}{\sum E_{\text{el}}}$ (avoiding unweighted ratio distortion across mild vs freezing months).
- Thermal fuel rates ($€/\text{kWh}_{\text{th}}$):
  - Heat Pump: $c_{\text{el}} / \text{SCOP}$
  - Natural Gas Boiler: $(c_{\text{gas,m}^3} / H_{\text{cal}}) / \eta_{\text{boiler}}$
  - District Heating: $c_{\text{district,MWh}} / 1000$
  - Direct Electric: $c_{\text{el}} / 0.99$

### 2.5 LAN Bridge SSRF Threat Model (`LanTelemetryBridge`)
1. Opt-in switch (`lanBridgeOptIn`) defaults to `false` and throws `NetworkOptInRequiredException` before parsing or opening sockets.
2. Pre-flight URI validation permits only `http`/`https`, forbids embedded credentials, rejects loopback (`localhost`, `127.0.0.0/8`, `::1`, `0.0.0.0`), rejects AWS/GCP/Azure link-local metadata (`169.254.169.254`), rejects all public IPv4/IPv6 ranges and non-`.local` domains.
3. Pre-connect DNS resolution verifies **every** returned `InetAddress` satisfies `isAllowedPrivateInetAddress` and pins the validated IP address directly into the connection URL (with explicit `Host` header and TLS SNI for `.local` HTTPS), eliminating DNS-rebinding TOCTOU.
4. `HttpURLConnection.instanceFollowRedirects = false` prevents a malicious LAN endpoint from redirecting to a public internet server, and payload size is hard-capped at `512 KB`.
