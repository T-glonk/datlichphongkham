package com.phongkham.app.network;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class TcpClient {
    private static final String SERVER_HOST = com.phongkham.app.BuildConfig.CLINIC_HOST;
    private static final int SERVER_PORT = com.phongkham.app.BuildConfig.CLINIC_PORT;
    private static final int TIMEOUT_MS = 5000;
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String token = "";
    private static volatile Context application;

    private TcpClient() {}

    public interface ResponseCallback {
        void onSuccess(JSONObject response);
        void onError(String message);

        default void onError(String code, String message) {
            onError(message);
        }
    }

    public static void initialize(Context context) {
        application = context.getApplicationContext();
    }

    public static boolean hasSession() {
        return !token.isEmpty();
    }

    public static void setSessionToken(String newToken) {
        token = newToken;
    }

    public static void closeSession() {
        if (!hasSession()) return;
        sendRequest("AUTH_LOGOUT", null, new ResponseCallback() {
            @Override public void onSuccess(JSONObject response) {}
            @Override public void onError(String message) {}
        });
        token = "";
    }

    private static Socket connect() throws java.io.IOException {
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(SERVER_HOST, SERVER_PORT), TIMEOUT_MS);
            raw.setSoTimeout(TIMEOUT_MS);
            if (!com.phongkham.app.BuildConfig.CLINIC_TLS) return raw;
            javax.net.ssl.SSLSocketFactory factory = (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();
            javax.net.ssl.SSLSocket secure = (javax.net.ssl.SSLSocket) factory.createSocket(raw, SERVER_HOST, SERVER_PORT, true);
            javax.net.ssl.SSLParameters parameters = secure.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            secure.setSSLParameters(parameters);
            secure.startHandshake();
            return secure;
        } catch (java.io.IOException | RuntimeException ex) {
            raw.close();
            throw ex;
        }
    }

    private static String exchange(String request) throws java.io.IOException {
        try (Socket socket = connect()) {
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out.write(request);
            out.write('\n');
            out.flush();
            String response = in.readLine();
            if (response == null) throw new java.io.EOFException("Không có phản hồi TCP");
            return response;
        }
    }

    public static void sendRequest(String action, JSONObject data, ResponseCallback callback) {
        String requestToken = token;
        String requestId = UUID.randomUUID().toString();
        NETWORK.execute(() -> {
            try {
                SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);
                utc.setTimeZone(TimeZone.getTimeZone("UTC"));
                JSONObject request = new JSONObject();
                request.put("version", 1);
                request.put("requestId", requestId);
                request.put("action", action);
                request.put("token", requestToken);
                request.put("timestamp", utc.format(new Date()));
                request.put("data", data == null ? new JSONObject() : data);


                String serialized = request.toString();
                String line;
                try {
                    line = exchange(serialized);
                } catch (java.io.IOException firstFailure) {
                    // Auth actions are not recorded in the server's request-id table.
                    if (requestToken.isEmpty() || !requestToken.equals(token) || action.startsWith("AUTH_")
                            || firstFailure instanceof javax.net.ssl.SSLException) throw firstFailure;
                    line = exchange(serialized);
                }
                JSONObject response = new JSONObject(line);
                if (!requestId.equals(response.optString("requestId"))) {
                    MAIN.post(() -> callback.onError("INVALID_RESPONSE", "Phản hồi không khớp yêu cầu."));
                    return;
                }
                MAIN.post(() -> {
                    if ("SUCCESS".equals(response.optString("status"))) {
                        callback.onSuccess(response);
                    } else {
                        String code = response.optString("errorCode");
                        if ("UNAUTHENTICATED".equals(code) && !requestToken.isEmpty() && requestToken.equals(token)) {
                            token = "";
                            Context context = application;
                            if (context != null) {
                                new com.phongkham.app.utils.SessionManager(context).logout();
                                Intent login = new Intent(context, com.phongkham.app.activities.AuthActivity.class);
                                login.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                context.startActivity(login);
                            }
                        }
                        callback.onError(code, response.optString("message", "Máy chủ không xử lý được yêu cầu."));
                    }
                });
            } catch (Exception e) {
                MAIN.post(() -> callback.onError("NETWORK_ERROR",
                        "Không nhận được phản hồi từ máy chủ. Mã yêu cầu " + requestId));
            }
        });
    }
}
