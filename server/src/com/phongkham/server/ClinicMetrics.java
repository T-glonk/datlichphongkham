package com.phongkham.server;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

final class ClinicMetrics {
    private static final Map<String, Counter> counters = new ConcurrentHashMap<>();
    private static final LongAdder rejected = new LongAdder();
    private static volatile ThreadPoolExecutor pool;

    private ClinicMetrics() {}

    static void usePool(ThreadPoolExecutor executor) { pool = executor; }

    static void rejectedConnection() { rejected.increment(); }

    static void record(String action, boolean success, long micros) {
        Counter counter = counters.computeIfAbsent(action, ignored -> new Counter());
        counter.requests.increment();
        if (!success) counter.errors.increment();
        counter.totalMicros.add(micros);
        counter.peakMicros.accumulate(micros);
    }

    static JSONObject health() {
        JSONArray actions = new JSONArray();
        counters.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            Counter item = entry.getValue();
            long requests = item.requests.sum();
            actions.put(new JSONObject().put("action", entry.getKey()).put("requests", requests)
                    .put("errors", item.errors.sum()).put("averageMicros", requests == 0 ? 0 : item.totalMicros.sum() / requests)
                    .put("peakMicros", item.peakMicros.get()));
        });
        ThreadPoolExecutor current = pool;
        JSONObject view = new JSONObject().put("status", "RUNNING").put("actions", actions)
                .put("rejectedConnections", rejected.sum()).put("activeWorkers", current == null ? 0 : current.getActiveCount())
                .put("queuedRequests", current == null ? 0 : current.getQueue().size());
        try {
            Path database = ClinicStore.databasePath();
            view.put("databaseBytes", Files.size(database)).put("usableDisk", Files.getFileStore(database).getUsableSpace());
        } catch (java.io.IOException ex) {
            view.put("databaseBytes", -1);
        }
        String backup = System.getenv("CLINIC_BACKUP_DIR");
        if (backup != null && Files.isDirectory(Path.of(backup))) {
            try (var files = Files.list(Path.of(backup))) {
                String latest = files.map(Path::getFileName).map(Path::toString).filter(name -> name.matches("clinic-\\d{4}-\\d{2}-\\d{2}\\.aes"))
                        .max(String::compareTo).orElse("");
                if (!latest.isBlank()) view.put("latestBackupDate", latest.substring(7, 17));
            } catch (java.io.IOException ignored) {
                view.put("latestBackupDate", "");
            }
        }
        return ClinicProtocol.ok().put("data", view);
    }

    private static final class Counter {
        final LongAdder requests = new LongAdder();
        final LongAdder errors = new LongAdder();
        final LongAdder totalMicros = new LongAdder();
        final LongAccumulator peakMicros = new LongAccumulator(Long::max, 0);
    }
}
