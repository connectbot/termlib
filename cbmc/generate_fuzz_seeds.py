#!/usr/bin/env python3
"""
Synthesize libFuzzer corpus seeds from CBMC branch coverage (--cover branch).

Runs CBMC's SAT-based test-suite generator on cover_seeds.c targets, parses the
concrete inputs from CBMC's JSON output, serializes each solved state/branch
into exact VT100/ECMA-48/xterm wire bytes, and writes candidate seeds for:
  - fuzz_libvterm_stream (raw stream + header byte)
  - fuzz_libvterm_ops    (FuzzedDataProvider-encoded write ops)
  - fuzz_terminal_jni    (FuzzedDataProvider-encoded nativeWriteInputArray ops)
"""

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

CSI_ARG_MISSING = (1 << 31) - 1


def run_cbmc_cover(repo_root: Path, image: str, use_docker: str, macro: str, func: str, unwind: int) -> list[dict]:
    use_local = use_docker == "0" or (use_docker == "auto" and shutil.which("cbmc") is not None)
    root_in = str(repo_root) if use_local else "/work"

    cbmc_args = [
        "cbmc",
        "-I", f"{root_in}/lib/src/main/cpp/libvterm/include",
        "-I", f"{root_in}/lib/src/main/cpp/libvterm/src",
        "-DVTERM_STATIC",
        f"-D{macro}",
        "--no-standard-checks",
        "--slice-formula",
        "--function", func,
        "--cover", "location",
        "--show-test-suite",
        "--json-ui",
        "--unwind", str(unwind),
        f"{root_in}/cbmc/cover_seeds.c",
    ]
    if use_local:
        cmd = cbmc_args
    else:
        cmd = ["docker", "run", "--rm", "-v", f"{repo_root}:/work:ro", "-w", "/work", image, *cbmc_args]

    print(f"[cbmc] --cover location -D{macro} --function {func} ...", file=sys.stderr, flush=True)
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode not in (0, 10):
        print(proc.stderr, file=sys.stderr)
        raise RuntimeError(f"cbmc failed for {func} (rc={proc.returncode})")

    data = json.loads(proc.stdout)
    tests = []
    covered = total = 0
    for item in data:
        if "goalsCovered" in item:
            covered = item["goalsCovered"]
            total = item["totalGoals"]
        if "tests" in item:
            tests = item["tests"]
    print(f"[cbmc] {func}: {len(tests)} tests covering {covered}/{total} location goals", file=sys.stderr, flush=True)
    return tests


def parse_inputs(test: dict) -> dict[str, int]:
    out: dict[str, int] = {}
    for inp in test.get("inputs", []):
        name = inp.get("id")
        val = inp.get("value", {})
        if not name:
            continue
        if isinstance(val, dict) and "data" in val:
            raw = val["data"]
            try:
                out[name] = int(raw, 0) if isinstance(raw, str) else int(raw)
            except ValueError:
                pass
    return out


def format_csi_arg(val: int) -> str:
    if val == CSI_ARG_MISSING or val < 0:
        return ""
    return str(val)


def serialize_csi(inp: dict[str, int]) -> list[bytes]:
    leader_v = inp.get("leader", 0)
    intermed_v = inp.get("intermed", 0)
    cmd_v = inp.get("cmd", ord("H"))
    if not (0x40 <= cmd_v <= 0x7E):
        return []
    leader = chr(leader_v) if 0x20 <= leader_v <= 0x7E else ""
    intermed = chr(intermed_v) if 0x20 <= intermed_v <= 0x7E else ""
    cmd = chr(cmd_v)
    argcount = max(1, min(2, inp.get("argcount", 1)))
    parts = [format_csi_arg(inp.get(f"a{i}", CSI_ARG_MISSING)) for i in range(argcount)]
    arg_str = ";".join(parts)

    prefix = b""
    if inp.get("lrm", 0):
        prefix += b"\x1b[?69h"
    if inp.get("origin", 0):
        prefix += b"\x1b[?6h"

    seq = prefix + f"\x1b[{leader}{arg_str}{intermed}{cmd}".encode("latin1")
    return [seq, b"ab\r\ncd" + seq + b"ef"]


