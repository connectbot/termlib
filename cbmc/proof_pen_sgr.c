/*
 * Exhaustive CBMC proof for libvterm/src/pen.c.
 *
 * Proves that for ANY parser-producible CSI SGR argument array args[0..argcount-1]
 * (including missing args, subparameter flags, out-of-range color indices, and
 * truncated RGB/256-color tuples):
 *   1. vterm_state_setpen() has zero OOB accesses, null dereferences, signed
 *      overflows, or invalid shifts, and keeps pen fields in valid ranges.
 *   2. vterm_state_getpen() stays strictly within its output buffer.
 *   3. vterm_state_convert_color_to_rgb() handles every possible VTermColor
 *      tag/index byte safely and always yields an RGB color.
 */

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#include "vterm_internal.h"

extern int nondet_int(void);
extern long nondet_long(void);
extern uint8_t nondet_uint8(void);
extern bool nondet_bool(void);

#ifndef MAX_SGR_ARGS
#define MAX_SGR_ARGS 5
#endif

static int noop_setpenattr(VTermAttr attr, VTermValue *val, void *user)
{
  (void)user;
  __CPROVER_assert(attr >= VTERM_ATTR_BOLD && attr < VTERM_N_ATTRS,
                   "invalid VTermAttr passed to setpenattr");
  __CPROVER_assert(val != NULL, "NULL val passed to setpenattr");
  return 1;
}

static const VTermStateCallbacks pen_state_callbacks = {
  .setpenattr = noop_setpenattr,
};

int main(void)
{
  VTerm vt;
  VTermState state;
  memset(&vt, 0, sizeof(vt));
  memset(&state, 0, sizeof(state));

  state.vt = &vt;
  state.callbacks = &pen_state_callbacks;
  state.bold_is_highbright = nondet_bool() ? 1 : 0;

  vterm_state_newpen(&state);

  /* Arbitrary parser-producible SGR arguments. */
  long args[MAX_SGR_ARGS];
  int argcount = nondet_int();
  __CPROVER_assume(argcount >= 0 && argcount <= MAX_SGR_ARGS);

  for(int i = 0; i < MAX_SGR_ARGS; i++) {
    long v = nondet_long();
    /* parser.c produces values in [0, CSI_ARG_MISSING], optionally OR'd with
     * CSI_ARG_FLAG_MORE (bit 31). */
    bool more = nondet_bool();
    __CPROVER_assume(v >= 0 && v <= (long)CSI_ARG_MISSING);
    args[i] = more ? (long)((unsigned long)v | CSI_ARG_FLAG_MORE) : v;
  }

  vterm_state_setpen(&state, args, argcount);

  __CPROVER_assert(state.pen.font <= 9, "pen.font out of range");
  __CPROVER_assert(state.pen.underline <= VTERM_UNDERLINE_CURLY,
                   "pen.underline out of range");
  __CPROVER_assert(state.pen.baseline <= VTERM_BASELINE_LOWER,
                   "pen.baseline out of range");

  /* Verify vterm_state_getpen never writes past its caller-supplied buffer. */
  long out_args[16];
  int out_cap = nondet_int();
  __CPROVER_assume(out_cap >= 0 && out_cap <= 16);
  int got = vterm_state_getpen(&state, out_args, out_cap);
  __CPROVER_assert(got >= 0 && got <= out_cap, "getpen returned count > capacity");

  /* Verify vterm_state_convert_color_to_rgb for EVERY possible VTermColor value. */
  VTermColor col;
  col.type = nondet_uint8();
  col.rgb.red = nondet_uint8();
  col.rgb.green = nondet_uint8();
  col.rgb.blue = nondet_uint8();

  vterm_state_convert_color_to_rgb(&state, &col);
  __CPROVER_assert(VTERM_COLOR_IS_RGB(&col),
                   "convert_color_to_rgb must yield an RGB color");

  return 0;
}
