#!/usr/bin/env python3
"""
Enforce the native libvterm / JNI API attack surface and fuzz coverage gates.

Checks:
  1. Default-deny libvterm API allowlist: every undefined `vterm_*` symbol
     referenced by `Terminal.cpp.o` must appear in `vterm_api_allowlist.txt`
     (and no stale symbols remain in the allowlist).
  2. JNI entrypoint parity: every exported `Java_org_connectbot_terminal_TerminalNative_*`
     symbol in `libjni_cb_term.so` must be called by `fuzz/fuzz_terminal_jni.cc`.
  3. Section GC verification: unused upstream `libvterm` functions (e.g.
     `vterm_output_read`, `vterm_state_send_selection`, `vterm_new_with_allocator`)
     must be garbage-collected out of `libjni_cb_term.so`.
  4. Fuzz corpus coverage gate (when `--cov-json` is provided): 100% of functions
     in `Terminal.cpp` and 100% of allowlisted `vterm_*` symbols must have
     non-zero execution count when replaying the checked-in fuzz corpora.
"""

import argparse
import json
import re
import shutil
import subprocess
import sys
from pathlib import Path

FORBIDDEN_GC_SYMBOLS = {
    "vterm_output_read",
    "vterm_output_get_buffer_size",
    "vterm_output_get_buffer_current",
    "vterm_output_get_buffer_remaining",
    "vterm_state_send_selection",
    "vterm_state_focus_in",
    "vterm_state_focus_out",
    "vterm_new_with_allocator",
    "vterm_copy_cells",
    "vterm_check_version",
}


def find_nm() -> str:
    for candidate in ("llvm-nm", "nm"):
        path = shutil.which(candidate)
        if path:
            return path
    raise RuntimeError("Neither llvm-nm nor nm found on PATH")


def run_nm(nm: str, args: list[str]) -> list[str]:
    proc = subprocess.run([nm, *args], capture_output=True, text=True, check=True)
    return proc.stdout.splitlines()


def load_allowlist(path: Path) -> set[str]:
    symbols: set[str] = set()
    for line in path.read_text().splitlines():
        line = line.split("#", 1)[0].strip()
        if line:
            symbols.add(line)
    return symbols


def check_vterm_allowlist(nm: str, terminal_obj: Path, allowlist_path: Path) -> list[str]:
    errors: list[str] = []
    allowlist = load_allowlist(allowlist_path)
    referenced: set[str] = set()
    for line in run_nm(nm, ["-u", str(terminal_obj)]):
        parts = line.split()
        if len(parts) >= 2 and parts[0] == "U" and parts[1].startswith("vterm_"):
            referenced.add(parts[1])

    unexpected = sorted(referenced - allowlist)
    stale = sorted(allowlist - referenced)

    if unexpected:
        errors.append(
            "Terminal.cpp references unallowlisted libvterm API(s): "
            + ", ".join(unexpected)
            + f"\n  Add fuzzing/CBMC coverage and update {allowlist_path}"
        )
    if stale:
        errors.append(
            f"Stale symbol(s) in {allowlist_path} no longer referenced by Terminal.cpp: "
            + ", ".join(stale)
        )
    print(f"[ok] vterm allowlist: {len(referenced)}/{len(allowlist)} symbols verified" if not errors else
          f"[FAIL] vterm allowlist check failed ({len(unexpected)} unexpected, {len(stale)} stale)")
    return errors