def serialize_pen(inp: dict[str, int]) -> list[bytes]:
    argcount = max(1, min(5, inp.get("argcount", 1)))
    out = ["\x1b["]
    for i in range(argcount):
        out.append(format_csi_arg(inp.get(f"a{i}", CSI_ARG_MISSING)))
        if i + 1 < argcount:
            out.append(":" if inp.get(f"m{i}", 0) else ";")
    out.append("mX")
    seq = "".join(out).encode("latin1")
    # Also follow SGR with DECRQSS SGR query to exercise vterm_state_getpen() too
    return [seq, seq + b"\x1bP$qm\x1b\\"]


def serialize_osc(inp: dict[str, int]) -> list[bytes]:
    cmd = inp.get("cmd", 0)
    length = max(0, min(8, inp.get("len", 0)))
    payload = bytes(inp.get(f"b{i}", ord("a")) & 0xFF for i in range(length))
    seq = f"\x1b]{cmd};".encode("latin1") + payload + b"\x07"
    if cmd == 8:
        # Emit valid OSC 8 (;url) hyperlink runs, wide glyph, URL replacement, and close
        url_payload = payload if b";" in payload and not payload.endswith(b";") else b";" + (payload or b"https://e.co")
        open1 = b"\x1b]8;" + url_payload + b"\x07"
        open2 = b"\x1b]8;id=2;https://b.co\x07"
        close = b"\x1b]8;;\x07"
        return [
            seq + b"link" + close,
            open1 + b"hi\xe4\xb8\xad" + open2 + b"next\r\n" + close,
        ]
    return [seq]


def serialize_screen_osc8(inp: dict[str, int]) -> list[bytes]:
    link_active = inp.get("link_active", 1)
    pre_scroll = inp.get("pre_scroll", 0)
    ul_mode = inp.get("ul_mode", 0)
    do_premove = inp.get("do_premove", 0)

    def glyph_bytes(kind: int, ch: bytes) -> bytes:
        if kind == 1:
            return "\u4e2d".encode("utf-8")  # wide CJK glyph (width 2)
        if kind == 2:
            return "\U0010eeee".encode("utf-8")  # Kitty Unicode placeholder
        return ch

    out = bytearray()
    if ul_mode == 0:
        out += b"\x1b[58:5:42m"
    else:
        out += b"\x1b[58:2:1:2:3m"
    if link_active:
        out += b"\x1b]8;id=cbmc;https://example.com\x07"
    if pre_scroll:
        out += b"\x1b[1S"

    r0 = max(0, min(2, inp.get("r0", 0))) + 1
    c0 = max(0, min(3, inp.get("c0", 0))) + 1
    r1 = max(0, min(2, inp.get("r1", 0))) + 1
    c1 = max(0, min(3, inp.get("c1", 0))) + 1

    out += f"\x1b[{r0};{c0}H".encode("ascii") + glyph_bytes(inp.get("k0", 0), b"A")
    out += f"\x1b[{r1};{c1}H".encode("ascii") + glyph_bytes(inp.get("k1", 0), b"B")

    if do_premove:
        # Scroll top line into scrollback while link run is active
        out += b"\x1b[24;1H\n\n"
    if link_active:
        out += b"\x1b]8;;\x07"
    return [bytes(out)]


def serialize_dcs(inp: dict[str, int]) -> list[bytes]:
    length = max(0, min(3, inp.get("len", 0)))
    payload = bytes(inp.get(f"b{i}", ord("m")) & 0xFF for i in range(length))
    return [b"\x1b[1;4:3;38;2;1;2;3m\x1bP$q" + payload + b"\x1b\\"]


def serialize_escape(inp: dict[str, int]) -> list[bytes]:
    length = max(1, min(2, inp.get("len", 1)))
    payload = bytes(inp.get(f"b{i}", ord("M")) & 0xFF for i in range(length))
    return [b"ab" + b"\x1b" + payload + b"cd"]


def serialize_parser(inp: dict[str, int]) -> list[bytes]:
    length = max(1, min(5, inp.get("len", 1)))
    payload = bytes(inp.get(f"b{i}", 0) & 0xFF for i in range(length))
    return [payload]


