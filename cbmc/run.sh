#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
LIBVTERM="$REPO_ROOT/lib/src/main/cpp/libvterm"

CBMC_IMAGE="${CBMC_IMAGE:-ghcr.io/diffblue/cbmc:6.11.0}"
USE_DOCKER="${USE_DOCKER:-auto}"

run_cbmc() {
  if [[ "$USE_DOCKER" == "0" ]] || { [[ "$USE_DOCKER" == "auto" ]] && command -v cbmc >/dev/null 2>&1; }; then
    cbmc "$@"
  else
    docker run --rm -v "$REPO_ROOT:/work:ro" -w /work "$CBMC_IMAGE" cbmc "$@"
  fi
}

# Map paths to container-relative /work paths when running in Docker
if [[ "$USE_DOCKER" == "0" ]] || { [[ "$USE_DOCKER" == "auto" ]] && command -v cbmc >/dev/null 2>&1; }; then
  P="$REPO_ROOT"
else
  P="/work"
fi

COMMON_FLAGS=(
  -I "$P/lib/src/main/cpp/libvterm/include"
  -I "$P/lib/src/main/cpp/libvterm/src"
  -DVTERM_STATIC
  --slice-formula
  --bounds-check
  --pointer-check
  --pointer-overflow-check
  --pointer-primitive-check
  --div-by-zero-check
  --signed-overflow-check
  --undefined-shift-check
  --unwinding-assertions
  --object-bits 10
)

run_proof() {
  local name="$1"
  shift
  echo "============================================================"
  echo "CBMC proof: $name"
  echo "============================================================"
  run_cbmc "${COMMON_FLAGS[@]}" "$@"
}

TARGET="${1:-all}"
MATCHED=0

if [[ "$TARGET" == "all" || "$TARGET" == "rect" ]]; then
  MATCHED=1
  run_proof "rect_scroll" \
    --unwind 6 \
    "$P/cbmc/proof_rect_scroll.c" \
    "$P/lib/src/main/cpp/libvterm/src/vterm.c"
fi

if [[ "$TARGET" == "all" || "$TARGET" == "utf8" ]]; then
  MATCHED=1
  run_proof "utf8_encoding" \
    --unwind 12 \
    "$P/cbmc/proof_utf8_encoding.c" \
    "$P/lib/src/main/cpp/libvterm/src/unicode.c"
fi

if [[ "$TARGET" == "all" || "$TARGET" == "pen" ]]; then
  MATCHED=1
  run_proof "pen_sgr" \
    --unwind 7 \
    --unwindset vterm_state_newpen.0:17 \
    "$P/cbmc/proof_pen_sgr.c" \
    "$P/lib/src/main/cpp/libvterm/src/pen.c"
fi

if [[ "$TARGET" == "all" || "$TARGET" == "parser" ]]; then
  MATCHED=1
  run_proof "parser_inductive" \
    --unwind 3 \
    "$P/cbmc/proof_parser_inductive.c"
  run_proof "parser_fastpaths" \
    --unwind 17 \
    "$P/cbmc/proof_parser_fastpaths.c"
fi

if [[ "$TARGET" == "all" || "$TARGET" == "state" || "$TARGET" == "state_control" ]]; then
  MATCHED=1
  run_proof "state_control" \
    -DFORCE_OP=1 \
    --unwind 5 \
    "$P/cbmc/proof_state_csi_step.c"
fi

if [[ "$TARGET" == "all" || "$TARGET" == "state" || "$TARGET" == "state_image" ]]; then
  MATCHED=1
  run_proof "state_place_image" \
    -DFORCE_OP=2 \
    --unwind 6 \
    "$P/cbmc/proof_state_csi_step.c"
fi

if [[ "$TARGET" == "all" || "$TARGET" == "state" || "$TARGET" == "state_csi" ]]; then
  MATCHED=1
  run_proof "state_csi" \
    -DFORCE_OP=0 \
    --unwind 5 \
    "$P/cbmc/proof_state_csi_step.c"
fi

if [[ "$MATCHED" -eq 0 ]]; then
  echo "Usage: $0 [all|rect|utf8|pen|parser|state]" >&2
  exit 2
fi
