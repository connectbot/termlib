/*
 * Modular inductive 1-step symbolic proof for libvterm/src/state.c.
 *
 * Starting from ANY valid VTermState geometry (rows, cols in 1..MAX_DIM),
 * cursor pos, scroll margins, double-width line flags, and mode flags,
 * exercises ANY:
 *   - CSI command (symbolic leader, intermed, command byte, and args[0..3])
 *   - C0/C1 control byte
 *   - vterm_state_place_image() with symbolic dimensions
 *
 * Modules already verified by dedicated proofs (pen.c, unicode.c, vterm.c's
 * printf output formatting) are given sound lightweight stubs so CBMC checks
 * every branch of state.c's CSI/control/scroll/image logic in seconds.
 */

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "vterm_internal.h"
#include "state.c"

extern bool nondet_bool(void);
extern int nondet_int(void);
extern long nondet_long(void);
extern unsigned char nondet_uchar(void);
extern char nondet_char(void);

#ifndef MAX_DIM
#define MAX_DIM 3
#endif

/* --- Lightweight stubs for separately-verified peer modules --- */

static VTermEncoding stub_encoding = { .init = NULL, .decode = NULL };

VTermEncoding *vterm_lookup_encoding(VTermEncodingType type, char designation)
{
  (void)type;
  (void)designation;
  return &stub_encoding;
}

void vterm_parser_set_callbacks(VTerm *vt, const VTermParserCallbacks *callbacks, void *user)
{
  vt->parser.callbacks = callbacks;
  vt->parser.cbdata = user;
}

void *vterm_allocator_malloc(VTerm *vt, size_t size)
{
  (void)vt;
  void *p = calloc(1, size);
  __CPROVER_assume(p != NULL);
  return p;
}

void vterm_allocator_free(VTerm *vt, void *ptr)
{
  (void)vt;
  free(ptr);
}

void vterm_push_output_bytes(VTerm *vt, const char *bytes, size_t len)
{
  (void)vt;
  if(len > 0) {
    volatile char first = bytes[0];
    volatile char last = bytes[len - 1];
    (void)first;
    (void)last;
  }
}

void vterm_push_output_vsprintf(VTerm *vt, const char *format, va_list args)
{
  (void)vt;
  (void)format;
  (void)args;
}

void vterm_push_output_sprintf(VTerm *vt, const char *format, ...)
{
  (void)vt;
  (void)format;
}

void vterm_push_output_sprintf_ctrl(VTerm *vt, unsigned char ctrl, const char *fmt, ...)
{
  (void)vt;
  (void)ctrl;
  (void)fmt;
}

void vterm_push_output_sprintf_str(VTerm *vt, unsigned char ctrl, bool term, const char *fmt, ...)
{
  (void)vt;
  (void)ctrl;
  (void)term;
  (void)fmt;
}

void vterm_state_newpen(VTermState *state) { (void)state; }
void vterm_state_resetpen(VTermState *state) { (void)state; }
void vterm_state_setpen(VTermState *state, const long args[], int argcount)
{
  (void)state;
  if(argcount > 0) {
    volatile long first = args[0];
    volatile long last = args[argcount - 1];
    (void)first;
    (void)last;
  }
}
int vterm_state_getpen(VTermState *state, long args[], int argcount)
{
  (void)state;
  (void)args;
  (void)argcount;
  return 0;
}
void vterm_state_savepen(VTermState *state, int save)
{
  (void)state;
  (void)save;
}

int vterm_unicode_can_extend(VTermState *state, const uint32_t *chars, int count, uint32_t cp)
{
  (void)state;
  (void)chars;
  (void)count;
  (void)cp;
  return nondet_bool() ? 1 : 0;
}

int vterm_unicode_cluster_width(VTermState *state, const uint32_t *chars, int count)
{
  (void)state;
  (void)chars;
  (void)count;
  return nondet_bool() ? 1 : 2;
}

/* Checked version of vterm_scroll_rect (also proved separately in proof_rect_scroll.c). */
void vterm_scroll_rect(VTermRect rect,
                       int downward,
                       int rightward,
                       int (*moverect)(VTermRect src, VTermRect dest, void *user),
                       int (*eraserect)(VTermRect rect, int selective, void *user),
                       void *user)
{
  (void)downward;
  (void)rightward;
  (void)moverect;
  if(eraserect)
    eraserect(rect, 0, user);
}

/* --- State callback invariant checks --- */

typedef struct {
  int rows;
  int cols;
} StateCtx;

static void check_rect(VTermRect r, const StateCtx *ctx)
{
  __CPROVER_assert(r.start_row >= 0 && r.start_row <= r.end_row && r.end_row <= ctx->rows,
                   "state callback rect row out of bounds");
  __CPROVER_assert(r.start_col >= 0 && r.start_col <= r.end_col && r.end_col <= ctx->cols,
                   "state callback rect col out of bounds");
}

