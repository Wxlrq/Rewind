package com.wxlrq.recorder;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class RecorderEngine {
    private static final Path GAME_DIR = FabricLoader.getInstance().getGameDir();
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("recorder.properties");
    private static final Path BUFFER_DIR = GAME_DIR.resolve("recorder-buffer");
    private static final Path RECORDINGS_DIR = GAME_DIR.resolve("recordings");
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static Properties settings;
    private static Process bufferProcess;
    private static Process normalProcess;

    private RecorderEngine() {}

    static void initialize() {
        try {
            Files.createDirectories(BUFFER_DIR);
            Files.createDirectories(RECORDINGS_DIR);
            loadSettings();
            startBuffer();
        } catch (Exception e) {
            notifyUser("Startup failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static void loadSettings() throws IOException {
        settings = new Properties();
        if (Files.notExists(CONFIG)) {
            settings.setProperty("ffmpeg", "ffmpeg");
            settings.setProperty("display", ":0.0");
            settings.setProperty("width", "1024");
            settings.setProperty("height", "768");
            settings.setProperty("fps", "30");
            settings.setProperty("audioSource", "default");
            try (var out = Files.newOutputStream(CONFIG)) {
                settings.store(out, "Linux X11 capture. Use a PulseAudio monitor source for desktop/game audio.");
            }
        } else {
            try (var in = Files.newInputStream(CONFIG)) { settings.load(in); }
        }
    }

    private static List<String> captureInput() {
        return List.of(
                settings.getProperty("ffmpeg", "ffmpeg"),
                "-hide_banner", "-loglevel", "error",
                "-f", "x11grab", "-draw_mouse", "1",
                "-framerate", settings.getProperty("fps", "30"),
                "-video_size", settings.getProperty("width", "1024") + "x" + settings.getProperty("height", "768"),
                "-i", settings.getProperty("display", ":0.0"),
                "-f", "pulse", "-i", settings.getProperty("audioSource", "default")
        );
    }

    private static List<String> encoderArgs() {
        return List.of("-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency",
                "-crf", "28", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k");
    }

    private static void startBuffer() throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase().contains("linux"))
            throw new IOException("The first build supports Linux X11 only.");
        try (Stream<Path> files = Files.list(BUFFER_DIR)) {
            for (Path file : files.toList()) Files.deleteIfExists(file);
        }
        List<String> command = new ArrayList<>(captureInput());
        command.addAll(encoderArgs());
        command.addAll(List.of("-f", "segment", "-segment_time", "2", "-segment_wrap", "20",
                "-reset_timestamps", "1", BUFFER_DIR.resolve("segment-%03d.mp4").toString()));
        bufferProcess = launch(command);
        notifyUser("Instant replay buffer started. Press G to save the last ~30 seconds.");
    }

    static void toggleNormalRecording() {
        if (normalProcess != null && normalProcess.isAlive()) {
            Process old = normalProcess;
            normalProcess = null;
            stopProcess(old);
            notifyUser("Recording stopped. Check the recordings folder.");
            return;
        }
        try {
            String name = "recording-" + LocalDateTime.now().format(FILE_TIME) + ".mp4";
            List<String> command = new ArrayList<>(captureInput());
            command.addAll(encoderArgs());
            command.addAll(List.of("-movflags", "+faststart", "-y", RECORDINGS_DIR.resolve(name).toString()));
            normalProcess = launch(command);
            notifyUser("Recording started: " + name);
        } catch (Exception e) {
            notifyUser("Could not start recording: " + e.getMessage());
            e.printStackTrace();
        }
    }

    static void saveInstantReplay() {
        if (bufferProcess == null || !bufferProcess.isAlive()) {
            notifyUser("Instant replay is unavailable. Check FFmpeg and the recorder config.");
            return;
        }
        try (Stream<Path> stream = Files.list(BUFFER_DIR)) {
            List<Path> segments = stream
                    .filter(p -> p.getFileName().toString().matches("segment-\\d{3}\\.mp4"))
                    .filter(p -> { try { return Files.size(p) > 0; } catch (IOException e) { return false; } })
                    .sorted(Comparator.comparingLong(RecorderEngine::modified))
                    .toList();
            if (segments.size() < 2) {
                notifyUser("Buffer is warming up. Try again in a few seconds.");
                return;
            }

            List<Path> recent = segments.subList(Math.max(0, segments.size() - 15), segments.size());
            Path listFile = BUFFER_DIR.resolve("replay-list.txt");
            StringBuilder concat = new StringBuilder();
            for (Path part : recent) {
                String safePath = part.toAbsolutePath().toString().replace("'", "'\\''");
                concat.append("file '").append(safePath).append("'\n");
            }
            Files.writeString(listFile, concat, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

            String name = "replay-" + LocalDateTime.now().format(FILE_TIME) + ".mp4";
            Process export = new ProcessBuilder(settings.getProperty("ffmpeg", "ffmpeg"),
                    "-hide_banner", "-loglevel", "error", "-f", "concat", "-safe", "0",
                    "-i", listFile.toString(), "-c", "copy", "-movflags", "+faststart", "-y",
                    RECORDINGS_DIR.resolve(name).toString()).redirectErrorStream(true).start();

            if (!export.waitFor(30, TimeUnit.SECONDS) || export.exitValue() != 0) {
                stopProcess(export);
                notifyUser("Replay export failed. Check FFmpeg output and buffer files.");
                return;
            }
            notifyUser("Instant replay saved: " + name);
        } catch (Exception e) {
            notifyUser("Could not save replay: " + e.getMessage());
            e.printStackTrace();
        }
    }

    static void shutdown() {
        stopProcess(normalProcess);
        normalProcess = null;
        stopProcess(bufferProcess);
        bufferProcess = null;
    }

    private static long modified(Path path) {
        try { return Files.getLastModifiedTime(path).toMillis(); }
        catch (IOException e) { return 0L; }
    }

    private static Process launch(List<String> command) throws IOException {
        return new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    }

    private static void stopProcess(Process process) {
        if (process == null || !process.isAlive()) return;
        process.destroy();
        try {
            if (!process.waitFor(4, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static void notifyUser(String message) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) client.execute(() -> {
            if (client.player != null) client.player.sendMessage(Text.literal("[Recorder] " + message), false);
        });
    }
}
