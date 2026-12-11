# Rewind

Fabric client mod for Minecraft Java 1.21.11.

## 0.1.0 — first playable milestone
- Starts a rolling desktop capture buffer when entering a world.
- **Ctrl+G** saves the recent clip as an MP4 with audio embedded.
- **Ctrl+H** starts/stops the buffer.
- Saves to `.minecraft/Rewind/clips/`.
- Creates `.minecraft/Rewind/config.properties` on first launch.

### Requirements and limitations
This initial capture backend targets **Linux X11 + PulseAudio** and requires FFmpeg on PATH. It records the configured desktop display, not an isolated Minecraft window. It is an instant video clipper, not yet a world-state replay engine: free camera, POV reconstruction, and hidden inventory data are not implemented. The default settings are 1920x1080 at 30 FPS with ultrafast H.264 encoding; actual performance depends on the PC and must be tested.

Edit the generated config for display, resolution, FPS, audio source, and clip duration.

## Build
Java 21 and Gradle 9.2.1+: `gradle build`. Output: `build/libs/Rewind-0.1.0.jar`.
