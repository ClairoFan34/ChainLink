# Chain Link

Play your singleplayer Minecraft world with your Discord friends.

Chain Link is a client-side [NeoForge](https://neoforged.net/) mod for Minecraft 1.21.1. It builds on [e4mc](https://modrinth.com/mod/e4mc), which gives your world a public join address, and adds a Discord friends list, invites and safety checks on top. Only the host needs it: friends without Chain Link can still join with the link.

> **Alpha.** This is an early test build. Some features haven't been tried in the game by many people yet. Please report anything that breaks.

## Requirements

- Minecraft **1.21.1** with **NeoForge 21.1.x**
- **[e4mc](https://modrinth.com/mod/e4mc) 6.x**, installed separately. Chain Link needs it but doesn't include it.
- **Windows** or **macOS**
- A Discord account, for the friends list and invites (optional: copying the join link works without Discord)

## Downloads

There are two builds on the [Releases](https://github.com/ClairoFan34/ChainLink/releases) page:

- **0.1.0-alpha** (`chainlink-0.1.0-alpha.jar`): the first alpha.
- **0.1.0-alpha.4 pre-release** (`chainlink-0.1.0-alpha.4.jar`): the newest features, for testing. Features marked *Pre-release* below are only in this build.

Both carry Discord's library for Windows and macOS.

## Install

1. Install NeoForge 21.1.x for Minecraft 1.21.1.
2. Download e4mc 6.x for NeoForge 1.21.1 from [Modrinth](https://modrinth.com/mod/e4mc) and put it in your `mods` folder.
3. Download a Chain Link jar from [Releases](https://github.com/ClairoFan34/ChainLink/releases) and put it in the same `mods` folder.
4. Start the game. Discord's library is built into the release jar and unpacks itself the first time you sign in.

## Features

### Share your world
- **Copy join link**. It works even when Discord is down. In the 0.1.0-alpha download it's in the pause menu; in the pre-release it's under Friends > Your world.
- **Open to friends**: pick friends, review the safety checks, open the world and notify everyone you picked in one step.
- *Pre-release:* **Open to friends replaces Open to LAN** in the pause menu, in the same spot. Its **LAN settings** button keeps Minecraft's Game Mode, Allow Commands and Port Number options, and the screen shows what the world will open with (for example "Survival · Commands off · any free port").
- **Hosting panel**: see who's allowed and who's in your world, remove people, copy the link, or **Close to friends** to shut the link while you keep playing.
- *Pre-release:* **Post to a Discord channel.** Paste a channel webhook and Chain Link posts the join link there when you click **Post link** or tick the box when opening your world. The webhook is stored in your password store and never shown.

### Safe by default
- The whitelist goes on before anyone can join, and Chain Link won't share the link while it's off.
- Clear warnings if guests can use commands (Allow Cheats on) or if account checks are off (offline mode), with a one-click **Fix** where possible.
- **Who can join**: add or remove players by Minecraft name. Removing someone disconnects them.
- *Pre-release:* **Each world remembers its own friends.** Minecraft shares one whitelist across all your worlds, so a friend allowed on one world could join any other. Chain Link now keeps a list per world (saved inside the world's folder) and puts it back when that world loads. **Open to friends** ticks the friends who were allowed last time. If you remove a friend, their row offers **Invite** again right away.

### Discord friends
- **Friends list** (press **K**): your friends with Chain Link, grouped into Playing, In Minecraft, Not in Minecraft and Offline, with **Invite** and **Join** buttons.
- **Chain Link friends** stay on your list even when they're offline.
- **Invite pop-ups** with a Join button (press **J** in game to join the invite on screen).
- **Friends' worlds** section in the Multiplayer menu showing worlds you've been invited to.
- Sign in with Discord once. Your sign-in is kept in your system's password store (Credential Manager on Windows, Keychain on macOS), and you can sign out at any time.
- *Pre-release:* **Chain Link / Others** switch next to the search box. *Others* lists your Discord friends who don't use Chain Link, so you can invite them too.
- *Pre-release:* **Invite offline friends.** Give them a Minecraft name and the invite waits for them in Discord.
- *Pre-release:* If you play through Prism Launcher or MultiMC, Discord can start the game for you when you accept an invite while Minecraft is closed.
- *Pre-release:* **Player heads.** Friends show with their Minecraft skin heads, and so do you. Chain Link remembers friends' Minecraft names on this computer, so their heads still show when they're offline.
- *Pre-release:* **Tidier invites.** Invites you sent no longer show in your own Invites list, and an invite disappears once you've used it to join.
- *Pre-release:* the friends menu uses the full width of your window, so wider windows show more of each name and status.

### Settings (Pre-release)
The **Settings** tab at the top of the Chain Link menu has two switches, saved in `config/chainlink.properties`:
- **Show Chain Link in my Discord status** (on by default). Off clears Chain Link from your Discord profile. Friends' Chain Link uses your status to put you on their list, and Discord invites need it.
- **Send invites as Discord messages** (on by default). **Invite** sends your friend a Discord message with a Join button, which also pops up in their game. Turn it off if you'd rather not message people: **Invite** becomes **Allow**, which adds the friend to your whitelist and copies the join link for you to send yourself.

## Controls

| Key | Action |
| --- | --- |
| **K** | Open the Chain Link friends list |
| **J** | Join the invite that's on screen |

Both can be changed under Options > Controls > Key Binds > Chain Link.

## Known limits

- With other launchers (including the official one), or on 0.1.0-alpha, Minecraft has to be running already to accept an invite.
- Sign-in by players outside the developer team on Discord hasn't been tested yet.

## Building from source

You need JDK 21.

```sh
./gradlew build        # macOS
gradlew.bat build      # Windows
```

The jar ends up in `build/libs/`. Run the core tests with `./gradlew :core:test`, or start a dev client with `./gradlew runClient`.

Discord's Social SDK library is never committed to the repository. To bundle it into a release jar, pass its path when building:

```sh
# Windows
gradlew.bat build -PdiscordSdkDll="D:/path/to/discord_partner_sdk.dll"

# macOS
./gradlew build -PdiscordSdkDylib="/path/to/libdiscord_partner_sdk.dylib"
```

To have e4mc in the dev client, add `-Pe4mc_maven_version=<version>` with an e4mc version from Modrinth's Maven.

## Project layout

- `core/` is plain Java with no Minecraft code: join addresses, safety rules, friend sections, invites and webhooks, with unit tests.
- `src/main/java/dev/chainlink/` is the mod itself: the Discord bridge, e4mc bridge, screens and mixins.

## License

MIT
