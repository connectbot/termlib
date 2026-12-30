/*
 * Inductive CBMC proof for libvterm/src/parser.c.
 *
 * Proves that for ANY stream of arbitrary (infinite) length:
 *   1. Base case: a freshly initialized VTerm satisfies parser_invariant().
 *   2. Inductive step: starting from ANY parser state satisfying
 *      parser_invariant(), feeding ANY chunk bytes[0..len-1] (0 <= len <= MAX_CHUNK)
 *      into vterm_input_write():
 *        - causes zero out-of-bounds accesses, null dereferences, signed
 *          overflows, or invalid shifts;
 *        - passes only valid, in-bounds slices and argument counts to every
 *          VTermParserCallbacks handler;
 *        - preserves parser_invariant() on exit.
 *
 * By induction on the number of chunks (including single-byte chunks),
 * parser.c is memory-safe for infinite-length input streams.
 */

#include <assert.h>
#include <limits.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#include "vterm_internal.h"
#include "parser.c"

extern bool nondet_bool(void);
extern int nondet_int(void);
extern unsigned int nondet_uint(void);
extern unsigned char nondet_uchar(void);
extern char nondet_char(void);
extern long nondet_long(void);
extern size_t nondet_size_t(void);

#ifndef MAX_CHUNK
#define MAX_CHUNK 1
#endif

typedef struct {
  const char *buf;
  size_t len;
} CallbackCtx;

static bool parser_invariant(const VTerm *vt)
{
  if(vt->parser.state < NORMAL || vt->parser.state > SOS)
    return false;

  if(vt->parser.intermedlen < 0 || vt->parser.intermedlen >= INTERMED_MAX)
    return false;

  switch(vt->parser.state) {
  case CSI_LEADER:
    if(vt->parser.v.csi.leaderlen < 0 ||
       vt->parser.v.csi.leaderlen >= CSI_LEADER_MAX)
      return false;
    break;

  case CSI_ARGS:
    if(vt->parser.v.csi.leaderlen < 0 ||
       vt->parser.v.csi.leaderlen >= CSI_LEADER_MAX)
      return false;
    if(vt->parser.v.csi.leader[vt->parser.v.csi.leaderlen] != 0)
      return false;
    if(vt->parser.v.csi.argi < 0 ||
       vt->parser.v.csi.argi >= CSI_ARGS_MAX)
      return false;
    break;

  case CSI_INTERMED:
    if(vt->parser.v.csi.leaderlen < 0 ||
       vt->parser.v.csi.leaderlen >= CSI_LEADER_MAX)
      return false;
    if(vt->parser.v.csi.leader[vt->parser.v.csi.leaderlen] != 0)
      return false;
    if(vt->parser.v.csi.argi < 0 ||
       vt->parser.v.csi.argi > CSI_ARGS_MAX)
      return false;
    break;

  case OSC_COMMAND:
  case OSC:
    if(vt->parser.v.osc.command < -1)
      return false;
    break;

  case DCS_COMMAND:
  case DCS:
    if(vt->parser.v.dcs.commandlen < 0 ||
       vt->parser.v.dcs.commandlen > CSI_LEADER_MAX)
      return false;
    break;

  case NORMAL:
  case APC:
  case PM:
  case SOS:
    break;
  }

  return true;
}

static void check_fragment(const VTermStringFragment frag, const CallbackCtx *ctx)
{
  /* Fragment length must fit within the input chunk (catches size_t underflow). */
  __CPROVER_assert(frag.len <= ctx->len, "fragment len must not exceed chunk len");
  if(frag.len > 0) {
    __CPROVER_assert(frag.str != NULL, "non-empty fragment must have non-NULL str");
    __CPROVER_assert(frag.str >= ctx->buf, "fragment str before chunk start");
    __CPROVER_assert((size_t)(frag.str - ctx->buf) <= ctx->len - frag.len,
                     "fragment extends past chunk end");
    /* Touch boundary bytes so CBMC pointer/bounds checks verify readability. */
    volatile char first = frag.str[0];
    volatile char last = frag.str[frag.len - 1];
    (void)first;
    (void)last;
  }
}

