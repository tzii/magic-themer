#!/usr/bin/env python3
"""Print the SHA-256 an APK would have without its v2/v3 signing block.

Lets a signed release APK be compared with an unsigned build from another machine:
    python qa/unsigned_sha256.py app-release.apk [app-release-unsigned.apk ...]
"""

import hashlib
import struct
import sys

MAGIC = b"APK Sig Block 42"


def unsigned_bytes(path: str) -> bytes:
    with open(path, "rb") as apk:
        data = apk.read()
    eocd = data.rfind(b"PK\x05\x06")
    if eocd < 0:
        raise SystemExit(f"{path}: not a ZIP/APK")
    central = struct.unpack_from("<I", data, eocd + 16)[0]
    if data[central - 16 : central] != MAGIC:
        return data
    size = struct.unpack_from("<Q", data, central - 24)[0]
    start = central - size - 8
    # Removing the block moves the central directory, so its recorded offset changes too.
    return data[:start] + data[central : eocd + 16] + struct.pack("<I", start) + data[eocd + 20 :]


if __name__ == "__main__":
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    for name in sys.argv[1:]:
        content = unsigned_bytes(name)
        print(f"{hashlib.sha256(content).hexdigest()}  {len(content)}  {name}")
