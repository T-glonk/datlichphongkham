package com.phongkham.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class ClinicJobs implements AutoCloseable {
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread worker = new Thread(task, "clinic-maintenance");
        worker.setDaemon(true);
        return worker;
    });

    ClinicJobs() {
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                ClinicProtocol.maintenance();
            } catch (RuntimeException ex) {
                System.err.println("CLINIC_MAINTENANCE_FAILED");
            }
        }, 0, 60, TimeUnit.SECONDS);

        String location = System.getenv("CLINIC_BACKUP_DIR");
        if (location != null && !location.isBlank()) {
            scheduler.scheduleWithFixedDelay(() -> runBackup(Path.of(location)), 30, 3600, TimeUnit.SECONDS);
        }
    }

    private void runBackup(Path directory) {
        try {
            LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
            Path path = directory.resolve("clinic-" + today + ".aes");
            if (Files.isRegularFile(path)) return;
            Files.createDirectories(directory);
            ClinicBackup.run(new String[]{"backup", path.toString()});
            System.out.println("CLINIC_BACKUP_OK " + today);
        } catch (Exception ex) {
            System.err.println("CLINIC_BACKUP_FAILED");
        }
    }

    @Override public void close() {
        scheduler.shutdownNow();
    }
}