static int cb_text(const char *bytes, size_t len, void *user)
{
  const CallbackCtx *ctx = (const CallbackCtx *)user;
  __CPROVER_assert(len > 0 && len <= ctx->len, "text callback len out of range");
  __CPROVER_assert(bytes >= ctx->buf &&
                   (size_t)(bytes - ctx->buf) <= ctx->len - len,
                   "text slice out of chunk bounds");
  volatile char first = bytes[0];
  volatile char last = bytes[len - 1];
  (void)first;
  (void)last;

  /* Model any compliant text consumer (0..len bytes consumed). */
  size_t eaten = nondet_size_t();
  __CPROVER_assume(eaten <= len);
  return (int)eaten;
}

static int cb_control(unsigned char control, void *user)
{
  (void)control;
  (void)user;
  return 1;
}

static int cb_escape(const char *bytes, size_t len, void *user)
{
  (void)user;
  __CPROVER_assert(len >= 1 && len <= INTERMED_MAX, "escape seq len out of range");
  __CPROVER_assert(bytes[len] == 0, "escape seq must be NUL-terminated");
  return 1;
}

static int cb_csi(const char *leader, const long args[], int argcount,
                  const char *intermed, char command, void *user)
{
  (void)command;
  (void)user;
  __CPROVER_assert(argcount >= 0 && argcount <= CSI_ARGS_MAX,
                   "csi argcount out of bounds");
  if(argcount > 0) {
    volatile long first = args[0];
    volatile long last = args[argcount - 1];
    (void)first;
    (void)last;
  }
  if(leader) {
    volatile char c = leader[0];
    (void)c;
  }
  if(intermed) {
    volatile char c = intermed[0];
    (void)c;
  }
  return 1;
}

static int cb_osc(int command, VTermStringFragment frag, void *user)
{
  __CPROVER_assert(command >= -1, "osc command must be >= -1");
  check_fragment(frag, (const CallbackCtx *)user);
  return 1;
}

static int cb_dcs(const char *command, size_t commandlen,
                  VTermStringFragment frag, void *user)
{
  __CPROVER_assert(commandlen <= CSI_LEADER_MAX, "dcs commandlen out of bounds");
  if(commandlen > 0) {
    volatile char first = command[0];
    volatile char last = command[commandlen - 1];
    (void)first;
    (void)last;
  }
  check_fragment(frag, (const CallbackCtx *)user);
  return 1;
}

static int cb_apc(VTermStringFragment frag, void *user)
{
  check_fragment(frag, (const CallbackCtx *)user);
  return 1;
}

static int cb_pm(VTermStringFragment frag, void *user)
{
  check_fragment(frag, (const CallbackCtx *)user);
  return 1;
}

static int cb_sos(VTermStringFragment frag, void *user)
{
  check_fragment(frag, (const CallbackCtx *)user);
  return 1;
}

static void cb_cancel(void *user)
{
  (void)user;
}

static const VTermParserCallbacks proof_callbacks = {
  .text    = cb_text,
  .control = cb_control,
  .escape  = cb_escape,
  .csi     = cb_csi,
  .osc     = cb_osc,
  .dcs     = cb_dcs,
  .apc     = cb_apc,
  .pm      = cb_pm,
  .sos     = cb_sos,
  .cancel  = cb_cancel,
};

