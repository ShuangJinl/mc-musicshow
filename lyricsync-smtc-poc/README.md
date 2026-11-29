# LyricSync SMTC probe (single-JAR feasibility)

Windows-only. Java loads `smtc_bridge.dll` via JNA and reads System Media Transport Controls (now playing).

```powershell
cd e:\game\mc\mods\musicshow\lyricsync-smtc-poc
.\gradlew.bat run
```

Needs VS 2022 C++ tools + Windows SDK (cppwinrt). Play music first (NetEase Cloud Music, Edge, Spotify, etc.).

Output columns: `kind`, `title`, `artist`, `positionMs`, `playing`, `aumid`.
A UTF-8 copy is written to `smtc-last-dump.txt`.
