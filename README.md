# Chain Link

Play your singleplayer Minecraft world with your Discord friends.

Chain Link is a client-side [NeoForge](https://neoforged.net/) mod for Minecraft 1.21.1, with versions for [Forge](https://files.minecraftforge.net/) 1.20.1 and, as a preview, NeoForge 26.4.1. It builds on [e4mc](https://modrinth.com/mod/e4mc), which gives your world a public join address, and adds a Discord friends list, pop-ups when a friend is hosting, shared worlds that friends can host too, and safety checks on top. Only the host needs it: friends without Chain Link can still join with the link.

> **Alpha.** This is an early test build. Some features haven't been tried in the game by many people yet. Please report anything that breaks.

## Requirements

- Minecraft **1.21.1** with **NeoForge 21.1.x**, or Minecraft **1.20.1** with **Forge 47.x** (NeoForge 47.1.x for 1.20.1 works too)
- Preview: Minecraft **26.4.1** with **NeoForge 26.4.1.x**, which is still in beta. Friends can only join on your own network there, see [Minecraft 26.4.1](#minecraft-2641-preview).
- **[e4mc](https://modrinth.com/mod/e4mc) 6.x**, installed separately. Chain Link needs it but doesn't include it. On 26.4.1, leave it out.
- **Windows** or **macOS**
- A Discord account, for the friends list and pop-ups (optional: copying the join link works without Discord)

## Download

Get the newest jar from [Releases](https://github.com/ClairoFan34/ChainLink/releases). The newest builds are marked *Pre-release*, and the same jar works on Windows and macOS. This page describes **0.1.0-alpha.13**. The 26.4.1 preview is paused and not part of releases from alpha 12 on.

| Your game | Jar |
| --- | --- |
| NeoForge 1.21.1 | `chainlink-<version>.jar` |
| Forge 1.20.1 | `chainlink-forge-1.20.1-<version>.jar` |

Everyone who uses Chain Link in your group should have the same version. If you're updating, take the old Chain Link jar out of `mods` first.

## Install

1. Install NeoForge 21.1.x for Minecraft 1.21.1, or Forge 47.x for Minecraft 1.20.1, or NeoForge 26.4.1.x for Minecraft 26.4.1.
2. Download e4mc 6.x for the same loader and Minecraft version from [Modrinth](https://modrinth.com/mod/e4mc) and put it in your `mods` folder. Skip this on 26.4.1.
3. Download the newest Chain Link jar for your game from [Releases](https://github.com/ClairoFan34/ChainLink/releases) and put it in the same `mods` folder.
4. Start the game. Discord's library is built into the release jar and unpacks itself the first time you sign in.

## Minecraft 26.4.1 (preview)

**Work on this version is paused.** Its code is still in this repository, but releases don't include it.

- **There's no e4mc for it yet.** The newest one, 6.2.3, crashes Minecraft 26.4.1 at the start, so NeoForge asks you to remove it. Without e4mc your world has no link: only players on your own network can join, by Minecraft's own LAN list or your computer's address. Chain Link says so when you open the world.
- Chain Link accepts the first e4mc version after 6.2.3 without an update, but that still has to be tried.
- Everything that doesn't need a link was tried in the game: allowed players, the mod check, shared worlds with handing over and taking over, and moving worlds from 1.20.1 and 1.21.1. Discord, Google Drive, and playing on Windows or macOS weren't.

## Features

### Share your world
- **Open to friends** replaces Open to LAN in the pause menu. Pick friends, set the world rules (difficulty, PvP, keep inventory, sleeping), open the world and notify everyone you picked in one step. Minecraft's own LAN settings (Game Mode, Allow Commands and Port Number) are there too.
- **Copy** the join link under **Your world** and send it to anyone you've allowed. It works even when Discord is down.
- **Hosting panel**: see who's allowed and who's in your world, remove people, copy the link, or **Close to friends** to shut the link while you keep playing. You can open it again without reloading the world.

### Mod check
- Before you join a friend's world, Chain Link compares your mods with the host's. If they don't match, it lists what to install, change or remove, with buttons to copy the list and open your mods folder. **Join anyway** skips it.
- Mods that only change your own game, like shaders, are left out. Both players need a Chain Link version with the check.

### Safe by default
- The whitelist goes on before anyone can join, and Chain Link won't share the link while it's off.
- Clear warnings if guests can use commands (Allow Cheats on) or if account checks are off (offline mode), with a one-click **Fix** where possible.
- **Who can join**: add or remove players by Minecraft name. Removing someone disconnects them.
- **Each world has its own list.** Minecraft shares one whitelist between all your worlds; Chain Link keeps one per world and puts it back when that world loads.

### Discord friends
- **Friends list** (press **K**): your friends with Chain Link, grouped into Playing, In Minecraft, Not in Minecraft and Offline, with their Minecraft skin heads and **Invite** and **Join** buttons. Switch to **Others** for Discord friends without Chain Link.
- Friends stay on that list while they're offline, once your game has seen them playing with Chain Link.
- **Offline or Invisible friends** can be allowed too: Open to friends lists every Discord friend, and **Add by Minecraft name** works for anyone. An Invisible friend needs the join link to get in, because Join doesn't work while they're Invisible.
- **"Friend is hosting" pop-ups** with a Join button (press **J** in game) when a friend opens a world you're allowed to join. No Discord messages are sent. Both of you need Chain Link, signed in to Discord with Minecraft running; send anyone else the join link.
- **Friends' worlds** section in the Multiplayer menu showing open worlds you're allowed to join.
- Sign in with Discord once. Your sign-in is kept in your system's password store (Credential Manager on Windows, Keychain on macOS), and you can sign out at any time.

### Shared worlds
- Under **Your world > Shared world**, pick allowed friends to keep a copy of the world on their computer. Each friend is asked first and sees the size.
- Friends' copies update when you leave with Save and Quit or close the world to friends. Only changed files are sent, and you can leave without waiting. Your own computer also keeps a copy.
- **Update copies while you play**, in the same place, also updates them every 5, 10, 20 or 30 minutes, so less is lost if your game crashes. It's off by default, because saving the whole world can make the game stutter for a moment.
- **Hand over** next to a friend's name moves the world to their computer. They're asked first, then get the newest copy, and everyone moves over.
- If the host's game closes or the connection drops, friends with a copy can press **Take over**. Anything played since the last update isn't in the copy. The screen shows how old your copy is.
- Friends with a copy can also open the world from Singleplayer when nobody is hosting it. Missing mods stop it from opening, and a different mod version gives a warning. Everyone keeps their own inventory.
- In Singleplayer, each shared world says who played your version last and when, such as "Last played by AK, yesterday 9:14 PM".
- Before a shared world opens, Chain Link checks whether a Discord friend who's online has a newer version. If so, it warns you, and **Ask them to open it** shows them a pop-up. When they open the world, you join and get their version. This needs Discord status on for both of you and this Chain Link version or later. If the friend with the newest version is offline, Chain Link can't know, so check the date.
- **Google Drive…** in the same place keeps the world in your Google Drive too, so friends can play the newest version while you're offline. It's free and uses your Drive's space.
  - Whoever hosts uploads the world when they close it. Before anyone opens it, Chain Link gets a newer version from Drive, or says so when it can't check.
  - Friends you picked see **Set it up** in chat when they join. They sign in with Google and pick the world's file once. The host's computer uses their Google address to share the file, and everyone who uses the file can see that address in Google Drive.
  - If two people play at the same time, the second upload doesn't replace the first. You choose which version continues, and the other is kept as a backup.
  - When Drive is full, uploads stop and Chain Link tells you. Friends still get copies by playing with the host.
  - A friend you remove can't get new versions, but keeps the copy on their computer. Up to 22 friends can use one world's file.
- Moving by yourself to the new host needs Chain Link, Discord, and being Discord friends with the new host. Everyone else needs the new link.
- Only one person should host at a time. Chain Link warns you when a Discord friend already has the world open, but can't prevent it. If it was played in two places, you choose which version continues, and the other is kept as a backup.
- **Settings > Shared worlds** lists the copies on your computer. **Restore** adds one to Singleplayer as a new world, with everyone's inventories. You choose how many backups to keep (1 to 10, 1 by default).
- Friends you pick get the whole world, including everyone's inventories, so only pick people you trust. Copies are kept in `chainlink-worlds`, next to `saves`.

### Sync my worlds (limited testing)
- **Not open to everyone yet.** Google sign-in only works for Google accounts the developer has added as testers, and Google signs them out after 7 days. For everyone else, sign-in is refused. The rest of Chain Link works without it.
- Keep your own worlds in your Google Drive and play them on your other computers. Under **Settings > My computers**, sign in with Google and press **Sync** next to a world. On the other computer, sign in with the same account and press **Download**.
- A synced world uploads when you leave it, and Chain Link gets the newest version before you open it. The whole world is sent each time, as one zip.
- In Drive, worlds are sorted into a **Chain Link** folder, with a subfolder for each modpack (such as `All the Mods 10 (1.21.1)`) or, without one, each loader and version (such as `NeoForge 1.21.1`). The modpack name comes from Prism Launcher, MultiMC, CurseForge, ATLauncher or the Modrinth app. Worlds uploaded earlier move there when the game starts on the computer that has them. You can rename or move the folders.
- The world you're playing is listed first.
- Each world shows the modpack, pack version and Minecraft version it was last played on, or says what's unknown. The pack version comes from Prism Launcher, CurseForge or ATLauncher. Worlds on this computer show the running pack's name. Worlds that are only in Drive and were synced before this change show an unknown modpack until you play them again. A world from an older version of a pack is still listed, and **Download** works as usual.
- **Manage** next to a world in **My computers** moves it to another folder or a new one, or deletes it from Drive. **Manage** next to a folder renames it, or deletes it with its worlds. Deleting goes to Drive's trash and keeps the worlds on your computers.
- The list shows each world's picture, play time, game mode and last upload, also for worlds that are only in Drive. Hover over one for its day, size and Minecraft version, and which computer uploaded it.
- **Stop syncing** next to a world turns sync off for it on this computer. The world stays here and its last upload stays in Drive. **Sync** picks it up again.
- If a synced world's file was deleted from Drive, the upload fails and offers **Upload again**, which puts a new copy there.
- You get a warning if the world is still open on another computer. If you played it on both, you choose which version to continue, and the other is kept as a backup under **Settings > Shared worlds**.
- Chain Link only sees the files it made in your Drive. Your sign-in is kept in Windows Credential Manager or macOS Keychain.
- **My computers** only shows in jars built with a Google client secret, such as the release jars.

### Move a world to a newer Minecraft
- From 1.20.1 to 1.21.1, and from either one to 26.4.1. This describes the first; the others work the same way.
- In the 1.21.1 version, **Settings > Older worlds** lists the 1.20.1 worlds on your computer, also the ones in other game folders of the same launcher. If yours isn't there, drag its folder onto the window.
- Chain Link copies the world and upgrades the copy. The 1.20.1 world isn't changed, and neither are friends' copies of it or its version in Google Drive.
- First you see what can go wrong: there's no way back to 1.20.1, which of the world's mods aren't installed, and what mods can lose. You also see this when you open a 1.20.1 world from Singleplayer.
- Minecraft doesn't upgrade items inside many modded blocks: a stack of 64 becomes 1 and loses its enchantments. Chain Link upgrades those too, along with fluids in tanks and extra equipment slots where the mod still stores them the same way.
- Look at your chests, machines and gear in the new world, and keep the old one until you're sure everything is there.

### Settings
The **Settings** tab at the top of the Chain Link menu has three checkboxes, saved in `config/chainlink.properties`:
- Your status shows your **modpack's name and icon** instead of Chain Link's, the **dimension** you're in, such as The Nether, and **how many friends** are in the world with you. The name comes from Prism Launcher, CurseForge, ATLauncher or the Modrinth app; without a pack it says Minecraft and the version. Discord only takes pictures from the web, so the icon is the one CurseForge or Modrinth serves for the pack. To find it, Chain Link may send Modrinth the pack's name or ID, nothing about you. A pack that's on neither, or an icon you set yourself, shows Chain Link's icon. These show while you're signed in to Discord in Chain Link.
- **Show Chain Link in my Discord status** (on by default). Off clears Chain Link from your Discord profile. Friends' Chain Link uses your status to put you on their list and to show the pop-up when you host.
- **Pop up when a friend is hosting** (on by default). Off hides the pop-ups; friends' worlds still show in your lists.
- **Allow invites from the Discord app** (off by default). Lets you send an invite to your open world from Discord itself. Pop-ups and Join don't need it.

### Post to a Discord channel
- Paste a channel webhook and Chain Link posts the join link there when you click **Post link** or tick the box when opening your world. The webhook is stored in your password store and never shown.
- If you play through Prism Launcher or MultiMC, Discord can start the game for you when you press Join on an invite someone sent from Discord itself while Minecraft is closed.

## Controls

| Key | Action |
| --- | --- |
| **K** | Open or close the Chain Link menu |
| **J** | Join the friend whose pop-up is on screen |

Both can be changed under Options > Controls > Key Binds > Chain Link.

## Known limits

- The Forge 1.20.1 version is new. Discord sign-in and pop-ups, a real e4mc link, Google Drive sync, and playing on Windows or macOS haven't been tried with it yet.
- Everyone in a world needs the same Minecraft version, so a 1.20.1 player can't join a 1.21.1 world. Copies and synced worlds from 1.21.1 can't be opened in 1.20.1 either, and Chain Link refuses them there instead of damaging them. A 1.20.1 world can move to 1.21.1, but not back.
- Moving a world to 1.21.1 was tried with Create, Iron Chests, Farmer's Delight, Sophisticated Storage and Backpacks, and Curios. Other mods may lose more.
- With other launchers (including the official one), Minecraft has to be running already to join from Discord.
- Pressing Join takes a few seconds: your game asks your friend's, which sends the address only if you're allowed. It is encrypted for your game alone, so your world's address can't be read from your Discord status. Both of you need your Discord status on, and not set to Invisible.
- Pop-ups reach about 25 allowed friends at a time; friends who are playing go first.
- During play, copies are sent at about 0.5 MB a second for all friends together, so the first copy of a 1 GB world takes about 35 minutes. When you leave, they're sent as fast as your connection allows, up to 4 MB a second. It continues where it stopped if the friend leaves.
- A friend who left before you, or whose copy you didn't wait for, gets the update the next time you play together. The same goes if your game crashes or you close its window.
- Sign-in by players outside the developer team on Discord hasn't been tested yet.

## Languages

English, Spanish, French and German. Chain Link follows Minecraft's language setting.

## Building from source

You need JDK 21, JDK 17 for the Forge 1.20.1 version and JDK 25 for the NeoForge 26.4.1 version. Gradle downloads 17 and 25 if they aren't installed.

```sh
./gradlew build        # macOS
gradlew.bat build      # Windows
```

The NeoForge 1.21.1 jar ends up in `build/libs/`, the Forge 1.20.1 jar in `forge-1.20.1/build/libs/` and the NeoForge 26.4.1 jar in `neoforge-26.4.1/build/libs/`. Google Drive sync is off in them unless the environment variable `GOOGLE_CLIENT_SECRET` was set for the build, and anyone who has the jar can read that value. Run the core tests with `./gradlew :core:test`, or start a dev client with `./gradlew :runClient` (1.21.1), `./gradlew :forge-1.20.1:runClient` or `./gradlew :neoforge-26.4.1:runClient`.

Discord's Social SDK library is never committed to the repository. To bundle it into a release jar, pass its path when building:

```sh
# Windows
gradlew.bat build -PdiscordSdkDll="D:/path/to/discord_partner_sdk.dll"

# macOS
./gradlew build -PdiscordSdkDylib="/path/to/libdiscord_partner_sdk.dylib"
```

To have e4mc in the dev client, add `-Pe4mc_maven_version=<version>` with an e4mc version from Modrinth's Maven.

### Making a release

Set `mod_version` in `gradle.properties`, then push a tag with the same version, such as `v0.1.0-alpha.13`. GitHub builds and tests it on macOS and Windows and puts the three jars in a draft pre-release. While 26.4.1 is paused, remove its jar from the draft, then check and publish.

## Project layout

- `core/` is plain Java with no Minecraft code: join addresses, safety rules, friend sections, friends' open worlds, webhooks, mod lists and shared worlds, with unit tests.
- `src/main/java/dev/chainlink/` is the mod itself: the Discord bridge, e4mc bridge, screens and mixins.
- `forge-1.20.1/` is the Forge 1.20.1 version. It builds from the same code: its `build.gradle` lists the small differences, and its own `src/` holds the files that really differ. If a change in the shared code no longer fits, the build stops and names the file and line to update.
- `neoforge-26.4.1/` is the version for the newest Minecraft, made the same way. For the next Minecraft, change the versions in its `gradle.properties` and rename the folder.

## License

MIT