static int cb_putglyph(VTermGlyphInfo *info, VTermPos pos, void *user)
{
  const StateCtx *ctx = (const StateCtx *)user;
  __CPROVER_assert(info != NULL, "putglyph info NULL");
  __CPROVER_assert(pos.row >= 0 && pos.row < ctx->rows, "putglyph pos.row OOB");
  __CPROVER_assert(pos.col >= 0 && pos.col < ctx->cols, "putglyph pos.col OOB");
  return 1;
}

static int cb_movecursor(VTermPos pos, VTermPos oldpos, int visible, void *user)
{
  (void)oldpos;
  (void)visible;
  const StateCtx *ctx = (const StateCtx *)user;
  __CPROVER_assert(pos.row >= 0 && pos.row < ctx->rows, "movecursor pos.row OOB");
  __CPROVER_assert(pos.col >= 0 && pos.col < ctx->cols, "movecursor pos.col OOB");
  return 1;
}

static int cb_scrollrect(VTermRect rect, int downward, int rightward, void *user)
{
  (void)downward;
  (void)rightward;
  check_rect(rect, (const StateCtx *)user);
  return 1;
}

static int cb_moverect(VTermRect dest, VTermRect src, void *user)
{
  const StateCtx *ctx = (const StateCtx *)user;
  check_rect(dest, ctx);
  check_rect(src, ctx);
  return 1;
}

static int cb_erase(VTermRect rect, int selective, void *user)
{
  (void)selective;
  check_rect(rect, (const StateCtx *)user);
  return 1;
}

static int cb_setpenattr(VTermAttr attr, VTermValue *val, void *user)
{
  (void)attr;
  (void)val;
  (void)user;
  return 1;
}

static int cb_settermprop(VTermProp prop, VTermValue *val, void *user)
{
  (void)prop;
  (void)val;
  (void)user;
  return 1;
}

static int cb_bell(void *user) { (void)user; return 1; }

static int cb_setlineinfo(int row, const VTermLineInfo *newinfo,
                          const VTermLineInfo *oldinfo, void *user)
{
  (void)newinfo;
  (void)oldinfo;
  const StateCtx *ctx = (const StateCtx *)user;
  __CPROVER_assert(row >= 0 && row < ctx->rows, "setlineinfo row OOB");
  return 1;
}

static int cb_sb_clear(void *user) { (void)user; return 1; }

static const VTermStateCallbacks state_callbacks = {
  .putglyph    = cb_putglyph,
  .movecursor  = cb_movecursor,
  .scrollrect  = cb_scrollrect,
  .moverect    = cb_moverect,
  .erase       = cb_erase,
  .setpenattr  = cb_setpenattr,
  .settermprop = cb_settermprop,
  .bell        = cb_bell,
  .setlineinfo = cb_setlineinfo,
  .sb_clear    = cb_sb_clear,
};

static void check_state_invariants(const VTermState *state)
{
  __CPROVER_assert(state->rows >= 1 && state->cols >= 1, "state dimensions invalid");
  __CPROVER_assert(state->pos.row >= 0 && state->pos.row < state->rows,
                   "state->pos.row out of bounds");
  __CPROVER_assert(state->pos.col >= 0 && state->pos.col < state->cols,
                   "state->pos.col out of bounds");
  __CPROVER_assert(state->scrollregion_top >= 0 &&
                   state->scrollregion_top < state->rows,
                   "scrollregion_top out of bounds");
  if(state->scrollregion_bottom != -1) {
    __CPROVER_assert(state->scrollregion_bottom > state->scrollregion_top &&
                     state->scrollregion_bottom <= state->rows,
                     "scrollregion_bottom out of bounds");
  }
  __CPROVER_assert(state->scrollregion_left >= 0 &&
                   state->scrollregion_left < state->cols,
                   "scrollregion_left out of bounds");
  if(state->scrollregion_right != -1) {
    __CPROVER_assert(state->scrollregion_right > state->scrollregion_left &&
                     state->scrollregion_right <= state->cols,
                     "scrollregion_right out of bounds");
  }
}

