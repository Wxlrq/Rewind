# Recorder

A separate Fabric client mod in the Rewind repository. It has its own mod ID, package, entrypoint, and Gradle subproject; the existing Rewind mod is left intact.

## Target
- Minecraft Java 1.21.11
- Fabric Loader 0.19.5+
- Java 21
- Fabric API 0.141.6+1.21.11
- Linux X11 + FFmpeg (initial implementation)

## Keybinds
- **H** — start/stop normal recording
- **G** — save the most recent completed instant-replay segments (approximately 30 seconds)

## Setup
Install FFmpeg and ensure `ffmpeg` is on PATH. Run Minecraft under X11. On first launch, the mod creates `config/recorder.properties`; configure display, capture dimensions, FPS, and PulseAudio input source there.

For desktop/game audio, set `audioSource` to the PulseAudio monitor source of the output device. The default `default` source may capture a microphone, depending on the system.

Videos are saved to the game directory's `recordings` folder. Temporary rolling segments are stored in `recorder-buffer`.

## Build
From the repository root: `gradle :recorder:build`

Output: `recorder/build/libs/Recorder-1.0.0.jar`.
