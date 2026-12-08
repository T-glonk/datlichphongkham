package com.phongkham.server;

import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class ServerMain {
    private static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final int TIMEOUT_MS = configured("CLINIC_TIMEOUT_MS", 5000, 1000, 60000);
    private static final int BACKLOG = configured("CLINIC_QUEUE", 32, 4, 128);

    public static void main(String[] args) throws Exception {
        if (args.length != 0) {
            ClinicBackup.run(args);
            return;
        }
        String host = System.getenv().getOrDefault("CLINIC_BIND_HOST", "127.0.0.1");
        int port = Integer.parseInt(System.getenv().getOrDefault("CLINIC_PORT", "8888"));
        boolean tls = Boolean.parseBoolean(System.getenv().getOrDefault("CLINIC_TLS", "false"));
        if ("production".equalsIgnoreCase(System.getenv("CLINIC_PROFILE"))
                && (!tls || System.getenv("CLINIC_TEST_OTP_DIR") != null)) {
            throw new IllegalArgumentException("Môi trường vận hành yêu cầu TLS và kênh OTP đã cấu hình phù hợp.");
        }
        int threads = configured("CLINIC_WORKERS", 8, 1, 32);
        ServerDatabase.init();
        ThreadPoolExecutor workers = new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(BACKLOG));
        ClinicMetrics.usePool(workers);
        try (ServerSocket listener = ClinicTransport.listener(host, tls); ClinicJobs jobs = new ClinicJobs()) {
            listener.bind(new InetSocketAddress(host, port), BACKLOG);
            System.out.println("Máy chủ phòng khám đang lắng nghe tại " + host + ":" + port);
            while (true) {
                Socket socket = listener.accept();
                try {
                    workers.execute(() -> serve(socket));
                } catch (RejectedExecutionException e) {
                    ClinicMetrics.rejectedConnection();
                    socket.close();
                }
            }
        } finally {
            workers.shutdownNow();
        }
    }

    private static int configured(String name, int fallback, int minimum, int maximum) {
        int value = Integer.parseInt(System.getenv().getOrDefault(name, String.valueOf(fallback)));
        if (value < minimum || value > maximum) throw new IllegalArgumentException(name + " ngoài giới hạn.");
        return value;
    }

    static void serve(Socket connection) {
        try (Socket socket = connection) {
            socket.setSoTimeout(TIMEOUT_MS);
            InputStream in = socket.getInputStream();
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(
                    socket.getOutputStream(), StandardCharsets.UTF_8));
            for (int count = 0; count < 16; count++) {
                String line = readLine(in);
                if (line == null) return;
                JSONObject response;
                try {
                    if (!line.trim().startsWith("{") || !line.trim().endsWith("}")) {
                        throw new IllegalArgumentException();
                    }
                    response = ClinicProtocol.handle(new JSONObject(line), socket.getInetAddress().getHostAddress());
                } catch (org.json.JSONException | IllegalArgumentException e) {
                    response = ClinicProtocol.envelope("",
                            ClinicProtocol.error("VALIDATION_ERROR", "Thông điệp JSON không hợp lệ."));
                }
                out.write(response.toString());
                out.write('\n');
                out.flush();
            }
        } catch (java.net.ProtocolException oversizedRequest) {
            System.err.println("CLINIC_REQUEST_TOO_LARGE");
        } catch (IOException ignored) {
            // Đóng kết nối khi hết thời gian chờ hoặc client ngắt kết nối.
        }
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        while (line.size() <= MAX_REQUEST_BYTES) {
            int next = input.read();
            if (next == -1) return null;
            if (next == '\n') return line.toString(StandardCharsets.UTF_8);
            line.write(next);
        }
        throw new java.net.ProtocolException("Thông điệp vượt kích thước tối đa");
    }
}