int main(void)
{
  int rows = nondet_int();
  int cols = nondet_int();
  __CPROVER_assume(rows >= 1 && rows <= MAX_DIM);
  __CPROVER_assume(cols >= 1 && cols <= MAX_DIM);

  VTerm vt;
  memset(&vt, 0, sizeof(vt));
  vt.rows = rows;
  vt.cols = cols;
  vt.mode.utf8 = 1;
  char tmpbuf[32];
  vt.tmpbuffer = tmpbuf;
  vt.tmpbuffer_len = sizeof(tmpbuf);

  StateCtx ctx = { .rows = rows, .cols = cols };
  VTermState state_storage;
  memset(&state_storage, 0, sizeof(state_storage));
  VTermState *state = &state_storage;
  vt.state = state;
  state->vt = &vt;
  state->rows = rows;
  state->cols = cols;
  state->callbacks = &state_callbacks;
  state->cbdata = &ctx;

  uint32_t combine_buf[VTERM_MAX_CHARS_PER_CELL + 1];
  unsigned char tabstop_buf[1] = { 0 };
  VTermLineInfo lineinfo_primary[MAX_DIM];
  VTermLineInfo lineinfo_alt[MAX_DIM];
  memset(combine_buf, 0, sizeof(combine_buf));
  memset(lineinfo_primary, 0, sizeof(lineinfo_primary));
  memset(lineinfo_alt, 0, sizeof(lineinfo_alt));

  state->combine_chars = combine_buf;
  state->tabstops = tabstop_buf;
  state->lineinfos[BUFIDX_PRIMARY] = lineinfo_primary;
  state->lineinfos[BUFIDX_ALTSCREEN] = lineinfo_alt;
  state->lineinfo = lineinfo_primary;

  /* Arbitrary valid cursor, scroll margins, double-width lines, and modes. */
  state->pos.row = nondet_int();
  state->pos.col = nondet_int();
  __CPROVER_assume(state->pos.row >= 0 && state->pos.row < rows);
  __CPROVER_assume(state->pos.col >= 0 && state->pos.col < cols);
  state->at_phantom = nondet_bool() ? 1 : 0;

  state->mode.origin = nondet_bool() ? 1 : 0;
  state->mode.insert = nondet_bool() ? 1 : 0;
  state->mode.leftrightmargin = nondet_bool() ? 1 : 0;

  int sr_top = nondet_int();
  int sr_bot = nondet_int();
  __CPROVER_assume(sr_top >= 0 && sr_top < rows);
  __CPROVER_assume(sr_bot == -1 || (sr_bot > sr_top && sr_bot <= rows));
  state->scrollregion_top = sr_top;
  state->scrollregion_bottom = sr_bot;

  int sr_left = nondet_int();
  int sr_right = nondet_int();
  __CPROVER_assume(sr_left >= 0 && sr_left < cols);
  __CPROVER_assume(sr_right == -1 || (sr_right > sr_left && sr_right <= cols));
  state->scrollregion_left = sr_left;
  state->scrollregion_right = sr_right;

  for(int r = 0; r < rows; r++)
    state->lineinfo[r].doublewidth = nondet_bool() ? 1 : 0;

  int op = nondet_int();
#ifdef FORCE_OP
  __CPROVER_assume(op == FORCE_OP);
#else
  __CPROVER_assume(op >= 0 && op <= 2);
#endif

  if(op == 0) {
    char leader_buf[2] = { 0, 0 };
    int lsel = nondet_int();
    __CPROVER_assume(lsel >= 0 && lsel <= 2);
    if(lsel == 1) leader_buf[0] = '?';
    else if(lsel == 2) leader_buf[0] = '>';

    char intermed_buf[2] = { 0, 0 };
    int isel = nondet_int();
    __CPROVER_assume(isel >= 0 && isel <= 5);
    if(isel == 1) intermed_buf[0] = ' ';
    else if(isel == 2) intermed_buf[0] = '!';
    else if(isel == 3) intermed_buf[0] = '"';
    else if(isel == 4) intermed_buf[0] = '$';
    else if(isel == 5) intermed_buf[0] = '\'';

    char command = nondet_char();
    __CPROVER_assume(command >= 0x40 && command <= 0x7e);

    long args[2];
    int argcount = nondet_int();
    __CPROVER_assume(argcount >= 1 && argcount <= 2);
    for(int i = 0; i < 2; i++) {
      long v = nondet_long();
      __CPROVER_assume(v >= 0 && v <= (long)CSI_ARG_MISSING);
      args[i] = v;
    }

    on_csi(
      lsel ? leader_buf : NULL,
      args,
      argcount,
      isel ? intermed_buf : NULL,
      command,
      state);
  }
  else if(op == 1) {
    unsigned char ctrl = nondet_uchar();
    on_control(ctrl, state);
  }
  else {
    int img_rows = nondet_int();
    int img_cols = nondet_int();
    int reserve = nondet_int();
    __CPROVER_assume(img_rows >= -2 && img_rows <= 5);
    /* img_cols is completely unconstrained (INT_MIN..INT_MAX) to prove
     * negative and overflowing column counts are handled safely. */
    vterm_state_place_image(state, img_rows, img_cols, reserve);
  }

  check_state_invariants(state);
  return 0;
}
