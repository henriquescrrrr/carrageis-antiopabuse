# AntiOPAbuse

**Admin Command Transparency Plugin for Paper 1.21.11+**

AntiOPAbuse is a lightweight accountability plugin. Every time an operator (or any configured player) uses a sensitive command — like `/give`, `/gamemode`, `/op`, etc. — the plugin **broadcasts** the action to the server, **logs** it to a file, prints it to the **console**, and optionally sends a **Discord webhook** notification. No admin can secretly use privileged commands.

---

## Features

**Command Monitoring** — watches a configurable list of privileged commands (game-altering + server management)
**Chat Broadcast** — announces monitored commands to all players or staff only
**File Logging** — appends every detection to `logs/commands.log` with timestamps, UUID, and optional IP
**Console Logging** — logs to the server console at INFO or WARNING level
**Discord Webhook** — sends rich embed notifications to a Discord channel (no external dependencies)
**Namespace Stripping** — `/minecraft:give` is treated identically to `/give` (prevents bypass)
**Multi-Language** — per-player language via [PlayerSettings](https://github.com/henriquescrrrr/carrageis-playersettings) (en_US, pt_PT, fr_FR)
**Optional Sound** — play a notification sound to broadcast recipients
**Hot Reload** — `/antiopabuse reload` updates config and language files without restarting
**Zero Dependencies** — pure Paper API + Adventure (MiniMessage), no external libraries

---

## Installation

1. Download `AntiOPAbuse-1.0.0.jar` (or build from source — see below).
2. Drop the JAR into your server's `plugins/` folder.
3. Start (or restart) the server.
4. The plugin will generate its default configuration in `plugins/AntiOPAbuse/`.
5. Edit `config.yml` to taste, then run `/antiopabuse reload`.

### Building from Source

```bash
git clone https://github.com/henriquescrrrr/carrageis-antiopabuse.git
cd AntiOPAbuse
./gradlew build
```

The compiled JAR will be in `build/libs/`.

**Requirements:** Java 21, Gradle 8+, Paper 1.21.11+

---

## Commands

| Command                   | Description                                         | Permission          |
|---------------------------|-----------------------------------------------------|---------------------|
| `/antiopabuse`            | Shows usage information                             | `antiopabuse.admin` |
| `/antiopabuse reload`     | Hot-reloads config.yml and all language files        | `antiopabuse.admin` |
| `/antiopabuse status`     | Displays current monitoring settings                | `antiopabuse.admin` |
| `/antiopabuse test`       | Sends a test detection through all channels          | `antiopabuse.admin` |

**Alias:** `/aoa` (e.g. `/aoa reload`)

---

## Permissions

| Permission              | Description                                              | Default |
|-------------------------|----------------------------------------------------------|---------|
| `antiopabuse.admin`     | Access to `/antiopabuse` admin commands                  | op      |
| `antiopabuse.notify`    | Receives broadcast notifications (when audience = STAFF) | op      |
| `antiopabuse.exempt`    | Exempt from command monitoring entirely                  | false   |
| `antiopabuse.monitored` | Monitored when mode = PERMISSION                         | false   |

---

## Configuration

The full configuration is in `plugins/AntiOPAbuse/config.yml`. Below is a summary of every section.

### Global Language

```yaml
language: en_US
```

Supported locales: `en_US`, `pt_PT`, `fr_FR`. If the [PlayerSettings](https://github.com/henriquescrrrr/carrageis-playersettings) plugin is installed, each player sees messages in their own language.

### Monitoring Settings

```yaml
monitoring:
  mode: OP_ONLY          # OP_ONLY | PERMISSION | ALL
  monitor-permission: "antiopabuse.monitored"
  monitor-console: true   # Also log console commands
  monitor-command-blocks: false
```

| Mode         | Who is monitored                                          |
|--------------|-----------------------------------------------------------|
| `OP_ONLY`    | Only players with operator status (recommended)           |
| `PERMISSION` | Players with the `antiopabuse.monitored` permission       |
| `ALL`        | Every player (not recommended on public servers)          |

### Monitored Commands

```yaml
monitored-commands:
  # Game-altering
  - give
  - gamemode
  - gm
  - effect
  - enchant
  - tp
  - teleport
  - item
  - summon
  - fill
  - setblock
  - clone
  - clear
  - kill
  - time
  - weather
  - difficulty
  - xp
  - experience
  # Server management
  - op
  - deop
  - ban
  - ban-ip
  - pardon
  - pardon-ip
  - kick
  - whitelist
  - stop
  - restart
  - reload
```

Add any custom command to this list — works with any plugin's commands.

### Excluded Commands

```yaml
excluded-commands:
  - tpa
  - tpaccept
  - tpdeny
  - tpahere
```

Commands in this list are **never** monitored, even if they match a monitored entry. Useful for plugin TPA commands that share a prefix with `/tp`.

### State Changes Without a Command

```yaml
state-changes:
  gamerule: true
  gamemode: true
  gamemode-causes:
    - GAMEMODE_SWITCHER
    - PLUGIN
    - UNKNOWN
  report-plugin-changes: false
  ignore-monitor-mode: true
  warn-on-join: true
  warn-permissions:
    - "minecraft.command.gamerule"
    - "minecraft.command.gamemode"
    - "minecraft.nbt.copy"
```

In 26.x a client can set a game rule or its own game mode by packet: `ServerboundSetGameRulePacket` and `ServerboundChangeGameModePacket`. The server accepts either on the vanilla permission level **or** the Bukkit node `minecraft.command.gamerule` / `minecraft.command.gamemode`. No command runs, so watching commands alone sees nothing — a rank carrying `minecraft` or `minecraft.command` gets both nodes through Bukkit's child expansion and needs no op.

Both paths do fire a Bukkit event, so AntiOPAbuse reports them through the same broadcast, log, console and Discord channels as commands:

- game rules — `WorldGameRuleChangeEvent`, sender is the acting player (`null` when a plugin called `World#setGameRule`)
- game mode — `PlayerGameModeChangeEvent` with cause `GAMEMODE_SWITCHER` for the packet, against `COMMAND` for `/gamemode`

`ignore-monitor-mode: true` reports these regardless of `monitoring.mode`, because the player this section exists for is the one who is *not* op. A change whose actor already had a monitored command reported in the same tick is skipped, so `/gamerule` and `/execute run gamerule` are not reported twice. A change whose actor ran a command that was seen but not reported is still reported, tagged `[command]` rather than `[packet]`.

`warn-on-join` writes a console and file-log line when a player who is not op holds one of `warn-permissions`. It never broadcasts.

### Broadcast Settings

```yaml
broadcast:
  enabled: true
  audience: ALL          # ALL | STAFF | NONE
  show-full-command: true
  sound:
    enabled: false
    type: "minecraft:block.note_block.pling"
    volume: 0.5
    pitch: 1.0
```

| Audience | Who sees the broadcast                           |
|----------|--------------------------------------------------|
| `ALL`    | Every online player                              |
| `STAFF`  | Only players with `antiopabuse.notify` permission |
| `NONE`   | Nobody (silent — still logs to file/console)     |

When `show-full-command` is `false`, the broadcast shows only the base command (e.g. `/give` instead of `/give Steve diamond 64`).

### File Logging

```yaml
logging:
  enabled: true
  file: "logs/commands.log"
  max-size-mb: 10        # 0 = no rotation
  include-uuid: true
  include-ip: false       # Privacy consideration!
  date-format: "yyyy-MM-dd HH:mm:ss"
```

**Log entry format:**
```
[2025-04-01 14:30:15] Steve (UUID: 12345-abc-...) used: /give Steve diamond 64
```

**Log rotation:** When the file exceeds `max-size-mb`, it is renamed to `commands.log.1`, the previous `.1` becomes `.2`, and so on up to `.9`. The oldest backup is deleted. Set `max-size-mb: 0` to disable rotation.

### Discord Webhook

```yaml
discord:
  enabled: false
  webhook-url: ""
  username: "AntiOPAbuse"
  embed-color: 16744256   # Orange (#FF9900) in decimal
  rate-limit-seconds: 2
```

**Setup:**
1. In Discord, go to **Server Settings → Integrations → Webhooks**.
2. Create a new webhook and copy the URL.
3. Paste the URL into `webhook-url`.
4. Set `enabled: true`.
5. Run `/antiopabuse reload` and `/antiopabuse test` to verify.

The plugin sends rich embeds with player name, command, and timestamp. Rate limiting prevents Discord 429 errors during rapid command bursts.

### Console Logging

```yaml
console:
  enabled: true
  level: WARNING         # INFO or WARNING
```

---

## How It Works

1. **PlayerCommandPreprocessEvent** (priority: MONITOR, ignoreCancelled) — intercepts player commands *after* all other plugins have had a chance to cancel them. AntiOPAbuse never cancels commands; it only observes.

2. **ServerCommandEvent** (priority: MONITOR) — intercepts console commands when `monitor-console: true`.

2b. **WorldGameRuleChangeEvent / PlayerGameModeChangeEvent** (priority: MONITOR, ignoreCancelled) — cover the packet paths that run no command. See *State Changes Without a Command*.

3. **Namespace stripping** — the command `/minecraft:give Steve diamond 64` is normalised to base `give`, preventing admins from bypassing monitoring by using the namespace prefix.

4. **Detection pipeline:**
   - Chat broadcast → File log → Console log → Discord webhook (async)
   - Discord HTTP calls always run off the main thread to avoid blocking.

5. **Thread-safe file logging** — the `log()` method is `synchronized`, so concurrent writes from multiple threads never produce corrupted entries.

---

## FAQ

**Can I monitor custom plugin commands?**
> Yes. Add the command base name (without `/`) to `monitored-commands` in config.yml. For example, to monitor `/essentials:heal`, just add `heal`.

**Will this affect server performance?**
> No. The plugin only hooks into `PlayerCommandPreprocessEvent` and `ServerCommandEvent` at `MONITOR` priority. It does zero processing for non-monitored commands (early return after a simple list lookup). Discord webhook calls are asynchronous.

**Can admins bypass monitoring by using `/minecraft:give` instead of `/give`?**
> No. The plugin strips namespace prefixes automatically. Both `/give` and `/minecraft:give` resolve to the same base command.

**Can I exclude specific players from monitoring?**
> Yes. Give them the `antiopabuse.exempt` permission. They will never be monitored regardless of the monitoring mode.

**Does this monitor command blocks?**
> By default, no (`monitor-command-blocks: false`). Command block usage is usually intentional server design. You can enable it in config if needed.

**What if PlayerSettings is not installed?**
> The plugin works perfectly without it. All players receive messages in the global language set in `config.yml`. PlayerSettings is a soft dependency that enables per-player language only.

---

## Project Structure

```
pt.henrique.antiopabuse/
├── AntiOPAbuse.java           — Main plugin class (lifecycle, wiring)
├── config/
│   ├── ConfigManager.java     — Reads and caches config.yml values
│   └── LangManager.java       — Multi-locale MiniMessage provider
├── hook/
│   └── PlayerSettingsHook.java — Reflection-based PlayerSettings API bridge
├── listener/
│   └── CommandListener.java    — Core detection engine (events + pipeline)
├── log/
│   └── CommandLogger.java      — Thread-safe file logger with rotation
├── webhook/
│   └── DiscordWebhook.java     — Discord HTTP POST (no external deps)
└── command/
    └── AntiOPAbuseCommand.java — Brigadier /antiopabuse command
```

---

## Technical Details

- **Target:** Paper 1.21.11, Java 21
- **API:** Adventure (MiniMessage) for all chat messages
- **Commands:** Registered via Paper's Brigadier lifecycle API
- **Descriptor:** `paper-plugin.yml` (modern Paper plugin format)
- **Build:** Gradle with `xyz.jpenilla.run-paper` for dev server testing
- **Economy:** Not needed — this plugin has no economy integration

---

## License

This project is provided as-is for server administration use.

---

*Built by Henrique*

