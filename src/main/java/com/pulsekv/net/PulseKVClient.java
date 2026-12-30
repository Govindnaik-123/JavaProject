package com.pulsekv.net;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Small request-per-connection client for {@link PulseKVServer}. */
public final class PulseKVClient {
    private static final int CONNECT_TIMEOUT_MILLIS = 3000;

    private final String host;
    private final int port;

    public PulseKVClient(String host, int port) {
        this.host = Objects.requireNonNull(host, "host");
        this.port = port;
    }

    public void put(String key, String value) throws IOException {
        requireKey(key);
        Objects.requireNonNull(value, "value");
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("value must not contain a line break");
        }
        expectOk(request("PUT " + key + " " + value));
    }

    public String get(String key) throws IOException {
        requireKey(key);
        String response = request("GET " + key);
        if ("NOT_FOUND".equals(response)) {
            return null;
        }
        if (response.startsWith("VALUE ")) {
            return response.substring("VALUE ".length());
        }
        throw new IOException("Unexpected GET response: " + response);
    }

    public void delete(String key) throws IOException {
        requireKey(key);
        expectOk(request("DEL " + key));
    }

    public void flush() throws IOException {
        expectOk(request("FLUSH"));
    }

    public void compact() throws IOException {
        expectOk(request("COMPACT"));
    }

    private String request(String command) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MILLIS);
            try (BufferedWriter output = new BufferedWriter(new OutputStreamWriter(
                    socket.getOutputStream(), StandardCharsets.UTF_8));
                 BufferedReader input = new BufferedReader(new InputStreamReader(
                         socket.getInputStream(), StandardCharsets.UTF_8))) {
                output.write(command);
                output.newLine();
                output.flush();
                String response = input.readLine();
                if (response == null) {
                    throw new IOException("Server closed the connection without a response");
                }
                if (response.startsWith("ERROR ")) {
                    throw new IOException(response.substring("ERROR ".length()));
                }
                return response;
            }
        }
    }

    private void expectOk(String response) throws IOException {
        if (!"OK".equals(response)) {
            throw new IOException("Unexpected server response: " + response);
        }
    }

    private void requireKey(String key) {
        Objects.requireNonNull(key, "key");
        if (key.isEmpty() || key.trim().length() != key.length()
                || key.chars().anyMatch(Character::isWhitespace)
                || key.indexOf('\n') >= 0 || key.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("key must be a non-empty token");
        }
    }
}
