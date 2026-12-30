package com.pulsekv.storage;

final class SSTableEntry {
    private final String value;
    private final boolean tombstone;

    private SSTableEntry(String value, boolean tombstone) {
        this.value = value;
        this.tombstone = tombstone;
    }

    static SSTableEntry value(String value) {
        return new SSTableEntry(value, false);
    }

    static SSTableEntry tombstone() {
        return new SSTableEntry(null, true);
    }

    String getValue() {
        return value;
    }

    boolean isTombstone() {
        return tombstone;
    }
}
