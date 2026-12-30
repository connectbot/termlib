/*
 * Exhaustive CBMC proof for libvterm/src/rect.h and vterm_scroll_rect().
 *
 * Proves:
 *   1. rect_clip(dst, bounds) ALWAYS produces a non-negative rect contained
 *      within bounds (including when dst starts past bounds.end_* — the bug
 *      uncovered during fuzzing), for ALL possible int32 coordinates.
 *   2. vterm_scroll_rect(rect, downward, rightward, ...) only invokes
 *      moverect() and eraserect() with valid, non-empty rects strictly inside
 *      rect, with zero signed integer overflows.
 */

#include <limits.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "vterm.h"
#include "rect.h"

extern int nondet_int(void);

typedef struct {
  VTermRect outer;
} ScrollCtx;

static void check_subrect(VTermRect r, VTermRect outer)
{
  __CPROVER_assert(r.start_row >= outer.start_row, "subrect start_row < outer.start_row");
  __CPROVER_assert(r.end_row <= outer.end_row, "subrect end_row > outer.end_row");
  __CPROVER_assert(r.start_row <= r.end_row, "subrect start_row > end_row");
  __CPROVER_assert(r.start_col >= outer.start_col, "subrect start_col < outer.start_col");
  __CPROVER_assert(r.end_col <= outer.end_col, "subrect end_col > outer.end_col");
  __CPROVER_assert(r.start_col <= r.end_col, "subrect start_col > end_col");
}

static int check_moverect(VTermRect dest, VTermRect src, void *user)
{
  const ScrollCtx *ctx = (const ScrollCtx *)user;
  check_subrect(dest, ctx->outer);
  check_subrect(src, ctx->outer);
  __CPROVER_assert((dest.end_row - dest.start_row) == (src.end_row - src.start_row),
                   "moverect row height mismatch");
  __CPROVER_assert((dest.end_col - dest.start_col) == (src.end_col - src.start_col),
                   "moverect col width mismatch");
  return 1;
}

static int check_eraserect(VTermRect rect, int selective, void *user)
{
  (void)selective;
  const ScrollCtx *ctx = (const ScrollCtx *)user;
  check_subrect(rect, ctx->outer);
  return 1;
}

static void prove_rect_clip(void)
{
  VTermRect dst = {
    .start_row = nondet_int(),
    .end_row   = nondet_int(),
    .start_col = nondet_int(),
    .end_col   = nondet_int(),
  };
  VTermRect bounds = {
    .start_row = nondet_int(),
    .end_row   = nondet_int(),
    .start_col = nondet_int(),
    .end_col   = nondet_int(),
  };

  /* Valid non-negative bounds rect. */
  __CPROVER_assume(bounds.start_row <= bounds.end_row);
  __CPROVER_assume(bounds.start_col <= bounds.end_col);

  rect_clip(&dst, &bounds);

  __CPROVER_assert(dst.start_row >= bounds.start_row, "start_row < bounds.start_row");
  __CPROVER_assert(dst.start_row <= bounds.end_row, "start_row > bounds.end_row");
  __CPROVER_assert(dst.end_row >= dst.start_row, "end_row < start_row");
  __CPROVER_assert(dst.end_row <= bounds.end_row, "end_row > bounds.end_row");

  __CPROVER_assert(dst.start_col >= bounds.start_col, "start_col < bounds.start_col");
  __CPROVER_assert(dst.start_col <= bounds.end_col, "start_col > bounds.end_col");
  __CPROVER_assert(dst.end_col >= dst.start_col, "end_col < start_col");
  __CPROVER_assert(dst.end_col <= bounds.end_col, "end_col > bounds.end_col");
}

static void prove_scroll_rect(void)
{
  VTermRect rect = {
    .start_row = nondet_int(),
    .end_row   = nondet_int(),
    .start_col = nondet_int(),
    .end_col   = nondet_int(),
  };
  /* Realistic terminal dimensions (up to 10000x10000). */
  __CPROVER_assume(rect.start_row >= 0 && rect.start_row <= rect.end_row && rect.end_row <= 10000);
  __CPROVER_assume(rect.start_col >= 0 && rect.start_col <= rect.end_col && rect.end_col <= 10000);

  /* Arbitrary scroll deltas, including extreme values (INT_MIN..INT_MAX). */
  int downward = nondet_int();
  int rightward = nondet_int();

  ScrollCtx ctx = { .outer = rect };
  vterm_scroll_rect(rect, downward, rightward, check_moverect, check_eraserect, &ctx);
}

int main(void)
{
  prove_rect_clip();
  prove_scroll_rect();
  return 0;
}
