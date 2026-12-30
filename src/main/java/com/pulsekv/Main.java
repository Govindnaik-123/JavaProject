package com.pulsekv;

import com.pulsekv.net.PulseKVServer;
import com.pulsekv.storage.PersistentStorageEngine;

import java.io.IOException;
import java.nio.file.Paths;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        String directory = args.length > 0 ? args[0] : "data";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 7070;
        PersistentStorageEngine engine = new PersistentStorageEngine(Paths.get(directory));
        PulseKVServer server = new PulseKVServer(engine, port);
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (IOException exception) {
                System.err.println("Unable to stop PulseKV server: " + exception.getMessage());
            }
        }));
        System.out.println("PulseKV listening on port " + server.getPort());
        server.await();
    }
}
