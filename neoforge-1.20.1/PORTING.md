# NeoForge 1.20.1 port: paused, not started on the mod's code

Delete this file when the port is finished.

## Done
- This subproject is set up for NeoForge `1.20.1-47.1.106` and Java 17 (ModDevGradle's `legacyforge` plugin). Preparing
  Minecraft (`createMinecraftArtifacts`) got as far as compiling it, but was cut off by a time limit and never seen to
  finish. No Chain Link code is ported and there is no jar.
- NeoForge 1.20.1 still uses Forge's package names (`net.minecraftforge...`).
- e4mc's newest 1.20.1 build is 6.2.3, published for the `forge` loader. Not tried yet on NeoForge 1.20.1.

## Plan
1. Compile `core/` and the shared parts of `src/main/java` from where they are, for Java 17, with simple renames done at
   build time. Keep only files that really differ in this folder.
2. Rewrite for 1.20.1: `CopyMessages` (SimpleChannel), `LocalMods`, `PlayerHeads`, the event wiring in
   `ChainLinkClient`, `ChainLinkMod`, `mods.toml` and the mixins (they need a refmap). `WorldOpenFlows.openWorld` should
   be `loadLevel`. Screens: `mouseScrolled` and `renderBackground` have other parameters, `FaviconTexture` and
   `GenericMessageScreen` need replacing.
3. Never let a world played in a newer Minecraft replace one here: compare `DataVersion` in `level.dat` in
   `WorldSync.fetch` and `WorldCopies.restore`, before anything is replaced, and say why.
4. Friends on another Minecraft version: compare the protocol in the status answer in `JoinCheck` and say so, instead of
   listing mod differences.
5. Try it in the game with e4mc, then add the jar to the GitHub build and the README.
6. Check whether the same jar also runs on Forge 1.20.1.

## Building where maven.minecraftforge.net is blocked
`createMinecraftArtifacts` downloads four tools from there. maven.neoforged.net has the same files under
`/releases/`; put them in `~/.gradle/caches/neoformruntime/artifacts/` with the same path.
