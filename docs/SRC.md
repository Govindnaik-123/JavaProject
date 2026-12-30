# PulseKV Source and Architecture Reference

Follow `docs/SRC.md` strictly as the architecture and binary-format reference.

## Project layout

- `com.pulsekv.Main`: server entrypoint.
- `com.pulsekv.net`: line-based TCP server and client.
- `com.pulsekv.storage`: storage contract, in-memory engine, persistent engine, SSTable writer/reader, shared format, and compaction.
- `com.pulsekv.wal`: append-only write-ahead log.

## SSTable format

- Header: 4-byte magic `0x53535442`, then 4-byte version `1`.
- Data records are sorted by Java string key order. Each record contains a 4-byte UTF-8 key length, a 4-byte value length, then key and value bytes. Value length `-1` denotes a tombstone and has no value bytes.
- Index: 4-byte magic `0x494E4458`, 4-byte entry count, then each 4-byte key length, UTF-8 key, and 8-byte record offset.
- Footer: 8-byte index offset followed by 4-byte magic `0x53535446`.
- Writers stage in a temporary file in the destination directory and use atomic replacement where supported.

## WAL format

Each append contains a 1-byte operation (`PUT=1`, `DELETE=2`), 4-byte key length, 4-byte value length (`-1` for deletion), UTF-8 key and optional value bytes, and a 4-byte CRC32 of the operation, lengths, and payload. Replay truncates incomplete trailing records and fails on checksum corruption. The WAL is rotated only after an SSTable flush succeeds.

## Storage and compaction

- Mutations are appended to the WAL before updating the active memtable.
- Reads consult the memtable before SSTables, newest to oldest.
- Flushes write a sorted SSTable before rotating the WAL.
- Deletions are represented by tombstones and remain masked across restart and compaction. Compaction merges tables oldest to newest, retaining the newest record (including tombstones) for each key before replacing old files.

## TCP protocol

UTF-8, newline-delimited commands:

- `PUT <key> <value>` → `OK`
- `GET <key>` → `VALUE <value>` or `NOT_FOUND`
- `DEL <key>` → `OK`
- `FLUSH` → `OK`
- `COMPACT` → `OK`
- Invalid commands → `ERROR <reason>`
