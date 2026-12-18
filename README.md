# GridLog — Offline-First Baltic/EU Home Energy, 15-Min Spot Tariff, Solar PV & Heat-Pump SCOP Lab

**Zero subscriptions · Zero accounts · Offline-First with Explicit Opt-In Network · Solar Orange `#F97316` OLED Pure Black · Multi-Utility Meter Ledger (Rollover + Meter-Swap + Fat-Finger + Silent Leak Guard + SHA-256 Billing Disputes) · 15-Min EU SDAC / Elering Spot Optimizer (LV/LT/EE/FI) · Clear-Sky Solar PV Physics · HDD & Heat-Pump SCOP Fuel Comparison · RFC1918-Guarded Shelly Gen2/3 & Home Assistant LAN Bridge · Offline `LedgerLog` CSV Export · Local Tasker Broadcasts · Glance Widget · `1080×1350` OLED Energy Card PNG · LogHub Auto-Updater**

[English](#english) · [Latviešu](#latviešu) · [Research & Architecture](docs/RESEARCH_AND_DESIGN.md) · [Privacy Policy](PRIVACY.md)

> Native Android application built with **Kotlin 2.0**, **Jetpack Compose (Material 3 + OLED Pure Black `#000000` + Solar Orange `#F97316`)**, **Room SQLite 2.7.1 (WAL mode + schema export)**, **Jetpack Glance (`1.1.1`)**, **DataStore (`1.1.1`)**, and **WorkManager (`2.10.0`)**. Targeting **Android 16 (`compileSdk / targetSdk 36`)** down to **Android 8.0 (API 26)**, with live **English (`en`) + Latvian (`lv`)** localization.

---

## English

### Why GridLog?
Home energy apps typically lock spot prices behind cloud accounts, fail when a mechanical meter rolls over or gets physically replaced, ignore Europe's **15-minute Market Time Unit (MTU)** spot market and negative midday prices, or route smart-plug telemetry through vendor clouds. **GridLog** is the **11th app in the Log Suite** (5th Wave 2 app) — delivering an engineering-grade home energy & utility lab that works **100% offline out-of-the-box**, while gating optional **keyless Elering TSO spot prices** (`LV`, `LT`, `EE`, `FI`) and **strictly private-LAN Shelly/Home Assistant polling** behind explicit opt-in switches (**OFF by default**).

### Key Capabilities

#### 1. Multi-Utility Meter Ledger & Leak Guard (`UtilityMeterEngine`)
- **9 Utility Meter Types** — Electricity Import (`kWh`), Dual-Tariff Day/Night (`T1`/`T2`), Solar PV Export (`kWh`), Solar PV Gross Generation (`kWh`), Cold Water (`m³`), Hot Water (`m³`), Natural Gas (`m³`), and Heat-Pump Thermal (`kWh`).
- **Exact Odometer Rollover Continuity** — configurable dial digits (`0` = digital non-wrapping, `5` = `00000–99999`), turning `99999 → 00042` into exact `43.0` units with zero negative spikes.
- **Physical Meter Replacement Continuity** — records `oldMeterFinalReading` + `newInitialReading` + `newMeterSerial` so lifetime consumption and monthly utility bills never break when Sadales tīkls or Rīgas ūdens swaps a meter.
- **Fat-Finger Jump Guard** — alerts for confirmation whenever a new reading implies `> 3×` your rolling daily average (or an unexpected decrease on a digital meter).
- **Silent Leak & Standby Spike Detector** — flags sustained baseline drift (`2+` consecutive intervals significantly above rolling historical median) with estimated monthly unit & `€` waste.
- **Local Dial Photo Proof + SHA-256 Hash-Chained Billing Dispute Report** — attaches local document URI proof and exports tamper-evident Markdown & formula-safe CSV audit reports anchored by a deterministic SHA-256 hash chain.

#### 2. 15-Minute EU / Baltic Spot-Price Tariff Optimizer (`SpotTariffEngine` & `EleringSpotClient`)
- **Native 15-Minute MTU (96 slots/day) + Backward-Compatible Hourly (24 slots/day)** — full support for Europe's SDAC 15-minute spot market and mixed transition boundaries.
- **Keyless Estonian TSO Elering API (Opt-In, OFF by default)** — fetches live `LV`, `LT`, `EE`, and `FI` day-ahead Nord Pool prices over strict HTTPS (`https://dashboard.elering.ee/api/nps/price`) with zero API keys or accounts.
- **Exact VAT + Distribution + Negative-Price Itemization** — converts `€/MWh → €/kWh`, adds configurable **VAT `%`** (LV `21%`, LT `21%`, EE `24%`, FI `25.5%`), **Sadales tīkls distribution tariff**, and supplier margin with explicit negative-spot VAT handling.
- **Cheapest Contiguous Load Window Finder** — finds the exact cheapest continuous window (`15m..12h`, presets for EV `4h`, Dishwasher `2h`, Boiler `1.5h`, Heat Pump `3h`) without bridging timestamp gaps, showing exact `€` & `%` savings vs running now or at peak.
- **100% Offline CSV Importer & Built-In 96-Slot Baltic Duck-Curve Simulator** — includes negative midday solar trough (`-18.5 €/MWh`) and evening peak (`~208 €/MWh`).

#### 3. Clear-Sky Solar PV Physics & Self-Consumption Lab (`SolarPvEngine`)
- **NOAA / Spencer Solar Position + Kasten-Young Air Mass + Meinel Clear-Sky GTI** — computes timezone-independent hourly, daily, and 12-month clear-sky `kWh` envelopes for user's lat/lon (default Riga `56.95°N, 24.11°E`), panel tilt (`0–90°`), azimuth (`0–360°`), peak `kWp`, and derate losses (`%`).
- **Actual vs Clear-Sky Anomaly Guard** — compares logged PV generation against clear-sky physics to flag winter snow cover, shading, or inverter clipping, plus computes **Self-Consumption `%`** and **Net-Billing Savings (`€`)**.

#### 4. Heating Degree Days (HDD) & Heat-Pump SCOP Lab (`HeatPumpCopEngine`)
- **HDD & Weather-Normalized Intensity (`kWh / HDD`)** against configurable indoor base temperature (`18°C` / `20°C`).
- **Energy-Weighted Seasonal SCOP (`ΣThermal / ΣElectrical`)** + Carnot-scaled air-to-water reference COP curve.
- **4-Fuel Thermal Cost Comparison (`ct / kWh_th` & `€/yr`)** — compares **Heat Pump** vs **District Heating (Rīgas Siltums)** vs **Natural Gas Condensing Boiler** vs **Direct Electric** using your real tariffs.

#### 5. Opt-In Private-LAN Bridge, `LedgerLog` Export & Local Tasker Broadcasts (`LanTelemetryBridge` & `AutomationBroadcastEmitter`)
- **Strict RFC1918 / `.local` SSRF Guard** — Shelly Gen2/3 (`/rpc/Shelly.GetStatus`: `switch:0`, `pm1:0`, Pro EM `em1:0` + `em1data:0`, Pro 3EM `em:0` + `emdata:0`) and Home Assistant local REST sensor parsers strictly reject public internet IPs/domains, `localhost`/loopback, cloud metadata (`169.254.169.254`), redirects, and DNS rebinding (via IP-pinned sockets) — and remain **OFF by default**.
- **Offline `LedgerLog` Synergy Export** — generates Baltic semicolon-delimited CSV (`Date;Counterparty;Category;Amount;Currency;Description`) directly importable into **LedgerLog** (`com.ledgerlog.finance`).
- **Local Offline Automation Broadcasts** — matching `VoltLog`'s intent pattern (`ACTION_CHEAP_WINDOW_ALERT`, `ACTION_NEGATIVE_PRICE_ALERT`, `ACTION_LEAK_OR_SPIKE_ALERT`) for Tasker / MacroDroid / Home Assistant Companion with zero internet.

#### 6. Glance Widget, `1080×1350` OLED Energy Card PNG & 6-Month Baltic Home Demo
- **`GridLogGlanceWidget`** — current 15-min total price (`ct/kWh` incl. VAT+grid), cheapest upcoming load window, and current month utility total (`€`).
- **`1080×1350` OLED Energy & Spot-Tariff Story Card PNG** — shareable high-contrast card with embedded 96-slot spot bar chart.
- **1-Tap 6-Month Riga Home Demo Dataset** — populates 4 meters (with 1 physical meter swap & 1 silent water leak alert), 192 15-min LV spot slots, and 6 winter-to-spring heat-pump SCOP logs, with 1-tap clean clear.

### Building & Testing
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease
```

---

## Latviešu

**GridLog** ir 11. lietotne **Log Suite** ekosistēmā (5. otrā viļņa lietotne) — **bezsaiste-vispirms** Baltijas/ES mājas enerģētikas, 15 minūšu biržas tarifu, saules PV fizikas un siltumsūkņa SCOP laboratorija ar **Solar Orange `#F97316` OLED** dizainu un brīvprātīgām tīkla funkcijām (pēc noklusējuma **IZSLĒGTAS**):

- **Vairāku komunālo skaitītāju žurnāls ar apgrieziena un maiņas nepārtrauktību** — precīza ciparnīcas apgrieziena (`99999 → 00042 = 43`) un fiziskas skaitītāja maiņas uzskaite bez negatīviem lēcieniem, pārrakstīšanās sargs (`> 3×` dienas vidējais), klusās ūdens noplūdes / gaidīšanas režīma pīķu detektors, foto pierādījuma piesaiste un **SHA-256 hash-ķēdes strīdu atskaite** (Markdown + CSV).
- **15 minūšu Nord Pool / Elering biržas optimizētājs (`LV`, `LT`, `EE`, `FI`)** — atbalsta gan 96 intervālu (15 min MTU), gan 24 stundu datus, precīzi aprēķina **PVN + Sadales tīkla tarifu + negatīvās biržas cenas**, atrod lētāko nepārtraukto slodzes logu (EV, trauku mazgājamā mašīna, boileris, siltumsūknis), kā arī atbalsta 100% bezsaistes CSV importu un iebūvētu Baltijas līknes simulatoru.
- **Skaidru debesu Saules PV fizika** — NOAA saules pozīcija + Meinel GTI modelis (pēc noklusējuma Rīga `56.95°N, 24.11°E`), salīdzina faktisko ražošanu pret skaidru debesu aploksni (pamana sniegu uz paneļiem vai ēnojumu), aprēķina pašpatēriņu (`%`) un neto norēķinu ietaupījumu (`€`).
- **Apkures grāddienas (HDD) un siltumsūkņa SCOP** — enerģijas svērtais sezonas SCOP, `kWh / HDD` un reālo siltuma izmaksu salīdzinājums (`ct / kWh_th`): **Siltumsūknis pret Centrālapkuri, Dabasgāzi un Tiešo elektrību**.
- **Brīvprātīgs lokālais LAN tilts + `LedgerLog` eksports + Tasker signāli** — Shelly Gen2/3 (t.sk. Pro 3EM) un Home Assistant lokālie REST sensori ar stingru **RFC1918 / `.local`** SSRF filtru, Baltijas CSV eksports tiešai ielādei **LedgerLog**, lokāli Tasker signāli, **Glance** logrīks, **`1080×1350` OLED Enerģijas karte PNG** un **LogHub** atjauninājumi.
