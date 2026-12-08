package com.phongkham.server;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.io.IOException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;

final class ClinicTransport {
    private ClinicTransport() {}

    static ServerSocket listener(String host, boolean tls) throws IOException {
        if (!tls) {
            if (!InetAddress.getByName(host).isLoopbackAddress()) {
                throw new IllegalArgumentException("Địa chỉ ngoài loopback cần TLS.");
            }
            return new ServerSocket();
        }
        if (System.getProperty("javax.net.ssl.keyStore") == null) {
            throw new IllegalArgumentException("Máy chủ TLS cần cấu hình keystore JVM.");
        }
        SSLServerSocket socket = (SSLServerSocket) SSLServerSocketFactory.getDefault().createServerSocket();
        socket.setEnabledProtocols(java.util.Arrays.stream(socket.getSupportedProtocols())
                .filter(item -> item.equals("TLSv1.3") || item.equals("TLSv1.2")).toArray(String[]::new));
        return socket;
    }
}
