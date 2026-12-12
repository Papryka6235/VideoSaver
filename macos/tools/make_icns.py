#!/usr/bin/env python3
"""Buduje plik .icns z ikony PNG (chunki PNG, format Apple Icon Image)."""
import io
import struct
import sys
from PIL import Image

# typ chunka -> rozmiar PNG w pikselach
CHUNKS = [
    (b"icp4", 16), (b"icp5", 32),
    (b"ic11", 32),   # 16@2x
    (b"ic12", 64),   # 32@2x
    (b"ic07", 128), (b"ic13", 256),  # 128@2x
    (b"ic08", 256), (b"ic14", 512),  # 256@2x
    (b"ic09", 512), (b"ic10", 1024),  # 512@2x
]

def main(src, dest):
    img = Image.open(src).convert("RGBA")
    body = b""
    for typ, size in CHUNKS:
        resized = img.resize((size, size), Image.LANCZOS)
        buf = io.BytesIO()
        resized.save(buf, "PNG")
        data = buf.getvalue()
        body += typ + struct.pack(">I", len(data) + 8) + data
    with open(dest, "wb") as f:
        f.write(b"icns" + struct.pack(">I", len(body) + 8) + body)
    print(f"{dest}: {len(body) + 8} B, {len(CHUNKS)} rozmiarów")

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