def check_jni_parity_and_gc(nm: str, jni_so: Path, jni_fuzzer_cc: Path) -> list[str]:
    errors: list[str] = []

    exported_jni: set[str] = set()
    for line in run_nm(nm, ["-D", "--defined-only", str(jni_so)]):
        parts = line.split()
        if parts and parts[-1].startswith("Java_org_connectbot_terminal_TerminalNative_"):
            exported_jni.add(parts[-1])

    if not exported_jni:
        errors.append(f"No Java_org_connectbot_terminal_TerminalNative_* exports found in {jni_so}")
    else:
        fuzzer_src = jni_fuzzer_cc.read_text()
        # Strip extern "C" declarations by looking for actual call sites `Java_...(` inside function bodies.
        # Count occurrences of `sym(`: 1 means declared only, >= 2 means declared and called.
        missing_calls = []
        for sym in sorted(exported_jni):
            calls = len(re.findall(rf"\b{re.escape(sym)}\s*\(", fuzzer_src))
            if calls < 2:
                missing_calls.append(sym)
        if missing_calls:
            errors.append(
                f"Exported JNI entrypoint(s) not called in {jni_fuzzer_cc}: "
                + ", ".join(missing_calls)
            )
        else:
            print(f"[ok] JNI entrypoint parity: all {len(exported_jni)} exported methods are fuzzed")

    # Verify -Wl,--gc-sections actually stripped unused upstream libvterm functions.
    defined_all: set[str] = set()
    for line in run_nm(nm, ["--defined-only", str(jni_so)]):
        parts = line.split()
        if parts:
            defined_all.add(parts[-1])

    leaked_unused = sorted(FORBIDDEN_GC_SYMBOLS & defined_all)
    if leaked_unused:
        errors.append(
            f"Unused libvterm function(s) were not stripped by --gc-sections in {jni_so}: "
            + ", ".join(leaked_unused)
        )
    else:
        print(f"[ok] section GC: {len(FORBIDDEN_GC_SYMBOLS)} unused upstream libvterm symbols stripped")

    return errors


def check_coverage(cov_json_path: Path, allowlist_path: Path) -> list[str]:
    errors: list[str] = []
    allowlist = load_allowlist(allowlist_path)
    data = json.loads(cov_json_path.read_text())

    # Aggregate max execution count per function across all coverage objects.
    terminal_fn_counts: dict[str, int] = {}
    vterm_fn_counts: dict[str, int] = {}

    for entry in data.get("data", []):
        for fn in entry.get("functions", []):
            name = fn.get("name", "")
            count = int(fn.get("count", 0))
            filenames = fn.get("filenames", [])

            if any(f.endswith("/Terminal.cpp") or f == "Terminal.cpp" for f in filenames):
                terminal_fn_counts[name] = max(terminal_fn_counts.get(name, 0), count)

            # Match plain C names and file-scoped `file.c:func` names.
            short = name.split(":")[-1]
            if short in allowlist:
                vterm_fn_counts[short] = max(vterm_fn_counts.get(short, 0), count)

    if not terminal_fn_counts:
        errors.append(f"No Terminal.cpp functions found in {cov_json_path}")
    else:
        uncovered_term = sorted(name for name, c in terminal_fn_counts.items() if c == 0)
        if uncovered_term:
            errors.append(
                f"Uncovered Terminal.cpp function(s) in fuzz corpus ({len(uncovered_term)}/{len(terminal_fn_counts)}): "
                + ", ".join(uncovered_term)
            )
        else:
            print(f"[ok] Terminal.cpp fuzz coverage: {len(terminal_fn_counts)}/{len(terminal_fn_counts)} functions executed (100%)")

    uncovered_vterm = sorted(sym for sym in allowlist if vterm_fn_counts.get(sym, 0) == 0)
    if uncovered_vterm:
        errors.append(
            f"Allowlisted libvterm API(s) with 0 fuzz corpus executions ({len(uncovered_vterm)}/{len(allowlist)}): "
            + ", ".join(uncovered_vterm)
        )
    else:
        print(f"[ok] allowlisted libvterm fuzz coverage: {len(allowlist)}/{len(allowlist)} APIs executed (100%)")

    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify libvterm/JNI API allowlist, section GC, and fuzz coverage")
    parser.add_argument("--terminal-obj", type=Path, required=True, help="Path to compiled Terminal.cpp.o")
    parser.add_argument("--jni-so", type=Path, required=True, help="Path to linked libjni_cb_term.so")
    parser.add_argument("--allowlist", type=Path, required=True, help="Path to vterm_api_allowlist.txt")
    parser.add_argument("--jni-fuzzer", type=Path, required=True, help="Path to fuzz/fuzz_terminal_jni.cc")
    parser.add_argument("--cov-json", type=Path, help="Optional path to `llvm-cov export` JSON")
    args = parser.parse_args()

    nm = find_nm()
    errors: list[str] = []
    errors.extend(check_vterm_allowlist(nm, args.terminal_obj, args.allowlist))
    errors.extend(check_jni_parity_and_gc(nm, args.jni_so, args.jni_fuzzer))
    if args.cov_json:
        errors.extend(check_coverage(args.cov_json, args.allowlist))

    if errors:
        print("\nAPI surface / fuzz coverage gate FAILED:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print("\nAll native API surface & fuzz coverage gates PASSED.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
