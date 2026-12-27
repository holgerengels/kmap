package kmap;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Local development supervisor started by {@code mvn test-compile exec:exec fizzed-watcher:run}.
 * Spawns {@link Main} in a child JVM and restarts it whenever {@code target/watcher.txt} is touched.
 */
public class DevWatch {
    public static void main(String[] args) throws Exception {
        Path touchFile = Paths.get(args.length > 0 ? args[0] : "target/watcher.txt").toAbsolutePath().normalize();
        Path watchDir = touchFile.getParent();
        Files.createDirectories(watchDir);

        AtomicReference<Process> childRef = new AtomicReference<>(startChild());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> stopChild(childRef.getAndSet(null))));
        long lastModified = Files.exists(touchFile) ? Files.getLastModifiedTime(touchFile).toMillis() : -1L;

        try (WatchService ws = FileSystems.getDefault().newWatchService()) {
            watchDir.register(ws, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY);
            System.out.println("[watcher] Watching " + touchFile + " for rebuilds...");
            while (true) {
                WatchKey key = ws.take();
                boolean hit = key.pollEvents().stream()
                        .anyMatch(ev -> touchFile.getFileName().equals(ev.context()));
                if (!key.reset()) break;
                if (hit && Files.exists(touchFile)) {
                    long mtime = Files.getLastModifiedTime(touchFile).toMillis();
                    if (mtime != lastModified) {
                        lastModified = mtime;
                        System.out.println("[watcher] Rebuild detected – restarting Jetty...");
                        stopChild(childRef.getAndSet(null));
                        childRef.set(startChild());
                    }
                }
            }
        }
    }

    private static Process startChild() throws IOException {
        String javaBin = ProcessHandle.current().info().command()
                .orElse(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
        List<String> cmd = new ArrayList<>(List.of(
                javaBin, "--enable-native-access=ALL-UNNAMED", "-Djava.awt.headless=true"));
        String cfg = System.getProperty("kmap.config");
        if (cfg != null && !cfg.isBlank()) cmd.add("-Dkmap.config=" + cfg);
        cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), Main.class.getName()));
        return new ProcessBuilder(cmd).inheritIO().start();
    }

    private static void stopChild(Process proc) {
        if (proc == null || !proc.isAlive()) return;
        proc.destroy();
        try {
            if (!proc.waitFor(5, TimeUnit.SECONDS)) proc.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            proc.destroyForcibly();
        }
    }
}
