# CBMC Formal Verification Suite

Bounded and inductive symbolic model-checking proofs for the vendored `libvterm` C library using [CBMC](https://github.com/diffblue/cbmc).

Unlike coverage-guided fuzzing, CBMC encodes all execution paths into a SAT formula and proves absence of out-of-bounds memory accesses, invalid pointer arithmetic, null dereferences, signed integer overflows, undefined shifts, and custom state invariants. For streaming parsers and state machines, the inductive proofs verify a base case plus a symbolic step from *any* invariant-satisfying state, covering streams of arbitrary (infinite) length.

## Proofs

- `proof_parser_inductive.c` (`parser`): Base case + inductive step for `vterm_input_write()` across all `VTermParserState` values, verifying memory safety, callback slice bounds, and preservation of `parser_invariant()`.
- `proof_parser_fastpaths.c` (`parser`): Exhaustive verification of `ascii_string_blocks()` (SWAR 8-byte printable-ASCII scanner) and `parse_short_sgr()`.
- `proof_utf8_encoding.c` (`utf8`): Inductive proof of streaming `decode_utf8()`, exhaustive `fill_utf8()` / `utf8_seqlen()` over all Unicode scalar values, and exhaustive `vterm_unicode_cluster_width()` across all 32-bit code points.
- `proof_pen_sgr.c` (`pen`): Exhaustive proof of `vterm_state_setpen()`, `vterm_state_getpen()`, and `vterm_state_convert_color_to_rgb()` across arbitrary parser-producible SGR arguments and all 8-bit color tags.
- `proof_rect_scroll.c` (`rect`): Exhaustive proof of `rect_clip()` for all `int32` rectangles and `vterm_scroll_rect()` for arbitrary scroll deltas.
- `proof_state_csi_step.c` (`state_control`, `state_place_image`, `state_csi`): Modular 1-step proofs of `state.c` (`on_control`, `vterm_state_place_image`, and `on_csi` across all leaders, intermediates, command bytes, and argument ranges) from arbitrary valid terminal geometry, cursor position, scroll margins, double-width lines, and modes.

## Run

Requires either local `cbmc` or Docker (defaults to `ghcr.io/diffblue/cbmc:6.11.0`):

```bash
# Run all proofs
./cbmc/run.sh

# Run a single proof target
./cbmc/run.sh rect
./cbmc/run.sh utf8
./cbmc/run.sh pen
./cbmc/run.sh parser
./cbmc/run.sh state_control
./cbmc/run.sh state_image
./cbmc/run.sh state_csi
```

Override the container image or force local `cbmc` with environment variables:

```bash
CBMC_IMAGE=ghcr.io/diffblue/cbmc:6.11.0 ./cbmc/run.sh all
USE_DOCKER=0 ./cbmc/run.sh rect
```

## Generating fuzz corpora with CBMC

CBMC's SAT-based test-suite generator (`--cover location --show-test-suite --json-ui`) can synthesize wire-format terminal inputs for hard-to-reach branches (such as `DECRQM`, `XTVERSION`, `OSC 52`/`OSC 8`, and `DECRQSS`) and feed them into `termlib/fuzz/corpus/`:

```bash
./cbmc/generate_fuzz_seeds.py --out /tmp/cbmc-seeds
./fuzz/build/fuzz_libvterm_stream -set_cover_merge=1 -use_counters=0 fuzz/corpus/stream /tmp/cbmc-seeds/stream
./fuzz/build/fuzz_libvterm_ops    -set_cover_merge=1 -use_counters=0 fuzz/corpus/ops    /tmp/cbmc-seeds/ops
./fuzz/build/fuzz_terminal_jni    -set_cover_merge=1 -use_counters=0 fuzz/corpus/jni    /tmp/cbmc-seeds/jni
```