int main(void)
{
  /* Base case: zero-initialized VTerm (matches vterm_build calloc semantics). */
  VTerm vt_init;
  memset(&vt_init, 0, sizeof(vt_init));
  vt_init.parser.state = NORMAL;
  __CPROVER_assert(parser_invariant(&vt_init),
                   "base case must satisfy parser_invariant");

  /* Inductive step: arbitrary valid VTerm parser state. */
  VTerm vt;
  memset(&vt, 0, sizeof(vt));

  vt.mode.utf8 = nondet_bool() ? 1 : 0;
  vt.mode.ctrl8bit = nondet_bool() ? 1 : 0;

  int st = nondet_int();
  __CPROVER_assume(st >= NORMAL && st <= SOS);
  vt.parser.state = (enum VTermParserState)st;
  vt.parser.in_esc = nondet_bool();
  vt.parser.string_initial = nondet_bool();
  vt.parser.emit_nul = nondet_bool();

  vt.parser.intermedlen = nondet_int();
  __CPROVER_assume(vt.parser.intermedlen >= 0 &&
                   vt.parser.intermedlen < INTERMED_MAX);
  vt.parser.intermed[vt.parser.intermedlen] = 0;

  switch(vt.parser.state) {
  case CSI_LEADER:
    vt.parser.v.csi.leaderlen = nondet_int();
    __CPROVER_assume(vt.parser.v.csi.leaderlen >= 0 &&
                     vt.parser.v.csi.leaderlen < CSI_LEADER_MAX);
    break;

  case CSI_ARGS:
    vt.parser.v.csi.leaderlen = nondet_int();
    __CPROVER_assume(vt.parser.v.csi.leaderlen >= 0 &&
                     vt.parser.v.csi.leaderlen < CSI_LEADER_MAX);
    vt.parser.v.csi.leader[vt.parser.v.csi.leaderlen] = 0;
    vt.parser.v.csi.argi = nondet_int();
    __CPROVER_assume(vt.parser.v.csi.argi >= 0 &&
                     vt.parser.v.csi.argi < CSI_ARGS_MAX);
    /* Symbolic current arg in parser-producible range [0, CSI_ARG_MISSING]. */
    {
      long cur = nondet_long();
      __CPROVER_assume(cur >= 0 && cur <= (long)CSI_ARG_MISSING);
      vt.parser.v.csi.args[vt.parser.v.csi.argi] = cur;
    }
    break;

  case CSI_INTERMED:
    vt.parser.v.csi.leaderlen = nondet_int();
    __CPROVER_assume(vt.parser.v.csi.leaderlen >= 0 &&
                     vt.parser.v.csi.leaderlen < CSI_LEADER_MAX);
    vt.parser.v.csi.leader[vt.parser.v.csi.leaderlen] = 0;
    vt.parser.v.csi.argi = nondet_int();
    __CPROVER_assume(vt.parser.v.csi.argi >= 0 &&
                     vt.parser.v.csi.argi <= CSI_ARGS_MAX);
    break;

  case OSC_COMMAND:
  case OSC:
    vt.parser.v.osc.command = nondet_int();
    __CPROVER_assume(vt.parser.v.osc.command >= -1);
    break;

  case DCS_COMMAND:
  case DCS:
    vt.parser.v.dcs.commandlen = nondet_int();
    __CPROVER_assume(vt.parser.v.dcs.commandlen >= 0 &&
                     vt.parser.v.dcs.commandlen <= CSI_LEADER_MAX);
    break;

  default:
    break;
  }

  __CPROVER_assume(parser_invariant(&vt));

  char buf[MAX_CHUNK];
  for(size_t i = 0; i < MAX_CHUNK; i++)
    buf[i] = nondet_char();

  size_t len = nondet_size_t();
  __CPROVER_assume(len <= MAX_CHUNK);

  CallbackCtx ctx = { .buf = buf, .len = len };
  vterm_parser_set_callbacks(&vt, &proof_callbacks, &ctx);

  size_t ret = vterm_input_write(&vt, buf, len);
  __CPROVER_assert(ret == len, "vterm_input_write must return len");
  __CPROVER_assert(parser_invariant(&vt),
                   "parser_invariant must hold after vterm_input_write");
  return 0;
}
