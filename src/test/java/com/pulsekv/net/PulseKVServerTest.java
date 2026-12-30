package com.pulsekv.net;

import com.pulsekv.storage.PersistentStorageEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PulseKVServerTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void handlesPutGetDeleteFlushAndCompact() throws Exception {
        PersistentStorageEngine engine = new PersistentStorageEngine(temporaryDirectory);
        try (PulseKVServer server = new PulseKVServer(engine, 0)) {
            server.start();
            PulseKVClient client = new PulseKVClient("127.0.0.1", server.getPort());
            client.put("key", "hello, world");
            assertEquals("hello, world", client.get("key"));
            client.flush();
            client.compact();
            client.delete("key");
            assertNull(client.get("key"));
        }
    }
}
