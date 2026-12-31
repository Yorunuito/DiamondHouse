<div align="center">

# 💎 DiamondHouse

**Enterprise Auction House, Virtual Diamond Bank, Auto-Sell, Remote Trading & TradeShops**  
*Engineered for Paper, Purpur & Folia — anchored to a real, dupe-proof diamond economy.*

[![Release](https://img.shields.io/github/v/release/Yorunuito/DiamondHouse?style=flat-square&logo=github&label=release)](https://github.com/Yorunuito/DiamondHouse/releases/latest)
[![CI](https://img.shields.io/github/actions/workflow/status/Yorunuito/DiamondHouse/ci.yml?branch=main&style=flat-square&logo=githubactions&label=CI)](https://github.com/Yorunuito/DiamondHouse/actions)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.20.5%E2%80%9326.4-2ea44f?style=flat-square&logo=curseforge)](https://papermc.io/)
[![Platforms](https://img.shields.io/badge/Platforms-Paper%20%7C%20Purpur%20%7C%20Folia-0969da?style=flat-square)](https://papermc.io/)
[![Java](https://img.shields.io/badge/Java-21%20%7C%2025%20LTS-ed8b00?style=flat-square&logo=openjdk)](https://www.oracle.com/java/)
[![Tests](https://img.shields.io/badge/Tests-160%20passed%20(100%25)-2ea44f?style=flat-square)](src/test/)
[![License](https://img.shields.io/badge/License-AGPL--3.0-blue?style=flat-square)](LICENSE)

[**Download Latest Release**](https://github.com/Yorunuito/DiamondHouse/releases/latest) · [**Commands**](#-commands--permissions) · [**Configuration**](#-configuration) · [**Developer API**](#-developer-api) · [**Architecture**](#-technical-architecture) · [**Report a Bug**](https://github.com/Yorunuito/DiamondHouse/issues)

</div>

---

Unlike legacy auction plugins that trade inflated virtual numbers, **DiamondHouse** binds every price, bid, fee, tax, refund, and payout to a single tangible currency: **physical diamonds & diamond blocks** paired with a crash-safe **virtual diamond bank**.

Every money-moving path — purchases, bids, cancellations, expirations, deposits, withdrawals, `/pay`, TradeShops, and Auto-Sell — executes atomically with strict conservation guarantees, stress-tested across **1,000 concurrent players on two simulated nodes with `diff = 0`**.

---

## 📑 Contents

- [Highlights](#-highlights)
- [For Server Owners & Players](#-for-server-owners--players)
  - [Quick Start](#quick-start)
  - [Commands & Permissions](#-commands--permissions)
  - [Feature Guide](#feature-guide)
  - [GUI Overview](#gui-overview)
- [For Administrators & Operators](#-for-administrators--operators)
  - [Configuration](#-configuration)
  - [Database & Multi-Server Networks](#-database--multi-server-networks)
  - [Localization (`messages.yml`)](#localization-messagesyml)
  - [Integrations & Placeholders](#integrations--placeholders)
  - [Discord Webhooks](#discord-webhooks)
- [For Developers](#-for-developers)
  - [Technical Architecture](#-technical-architecture)
  - [Concurrency, Atomicity & Folia Safety](#concurrency-atomicity--folia-safety)
  - [Developer API](#-developer-api)
  - [Version Compatibility (1.20.5–26.4)](#version-compatibility-1205264)
  - [Building & Testing](#-building--testing)
  - [Automated Releases (CI/CD)](#automated-releases-cicd)
- [Author & License](#-author--license)

---

## ✨ Highlights

| Area | What you get |
| :--- | :--- |
| **Economy** | Single-currency diamond engine (raw diamonds + blocks, default `1 block = 9`), exact change, off-hand support, custom-meta protection (never consumes renamed/enchanted/PDC diamonds), and stack chunking above 64. |
| **Auction House** | Instant **Buy-It-Now (BIN)** and timed **bidding auctions** with minimum increment, instant outbid refunds, anti-snipe extensions, shulker/bundle inspection, search (color-stripped), 5 sorts, and category/type/rarity/special filters. |
| **Auto-Sell (`/sell`)** | 54-slot sell GUI covering every vanilla item family. `100 XP = 1 ♦` (configurable) paid straight into the player's wallet, durability/enchant multipliers, protected/custom-item skipping, and atomic XP-to-diamond conversion. |
| **Remote Trading (`/trade`)** | Clickable Adventure-based invite, anti-spam cooldown, 3-second countdown, double-click / hotbar / off-hand theft protection, rollback-safe diamond swap, and two-step cross-region commit on Folia. |
| **Chest TradeShops (`/tradeshop`)** | Sign-based chest shops with waxed 1.20+ front signs, locked item template (never accidentally sells random items dropped in slot 0), double-chest ownership tracking, and hopper/explosion/piston protection. |
| **Safety & Scale** | Atomic SQL transactions (`BEGIN IMMEDIATE` + retry on SQLite, `FOR UPDATE` on MySQL), zero zombie listing resurrection, built-in zero-dep JDBC pool, live ban sync, and a lossless collection box (`/dh claim`, `/dh expired`). |
| **Modern Support** | Built on Paper API for **Paper, Purpur & Folia** (**MC 1.20.5–26.4** on **Java 21 / 25**), using `Registry.SOUNDS`, native Adventure `Component`s, and `DataVersion`-aware YAML item serialization. |

---

## 🧭 For Server Owners & Players

### Quick Start

1. **Requirements:** **Java 21 or 25** and a **Paper, Purpur, or Folia** server (**1.20.5–26.4**).
   > Spigot and Java 17 (MC 1.20.0–1.20.4) are **not** supported because the GUI uses Paper's `AsyncChatEvent` and Java 21 bytecode.
2. Download `DiamondHouse-1.0.0.jar` from [**Releases**](https://github.com/Yorunuito/DiamondHouse/releases/latest) *(SQLite & MySQL drivers are bundled — no extra jars needed)*.
3. Drop it into `plugins/` and start the server. Default `config.yml`, `messages.yml`, and `data/diamondhouse.db` are created automatically.
4. Edit `plugins/DiamondHouse/config.yml` as needed, then run `/dh reload`.

---

### 🎮 Commands & Permissions

Primary command: `/diamondhouse` — aliases `/dh`, `/ah`, `/auctionhouse`.

#### Player commands

| Command | Description | Permission |
| :--- | :--- | :--- |
| `/ah` · `/dh` | Open the main auction house GUI. | `diamondhouse.use` |
| `/dh sell <price> [amount\|all]` | List held item as Buy-It-Now. | `diamondhouse.sell` |
| `/dh bid <price> [amount\|all]` | Start a timed bidding auction. | `diamondhouse.sell` |
| `/dh search <keyword>` | Search listings by name, lore, or seller (ignores colors). | `diamondhouse.use` |
| `/dh claim` | Collect waiting diamonds from your bank/collection box. | `diamondhouse.use` |
| `/dh listings` · `/dh bids` | Manage your active listings or auctions you bid on. | `diamondhouse.use` |
| `/dh expired` | Reclaim expired, won, and cancelled items. | `diamondhouse.use` |
| `/dh stats` · `/dh history [player]` | Market analytics and transaction history. | `diamondhouse.use` |
| `/dh announce` | Toggle market broadcast messages for yourself. | `diamondhouse.use` |
| `/dh help [1-3]` | Multi-page help menu. | `diamondhouse.use` |
| `/sell` · `/autosell` | Open the automatic item-selling GUI. | `diamondhouse.sell` |
| `/bal [player]` · `/balance` · `/money` | Show pocket, bank, and expired-item counts. | `diamondhouse.use` |
| `/deposit <amount\|all>` | Move physical diamonds into your virtual bank. | `diamondhouse.use` |
| `/withdraw <amount\|all>` · `/cashout` | Cash out from your virtual bank into your inventory. | `diamondhouse.use` |
| `/pay <player> <amount>` | Send diamonds to an online or cached offline player. | `diamondhouse.use` |
| `/trade <player\|accept\|deny>` | Start or respond to a safe remote trade. | `diamondhouse.use` |
| `/tradeshop create <price> [amount]` | Turn the chest you look at into a TradeShop. | `diamondhouse.tradeshop.create` |
| `/tradeshop remove` | Remove your TradeShop and clear its sign. | `diamondhouse.tradeshop.create` |

#### Admin commands (`diamondhouse.admin`)

| Command | Description |
| :--- | :--- |
| `/dh admin` · `/dh admin gui` | Open the admin panel (**left-click:** force-expire to seller, **right-click:** delete & refund bidder). |
| `/dh admin give <player> <amount>` | Credit diamonds to a player's account (audit-logged). |
| `/dh admin take <player> <amount>` | Deduct diamonds from a player's account (clamped at 0, audit-logged). |
| `/dh admin set <player> <amount>` | Set an exact balance (`0` clears it). |
| `/dh admin reset <player>` | Reset a player's balance to `0`. |
| `/dh admin balance <player>` | Inspect a player's pocket and bank balance. |
| `/dh admin history [player]` | View global or per-player audit logs. |
| `/dh admin ban <player> [reason]` | Ban a player from listings, purchases, bids, trades, and TradeShops (DB-synced on MySQL). |
| `/dh admin pardon <player>` | Lift a market ban. |
| `/dh admin blacklist <add\|remove>` | Add or remove the held material from the market blacklist (comment-safe override file). |
| `/dh admin reload` | Flush pending data, rebuild the DB manager if changed, reload config/messages/hooks, and reschedule timers. |

> Legacy top-level shortcuts (`/dh give`, `/dh take`, `/dh set`, `/dh reset`, `/dh ban`, `/dh pardon`, `/dh blacklist`, `/dh reload`) remain supported.

<details>
<summary><b>Permission nodes</b></summary>

| Node | Default | Effect |
| :--- | :--- | :--- |
| `diamondhouse.use` | `true` | Browse, buy, bid, bank, pay, trade, claim, stats, history, announce. |
| `diamondhouse.sell` | `true` | Create auction listings and use `/sell`. |
| `diamondhouse.max.<n>` | `false` | Custom active-listing limit (highest wins; admin = `100`). |
| `diamondhouse.tax.<rate>` | `false` | Custom sales-tax rate (lowest wins; admin / `0` = `0%`). |
| `diamondhouse.fee.bypass` | `false` | Skip upfront listing fees. |
| `diamondhouse.tradeshop.create` | `true` | Create chest sign TradeShops. |
| `diamondhouse.admin` | `op` | Full admin panel, moderation, economy controls, global logs, reload. |

</details>

---

### Feature Guide

- **Payment Modes (`economy.payment-mode`):**
  - `HYBRID` *(default)* — spends virtual bank first, then physical pocket diamonds; refunds return to their exact source.
  - `VIRTUAL_ONLY` — only bank balance is spendable; inventory is never touched.
  - `INVENTORY_ONLY` — physical diamonds and diamond blocks only.
- **Tax & Fees:** Supports flat sales tax, optional progressive price brackets, per-rank overrides (`diamondhouse.tax.<rate>` — also checked offline via LuckPerms when cached), and upfront listing fees that respect `payment-mode` and auto-refund on rejection.
- **Bidding & Anti-Snipe:** First bid meets starting price; counter-bids must exceed by `bid-increase-percent` (minimum `+1`). Outbid players are refunded immediately inside the same atomic SQL transaction. Late bids inside `last-bid-extra-time-seconds` extend the auction timer.
- **Collection Box:** Sale proceeds, refunds, overflow items, expired listings, and won auctions wait safely in `/dh claim` (diamonds) and `/dh expired` (items). Items in `/dh expired` are claimed by stable UUID, preventing sync-reorder mistakes or drops.
- **Auto-Sell (`/sell`):** Drop items into slots `0–35` and press **SELL ALL**. Every `100 XP` (configurable) awards `1 ♦` into your wallet. Bedrock, barriers, command blocks, spawners, blacklisted materials, and custom-named/lore items (when `skip-custom-items: true`) are protected — even inside shulker boxes and bundles. Unsold items return on close or move to your claim box on shutdown.
- **Chest Sign TradeShops:** Place a sign on your chest with:
  ```text
  [Trade]
  <amount>
  <price>
  ```
  Or look at your chest and run `/tradeshop create <price> [amount]`. Signs are written to the front side and waxed (1.20+). Stock is locked to the shop's `template` item, double-chest halves are protected, and hoppers/explosions/pistons cannot steal or break shop containers.

---

### GUI Overview

```text
┌────────────────────────────────────────────────────────────────┐
│ [00] .................................................... [44] │  45 listings / page
├────────────────────────────────────────────────────────────────┤
│ [45] Profile head     Left: refresh · Shift: sell · Right: stats
│ [46] Search compass   Left: chat search · Right: clear
│ [47] Filter hopper    L: category · R: BIN/Bid · Shift+L: rarity · Shift+R: special
│ [48] Previous page
│ [49] Clock            Left: refresh · Right: cycle sort mode
│ [50] Next page
│ [51] Chest            Left: my listings · Right: my bids · Shift: sell hand item
│ [52] Ender chest      Claim box (expired, won, cancelled items)
│ [53] Diamond          Claim waiting bank diamonds
└────────────────────────────────────────────────────────────────┘
```

All bottom-row slots (`45–53`) are configurable and validated against overlaps in `config.yml`.

---

## 🛠 For Administrators & Operators

### Configuration

<details>
<summary><b>Key sections in <code>plugins/DiamondHouse/config.yml</code></b></summary>

```yaml
database:
  type: "SQLITE"                # SQLITE | MYSQL | YAML
  sqlite: { file: "diamondhouse.db" }
  mysql: { host: localhost, port: 3306, database: diamondhouse, username: root, password: "", ssl: false }
  cross-server-sync: { enabled: true, interval-seconds: 5 }   # MySQL only
  async-io: true                # off-thread audit writes

currencies:
  diamonds: { name: "Diamonds", diamonds-per-block: 9 }

economy:
  payment-mode: "HYBRID"        # HYBRID | VIRTUAL_ONLY | INVENTORY_ONLY
  sales-tax-percent: 0.0        # clamped to 0..100
  progressive-tax: { enabled: false, brackets: { ... } }
  listing-fee-fixed-diamonds: 0
  listing-fee-percent: 0.0      # clamped to 0..100
  min-bin-price: 1              # validated: max >= min >= 1
  max-bin-price: 1000000
  min-bid-price: 1
  max-bid-price: 1000000
  bid-increase-percent: 25.0
  last-bid-extra-time-seconds: 60
  auto-claim-diamonds-to-inventory: false

autosell:
  enabled: true
  xp-per-diamond: 100
  block-default-xp: 0.02
  item-default-xp: 0.0
  skip-custom-items: true
  enchanted-multiplier: 1.25
  min-durability-multiplier: 0.1

features:
  market-stats-enabled: true
  transaction-history-enabled: true
  shulker-inspection-enabled: true
  bundle-inspection-enabled: true
  advanced-filters-enabled: true

hooks:
  vault: true
  placeholderapi: true
  luckperms: true
  essentials: true

auction:
  bin-duration-hours: 48
  bid-duration-hours: 2
  default-max-listings: 10
  expiration-check-interval-seconds: 60
  auto-save-interval-minutes: 5

restrictions:
  allow-damaged-items: true
  min-durability-percent: 0     # clamped to 0..100
  blacklisted-materials: [BEDROCK, BARRIER, STRUCTURE_BLOCK, COMMAND_BLOCK, ...]
  blacklisted-lore-keywords: ["Soulbound", "Quest Item", "Untradeable", "Non-transferable"]
  blacklisted-name-keywords: ["Admin Tool", "Staff Wand"]
```

</details>

> Blacklist checks strip legacy and hex color codes (`TextUtil.strip`) on the main item **and** recursively inside shulker boxes and bundles, preventing `Soul§rbound` bypasses.

### Database & Multi-Server Networks

| Backend | Best for | Notes |
| :--- | :--- | :--- |
| **`SQLITE`** *(default)* | Single servers | Zero config (`data/diamondhouse.db`), `WAL` mode, `busy_timeout=5000`, `BEGIN IMMEDIATE` + retry backoff, single reused connection. |
| **`MYSQL`** | BungeeCord / Velocity networks | Built-in `ArrayBlockingQueue` connection pool (size 8, `isValid(2)`), `FOR UPDATE` locking, cross-server sync heartbeat (listings, accounts, bans). |
| **`YAML`** | Flat-file fallback | Atomic `temp + move` saves (`data/state.yml`, `bans.yml`, `blacklist.yml`, `muted.yml`). |

**Automatic migrations:**
- Versioned schema table (`dh_schema`) for SQL and `data/schema.yml` for YAML.
- Legacy Netherite/Vault balances convert automatically to diamonds (`migration.netherite-ingots-per-diamond`, `migration.vault-coins-per-diamond`) without deleting old columns.
- Switching `YAML → SQLITE/MYSQL` imports listings, balances, `autoSellXp`, and `expiredItems` once automatically.

### Localization (`messages.yml`)

All player-facing messages across the **auction house, banking, admin tools, Auto-Sell, `/trade`, `/tradeshop`, and GUI chat prompts** live in `plugins/DiamondHouse/messages.yml` (default text is Finglish; fully editable with `&` legacy and `&#RRGGBB` hex colors).

- Bundled defaults always act as a fallback so new keys added in updates never break existing files.
- `DiamondHouseEnterpriseTest` scans the entire Java source tree and fails CI if any referenced message key is missing.

### Integrations & Placeholders

All soft-dependencies are optional and toggled individually under `hooks.*`:
- **Vault** — registers DiamondHouse as the economy provider only when no other economy plugin is registered (rejects fractional and `> Integer.MAX_VALUE` amounts; uses cached offline lookups).
- **PlaceholderAPI** — identifier `diamondhouse` (read-only lookup, never dirties disk state).
- **LuckPerms** — `diamondhouse.max.*`, `diamondhouse.tax.*` (including cached offline sellers), and `diamondhouse.fee.bypass`.
- **EssentialsX** — skips AFK players on market broadcasts.

<details>
<summary><b>PlaceholderAPI placeholders</b></summary>

| Placeholder | Description |
| :--- | :--- |
| `%diamondhouse_active_listings%` | Total active listings. |
| `%diamondhouse_my_listings%` | Player's active listings. |
| `%diamondhouse_unclaimed_diamonds%` | Bank / collection box balance. |
| `%diamondhouse_bank_balance%` | Alias of `unclaimed_diamonds`. |
| `%diamondhouse_pocket_diamonds%` | Plain diamonds & blocks in inventory. |
| `%diamondhouse_total_diamonds%` | Pocket + bank total. |
| `%diamondhouse_expired_count%` | Items waiting in `/dh expired`. |
| `%diamondhouse_autosell_xp%` | Lifetime Auto-Sell XP. |
| `%diamondhouse_autosell_progress%` | Current XP inside the current diamond bar. |
| `%diamondhouse_total_volume%` | Lifetime traded volume (formatted). |
| `%diamondhouse_total_sales%` | Completed sales (`BUY` + `AUCTION_WON`). |
| `%diamondhouse_average_price%` | Average sale price (1 decimal). |

</details>

### Discord Webhooks

Set `discord.webhook-url` to post embeds for new listings, purchases, and auction wins using Java 21's native `HttpClient`. Requests drain through a bounded queue (`max 64`, `400 ms` spacing) so bursts never hit Discord rate limits and failures never affect gameplay.

---

## 💻 For Developers

### Technical Architecture

```mermaid
flowchart LR
    CMD["Commands & TabComplete"] --> CORE["AuctionManager"]
    GUI["13 GUIs / GuiManager"] --> CORE
    API["DiamondHouseAPI + 6 Events"] --> CORE
    TS["TradeShopManager"] --> CORE
    TR["RemoteTradeManager / TradeSession"] --> CORE
    AS["AutoSellManager / AutoSellGui"] --> CORE

    CORE --> ECO["DiamondEconomy (physical)"]
    CORE --> ACC["AccountData (dirty callbacks)"]
    CORE --> DB["DatabaseManager (JDBC Pool / SQLite WAL / MySQL)"]
    CORE --> YAML["StorageManager (atomic YAML fallback)"]
    CORE --> SCH["SchedulerUtil (Paper / Folia)"]
    CORE --> HOOKS["Vault / PAPI / LuckPerms / Essentials"]
    CORE --> HOOK["DiscordWebhook (bounded queue)"]
```

<details>
<summary><b>Package layout</b></summary>

```text
src/main/java/com/diamondhouse/
├── DiamondHouse.java              # Lifecycle, timers, hooks, API registration, reload
├── api/
│   ├── DiamondHouseAPI.java       # Public service facade
│   ├── DiamondHouseApiImpl.java
│   └── event/                     # 6 Bukkit events (4 cancellable, 2 post-settle)
├── autosell/AutoSellManager.java  # Item -> XP valuation & safety rules
├── command/DiamondHouseCommand    # /dh, /ah, /sell, /bal, /pay, /deposit, /withdraw, /trade, /tradeshop
├── config/                        # PluginConfig (validated/clamped), Messages (fallback defaults)
├── database/DatabaseManager.java  # Pool, WAL, BEGIN IMMEDIATE + retry, atomic settlement
├── economy/DiamondEconomy.java    # Physical diamonds/blocks, custom-meta guard, chunking
├── gui/                           # GuiManager + 12 inventory GUIs
├── hooks/                         # Vault, PlaceholderAPI, LuckPerms, Essentials
├── manager/AuctionManager.java    # Market engine, tax, filters, bans, events, sync
├── model/                         # AuctionItem, Bid, AccountData (+ ExpiredEntry), CurrencyType, TransactionRecord
├── storage/StorageManager.java    # Atomic YAML persistence & migrations
├── trade/                         # RemoteTradeManager + TradeSession
├── tradeshop/TradeShopManager.java# Chest sign shops, template lock, grief protection
└── util/                          # TextUtil (Registry.SOUNDS), ItemSerializer, SchedulerUtil, DiscordWebhook
```

</details>

### Concurrency, Atomicity & Folia Safety

- **Atomic SQL transitions:** Every money-moving operation executes inside a single transaction:
  - `atomicDeleteAndSettle` — deletes listing, reads authoritative `dbTopBid` **before** deleting `dh_bids`, atomically debits buyer's virtual portion (`WHERE unclaimed_diamonds >= ?`), credits seller / inserts claim-box item, and records the audit row.
  - `atomicPlaceBid` — locks listing (`FOR UPDATE` / `BEGIN IMMEDIATE`), validates top bid against DB, debits bidder's virtual portion, inserts bid, updates anti-snipe expiry, refunds previous high bidder, and writes audit row.
  - `atomicDebitAccount` / `atomicCreditAccount` / `atomicTransfer` — power `/deposit`, `/withdraw`, and `/pay` with zero cross-server double-spend window.
  - `settleTradeShopSale` & `addAutoSellXp` — atomic credit + audit / XP conversion.
- **No zombie listings:** On SQL backends, `save()` never re-inserts `activeListings.values()`, preventing stale nodes from resurrecting deleted listings.
- **SQLite contention:** Runs in `WAL` mode with `PRAGMA busy_timeout=5000`, `BEGIN IMMEDIATE` write transactions (eliminating `SHARED → RESERVED` upgrade deadlocks), and exponential retry backoff.
- **Read-only hygiene:** `getAccountReadOnly(uuid)` never inserts empty accounts or triggers `markDirty()`. Real mutations fire `AccountData`'s dirty callback.
- **Overflow safety:** `AccountData` balances and `AuctionItem.getNextMinBid` clamp safely with `long` arithmetic; `VaultEconomyProvider` rejects non-finite and `> Integer.MAX_VALUE` amounts.
- **Folia region compliance:** `SchedulerUtil` routes tasks via `EntityScheduler` (`runPlayer`), `RegionScheduler` (`runLocation` for blocks/signs), `GlobalRegionScheduler` (`runGlobalTimer`, strictly enforcing `delay >= 1` & `period >= 1`), and `AsyncScheduler` (`runAsync`). `TradeSession` completes via a two-step region hop (`player1` → `player2`) with rollback and region-safe item returns.

### Developer API

#### Obtaining the API

```java
// Preferred: Bukkit ServicesManager
DiamondHouseAPI api = Bukkit.getServicesManager().load(DiamondHouseAPI.class);

// Or static accessor once DiamondHouse is enabled
DiamondHouseAPI api = DiamondHouse.getAPI();
```

Always null-check (or list `DiamondHouse` in `depend` / `softdepend` in your `plugin.yml`).

#### Events

| Event | Cancellable | Fired when |
| :--- | :---: | :--- |
| `DiamondHouseListEvent` | Yes | Before a listing goes live (command, GUI, or API). |
| `DiamondHousePurchaseEvent` | Yes | Before a Buy-It-Now purchase charges the buyer. |
| `DiamondHouseBidEvent` | Yes | Before a bid is charged. |
| `DiamondHouseCancelEvent` | Yes | Before a listing is cancelled (seller or admin). |
| `DiamondHouseSoldEvent` | No | After a Buy-It-Now purchase commits atomically. |
| `DiamondHouseAuctionEndEvent` | No | After a bidding auction settles to its winner. |

```java
@EventHandler
public void onPurchase(DiamondHousePurchaseEvent event) {
    if (shouldBlock(event.getBuyer(), event.getListing())) {
        event.setCancelled(true); // zero diamonds moved
    }
}
```

### Version Compatibility (1.20.5–26.4)

- **Bytecode:** Compiled with Java 21 (`--release 21`), running natively on **Java 21 (MC 1.20.5–1.21.x)** and **Java 25 (MC 26.1–26.4)**.
- **Sounds:** `TextUtil.resolveSound` queries `Registry.SOUNDS` (`NamespacedKey`) first and falls back to `Sound.valueOf` for older APIs.
- **Interactive Chat:** Clickable `/trade` prompts use native **Adventure `Component`s** (no deprecated `spigot().sendMessage`).
- **Items:** `ItemSerializer` uses Bukkit YAML serialization (`DataVersion`-aware across modern Data Components).
- **Notes for Java 25 / 26.4:** `ItemMeta.hasCustomModelData()` works via Paper's compatibility layer; `sqlite-jdbc` may log a harmless native-access warning on Java 25 unless `--enable-native-access=ALL-UNNAMED` is passed.

### Building & Testing

```bash
mvn package   # compiles, runs all 160 tests, builds shaded target/DiamondHouse-1.0.0.jar
mvn test      # run test suite only
```

| Test Suite | Tests | Coverage |
| :--- | ---: | :--- |
| `DiamondEconomySelfCheck` | 5 | Denomination math, formatting, categories, bid increments. |
| `DiamondHouseBugHuntTest` | 85 | 100-thread races, economy, bidding, expirations, payment modes, validation, tax, banking, filters, persistence, cross-server locks, localization, pipelines. |
| `DiamondHouseEnterpriseTest` | 27 | SQLite CRUD/analytics, source-tree `messages.yml` key scan, hooks, config parsing, SQL/YAML migrations. |
| `DiamondHouseRegressionTest` | 19 | Bans, admin expire vs delete, auto-claim, source-faithful refunds, zero persistence, stripped search, mute, tab completion, Auto-Sell. |
| `DiamondHouseScriptTest` | 9 | End-to-end workloads including a 250-op randomized diamond-invariant check. |
| `DiamondHouseBugFixTest` | 8 | Atomic cross-server bid race, overflow clamping, >64 stack chunking, read-only account hygiene, config clamping, atomic TradeShop sale, ban sync, clean SQLite init. |
| `DiamondHouseApiTest` | 7 | API facade + all 6 events & cancellation veto paths. |
| `DiamondHouseThousandPlayerSoakTest` | 1 | **1,000 concurrent players · 8,000 mixed ops across 2 nodes sharing SQLite WAL** (`~550 ops/sec`, `diff = 0`). |

### Automated Releases (CI/CD)

- **[CI](.github/workflows/ci.yml):** Runs `mvn -B package` on every push and PR to `main` and uploads the built JAR artifact.
- **[Release](.github/workflows/release.yml):** Push any `v*` tag (e.g. `git tag v1.0.1 && git push origin v1.0.1`) or trigger manually via `workflow_dispatch` — GitHub Actions builds, tests, generates release notes, and attaches the shaded `DiamondHouse-*.jar` automatically.

---

## 👤 Author & License

Created and maintained by **[Yorunuito](https://github.com/Yorunuito)**.

Licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**.  
Copyright (C) 2026 Yorunuito — see [LICENSE](LICENSE) for full terms.
