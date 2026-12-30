package com.pulsekv.storage;

final class SSTableFormat {
    static final int FILE_MAGIC = 0x53535442;
    static final int FORMAT_VERSION = 1;
    static final int INDEX_MAGIC = 0x494E4458;
    static final int FOOTER_MAGIC = 0x53535446;
    static final long HEADER_SIZE = Integer.BYTES * 2L;
    static final long FOOTER_SIZE = Long.BYTES + Integer.BYTES;
    static final long INDEX_HEADER_SIZE = Integer.BYTES * 2L;
    static final int TOMBSTONE_LENGTH = -1;

    private SSTableFormat() {
    }
}
