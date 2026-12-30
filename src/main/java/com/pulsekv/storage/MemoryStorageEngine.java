package com.pulsekv.storage;

import java.util.concurrent.ConcurrentSkipListMap;

public class MemoryStorageEngine implements StorageEngine {
    private final ConcurrentSkipListMap<String, String> data = new ConcurrentSkipListMap<>();

    @Override
    public void put(String key, String value) {
        data.put(key, value);
    }

    @Override
    public String get(String key) {
        return data.get(key);
    }

    @Override
    public void delete(String key) {
        data.remove(key);
    }
}