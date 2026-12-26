"""Build disposable, scattered synthetic v6 raw-record fixtures for intermediate-block proof."""
import random
import struct
import sys
from pathlib import Path

rng = random.Random(934)
locations = set()
while len(locations) < 5000:
    locations.add((rng.randrange(-39062, 39063), rng.randrange(-39062, 39063)))
with Path(sys.argv[1]).open("xb") as out:
    for x, z in sorted(locations):
        source = struct.pack(">HH", 1, 1 + (x % 8)) + bytes(4096)
        raw = struct.pack(">iiqq", x, z, 1, 0) + bytes([255]) * 128 + bytes(128)
        raw += struct.pack(">H", len(source)) + source
        out.write(struct.pack(">I", len(raw)))
        out.write(raw)
