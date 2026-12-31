# DiamondHouse

**Enterprise auction house for Minecraft servers, anchored to a physical diamond economy.**

[![Java](https://img.shields.io/badge/Java-21%20%7C%2025%20LTS-orange.svg?style=flat-square&logo=openjdk)](https://www.oracle.com/java/)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.20.5%E2%80%9326.4-brightgreen.svg?style=flat-square&logo=curseforge)](https://papermc.io/)
[![Platforms](https://img.shields.io/badge/Platforms-Paper%20%7C%20Purpur%20%7C%20Folia-blue.svg?style=flat-square)](https://papermc.io/)
[![Database](https://img.shields.io/badge/Database-SQLite%20%7C%20MySQL%20%7C%20YAML-yellow.svg?style=flat-square&logo=mysql)](https://mysql.com/)
[![Tests](https://img.shields.io/badge/Tests-160%20passed%20(100%25)-success.svg?style=flat-square)](src/test/)
[![License](https://img.shields.io/badge/License-AGPL--3.0-blue.svg?style=flat-square)](LICENSE)

Unlike legacy auction plugins that trade virtual bank numbers and inflate the economy into
irrelevance, DiamondHouse binds every transaction to tangible items — diamonds and diamond
blocks, plus its virtual diamond bank. It ships with atomic cross-server settlement, a lossless
collection box, full audit logging, and a test suite that attacks every subsystem from happy
paths to 100-thread race conditions.

---

## Table of contents

- [Overview](#overview)
- [Features](#features)
- [Installation](#installation)
- [Commands and permissions](#commands-and-permissions)
- [Economy engine](#economy-engine)
- [Bidding and anti-snipe](#bidding-and-anti-snipe)
- [Collection box](#collection-box)
- [GUI guide](#gui-guide)
- [PlaceholderAPI](#placeholderapi)
- [Configuration](#configuration)
- [Localization](#localization)
- [Database and cross-server sync](#database-and-cross-server-sync)
- [Integrations](#integrations)
- [Plugin API](#plugin-api)
- [Discord notifications](#discord-notifications)
- [Building and testing](#building-and-testing)
- [Architecture](#architecture)
- [Quality record](#quality-record)
- [License](#license)

---

## Overview

DiamondHouse is a complete auction house with two market modes — instant **Buy-It-Now** listings
and timed **bidding auctions** — plus a small banking layer so players can shop without carrying
stacks of diamonds. Market messaging lives in `messages.yml` (the trade and shop prompts are
currently inline English), every gameplay knob in `config.yml`, and the plugin targets Paper,
Purpur and Folia. Spigot is not supported: the GUI chat input uses Paper's `AsyncChatEvent`.

Core design rules the code enforces:

- **No duplication in the market core.** Purchases, cancellations and auction settlements commit
  as a single database transaction; on networks, a `DELETE` row-count decides exactly one winner.
- **No silent loss.** Earnings, refunds and overflow land in the player's collection box; drained
  accounts and bans are written to disk. A purchased item is dropped only when the buyer's
  inventory is full, and trade/shop overflow is likewise dropped or kept in the claim box.
- **One currency, end to end.** Every price, sale, refund, tax and payout is in diamonds —
  from listing through auto-claim to the audit log.

---

## Features

### Economy
- Physical **diamonds and diamond blocks** with configurable denomination (default `1 block = 9`)
  and automatic exact-change dispensing.
- Three payment modes: `HYBRID` (bank first, then pocket), `VIRTUAL_ONLY`, `INVENTORY_ONLY`.
- Flat sales tax, optional progressive brackets, per-rank overrides via `diamondhouse.tax.<rate>`,
  and upfront listing fees with `diamondhouse.fee.bypass`.

### Market
- Buy-It-Now listings and timed bidding auctions with minimum-increment enforcement and instant
  outbid refunds.
- Anti-snipe protection: bids inside the closing window extend the clock.
- Category, type, rarity, enchantment and custom-model-data filters; five sort modes; name, lore
  and seller search that ignores color codes.
- Shulker box and bundle inspection before purchase (each independently toggleable).
- Server-wide broadcasts for new listings, sales and auction wins — with per-player mute
  (`/dh announce`) and AFK skip when Essentials is present.

### Safety and operations
- Atomic settlement: listing row, seller credit, claim-box items and audit record commit together;
  a crash cannot half-apply a trade.
- Cross-server locking over a shared MySQL database: two servers racing the same listing produce
  exactly one winner; the loser is refunded to the exact source of their funds.
- Thread-safe account model, region-thread-safe inventory delivery (Folia), off-thread audit
  writes (`database.async-io`), and dirty-tracking so idle servers skip redundant disk writes.
- Ban system that survives restarts and blocks both selling and trading; material, lore and name
  blacklists; minimum-durability enforcement.
- SQLite (default, zero-config), MySQL (networks) or YAML (flat file). The JDBC drivers are
  shaded into the plugin jar — no manual driver installation.
- Full localization in `messages.yml` with a source-tree scan test that fails the build when a
  referenced key is missing.
- **Public plugin API**: a Bukkit service facade plus six events (listing, purchase, bid, cancel,
  sold, auction end) so other plugins can drive and observe the market — see
  [Plugin API](#plugin-api).
- **Automatic item selling (`/sell`)**: a 54-slot GUI where players drop items and the server buys
  them for XP. Every 100 XP (configurable) pays 1 diamond straight into the player's wallet; the XP
  bar is shown in the GUI and the lifetime progress persists per player.

---

## Installation

1. Requirements: **Java 21 or 25**, a **Paper / Purpur / Folia** server on 1.20.4 or newer.
2. Drop `DiamondHouse-1.0.0.jar` into `plugins/`.
3. Start the server. The SQLite/MySQL JDBC drivers are bundled in the jar; the plugin creates the
   data folder and writes default `config.yml` and `messages.yml` on first boot.
4. Adjust `plugins/DiamondHouse/config.yml`, then run `/dh reload`.

---

## Commands and permissions

Primary command: `/diamondhouse` — aliases `/dh`, `/ah`, `/auctionhouse`.

### Player commands

| Command | Description | Permission |
| :--- | :--- | :--- |
| `/dh` | Open the auction house. | `diamondhouse.use` |
| `/dh sell <price> [amount\|all]` | List the held item as Buy-It-Now (`all` = the whole held stack). | `diamondhouse.sell` |
| `/dh bid <price> [amount\|all]` | Start a timed bidding auction. | `diamondhouse.sell` |
| `/dh pay <player> <amount>` | Send diamonds to a player (online or cached offline). | `diamondhouse.use` |
| `/dh bal [player]` | Show pocket, collection-box and expired-item balances. | `diamondhouse.use` |
| `/dh deposit <amount\|all>` | Move diamonds from the inventory into the wallet (`all` = every diamond you carry). | `diamondhouse.use` |
| `/dh withdraw <amount\|all>` | Cash out from the wallet into the inventory; tells you the available amount if short. | `diamondhouse.use` |
| `/cashout <amount\|all>` | Alias of `/dh withdraw`. | `diamondhouse.use` |
| `/dh search <keyword>` | Open the market filtered by name, lore or seller. | `diamondhouse.use` |
| `/dh claim` | Collect all waiting diamonds into the inventory. | `diamondhouse.use` |
| `/dh listings` | Manage your active listings. | `diamondhouse.use` |
| `/dh bids` | View auctions you are bidding on. | `diamondhouse.use` |
| `/dh stats` | Real-time market analytics. | `diamondhouse.use` |
| `/dh history [player]` | Transaction audit log (own history; global for admins). | `diamondhouse.use` |
| `/dh expired` | Reclaim expired, won and cancelled items. | `diamondhouse.use` |
| `/sell` | Open the automatic item-selling GUI (`/autosell` alias). | `diamondhouse.sell` |
| `/dh announce` | Toggle market broadcasts for yourself. | `diamondhouse.use` |
| `/dh help [1-3]` | Multi-page help. | `diamondhouse.use` |

### Admin commands

| Command | Description | Permission |
| :--- | :--- | :--- |
| `/dh admin` | Graphical market manager (expire / delete any listing). | `diamondhouse.admin` |
| `/dh admin gui` | Same as `/dh admin` (explicit form). | `diamondhouse.admin` |
| `/dh admin give <player> <amount>` | Add to a player's collection account. | `diamondhouse.admin` |
| `/dh admin take <player> <amount>` | Remove from a player's collection account. | `diamondhouse.admin` |
| `/dh admin set <player> <amount>` | Set the balance to exactly this value; `0` clears it. | `diamondhouse.admin` |
| `/dh admin reset <player>` | Set the balance to `0`. | `diamondhouse.admin` |
| `/dh admin balance <player>` | Show that player's wallet and pocket balances. | `diamondhouse.admin` |
| `/dh admin history [player]` | Global (or per-player) audit log. | `diamondhouse.admin` |
| `/dh admin ban <player> [reason]` | Ban a player from the market (persisted; DB-wide on MySQL). | `diamondhouse.admin` |
| `/dh admin pardon <player>` | Lift a market ban. | `diamondhouse.admin` |
| `/dh admin blacklist <add\|remove>` | Blacklist or un-blacklist the material in your hand. | `diamondhouse.admin` |
| `/dh admin reload` | Flush pending data, reload config and messages, reschedule timers. | `diamondhouse.admin` |

The older top-level shortcuts (`/dh give`, `/dh take`, `/dh set`, `/dh reset`, `/dh ban`,
`/dh pardon`, `/dh blacklist`, `/dh reload`) still work and call the same handlers. `give`/`take`
are relative; `set`/`reset` are absolute. A negative `set`/`give`/`take` amount is rejected.
Tab completion follows the argument that is actually expected at each position: price → amount
(or `all`) for `sell`/`bid`; player → amount for admin commands and `/pay`; and `all`/amount for
`/deposit` and `/withdraw`.

In the admin GUI, **left-click** force-expires a listing (item returns to the seller's claim
box) and **right-click** deletes it permanently (item destroyed, top bidder refunded).

### Permission nodes

| Node | Default | Effect |
| :--- | :--- | :--- |
| `diamondhouse.use` | `true` | Browse, buy, bid, bank, claim. |
| `diamondhouse.sell` | `true` | Create listings. |
| `diamondhouse.max.<n>` | `false` | Raise the active-listing cap (highest wins; admin = 100). |
| `diamondhouse.tax.<rate>` | `false` | Custom sales-tax rate (lowest wins; admin = 0). |
| `diamondhouse.fee.bypass` | `false` | Skip listing fees. |
| `diamondhouse.tradeshop.create` | `true` | Create chest sign trade shops. |
| `diamondhouse.admin` | `op` | Admin commands, GUI, global history, cancel others' listings. |

---

## Economy engine

### Denomination

```
balance = raw_diamonds + (diamond_blocks x diamonds-per-block)
```

Withdrawals take raw diamonds first, then break blocks and return exact change. Deposits compact
into blocks to save inventory slots.

### Payment modes (`economy.payment-mode`)

| Mode | Behaviour |
| :--- | :--- |
| `HYBRID` *(default)* | Spend the virtual bank first, then the pocket; exact change returned. |
| `VIRTUAL_ONLY` | Only the bank balance is spendable; inventory is never touched. |
| `INVENTORY_ONLY` | Classic mode: physical items only. |

Failed cross-server purchases refund to the **exact sources** the money came from — bank money
back to the bank, pocket money back to the pocket.

### Tax and fees

- `sales-tax-percent` — flat rate deducted from the seller on settlement (buyer always pays the
  full listed price).
- Progressive brackets (`economy.progressive-tax.brackets`) override the flat rate by price tier;
  a `max-price: -1` tier catches everything above the previous one.
- `diamondhouse.tax.<rate>` lets ranks override the computed rate; `diamondhouse.admin` and
  `diamondhouse.tax.0` pay zero.
- Listing fees = fixed + percent, charged up front and **refunded automatically if the listing is
  rejected** for any reason.

---

## Bidding and anti-snipe

- The first bid must meet the starting price; every counter-bid must beat the current high bid by
  `bid-increase-percent` (default 25%), with a floor of `+1` diamond.
- Being outbidded refunds the previous high bid instantly into their collection box, with a
  notification.
- A bid placed while less than `last-bid-extra-time-seconds` remain extends the auction to give
  everyone a fair chance to answer.
- When the timer ends, the item moves to the winner's claim box (`/dh expired`) and the net
  proceeds (after tax) credit the seller's collection box — offline players included.
- Auctions with bids cannot be cancelled by the seller; admins can, and the top bidder is always
  refunded.

---

## Collection box

Everything that cannot safely enter an inventory waits in the player's collection box:

- sale proceeds, outbid refunds, and cancelled-listing returns → `/dh claim` (diamonds) or
  `/dh expired` (items);
- `/dh withdraw` moves diamonds out on request;
- `/dh claim` moves every waiting diamond and leaves whatever does not fit in the box —
  items are never dropped on the ground;
- expired auction items, won auctions and admin force-returns all arrive here.

---

## Automatic selling (`/sell`)

`/sell` (alias `/autosell`) opens a 54-slot GUI. Drop items into the 36 sell slots (shift-click
works), then press **SELL ALL**. The server buys every item that has a value:

- **100 XP = 1 diamond** by default (`autosell.xp-per-diamond`). The diamond is added to the
  player's wallet (the same balance `/dh bal` shows and `/cashout` withdraws), not to the item
  claim box.
- The **nine-slot XP bar** at the bottom shows current progress. The summary item shows the wallet
  balance, the value of the items currently in the sell area and how many diamonds they will earn.
- Values live under `autosell.values` (exact material) and `autosell.groups` (suffix groups such
  as `_LOG`, `_WOOL`, `_ORE`), with `block-default-xp` for any unlisted block. The built-in table
  covers every vanilla item family — wood variants, coloured blocks, copper oxidation/wax
  variants, stone shapes, plants, food, potions, discs, sherds, smithing templates and gear tiers.
  Set a value to `0` to make that material unsellable.
- **Never sold**: bedrock, barriers, command blocks, spawners, structure blocks and similar
  protected blocks. Custom-named/lore items from other plugins are skipped by default
  (`autosell.skip-custom-items`).
- Damaged tools/armor lose value proportionally (floor `min-durability-multiplier`); enchanted
  items gain `enchanted-multiplier`.
- Unsold items are returned when the GUI closes. On a server stop they are moved to the claim box.
- The lifetime XP total persists for YAML and SQLite/MySQL. On MySQL the XP + diamond conversion
  runs as one atomic row update, so two servers cannot double-pay the same 100 XP.

`/dh sell` is the auction-listing command; `/sell` is this automatic buyer.

---

## GUI guide

### Main market (54 slots)

```
+-------------------------------------------------------------+
| [00 ................................................. [44]   |  45 listings per page
+-------------------------------------------------------------+
| 45 Profile head  : stats left / market analytics right      |
| 46 Compass       : search in chat left / clear search right |
| 47 Hopper        : category, type, rarity, special filters  |
| 48 Arrow         : previous page                            |
| 49 Clock         : page counter, refresh left / sort right  |
| 50 Arrow         : next page                                |
| 51 Chest         : my listings left / my bids right         |
| 52 Ender chest   : claim box (expired, won, cancelled)      |
| 53 Diamond       : claim all collection-box currencies      |
+-------------------------------------------------------------+
```

Filter controls on slot 47 — left-click cycles the category, right-click the auction type
(all / BIN / bids), shift-left-click the rarity, shift-right-click special (enchanted-only /
custom-model-data-only). The title always shows the true page count.

### Other GUIs
- **Confirm purchase / confirm bid** — price, your relevant balance under the active
  payment mode, and minimum-bid guidance; custom bids are typed in chat within a 30-second window.
- **My listings / my bids / expired / admin** — all paginated with arrows.
- **Market analytics** — volume, completed sales, tax burned, average price (cached for a few
  seconds so re-opens never stall the main thread).
- **Transaction history** — paginated audit trail with per-action icons.
- **Shulker / bundle preview** — read-only 27-slot inspection.

---

## PlaceholderAPI

Identifier: `diamondhouse` (soft-depend; the expansion registers only when PAPI is installed and
enabled in `hooks.placeholderapi`). Values are read live on every request, so TAB/scoreboard
updates the moment a balance changes.

| Placeholder | Output |
| :--- | :--- |
| `%diamondhouse_active_listings%` | Active listings on the market. |
| `%diamondhouse_my_listings%` | The player's active listings. |
| `%diamondhouse_unclaimed_diamonds%` | Diamonds waiting in the collection box. |
| `%diamondhouse_bank_balance%` | Same as `unclaimed_diamonds` (alias). |
| `%diamondhouse_pocket_diamonds%` | Diamonds in the player's inventory. |
| `%diamondhouse_total_diamonds%` | Pocket + bank (same number Vault reports). |
| `%diamondhouse_expired_count%` | Items waiting in `/dh expired`. |
| `%diamondhouse_autosell_xp%` | Lifetime auto-sell XP. |
| `%diamondhouse_autosell_progress%` | Current XP inside the 100-XP bar. |
| `%diamondhouse_total_volume%` | Lifetime traded volume, grouped (e.g. `45,200`). |
| `%diamondhouse_total_sales%` | Completed sales (BUY + AUCTION_WON). |
| `%diamondhouse_average_price%` | Average sale price (1 decimal). |

---

## Configuration

The bundled `plugins/DiamondHouse/config.yml` is the full reference and is heavily commented.
The shape:

```yaml
database:
  type: "SQLITE"                 # SQLITE | MYSQL | YAML
  sqlite: { file: "diamondhouse.db" }
  mysql: { host: localhost, port: 3306, database: diamondhouse,
           username: root, password: "", ssl: false }
  cross-server-sync: { enabled: true, interval-seconds: 5 }
  async-io: true                 # audit/stat writes off the main thread

currencies:
  diamonds: { name: "Diamonds", diamonds-per-block: 9 }

economy:
  payment-mode: "HYBRID"                 # HYBRID | VIRTUAL_ONLY | INVENTORY_ONLY
  sales-tax-percent: 0.0
  progressive-tax:
    enabled: false
    brackets:
      tier1: { max-price: 50,    tax-percent: 0.0 }
      tier2: { max-price: 250,   tax-percent: 3.0 }
      tier3: { max-price: 1000,  tax-percent: 5.0 }
      tier4: { max-price: -1,    tax-percent: 8.0 }   # -1 = catch-all
  listing-fee-fixed-diamonds: 0
  listing-fee-percent: 0.0
  min-bin-price: 1          # max-bin-price: 1000000
  min-bid-price: 1          # max-bid-price: 1000000
  bid-increase-percent: 25.0
  last-bid-extra-time-seconds: 60
  auto-claim-diamonds-to-inventory: false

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
  min-durability-percent: 0
  blacklisted-materials: [BEDROCK, BARRIER, STRUCTURE_BLOCK, STRUCTURE_VOID,
                          COMMAND_BLOCK, CHAIN_COMMAND_BLOCK, REPEATING_COMMAND_BLOCK,
                          JIGSAW, LIGHT]
  blacklisted-lore-keywords: ["Soulbound", "Quest Item", "Untradeable", "Non-transferable"]
  blacklisted-name-keywords: ["Admin Tool", "Staff Wand"]

gui:
  titles:                 # all colorizable, incl. hex &#RRGGBB
    main-auction: "&8Diamond House &7(Page %page%/%pages%)"
    # confirm-buy, confirm-bid, my-listings, my-bids, expired-items,
    # admin-menu, shulker-preview, bundle-preview, market-stats, transaction-history
  slots:                  # bottom row of the main market
    profile: 45
    search: 46
    filter: 47
    previous-page: 48
    refresh-and-sort: 49
    next-page: 50
    my-listings: 51
    expired-items: 52
    collection-box: 53

broadcasts:
  on-bin-listed: true
  on-bid-listed: true
  on-item-sold: false
  on-auction-won: true

discord:
  webhook-url: ""

sounds:                   # Bukkit Sound names; "" disables
  open-gui: "BLOCK_CHEST_OPEN"
  purchase-success: "ENTITY_PLAYER_LEVELUP"
  # bid-placed, outbid-alert, listing-created, item-sold,
  # listing-cancelled, action-error, page-turn
```

`/dh reload` flushes pending changes to disk first, then reloads config, messages, bans and
reschedules the expiration / auto-save / cross-server timers — a restart is never required.

---

## Localization

Market messages live in `plugins/DiamondHouse/messages.yml` (trade and chest-shop prompts are
currently inline English):

| Section | Covers |
| :--- | :--- |
| `prefix` | Injected everywhere through `%prefix%`. |
| `general.` | Permissions, validation, blacklist, bans, disabled features. |
| `listings.` | Listing lifecycle, fees, expiry alerts. |
| `bids.` | Bid placement, outbids, increments. |
| `transactions.` | Purchases, sales, auction wins, refunds. |
| `payments.` | `/dh pay`. |
| `banking.` | Deposit, withdraw, claim, expired reclaim. |
| `admin.` | give/take, ban/pardon, blacklist, reload. |
| `broadcasts.` | Market broadcasts and chat prompts. |
| `usage.` | Command syntax hints. |
| `balance.` | `/dh bal` panel. |
| `console.` | Console output. |
| `help.` | Three-page `/dh help`. |

Rules:

- Placeholders are simple `%name%` pairs (`%amount%`, `%currency%`, `%player%`, `%price%`,
  `%fee%`, `%tax%`, `%reason%`, …) replaced at send time; colors support `&` codes and
  `&#RRGGBB` hex.
- An unknown key renders as an empty string — raw keys never leak into game.
- Bundled defaults are always loaded as a fallback, so new keys shipped in updates merge into
  existing translations automatically.
- `DiamondHouseEnterpriseTest` scans the entire Java source tree and fails the build if any
  referenced message key is missing from `messages.yml`.

---

## Database and cross-server sync

### Storage backends

| Type | Use case |
| :--- | :--- |
| `SQLITE` (default) | Single servers — zero configuration, file in `data/`. |
| `MYSQL` | BungeeCord / Velocity networks sharing one market. |
| `YAML` | Flat-file fallback (`data/listings.yml`, `data/accounts.yml`). |

Tables (`dh_listings`, `dh_bids`, `dh_accounts`, `dh_expired`, `dh_transactions`) are created
automatically. Both JDBC drivers are shaded into the plugin jar, so no server-side download or
manual installation is required.

### Automatic data upgrades

Every start (and `/dh reload`) checks the stored data format and upgrades it in place before
anything is read, so an old server keeps working without a manual SQL step:

- **SQL:** a `dh_schema` table records the last applied version. Each release adds one numbered
  migration, applied inside a transaction and recorded once; re-running is a no-op, and a fresh
  database is stamped instead of replaying history. A failed migration rolls back and retries on
  the next start — no half-upgraded database.
- **YAML:** `data/schema.yml` records the last applied data version. Legacy `state.yml` /
  `accounts.yml` files are rewritten once, atomically (temp file + rename).
- **Netherite/Vault → diamonds:** the plugin is diamond-only, so any legacy balances are converted
  once at the configured rates instead of being deleted:
  `migration.netherite-ingots-per-diamond` (default `4`) and
  `migration.vault-coins-per-diamond` (default `100.0`). Legacy listing and audit rows have their
  currency normalised to `DIAMOND`, so old listings stay buyable.
- **Column safety:** the old `unclaimed_netherite` / `unclaimed_vault` columns are left in place
  (never dropped) so a second server still on an older build cannot break.
- **YAML → SQL switch:** changing `database.type` from `YAML` to `SQLITE`/`MYSQL` imports the old
  `state.yml` market once (listings, balances and claim-box items) and records it in
  `data/schema.yml`, so an upgrade never looks like "all my auctions disappeared".

### Atomic purchase lock

Every purchase, cancellation and expiration settles in one database transaction:

```sql
DELETE FROM dh_listings WHERE id = ?;   -- rows affected == 1 wins the race
-- then, in the same transaction:
--   credit the seller's account / insert the winner's claim-box item
--   write the audit row
--   delete the listing's bid rows
```

If two servers click Buy on the same listing in the same millisecond, exactly one commits. The
loser's buyer is refunded to the exact payment source and told the listing is gone.

### Network heartbeat

`cross-server-sync.interval-seconds` (default 5) drives an async poll that pulls new remote
listings, account deltas, claim-box items and bans, and drops locally stale listings, with zero
tick impact. The poll only runs for the MySQL backend; a single-server SQLite install never
reloads its own market every few seconds.

In YAML mode, listings and accounts are written together to `data/state.yml` in one atomic move
(so a crash cannot save one half of a sale); the audit log still uses the bundled SQLite file.

### Setup

```yaml
database:
  type: "MYSQL"
  mysql:
    host: "db.yournetwork.net"
    port: 3306
    database: "diamondhouse"
    username: "minecraft"
    password: "your_secure_password"
    ssl: false
  cross-server-sync:
    enabled: true
    interval-seconds: 5
```

Apply the same block to every backend and restart (or `/dh reload`).

---

## Integrations

All integrations are soft-dependencies and individually gated by the `hooks.*` toggles:

| Plugin | What DiamondHouse uses it for |
| :--- | :--- |
| **Vault** | Registers DiamondHouse as the server economy (diamond balance) when no other economy plugin is installed. |
| **PlaceholderAPI** | The `%diamondhouse_*%` expansion. |
| **LuckPerms** (or any perms plugin) | `diamondhouse.max.*`, `diamondhouse.tax.*`, fee bypass. |
| **EssentialsX** | AFK detection so broadcasts skip away players. |

Nothing reflects against a plugin that is not installed; hooks are loaded with reflection and
fail silently.

---

## Plugin API

Other plugins can drive and observe the whole market without reflection hacks.

### Depending on the API

```xml
<dependency>
    <groupId>com.diamondhouse</groupId>
    <artifactId>DiamondHouse</artifactId>
    <version>1.0.0</version>
    <scope>provided</scope>
</dependency>
```

### Obtaining the service

```java
// Preferred: Bukkit service lookup (no class-loading coupling at startup)
DiamondHouseAPI api = Bukkit.getServicesManager().load(DiamondHouseAPI.class);

// Or the static accessor, once DiamondHouse is enabled
DiamondHouseAPI api = DiamondHouse.getAPI();
```

Both return `null` while DiamondHouse is not installed or not enabled — always null-check (or
add `depend: [DiamondHouse]` / `softdepend: [DiamondHouse]` to your `plugin.yml`).

### What the facade covers

| Area | Methods |
| :--- | :--- |
| Market reads | `getListing`, `getListings`, `getFilteredListings`, `getActiveListingCount`, `getPlayerActiveListingCount`, `getMaxListings` |
| Accounts | `getAccount`, `getBalance`, `give` (audit-logged), `take` (audit-logged, clamped) |
| Market actions | `createListing`, `purchase`, `placeBid`, `cancelListing`, `cancelListingAsAdmin` |
| Banking | `pay`, `deposit`, `withdraw` |
| Moderation | `isBanned`, `ban`, `pardon` |
| Analytics | `getMarketAnalytics`, `getRecentTransactions` |
| Meta | `getPluginConfig`, `getVersion` |

All actions run through the exact same core as the commands and GUI — same validation, same
atomic settlement, same persistence. `createListing` does **not** touch the caller's inventory
(the API caller owns inventory handling) and does not charge listing fees (a command-layer
concern).

### Events

Every event fires from the market core, so GUI, command and API actions are observed uniformly.
Cancellable events veto the action before a single diamond moves.

| Event | Type | Fired when |
| :--- | :--- | :--- |
| `DiamondHouseListEvent` | cancellable | A listing is about to go live (player, item, price, bidding, currency). |
| `DiamondHousePurchaseEvent` | cancellable | A Buy-It-Now purchase is about to be charged (buyer, listing). |
| `DiamondHouseBidEvent` | cancellable | A bid is about to be charged (bidder, listing, amount). |
| `DiamondHouseCancelEvent` | cancellable | A listing is about to be pulled (actor, listing). |
| `DiamondHouseSoldEvent` | post | A purchase fully settled (buyer, seller, price, tax, net). |
| `DiamondHouseAuctionEndEvent` | post | A bidding auction settled (winner, price, tax, net). |

Example — block listings that contain a quest item lore tag:

```java
public class ListGuard implements Listener {

    @EventHandler
    public void onAuctionList(DiamondHouseListEvent event) {
        ItemStack item = event.getItem();
        if (item == null || !item.hasItemMeta()) return;
        for (String line : item.getItemMeta().getLore() != null ? item.getItemMeta().getLore() : List.of()) {
            if (line.contains("Quest Item")) {
                event.setCancelled(true);
                event.getPlayer().sendMessage("§cQuest items cannot be auctioned.");
            }
        }
    }
}
```

Example — analytics logger:

```java
@EventHandler
public void onSold(DiamondHouseSoldEvent event) {
    getLogger().info(event.getItemName() + " sold for " + event.getPricePaid()
            + " (tax " + event.getTaxPaid() + ", seller got " + event.getNetPaid() + ")");
}
```

Guarantees: events run on the calling thread (the main thread in normal gameplay), inside the
market's synchronization boundary; a throwing listener never breaks market operations.

---

## Discord notifications

Set `discord.webhook-url` and the plugin posts embeds for new listings, purchases and auction
results through a native Java 21 HTTP client — no extra libraries. Sends are funnelled through a
bounded queue drained at a safe rate, so market bursts never hit Discord's rate limits, and a
failing webhook can never interrupt gameplay.

---

## Building and testing

```bash
mvn test        # run the full suite
mvn package     # build target/DiamondHouse-1.0.0.jar
```

The suite runs **151 tests** against a mocked Bukkit server (zero live server required):

| Suite | Tests | Focus |
| :--- | ---: | :--- |
| `DiamondEconomySelfCheck` | 5 | Denomination math, formatting, categories, bid arithmetic. |
| `DiamondHouseBugHuntTest` | 85 | 13 adversarial groups: 100-thread purchase races, economy arithmetic, bidding rules, expiration settlement, payment modes, validation boundaries, taxation, banking, filters/sorts, persistence, cross-server locks, account delta/claim-box ids, negated permissions, localization, full pipelines. |
| `DiamondHouseScriptTest` | 9 | End-to-end scenarios incl. a 250-operation randomized workload that asserts the diamond invariant after **every** operation. |
| `DiamondHouseEnterpriseTest` | 27 | SQLite CRUD and analytics, source-tree message-key scan, payment modes, permissions hooks, config parsing, DB edge cases, infrastructure safety, and SQL/YAML legacy-data migrations (netherite/vault → diamonds, listing currency normalisation, YAML → SQL import, run-once guarantees). |
| `DiamondHouseRegressionTest` | 19 | Pins every fix from the full bug audit: ban enforcement and persistence, admin expire-vs-delete, diamond auto-claim, source-faithful refunds, drained-account persistence, configured bid increments, stripped search, broadcast mute, config validation, bank-funded `/pay`, claim-box overflow, null-sort filtering, absolute admin `set`/`reset`, context-aware tab completion and auto-sell XP/value conversion. |
| `DiamondHouseApiTest` | 7 | Public API facade semantics plus the full event bus: List/Purchase/Bid/Cancel/Sold/AuctionEnd firing, and cancellation vetoing trades before any currency moves. |

---

## Architecture

```
src/main/java/com/diamondhouse/
├── DiamondHouse.java              # lifecycle, timers, hooks, API service, reload
├── api/
│   ├── DiamondHouseAPI.java       # public facade for other plugins
│   ├── DiamondHouseApiImpl.java
│   └── event/                     # 6 Bukkit events (4 cancellable, 2 post-settle)
├── autosell/AutoSellManager.java  # item -> XP values and safety rules
├── command/DiamondHouseCommand    # all subcommands + tab completion
├── config/
│   ├── PluginConfig.java          # typed config access, validation
│   └── Messages.java              # messages.yml with defaults fallback
├── database/DatabaseManager.java  # JDBC, atomic settlement, delta account writes, analytics
├── economy/DiamondEconomy.java    # physical currency engine
├── gui/                           # 13 GUI classes + GuiManager (holder-based click routing)
├── hooks/                         # Vault, PlaceholderAPI, LuckPerms, Essentials
├── manager/AuctionManager.java    # market core: listings, bids, tax, settlement, events
├── model/                         # AuctionItem, Bid, AccountData (+ nested ExpiredEntry), CurrencyType, TransactionRecord
├── storage/StorageManager.java    # YAML persistence (listings, accounts, bans, blacklist overrides)
├── trade/                         # RemoteTradeManager + TradeSession (nested TradeRequest)
├── tradeshop/                     # TradeShopManager (+ nested TradeShop)
└── util/                          # TextUtil, ItemSerializer, SchedulerUtil, DiscordWebhook
```

Threading model: market mutations are synchronized at the manager level, database settlement is
atomic per operation, account writes use pending deltas (safe on a shared MySQL database),
inventory delivery hops to the owning region thread on Folia, and audit writes run off-thread
when `async-io` is enabled.

Known limitations: the two trade viewers share one inventory (a client desync can require a
reopen); the TradeShop ownership registry only covers containers placed after the plugin was
installed (pre-existing containers require an admin to register them); and each database call
opens its own JDBC connection (simple and dependency-free, but not a pool). On a network,
account balances are reconciled on every sync tick: a withdrawal on two servers inside the same
window can use a stale local view. Purchases, cancellations and deletes stay atomically locked,
and bid history is append-only, but simultaneous bids inside one sync window are last-write-wins.

---

## Quality record

The original 120-test suite surfaced five production defects that manual testing would almost
certainly have missed (balance resets on reload, sales paid in the wrong denomination, money
destroyed on withdraw, hard-coded progressive brackets). Each fix was pinned by a regression
test; tests for the since-removed Netherite/Vault currencies were dropped with those features.

A subsequent full-codebase audit produced a 63-item bug list — from economy-critical defects
(admin item routing, burned listing fees, bans lost on restart, banned players still trading,
crash windows between database and memory settlement) down to dead configuration keys and
cosmetic inconsistencies. Every item was fixed and is now guarded by the regression suite, so the
class of bug — not just the instance — cannot silently return.

A later 106-item audit added the GUI-sell duplication fix (the command listing path is now shared),
the partial claim-box dupe fix, network-safe account deltas, configurable/validated GUI slots,
trade countdown and double-session fixes, trade-shop ownership tracking, and the missing bid
message keys. The suite currently reports **151/151 passing**.

---

## Author & Credits

Created and maintained by **[Yorunuito](https://github.com/Yorunuito)**.

Releases are built, tested, and published automatically by GitHub Actions on every `v*` tag.

---

## License

Copyright (C) 2026 [Yorunuito](https://github.com/Yorunuito)

This program is free software: you can redistribute it and/or modify it under the terms of the
**GNU Affero General Public License v3.0 (AGPL-3.0)** as published by the Free Software
Foundation, either version 3 of the License, or (at your option) any later version.

See the [LICENSE](LICENSE) file for the full license text.
