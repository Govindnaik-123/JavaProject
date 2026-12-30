package com.pulsekv.net;

import com.pulsekv.storage.PersistentStorageEngine;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Line-oriented TCP server for the PulseKV storage engine. */
public final class PulseKVServer implements AutoCloseable {
    private final PersistentStorageEngine engine;
    private final int port;
    private final Set<Socket> clients = Collections.newSetFromMap(
            new ConcurrentHashMap<Socket, Boolean>());
    private volatile boolean running;
    private volatile IOException failure;
    private ServerSocket serverSocket;
    private ExecutorService workers;
    private Thread acceptThread;

    public PulseKVServer(PersistentStorageEngine engine, int port) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.port = port;
    }

    public synchronized void start() throws IOException {
        if (serverSocket != null) {
            throw new IllegalStateException("Server has already been started");
        }
        serverSocket = new ServerSocket(port);
        workers = Executors.newCachedThreadPool();
        running = true;
        acceptThread = new Thread(this::acceptConnections, "pulsekv-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public synchronized int getPort() {
        if (serverSocket == null) {
            throw new IllegalStateException("Server has not been started");
        }
        return serverSocket.getLocalPort();
    }

    public void await() throws IOException, InterruptedException {
        Thread thread;
        synchronized (this) {
            thread = acceptThread;
        }
        if (thread == null) {
            throw new IllegalStateException("Server has not been started");
        }
        thread.join();
        if (failure != null) {
            throw new IOException("TCP server stopped unexpectedly", failure);
        }
    }

    @Override
    public void close() throws IOException {
        running = false;
        IOException closeFailure = null;
        ServerSocket socket;
        ExecutorService executor;
        synchronized (this) {
            socket = serverSocket;
            executor = workers;
        }
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException exception) {
                closeFailure = exception;
            }
        }
        for (Socket client : clients) {
            try {
                client.close();
            } catch (IOException exception) {
                if (closeFailure == null) {
                    closeFailure = exception;
                } else {
                    closeFailure.addSuppressed(exception);
                }
            }
        }
        if (executor != null) {
            executor.shutdownNow();
        }
        if (closeFailure != null) {
            throw closeFailure;
        }
    }

    private void acceptConnections() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                if (!running) {
                    client.close();
                    break;
                }
                clients.add(client);
                try {
                    workers.execute(() -> handleClient(client));
                } catch (RejectedExecutionException exception) {
                    clients.remove(client);
                    client.close();
                    if (running) {
                        failure = new IOException("Unable to serve client", exception);
                        running = false;
                    }
                }
            } catch (SocketException exception) {
                if (running) {
                    failure = exception;
                    running = false;
                }
                break;
            } catch (IOException exception) {
                failure = exception;
                running = false;
                break;
            }
        }
    }

    private void handleClient(Socket client) {
        try (Socket socket = client;
             BufferedReader input = new BufferedReader(new InputStreamReader(
                     socket.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter output = new BufferedWriter(new OutputStreamWriter(
                     socket.getOutputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) {
                String response;
                try {
                    response = execute(line);
                } catch (IOException | RuntimeException exception) {
                    response = "ERROR " + safeMessage(exception);
                }
                output.write(response);
                output.newLine();
                output.flush();
            }
        } catch (IOException ignored) {
            // A disconnected client has no channel for an error response.
        } finally {
            clients.remove(client);
        }
    }

    private String execute(String line) throws IOException {
        if (line.startsWith("PUT ")) {
            int keyEnd = line.indexOf(' ', 4);
            if (keyEnd < 0 || keyEnd == 4) {
                return "ERROR expected PUT <key> <value>";
            }
            String key = line.substring(4, keyEnd);
            validateKey(key, "PUT");
            engine.put(key, line.substring(keyEnd + 1));
            return "OK";
        }
        if (line.startsWith("GET ")) {
            String key = singleArgument(line, "GET");
            String value = engine.get(key);
            return value == null ? "NOT_FOUND" : "VALUE " + value;
        }
        if (line.startsWith("DEL ")) {
            engine.delete(singleArgument(line, "DEL"));
            return "OK";
        }
        if ("FLUSH".equals(line)) {
            engine.flush();
            return "OK";
        }
        if ("COMPACT".equals(line)) {
            engine.compact();
            return "OK";
        }
        return "ERROR invalid command";
    }

    private String singleArgument(String line, String command) {
        String key = line.substring(command.length() + 1);
        validateKey(key, command);
        return key;
    }

    private void validateKey(String key, String command) {
        if (key.isEmpty() || key.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("expected " + command + " <key>");
        }
    }

    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = exception.getClass().getSimpleName();
        }
        return message.replace('\r', ' ').replace('\n', ' ');
    }
}
