# Sky Lyrics ♪

A Fabric mod for Minecraft 26.3. It works out which song is playing on your computer and writes the synced lyrics in giant letters across the sky.

- Works with **Spotify, Apple Music, YouTube or Spotify in your browser, VLC**, and so on.
- Lyrics come from [LRCLIB](https://lrclib.net), a free lyrics site, so you don't need an account.
- It only runs on your own computer (client-side), so you can use it on any server.

## Building the .jar

1. Install **Java 25** (JDK), for example from https://adoptium.net
2. Open a terminal in this folder and run:
   - Windows: `gradlew.bat build`
   - Mac/Linux: `./gradlew build`
3. The mod ends up in `build/libs/sky-lyrics-1.0.0+26.3.jar`. Ignore the `-sources` jar.

The first build downloads Minecraft and takes a few minutes.

**Don't want to install Java?** Push this folder to a GitHub repo. The included GitHub Action builds the jar for you, and you can download it from the **Actions** tab under "Artifacts".

## Installing

1. Install the [Fabric Loader](https://fabricmc.net/use/) for 26.3.
2. Put **Fabric API** (for 26.3) and the **sky-lyrics jar** in your `.minecraft/mods` folder.
3. Start the game, play some music, and look up.

## Commands

| Command | What it does |
|---|---|
| `/lyrics` | Shows the detected song and whether lyrics were found |
| `/lyrics on` / `off` / `toggle` | Shows or hides the lyrics |
| `/lyrics offset <ms>` | Fixes timing. Use a positive number if the lyrics are late, e.g. `/lyrics offset 500` |
| `/lyrics height <blocks>` | Sets how high the lyrics float (default 28) |
| `/lyrics distance <blocks>` | Sets how far away they are (default 48) |
| `/lyrics size <scale>` | Sets the text size (default 1.0) |
| `/lyrics follow true/false` | `true`: the lyrics drift around to stay in front of you. `false`: they stay in one part of the sky |
| `/lyrics background true/false` | Turns the dark box behind the words on or off |
| `/lyrics title true/false` | Shows or hides the song name |
| `/lyrics reload` | Looks the lyrics up again |

Settings are saved in `config/skylyrics.properties`.

## Notes

- **Windows:** reads the same "now playing" info as the volume popup. If the popup shows your song, the mod can see it too.
- **Mac:** supports Spotify and Apple Music. The first time, macOS asks whether Minecraft or your launcher may control them. Click **OK**.
- **Linux:** install `playerctl` (`sudo apt install playerctl`).
- If a song has no synced lyrics on LRCLIB, the mod spreads the plain lyrics evenly across the song and shows "(timing is a guess)".
- If the text fades out in fog, try `/lyrics distance 30` or raise your render distance.
