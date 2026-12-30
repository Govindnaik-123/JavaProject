package com.pulsekv.wal;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32;

/** Append-only, checksummed log of updates not yet safely rotated after a flush. */
public final class WriteAheadLog {
    private static final byte PUT = 1;
    private static final byte DELETE = 2;
    private static final int HEADER_SIZE = 1 + Integer.BYTES * 2;

    public enum Operation {
        PUT,
        DELETE
    }

    public static final class Record {
        private final Operation operation;
        private final String key;
        private final String value;

        private Record(Operation operation, String key, String value) {
            this.operation = operation;
            this.key = key;
            this.value = value;
        }

        public Operation getOperation() {
            return operation;
        }

        public String getKey() {
            return key;
        }

        public String getValue() {
            return value;
        }
    }

    private final Path path;

    public WriteAheadLog(Path path) throws IOException {
        this.path = Objects.requireNonNull(path, "path").toAbsolutePath();
        Path parent = this.path.getParent();
        Files.createDirectories(parent);
        if (!Files.exists(this.path)) {
            Files.createFile(this.path);
        }
    }

    public synchronized void appendPut(String key, String value) throws IOException {
        append(PUT, Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
    }

    public synchronized void appendDelete(String key) throws IOException {
        append(DELETE, Objects.requireNonNull(key, "key"), null);
    }

    public synchronized List<Record> replay() throws IOException {
        List<Record> records = new ArrayList<>();
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            while (file.getFilePointer() < file.length()) {
                long recordStart = file.getFilePointer();
                if (file.length() - recordStart < HEADER_SIZE) {
                    truncateTail(file, recordStart);
                    break;
                }

                byte[] header = new byte[HEADER_SIZE];
                file.readFully(header);
                ByteBuffer headerBuffer = ByteBuffer.wrap(header);
                byte operation = headerBuffer.get();
                int keyLength = headerBuffer.getInt();
                int valueLength = headerBuffer.getInt();
                if (operation != PUT && operation != DELETE) {
                    throw new IOException("Invalid WAL operation at offset " + recordStart);
                }
                if (keyLength < 0 || (operation == PUT && valueLength < 0)
                        || (operation == DELETE && valueLength != -1)) {
                    throw new IOException("Invalid WAL record lengths at offset " + recordStart);
                }

                long contentLength = (long) keyLength + Math.max(0, valueLength);
                if (contentLength + Integer.BYTES > file.length() - file.getFilePointer()) {
                    truncateTail(file, recordStart);
                    break;
                }
                byte[] keyBytes = new byte[keyLength];
                byte[] valueBytes = new byte[Math.max(0, valueLength)];
                file.readFully(keyBytes);
                file.readFully(valueBytes);
                int checksum = file.readInt();

                CRC32 crc = new CRC32();
                crc.update(header);
                crc.update(keyBytes);
                crc.update(valueBytes);
                if ((int) crc.getValue() != checksum) {
                    throw new IOException("WAL checksum mismatch at offset " + recordStart);
                }

                String key = new String(keyBytes, StandardCharsets.UTF_8);
                String value = operation == PUT
                        ? new String(valueBytes, StandardCharsets.UTF_8) : null;
                records.add(new Record(operation == PUT ? Operation.PUT : Operation.DELETE,
                        key, value));
            }
        } catch (EOFException exception) {
            throw new IOException("Truncated WAL record", exception);
        }
        return Collections.unmodifiableList(records);
    }

    public synchronized void rotate() throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            channel.force(true);
        }
    }

    private void append(byte operation, String key, String value) throws IOException {
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        byte[] valueBytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
        int valueLength = operation == DELETE ? -1 : valueBytes.length;

        ByteArrayOutputStream recordBytes = new ByteArrayOutputStream(
                HEADER_SIZE + keyBytes.length + valueBytes.length + Integer.BYTES);
        try (DataOutputStream output = new DataOutputStream(recordBytes)) {
            output.writeByte(operation);
            output.writeInt(keyBytes.length);
            output.writeInt(valueLength);
            output.write(keyBytes);
            output.write(valueBytes);
        }
        byte[] payload = recordBytes.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(payload);

        ByteBuffer record = ByteBuffer.allocate(payload.length + Integer.BYTES);
        record.put(payload);
        record.putInt((int) crc.getValue());
        record.flip();
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            while (record.hasRemaining()) {
                channel.write(record);
            }
            channel.force(true);
        }
    }

    private void truncateTail(RandomAccessFile file, long recordStart) throws IOException {
        file.setLength(recordStart);
        file.getChannel().force(true);
    }
}
