import gzip
import json
import sys
from pathlib import Path

import numpy as np

BYTES = {"cortex_w1", "cortex_w2", "cortex_wx", "cortex_wa", "w_in", "w_ret", "value_w", "fromto_q", "fromto_k", "w_el"}
HALVES = {"w", "policy_w", "central_w"}
UNUSED = {"super_class", "node_perm", "retina_uv", "retina_eye", "retina_type"}
TYPES = {"i32": "<i4", "u8": "u1", "f32": "<f4", "f16": "<f2"}

source, target = Path(sys.argv[1]), Path(sys.argv[2])
head = json.loads((source / "brain.json").read_text())
raw = source / "brain.flyb"
blob = raw.read_bytes() if raw.exists() else gzip.decompress((source / "brain.flyb.gz").read_bytes())
out, arrays = bytearray(), []
for entry in head["arrays"]:
    name, dtype = entry["name"], entry["dtype"]
    if name in UNUSED:
        continue
    chunk = blob[entry["offset"]: entry["offset"] + entry["length_bytes"]]
    new = {"name": name, "dtype": dtype, "shape": entry["shape"]}
    if "scale" in entry:
        new["scale"] = entry["scale"]
    if dtype in ("f32", "f16") and name in BYTES:
        data = np.frombuffer(chunk, TYPES[dtype]).astype(np.float32).reshape(entry["shape"][0], -1)
        scale = np.maximum(np.abs(data).max(1), 1e-12) / 127
        chunk = np.round(data / scale[:, None]).astype(np.int8).tobytes()
        new.update(dtype="i8", scale=[float(s) for s in scale])
    elif dtype == "f32" and name in HALVES:
        chunk = np.frombuffer(chunk, "<f4").astype("<f2").tobytes()
        new["dtype"] = "f16"
    new.update(offset=len(out), length_bytes=len(chunk))
    arrays.append(new)
    out += chunk + bytes(-len(chunk) % 4)
target.mkdir(parents=True, exist_ok=True)
out += bytes(-len(out) % 4)
shuffled = np.frombuffer(bytes(out), np.uint8).reshape(-1, 4).T.tobytes()
(target / "brain.json").write_text(json.dumps(dict(head, arrays=arrays, shuffle=4), separators=(",", ":")))
(target / "brain.flyb.gz").write_bytes(gzip.compress(shuffled, 9))
