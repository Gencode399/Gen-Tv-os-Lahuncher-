#!/usr/bin/env python3
"""Sculta's .glb to plain triangles for render.cpp, with normals as polished glass has them: flat faces stay flat.

  glb.py <in.glb> <folder>       writes <folder>/<part>.tri for every part, turned back to Sculta's own axes
"""
import json, pathlib, struct, sys
import numpy as np

KIND = {5121: np.uint8, 5123: np.uint16, 5125: np.uint32, 5126: np.float32}
WIDE = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}

data = open(sys.argv[1], "rb").read()
size = struct.unpack("<I", data[12:16])[0]
doc, blob = json.loads(data[20:20 + size]), data[28 + size:]
out = pathlib.Path(sys.argv[2]); out.mkdir(exist_ok=True)


def read(i):
    a = doc["accessors"][i]; v = doc["bufferViews"][a["bufferView"]]; n = WIDE[a["type"]]; t = np.dtype(KIND[a["componentType"]])
    at = v.get("byteOffset", 0) + a.get("byteOffset", 0); step = v.get("byteStride", 0) or n * t.itemsize
    if step == n * t.itemsize:
        return np.frombuffer(blob, t, a["count"] * n, at).reshape(-1, n)
    return np.array([np.frombuffer(blob, t, n, at + k * step) for k in range(a["count"])])


for node in doc["nodes"]:
    if "mesh" not in node:
        continue
    tris = []
    for p in doc["meshes"][node["mesh"]]["primitives"]:
        pos = read(p["attributes"]["POSITION"]).astype(np.float64) * np.array(node.get("scale", [1, 1, 1])) + np.array(node.get("translation", [0, 0, 0]))
        tris.append(pos[read(p["indices"]).reshape(-1)].reshape(-1, 3, 3))
    t = np.concatenate(tris)
    t = np.stack([t[..., 0], -t[..., 2], t[..., 1]], -1)  # Y up in the file, Z up in Sculta: the front of the wordmark looks along +Z.
    face = np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]); area = np.linalg.norm(face, axis=1)
    t, face, area = t[area > 1e-12], face[area > 1e-12], area[area > 1e-12]
    n = face / area[:, None]
    span = np.abs(t).max()
    level = np.ptp(t, axis=1) < span * 2e-6  # All corners at one height: the front, the back or a side.
    for axis in range(3):
        n[level[:, axis]] = np.sign(n[level[:, axis], axis])[:, None] * np.eye(3)[axis]
    flat = level.any(1)
    key = np.round(t / span * 2e5).astype(np.int64)
    _, idx = np.unique(key.reshape(-1, 3), axis=0, return_inverse=True); idx = idx.reshape(-1, 3)
    total = np.zeros((idx.max() + 1, 3))
    corner = np.zeros(idx.shape)
    for k in range(3):  # Weighted by the angle at the corner, so long thin triangles do not count twice.
        a, b = t[:, (k + 1) % 3] - t[:, k], t[:, (k + 2) % 3] - t[:, k]
        corner[:, k] = np.arccos(np.clip((a * b).sum(1) / np.linalg.norm(a, axis=1) / np.linalg.norm(b, axis=1), -1, 1))
        np.add.at(total, idx[:, k], n * corner[:, k:k + 1])
    # A corner that touches a flat face belongs to it. Sharp edges stay sharp.
    for axis in range(3):
        for sign in (1, -1):
            f = flat & (n[:, axis] * sign > 0.5); on = np.zeros(len(total), bool); on[idx[f].reshape(-1)] = True
            face_n = np.zeros(3); face_n[axis] = sign
            on &= (total @ face_n) / np.maximum(np.linalg.norm(total, axis=1), 1e-9) > 0.8
            total[on] = face_n * 1e3
    m = total[idx]; m /= np.maximum(np.linalg.norm(m, axis=2, keepdims=True), 1e-9)
    hard = (m * n[:, None]).sum(2) < 0.75
    m = np.where(hard[..., None] | flat[:, None, None], n[:, None], m)
    name = node.get("name", "part").split("/")[-1]
    np.concatenate([t.reshape(-1, 9), m.reshape(-1, 9)], 1).astype("<f4").tofile(out / f"{name}.tri")
    print(name, len(t), "triangles", t.reshape(-1, 3).min(0).round(2), t.reshape(-1, 3).max(0).round(2))