def fdp_escape(seq: bytes) -> bytes:
    """Escape bytes for FuzzedDataProvider::ConsumeRandomLengthString()."""
    return seq.replace(b"\\", b"\\\\") + b"\\x"


def write_seed(directory: Path, prefix: str, data: bytes) -> None:
    h = hashlib.sha1(data).hexdigest()[:16]
    (directory / f"{prefix}_{h}").write_bytes(data)


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate libFuzzer seeds from CBMC --cover branch")
    parser.add_argument("--out", required=True, help="Output directory (creates stream/, ops/, jni/)")
    parser.add_argument("--image", default=os.environ.get("CBMC_IMAGE", "ghcr.io/diffblue/cbmc:6.11.0"))
    parser.add_argument("--use-docker", default=os.environ.get("USE_DOCKER", "auto"))
    parser.add_argument("--only", default="", help="Optional comma-separated subset of TARGET_* macros to run")
    args = parser.parse_args()

    repo_root = Path(__file__).resolve().parent.parent
    out_root = Path(args.out)
    for sub in ("stream", "ops", "jni"):
        (out_root / sub).mkdir(parents=True, exist_ok=True)

    targets = [
        ("TARGET_CSI", "cover_state_csi", 5, serialize_csi),
        ("TARGET_PEN", "cover_pen_sgr", 6, serialize_pen),
        ("TARGET_OSC", "cover_state_osc", 6, serialize_osc),
        ("TARGET_DCS", "cover_state_dcs", 5, serialize_dcs),
        ("TARGET_ESCAPE", "cover_state_escape", 4, serialize_escape),
        ("TARGET_PARSER", "cover_parser_bytes", 5, serialize_parser),
        ("TARGET_SCREEN_OSC8", "cover_screen_osc8", 6, serialize_screen_osc8),
    ]
    if args.only:
        wanted = {t.strip() for t in args.only.split(",") if t.strip()}
        targets = [t for t in targets if t[0] in wanted]
        if not targets:
            raise SystemExit(f"No matching targets for --only={args.only}")

    wire_seqs: list[tuple[str, bytes, bool]] = []
    with ThreadPoolExecutor(max_workers=len(targets)) as pool:
        futures = {
            pool.submit(run_cbmc_cover, repo_root, args.image, args.use_docker, macro, func, unwind): (func, serializer)
            for macro, func, unwind, serializer in targets
        }
        for fut in as_completed(futures):
            func, serializer = futures[fut]
            tests = fut.result()
            for t in tests:
                inp = parse_inputs(t)
                utf8 = bool(inp.get("utf8", 1))
                for seq in serializer(inp):
                    wire_seqs.append((func, seq, utf8))

    # Deduplicate wire sequences before writing seeds
    seen = set()
    unique_seqs = []
    for func, seq, utf8 in wire_seqs:
        key = (seq, utf8)
        if key not in seen:
            seen.add(key)
            unique_seqs.append((func, seq, utf8))

    for func, seq, utf8 in unique_seqs:
        # 1. stream target: header byte 0x00 (24x80 UTF-8) or 0x08 (non-UTF-8), plus split-write variant
        cfg = 0x00 if utf8 else 0x08
        write_seed(out_root / "stream", func, bytes([cfg]) + seq)
        write_seed(out_root / "stream", f"{func}_split", bytes([cfg | 0x10]) + seq)

        # 2. ops target: FuzzedDataProvider tail [op=0, utf8, cols-1=79, rows-1=23]
        ops_seed = fdp_escape(seq) + bytes([0x00, 1 if utf8 else 0, 79, 23])
        write_seed(out_root / "ops", func, ops_seed)

        # 3. jni target: FuzzedDataProvider tail [badSlice=1 (false), op=0, cursorBlink=1, cursorShape=0]
        jni_seed = fdp_escape(seq) + bytes([0x01, 0x00, 0x01, 0x00])
        write_seed(out_root / "jni", func, jni_seed)

    print(
        f"[done] synthesized {len(unique_seqs)} unique wire sequences -> "
        f"{len(list((out_root / 'stream').iterdir()))} stream, "
        f"{len(list((out_root / 'ops').iterdir()))} ops, "
        f"{len(list((out_root / 'jni').iterdir()))} jni candidate seeds",
        file=sys.stderr,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
