package com.wxlrq.rewind;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

public final class RewindClient implements ClientModInitializer {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final AtomicBoolean SAVING = new AtomicBoolean(false);
    private static Path root, bufferDir, clipsDir, logFile;
    private static Properties config;
    private static Process recorder;
    private static boolean previousSaveDown, previousToggleDown;
    private static boolean autoStarted;

    @Override
    public void onInitializeClient() {
        Path gameDir = MinecraftClient.getInstance().runDirectory.toPath();
        root = gameDir.resolve("Rewind");
        bufferDir = root.resolve("buffer");
        clipsDir = root.resolve("clips");
        logFile = root.resolve("ffmpeg.log");
        loadConfig();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null) {
                previousSaveDown = false;
                previousToggleDown = false;
                return;
            }
            if (!autoStarted) {
                autoStarted = true;
                startBuffer();
            }
            boolean focused = client.currentScreen == null;
            long window = client.getWindow().getHandle();
            boolean control = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                    || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
            boolean saveDown = focused && control
                    && GLFW.glfwGetKey(window, GLFW.GLFW_KEY_G) == GLFW.GLFW_PRESS;
            boolean toggleDown = focused && control
                    && GLFW.glfwGetKey(window, GLFW.GLFW_KEY_H) == GLFW.GLFW_PRESS;
            if (saveDown && !previousSaveDown) saveClip();
            if (toggleDown && !previousToggleDown) {
                if (recorder == null || !recorder.isAlive()) startBuffer();
                else stopBuffer();
            }
            previousSaveDown = saveDown;
            previousToggleDown = toggleDown;
        });
    }

    private static void loadConfig() {
        config = new Properties();
        try {
            Files.createDirectories(clipsDir);
            Path file = root.resolve("config.properties");
            if (Files.exists(file)) {
                try (var in = Files.newInputStream(file)) { config.load(in); }
            }
            setDefault("duration", "30");
            setDefault("width", "1920");
            setDefault("height", "1080");
            setDefault("fps", "30");
            setDefault("audio_source", "auto");
            setDefault("display", System.getenv().getOrDefault("DISPLAY", ":0.0"));
            try (var out = Files.newOutputStream(file)) {
                config.store(out, "Rewind settings. Linux X11 + PulseAudio capture.");
            }
        } catch (IOException e) {
            log("Config error: " + e);
        }
    }

    private static void setDefault(String key, String value) {
        if (config.getProperty(key) == null) config.setProperty(key, value);
    }

    private static int number(String key, int fallback, int min, int max) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(config.getProperty(key, ""))));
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
            Files.createDirectories(root);
            Files.writeString(logFile, message + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) { }
    }

    private static String audioMonitor() {
        String configured = config.getProperty("audio_source", "auto").trim();
        if (!configured.equalsIgnoreCase("auto")) return configured;
        try {
            Process p = new ProcessBuilder("pactl", "get-default-sink").redirectErrorStream(true).start();
            if (!p.waitFor(2, TimeUnit.SECONDS) || p.exitValue() != 0) return "default";
            String sink = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (!sink.isBlank()) return sink + ".monitor";
        } catch (Exception ignored) { }
        return "default";
    }

    private static synchronized void startBuffer() {
        if (recorder != null && recorder.isAlive()) {
            say("Buffer is already running.");
            return;
        }
        try {
            Files.createDirectories(bufferDir);
            Files.createDirectories(clipsDir);
            try (var files = Files.list(bufferDir)) {
                files.filter(p -> p.toString().endsWith(".mp4") || p.toString().endsWith(".txt"))
                        .forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) { } });
            }

            String display = config.getProperty("display", ":0.0");
            String audio = audioMonitor();
            int width = number("width", 1920, 640, 7680);
            int height = number("height", 1080, 360, 4320);
            int fps = number("fps", 30, 15, 60);

            List<String> command = new ArrayList<>(List.of(
                    "ffmpeg", "-hide_banner", "-loglevel", "warning", "-y",
                    "-thread_queue_size", "512", "-f", "x11grab", "-draw_mouse", "1",
                    "-framerate", String.valueOf(fps), "-video_size", width + "x" + height, "-i", display,
                    "-thread_queue_size", "512", "-f", "pulse", "-i", audio,
                    "-map", "0:v:0", "-map", "1:a:0",
                    "-c:v", "libx264", "-preset", "ultrafast", "-crf", "30", "-pix_fmt", "yuv420p",
                    "-r", String.valueOf(fps), "-g", String.valueOf(fps), "-keyint_min", String.valueOf(fps),
                    "-sc_threshold", "0", "-force_key_frames", "expr:gte(t,n_forced*1)",
                    "-c:a", "aac", "-b:a", "96k",
                    "-f", "segment", "-segment_time", "1", "-segment_wrap", "130",
                    "-reset_timestamps", "1", "-segment_format", "mp4",
                    bufferDir.resolve("part-%03d.mp4").toString()
            ));
            Files.writeString(logFile, "Rewind FFmpeg startup\\nAudio source: " + audio
                    + "\\nDisplay: " + display + "\\nCapture: " + width + "x" + height + " @ " + fps + " FPS\\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

            // OneClient can inherit a stale PulseAudio source name. Try the detected
            // monitor first, then PulseAudio's default-monitor alias if it exits.
            List<String> audioCandidates = new ArrayList<>();
            audioCandidates.add(audio);
            if (!"@DEFAULT_MONITOR@".equals(audio)) audioCandidates.add("@DEFAULT_MONITOR@");

            IOException startupError = null;
            for (String candidate : audioCandidates) {
                List<String> attempt = new ArrayList<>(command);
                int inputIndex = attempt.indexOf(audio);
                if (inputIndex >= 0) attempt.set(inputIndex, candidate);

                log("Starting FFmpeg with PulseAudio source: " + candidate);
                ProcessBuilder builder = new ProcessBuilder(attempt).redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
                try {
                    Process started = builder.start();
                    boolean exited;
                    try {
                        exited = started.waitFor(2, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        started.destroyForcibly();
                        throw new IOException("Interrupted while checking FFmpeg startup", interrupted);
                    }
                    if (exited) {
                        int exit = started.exitValue();
                        log("FFmpeg exited during startup with code " + exit
                                + " (audio source: " + candidate + ")");
                        startupError = new IOException("FFmpeg exited with code " + exit
                                + " using audio source " + candidate);
                        continue;
                    }
                    recorder = started;
                    say("Instant buffer started. Ctrl+G saves the last " +
                            number("duration", 30, 15, 120) + " seconds.");
                    return;
                } catch (IOException e) {
                    startupError = e;
                    log("FFmpeg launch failed with audio source " + candidate + ": " + e);
                }
            }
            recorder = null;
            say("Capture failed during startup. Check Rewind/ffmpeg.log for the exact FFmpeg error.");
            if (startupError != null) log("All FFmpeg startup attempts failed: " + startupError);
        } catch (IOException e) {
            say("Capture failed. Install FFmpeg and check X11/PulseAudio. See Rewind/ffmpeg.log.");
            log("Recorder start failed: " + e);
        }
    }

    private static synchronized void stopBuffer() {
        if (recorder == null || !recorder.isAlive()) {
            recorder = null;
            say("Buffer is already stopped.");
            return;
        }
        recorder.destroy();
        try {
            if (!recorder.waitFor(2, TimeUnit.SECONDS)) recorder.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        recorder = null;
        say("Buffer stopped.");
    }

    private static void saveClip() {
        if (!SAVING.compareAndSet(false, true)) {
            say("A clip is already being saved.");
            return;
        }
        int seconds = number("duration", 30, 15, 120);
        say("Saving recent gameplay...");

        Thread worker = new Thread(() -> {
            try {
                List<Path> parts = List.of();
                for (int attempt = 0; attempt < 8; attempt++) {
                    try (var files = Files.list(bufferDir)) {
                        parts = files.filter(p -> p.getFileName().toString().endsWith(".mp4"))
                                .filter(p -> {
                                    try { return Files.size(p) > 1024; }
                                    catch (IOException e) { return false; }
                                })
                                .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed())
                                .skip(1).limit(seconds)
                                .sorted(Comparator.comparingLong(p -> p.toFile().lastModified()))
                                .collect(Collectors.toList());
                    }
                    if (parts.size() >= Math.max(5, seconds / 2)) break;
                    Thread.sleep(500);
                }
                if (parts.size() < 5) {
                    say("Not enough buffer yet. Let it record for a few seconds first.");
                    return;
                }

                Path list = bufferDir.resolve("concat-list.txt");
                StringBuilder concat = new StringBuilder();
                for (Path part : parts) {
                    concat.append("file '").append(part.toAbsolutePath().toString()
                            .replace("'", "'\\''")).append("'\n");
                }
                Files.writeString(list, concat);

                Path output = clipsDir.resolve("Rewind-" +
                        LocalDateTime.now().format(STAMP) + ".mp4");
                Process export = new ProcessBuilder("ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
                        "-f", "concat", "-safe", "0", "-i", list.toString(),
                        "-c", "copy", "-movflags", "+faststart", output.toString())
                        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()))
                        .start();
                if (!export.waitFor(45, TimeUnit.SECONDS)) {
                    export.destroyForcibly();
                    throw new IOException("FFmpeg clip export timed out");
                }
                if (export.exitValue() != 0 || !Files.exists(output) || Files.size(output) < 1024) {
                    throw new IOException("FFmpeg could not assemble the clip");
                }
                say("Clip saved: Rewind/clips/" + output.getFileName());
            } catch (Exception e) {
                log("Clip save failed: " + e);
                say("Clip save failed. Check Rewind/ffmpeg.log.");
            } finally {
                SAVING.set(false);
            }
        }, "Rewind-Clip-Export");
        worker.setDaemon(true);
        worker.start();
    }
}
