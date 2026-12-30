# Native Fuzzing Suite

libFuzzer harnesses for the vendored `libvterm` library and the `Terminal.cpp` JNI bridge, built with Clang AddressSanitizer and UndefinedBehaviorSanitizer.

## Targets

- `fuzz_libvterm_stream`: Raw byte-stream fuzzer feeding terminal escape sequences directly into `vterm_input_write()` with altscreen, scrollback, selection callbacks, damage merging, and compact-row packing.
- `fuzz_libvterm_ops`: Stateful `FuzzedDataProvider` fuzzer interleaving writes, resizes (including 1-column/1-row transitions), damage-merge changes, resets, keyboard/mouse input, image placement, and screen queries.
- `fuzz_terminal_jni`: In-process fuzzer for `Terminal.cpp` using a lightweight `MockJNIEnv` (`mock_jni.h`) with exact-sized heap allocations so ASan detects JNI boundary bugs across all `TerminalNative` entrypoints and callbacks.

## Build

Requires Clang with libFuzzer support and a JDK (for `jni.h`):

```bash
cmake -S fuzz -B fuzz/build \
  -DCMAKE_C_COMPILER=/usr/bin/clang \
  -DCMAKE_CXX_COMPILER=/usr/bin/clang++
cmake --build fuzz/build -j
```

## Run

Pass a separate working directory first so newly evolved inputs are written there instead of modifying the checked-in seed corpus:

```bash
mkdir -p fuzz/build/work-stream fuzz/build/work-ops fuzz/build/work-jni
./fuzz/build/fuzz_libvterm_stream -dict=fuzz/vt.dict -max_total_time=60 fuzz/build/work-stream fuzz/corpus/stream
./fuzz/build/fuzz_libvterm_ops    -dict=fuzz/vt.dict -max_total_time=60 fuzz/build/work-ops    fuzz/corpus/ops
./fuzz/build/fuzz_terminal_jni    -dict=fuzz/vt.dict -max_total_time=60 fuzz/build/work-jni    fuzz/corpus/jni
```

To deterministically replay the checked-in seed corpus (no mutation):

```bash
./fuzz/build/fuzz_libvterm_stream fuzz/corpus/stream/*
./fuzz/build/fuzz_libvterm_ops    fuzz/corpus/ops/*
./fuzz/build/fuzz_terminal_jni    fuzz/corpus/jni/*
```

To reproduce a crash artifact:

```bash
./fuzz/build/fuzz_libvterm_stream crash-<hash>
```

## API Surface & Coverage Gate

`fuzz/check_api_surface.py` enforces that:
- `Terminal.cpp` only calls `vterm_*` symbols explicitly listed in `lib/src/main/cpp/vterm_api_allowlist.txt` (default-deny).
- Every exported `Java_org_connectbot_terminal_TerminalNative_*` entrypoint in `libjni_cb_term.so` is called by `fuzz/fuzz_terminal_jni.cc`.
- Unused upstream `libvterm` functions are stripped by `-Wl,--gc-sections`.
- 100% of `Terminal.cpp` functions and 100% of allowlisted `vterm_*` APIs are executed when replaying the checked-in fuzz corpora.
