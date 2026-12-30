# PulseKV

PulseKV is a small Java 8-compatible, LSM-style key-value store. It keeps recent updates in a sorted memtable, records every mutation in a checksummed write-ahead log (WAL), and flushes immutable SSTables to disk. Reads check the memtable first, then SSTables from newest to oldest. Tombstones preserve deletions across restarts and compaction.

## Architecture

![PulseKV architecture](docs/images/pulsekv-architecture.png)

## Build and run

```powershell
mvn test
mvn package
java -cp target/pulsekv-1.0-SNAPSHOT.jar com.pulsekv.Main [data-directory] [port]
```

Defaults are `data` and port `7070`. The line-oriented TCP server accepts UTF-8 commands:

```text
PUT <key> <value>
GET <key>
DEL <key>
FLUSH
COMPACT
```

Responses are `OK`, `VALUE <value>`, `NOT_FOUND`, or `ERROR <reason>`. Keys are single tokens; values may contain spaces but not line breaks. `PulseKVClient` provides a Java client for the same protocol.

## On-disk formats

An SSTable has an 8-byte header (`FILE_MAGIC`, version), sorted records, an index, and a 12-byte footer (`indexOffset`, `FOOTER_MAGIC`). Each record stores 4-byte key and value lengths followed by UTF-8 bytes; value length `-1` marks a tombstone. The index begins with `INDEX_MAGIC` and a 4-byte count, followed by each UTF-8 key and its 8-byte record offset. SSTable output is written to a same-directory temporary file and atomically moved into place when supported.

Each WAL record contains a 1-byte operation (`PUT=1`, `DELETE=2`), 4-byte key length, 4-byte value length (`-1` for delete), UTF-8 key/value bytes, and a 4-byte CRC32 over the record header and contents. Incomplete tail records are truncated during replay; checksum mismatches are reported as corruption.

See [docs/SRC.md](docs/SRC.md) for the architecture and format reference.
