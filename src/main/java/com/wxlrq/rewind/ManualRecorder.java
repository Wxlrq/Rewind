package com.wxlrq.rewind;

import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * Independent full-session recorder. The instant-replay buffer remains managed
 * by RewindClient, so both capture modes can be used independently.
 */
final class ManualRecorder {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static Process process;
    private static Path root;
    private static Path logFile;

    private ManualRecorder() {}

    static synchronized void toggle(Path gameDirectory) {
        if (process != null && process.isAlive()) {
            stop();
        } else {
            start(gameDirectory);
        }
    }

    private static void start(Path gameDirectory) {
        root = gameDirectory.resolve("Rewind");
        Path clips = root.resolve("clips");
        logFile = root.resolve("ffmpeg.log");
        try {
            Files.createDirectories(clips);
            Properties cfg = new Properties();
            Path cfgFile = root.resolve("config.properties");
            if (Files.exists(cfgFile)) {
                try (var in = Files.newInputStream(cfgFile)) { cfg.load(in); }
            }

            String display = cfg.getProperty("display",
                    System.getenv().getOrDefault("DISPLAY", ":0.0"));
            String audio = resolveAudio(cfg.getProperty("audio_source", "auto"));
            int width = number(cfg, "width", 1920, 640, 7680);
            int height = number(cfg, "height", 1080, 360, 4320);
            int fps = number(cfg, "fps", 30, 15, 60);
            Path output = clips.resolve("Rewind-Manual-" +
                    LocalDateTime.now().format(STAMP) + ".mp4");

            List<String> cmd = new ArrayList<>(List.of(
                    "ffmpeg", "-hide_banner", "-loglevel", "warning", "-y",
                    "-thread_queue_size", "512", "-f", "x11grab", "-draw_mouse", "1",
                    "-framerate", String.valueOf(fps), "-video_size", width + "x" + height,
                    "-i", display,
                    "-thread_queue_size", "512", "-f", "pulse", "-i", audio,
                    "-map", "0:v:0", "-map", "1:a:0",
                    "-c:v", "libx264", "-preset", "ultrafast", "-crf", "28",
                    "-pix_fmt", "yuv420p", "-r", String.valueOf(fps),
                    "-c:a", "aac", "-b:a", "128k",
                    "-movflags", "+faststart", output.toString()
            ));

            Files.writeString(logFile,
                    System.lineSeparator() + "Manual recording startup: " + output +
                    System.lineSeparator() + "Audio source: " + audio +
                    System.lineSeparator() + "Display: " + display +
                    System.lineSeparator() + "Capture: " + width + "x" + height + " @ " + fps + " FPS" +
                    System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);

            Process started = new ProcessBuilder(cmd).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile())).start();
            if (started.waitFor(2, TimeUnit.SECONDS)) {
                throw new IOException("FFmpeg exited during startup (code " + started.exitValue() + ")");
            }
            process = started;
            say("Manual recording started. Press Ctrl+R to stop.");
        } catch (Exception e) {
            process = null;
            log("Manual recording start failed: " + e);
            say("Could not start recording. Check Rewind/ffmpeg.log.");
        }
    }

    private static synchronized void stop() {
        Process active = process;
        process = null;
        if (active == null) return;
        try {
            // FFmpeg's q command finalizes the MP4 container cleanly.
            active.getOutputStream().write("q\n".getBytes(StandardCharsets.UTF_8));
            active.getOutputStream().flush();
            if (!active.waitFor(15, TimeUnit.SECONDS)) {
                active.destroy();
                if (!active.waitFor(3, TimeUnit.SECONDS)) active.destroyForcibly();
            }
            say("Manual recording stopped. Check Rewind/clips.");
        } catch (Exception e) {
            active.destroyForcibly();
            log("Manual recording stop failed: " + e);
            say("Recording stopped with an error. Check Rewind/ffmpeg.log.");
        }
    }

    private static String resolveAudio(String configured) {
        if (!configured.equalsIgnoreCase("auto")) return configured.trim();
        try {
            Process p = new ProcessBuilder("pactl", "get-default-sink")
                    .redirectErrorStream(true).start();
            if (p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0) {
                String sink = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                if (!sink.isBlank()) return sink + ".monitor";
            }
        } catch (Exception ignored) { }
        return "default";
    }

    private static int number(Properties cfg, String key, int fallback, int min, int max) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(cfg.getProperty(key, ""))));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static void say(String message) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null) client.player.sendMessage(Text.literal("[Rewind] " + message), false);
    }

    private static void log(String message) {
        try {
            if (root != null) {
                Files.createDirectories(root);
                Files.writeString(logFile, message + System.lineSeparator(),
                        StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException ignored) { }
    }
}
