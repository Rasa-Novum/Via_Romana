"""Capture a read-only v6 source snapshot; never open the source directory for writing."""
import pathlib
import struct
import sys
import zlib

MAX_RAW = 24 + 256 + 2 + 16386 + 1024 * 384

def snapshot(source, target):
    paths = sorted(source.glob("r.*.source"))
    count = charts = generated = compressed = 0
    failures = []
    with target.open("xb") as out:
        for path in paths:
            try:
                payload = path.read_bytes()
                magic, length, crc = struct.unpack_from(">IIQ", payload)
                data = payload[16:]
                if magic != 0x56525336 or length != len(data) or zlib.crc32(data) != crc:
                    raise ValueError("header/CRC")
                inflater = zlib.decompressobj()
                raw = inflater.decompress(data, MAX_RAW + 1)
                if not inflater.eof or inflater.unused_data or len(raw) > MAX_RAW:
                    raise ValueError("compressed bounds")
                x, z, ar, obs = struct.unpack_from(">iiqq", raw)
                gen_mask = int.from_bytes(raw[24:152], "little")
                obs_mask = int.from_bytes(raw[152:280], "little")
                size, = struct.unpack_from(">H", raw, 280)
                count_ids, = struct.unpack_from(">H", raw, 282)
                if path.name != f"r.{x}.{z}.source" or not 1 <= count_ids <= 4096:
                    raise ValueError("coordinates/palette")
                stride = 1 if count_ids <= 256 else 2
                if size != 2 + 2 * count_ids + stride * 4096:
                    raise ValueError("palette size")
                ids = struct.unpack_from(f">{count_ids}H", raw, 284)
                if len(set(ids)) != len(ids):
                    raise ValueError("duplicate palette ID")
                indices = raw[284 + 2 * count_ids:282 + size]
                if stride == 2:
                    indices = struct.unpack(">4096H", indices)
                if len(indices) != 4096 or max(indices) >= count_ids:
                    raise ValueError("palette index")
                if len(raw) != 282 + size + 384 * obs_mask.bit_count():
                    raise ValueError("observation length")
                if ar < 0 or obs < 0 or (ar == 0) != (gen_mask == 0) or (not obs and obs_mask):
                    raise ValueError("revisions")
                out.write(struct.pack(">I", len(raw)))
                out.write(raw)
                count += 1
                charts += obs_mask.bit_count()
                generated += gen_mask.bit_count()
                compressed += len(payload)
            except (OSError, ValueError, struct.error, zlib.error) as error:
                failures.append(f"{path.name}: {error}")
    print(f"regions={count} generated_chunks={generated} observed_chunks={charts} source_bytes={compressed}")
    for failure in failures:
        print(failure, file=sys.stderr)
    if failures:
        raise SystemExit(f"{len(failures)} damaged sources")

if __name__ == "__main__":
    snapshot(pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2]))
