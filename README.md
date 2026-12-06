# Rare Drop Tracker

A Fabric mod for **Hypixel Skyblock** that keeps a checklist of **329 RNG drops** and ticks them off by itself when you get them.

- **Ticks itself off** from drop messages (`RARE DROP!`, `PET DROP!`, …), sack messages, Crystal Nucleus loot, dungeon reward chests (also when claimed at Croesus) and items you pick up.
- **Ticks what you already own:** open your ender chest, backpacks, wardrobe, pets or accessory bag and drops you have get ticked. Shops, the Auction House, the Bazaar and sacks never count.
- **One list per profile:** each SkyBlock profile has its own checklist, and switching profiles switches the list (can be turned off).
- **Compare with a friend:** copy your short code, send it, and see what each of you has that the other doesn't. No account or server needed.
- **Only your drops:** a party member's `RNG DROP!` doesn't tick your list.
- **Updates in one click:** when a new version is out, press **Update now** (on the What's new page, or in the chat message) and it installs when you close the game.
- **Doesn't count purchases:** Bazaar buys, Auction House buys, taking items out of sacks and claiming the item stash are ignored.
- **Icons for every drop**, greyed out until you've found it.
- **Grouped by source:** Slayers, Dungeons, Kuudra, Fishing, Mining and Misc, each split into dropdowns per boss or floor.
- **HUD:** pin the drops you're hunting and they show on screen. You can move and resize it.
- **Make it yours:** 7 colour themes, plus window size, see-through level, HUD size and HUD rows.
- **Progress is never lost:** it saves on every change, keeps daily backups, makes a backup before you untick or delete anything, and lets you undo a reset.
- **Plays nicely with other mods:** it only reads chat (it never hides or changes messages) and uses no mixins.
- **Tells you about updates:** a "What's new" page in the game, and a message when a newer version is out.

## Privacy

Once per game start the mod asks GitHub (`api.github.com`) whether a newer version has been released. Like any website, GitHub sees your IP address. Nothing else is sent: no name, no progress, no chat. You can turn the check off in **Settings → Updates**. Everything else works offline.

Menus you open are read on your computer only, to tick drops you own; nothing about them is sent anywhere. A compare code holds only your Minecraft name and which drops you've ticked, and it goes only where you paste it.

**Update now** downloads the new version's jar from this project's GitHub releases, only when you click it. The file must match the SHA-256 fingerprint GitHub lists for it, or it's thrown away. It waits in your `mods` folder as `….jar.pending` (the game doesn't load that), and when you close the game a small helper replaces the old jar with it.

## Install

1. Install [Fabric Loader](https://fabricmc.net/use/) for **Minecraft 26.2**.
2. Put [Fabric API](https://modrinth.com/mod/fabric-api) and the Rare Drop Tracker `.jar` from the [Releases page](../../releases) in your `mods` folder.
3. Start the game and press **J**.

## Commands

| Command | What it does |
|---|---|
| `/droptracker` | Open the checklist (same as **J**) |
| `/droptracker add <item>` | Add your own item, by name or Skyblock ID |
| `/droptracker addheld` | Add the item you're holding |
| `/droptracker import` | Tick drops you already own that are in your inventory |
| `/droptracker code` | Get your compare code (click to copy) |
| `/droptracker compare <code>` | Compare with a friend's code |
| `/droptracker hud` | Move and resize the HUD |
| `/droptracker debug` | Record chat and the menus you open to `config/raredroptracker-chatlog.txt` (private, party, guild and player chat are left out) |
| `/droptracker reset` | Untick everything (can be undone in Settings) |

## Building

Needs Java 25.

```
./gradlew build                 # the mod jar ends up in build/libs
./gradlew runClientGameTest     # runs the in-game tests
```

`tools/make_rng_icons.py` rebuilds the icon list from Hypixel's public item list and the NotEnoughUpdates item repository.

## Credits

- Inspired by the rare drop tracker in [rachie's video](https://www.youtube.com/watch?v=R2oHoj5mpLQ).
- Drop list based on the community "RNG Tracker" spreadsheet.
- Item data from the [Hypixel public API](https://api.hypixel.net/) and the [NotEnoughUpdates-REPO](https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO) (MIT License, see `THIRD_PARTY_NOTICES.md`).
- Made by Krogen. MIT License.

Not affiliated with Hypixel or Mojang.
