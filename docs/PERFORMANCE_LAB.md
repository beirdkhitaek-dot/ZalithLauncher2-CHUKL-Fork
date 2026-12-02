# Performance Lab: plan and research notes (2026-12-01)

Status: 2.9-fps1.1 adds the recorder and the two-run comparison.
2.9-fps1.2 adds Mod Doctor (scans mods for Android problems).
Target device: Unisoc T606, Mali-G57.

## Stages
| Version | Contents |
|---|---|
| 2.9-fps1.1 | Recorder (FPS, stutters, heat warnings) and Compare two runs |
| 2.9-fps1.2 | Resolution-based diagnosis and Auto tuner (renderer, resolution) |
| 2.9-fps1.3 | Experiments: big core boost and performance hints, off by default |

First step: check that the launcher can read frame timing reliably.
Each stage ships as an APK on a release with "what's new" and "how to use".
It finds good settings and measures changes. It does not make the chip faster.

## Findings
- 2.9-fps1.0 changes only one performance setting: default resolution 75%.
- `ZalithLauncher/src/main/jni/bigcoreaffinity.c` is compiled but no caller was found.
  It pins to a single core, so it should not be enabled as it is.
- Google generally advises against manual CPU affinity:
  https://developer.android.com/agi/sys-trace/threads-scheduling
- Performance hints (ADPF): Unisoc reports gains in one game (LineageW), full support from Android 14:
  https://developer.android.com/stories/games/unisoc-adpf
- JVM flags: mainly affect stutter, little or no average FPS:
  https://github.com/brucethemoose/Minecraft-Performance-Flags-Benchmarks
- One user report of an FPS drop on Mali-G57 in 2.4.11 compared with 2.4.9 hotfix1 (unconfirmed, not tested on 2.9):
  https://github.com/ZalithLauncher/ZalithLauncher2/issues/1681
- One user report of a large drop with MobileGlues `enableExtComputeShader` and shaders on Mali-G52:
  https://github.com/MobileGL-Dev/MobileGlues-release/issues/412
- The mali-panvk driver targets Bifrost; Mali-G57 is Valhall:
  https://github.com/JimVulkan/mali-panvk/releases

## Still open
- Microsoft OAuth client ID and CurseForge API key (repository secrets).
- Own signing key before sharing the APK.
- Nothing has been measured on the target phone.
