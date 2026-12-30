/*
 * CBMC coverage-driven fuzz-seed generation harnesses for libvterm.
 *
 * Compiled with one of -DTARGET_CSI, -DTARGET_PEN, -DTARGET_OSC, -DTARGET_DCS,
 * -DTARGET_ESCAPE, -DTARGET_PARSER, or -DTARGET_SCREEN_OSC8 so each run only
 * instruments the target module and finishes in seconds. Run via
 * generate_fuzz_seeds.py.
 */

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "vterm_internal.h"

extern bool nondet_bool(void);
extern int nondet_int(void);
extern long nondet_long(void);
extern unsigned char nondet_uchar(void);
extern char nondet_char(void);

#if defined(TARGET_PARSER)
#include "parser.c"

static int noop_text(const char *bytes, size_t len, void *u) { (void)bytes; (void)u; return (int)len; }
static int noop_ctrl(unsigned char c, void *u) { (void)c; (void)u; return 1; }
static int noop_esc(const char *b, size_t l, void *u) { (void)b; (void)l; (void)u; return 1; }
static int noop_csi_p(const char *l, const long a[], int n, const char *i, char c, void *u)
{ (void)l; (void)a; (void)n; (void)i; (void)c; (void)u; return 1; }
static int noop_osc_p(int c, VTermStringFragment f, void *u) { (void)c; (void)f; (void)u; return 1; }
static int noop_dcs_p(const char *c, size_t cl, VTermStringFragment f, void *u) { (void)c; (void)cl; (void)f; (void)u; return 1; }
static int noop_str_p(VTermStringFragment f, void *u) { (void)f; (void)u; return 1; }

static const VTermParserCallbacks dummy_parser_cbs = {
  .text    = noop_text,
  .control = noop_ctrl,
  .escape  = noop_esc,
  .csi     = noop_csi_p,
  .osc     = noop_osc_p,
  .dcs     = noop_dcs_p,
  .apc     = noop_str_p,
  .pm      = noop_str_p,
  .sos     = noop_str_p,
};

static VTerm g_vt;

void cover_parser_bytes(void)
{
  g_vt.mode.utf8 = nondet_bool() ? 1 : 0;
  g_vt.parser.state = NORMAL;
  g_vt.parser.callbacks = &dummy_parser_cbs;

  unsigned char b[3];
  b[0] = nondet_uchar();
  b[1] = nondet_uchar();
  b[2] = nondet_uchar();
  int len = nondet_int();
  __CPROVER_assume(len >= 1 && len <= 3);

  __CPROVER_input("utf8", (int)g_vt.mode.utf8);
  __CPROVER_input("len", len);
  __CPROVER_input("b0", (int)b[0]);
  __CPROVER_input("b1", (int)b[1]);
  __CPROVER_input("b2", (int)b[2]);

  vterm_input_write(&g_vt, (const char *)b, (size_t)len);
}

#elif defined(TARGET_PEN)
#include "pen.c"

static int noop_setpenattr(VTermAttr a, VTermValue *v, void *u) { (void)a; (void)v; (void)u; return 1; }
static const VTermStateCallbacks pen_cbs = { .setpenattr = noop_setpenattr };
static VTerm g_vt;
static VTermState g_state;

void cover_pen_sgr(void)
{
  g_state.vt = &g_vt;
  g_state.callbacks = &pen_cbs;
  g_state.bold_is_highbright = nondet_bool() ? 1 : 0;
  vterm_color_rgb(&g_state.default_fg, 240, 240, 240);
  vterm_color_rgb(&g_state.default_bg, 0, 0, 0);
  g_state.pen.fg = g_state.default_fg;
  g_state.pen.fg.type |= VTERM_COLOR_DEFAULT_FG;
  g_state.pen.bg = g_state.default_bg;
  g_state.pen.bg.type |= VTERM_COLOR_DEFAULT_BG;

  int argcount = nondet_int();
  __CPROVER_assume(argcount >= 1 && argcount <= 5);

  long args[5];
  int raw[5];
  int more[5];
  for(int i = 0; i < 5; i++) {
    raw[i] = nondet_int();
    more[i] = nondet_bool() ? 1 : 0;
    __CPROVER_assume((raw[i] >= 0 && raw[i] <= 260) || raw[i] == (int)CSI_ARG_MISSING);
    args[i] = more[i] ? (long)((unsigned long)raw[i] | CSI_ARG_FLAG_MORE) : (long)raw[i];
  }

  __CPROVER_input("argcount", argcount);
  __CPROVER_input("a0", raw[0]); __CPROVER_input("m0", more[0]);
  __CPROVER_input("a1", raw[1]); __CPROVER_input("m1", more[1]);
  __CPROVER_input("a2", raw[2]); __CPROVER_input("m2", more[2]);
  __CPROVER_input("a3", raw[3]); __CPROVER_input("m3", more[3]);
  __CPROVER_input("a4", raw[4]); __CPROVER_input("m4", more[4]);

  vterm_state_setpen(&g_state, args, argcount);
}

#elif defined(TARGET_SCREEN_OSC8)
#include "screen.c"

void *vterm_allocator_malloc(VTerm *vt, size_t size) { (void)vt; void *p = calloc(1, size); __CPROVER_assume(p != NULL); return p; }
void vterm_allocator_free(VTerm *vt, void *ptr) { (void)vt; free(ptr); }
VTermState *vterm_obtain_state(VTerm *vt) { return vt->state; }
void vterm_state_set_callbacks(VTermState *s, const VTermStateCallbacks *cb, void *u) { (void)s; (void)cb; (void)u; }
void vterm_state_callbacks_has_premove(VTermState *s) { (void)s; }
void vterm_state_set_unrecognised_fallbacks(VTermState *s, const VTermStateFallbacks *fb, void *u) { (void)s; (void)fb; (void)u; }
void *vterm_state_get_unrecognised_fbdata(VTermState *s) { (void)s; return NULL; }
void vterm_state_reset(VTermState *s, int h) { (void)s; (void)h; }
void vterm_state_get_cursorpos(const VTermState *s, VTermPos *p) { *p = s->pos; }
void vterm_state_get_default_colors(const VTermState *s, VTermColor *fg, VTermColor *bg) { *fg = s->default_fg; *bg = s->default_bg; }
void vterm_state_set_default_colors(VTermState *s, const VTermColor *fg, const VTermColor *bg) { (void)s; (void)fg; (void)bg; }
void vterm_state_convert_color_to_rgb(const VTermState *s, VTermColor *c) { (void)s; vterm_color_rgb(c, 0, 0, 0); }
const VTermLineInfo *vterm_state_get_lineinfo(const VTermState *s, int row) { return &s->lineinfo[row]; }
void vterm_scroll_rect(VTermRect r, int d, int g, int (*m)(VTermRect, VTermRect, void *), int (*e)(VTermRect, int, void *), void *u)
{ (void)r; (void)d; (void)g; (void)m; (void)e; (void)u; }

static int noop_damage(VTermRect r, void *u) { (void)r; (void)u; return 1; }
static int noop_moverect_s(VTermRect d, VTermRect s, void *u) { (void)d; (void)s; (void)u; return 1; }
static int noop_edit_s(VTermRect r, void *u) { (void)r; (void)u; return 1; }
static int noop_scroll_s(VTermRect r, int d, int g, void *u) { (void)r; (void)d; (void)g; (void)u; return 1; }
static void noop_hyperlink_cells(int r, int s, int e, void *u) { (void)r; (void)s; (void)e; (void)u; }
static void noop_compact_sb(int r, int c, void *u) { (void)r; (void)c; (void)u; }

static VTermScreenCallbacks g_scb = {
  .damage          = noop_damage,
  .moverect        = noop_moverect_s,
  .edit            = noop_edit_s,
  .scroll          = noop_scroll_s,
  .hyperlink_cells = noop_hyperlink_cells,
};

static VTerm g_vt_s;
static VTermState g_state_s;
static VTermScreen g_screen_s;
static ScreenCell g_cells[2 * 4];
static VTermLineInfo g_li_s[2];
static CellExtras g_extras[4];

void cover_screen_osc8(void)
{
  g_vt_s.rows = 2;
  g_vt_s.cols = 4;
  g_vt_s.state = &g_state_s;
  g_vt_s.screen = &g_screen_s;

  g_state_s.vt = &g_vt_s;
  g_state_s.rows = 2;
  g_state_s.cols = 4;
  g_state_s.lineinfo = g_li_s;

  int ul_mode = nondet_int();
  __CPROVER_assume(ul_mode >= 0 && ul_mode <= 1);
  if(ul_mode == 0)
    vterm_color_indexed(&g_state_s.pen.underline_color, 42);
  else
    vterm_color_rgb(&g_state_s.pen.underline_color, 1, 2, 3);

  g_screen_s.vt = &g_vt_s;
  g_screen_s.state = &g_state_s;
  g_screen_s.rows = 2;
  g_screen_s.cols = 4;
  g_screen_s.callbacks = &g_scb;
  g_screen_s.sb_push_compact_row = noop_compact_sb;
  g_screen_s.buffers[BUFIDX_PRIMARY] = g_cells;
  g_screen_s.buffer = g_cells;
  g_screen_s.extras = g_extras;
  g_screen_s.extras_capacity = 4;
  g_screen_s.damaged.start_row = -1;
  g_screen_s.pending_scrollrect.start_row = -1;
  g_screen_s.damage_merge = nondet_bool() ? VTERM_DAMAGE_SCROLL : VTERM_DAMAGE_CELL;

  int link_active = nondet_bool() ? 1 : 0;
  g_scb.hyperlink_cells = link_active ? noop_hyperlink_cells : NULL;

  int pre_scroll = nondet_bool() ? 1 : 0;
  if(pre_scroll) {
    VTermRect sr = { 0, 2, 0, 4 };
    scrollrect(sr, 1, 0, &g_screen_s);
  }

  /* First write at (0,0) with symbolic glyph kind; second write at symbolic (r1,c1)
   * covers adjacent batching, wide-glyph partial overwrite, row/col breaks, and U+10EEEE. */
  int k0 = nondet_int();
  int r1 = nondet_int(), c1 = nondet_int(), k1 = nondet_int();
  int do_premove = nondet_bool() ? 1 : 0;
  __CPROVER_assume(k0 >= 0 && k0 <= 2);
  __CPROVER_assume(r1 >= 0 && r1 < 2 && c1 >= 0 && c1 < 4 && k1 >= 0 && k1 <= 2);

  __CPROVER_input("link_active", link_active);
  __CPROVER_input("pre_scroll", pre_scroll);
  __CPROVER_input("ul_mode", ul_mode);
  __CPROVER_input("r0", 0); __CPROVER_input("c0", 0); __CPROVER_input("k0", k0);
  __CPROVER_input("r1", r1); __CPROVER_input("c1", c1); __CPROVER_input("k1", k1);
  __CPROVER_input("do_premove", do_premove);

  uint32_t ch0[2] = { k0 == 0 ? 'A' : (k0 == 1 ? 0x4E2D : 0x10EEEE), 0 };
  VTermGlyphInfo g0 = { .chars = ch0, .width = k0 == 1 ? 2 : 1 };
  VTermPos p0 = { 0, 0 };
  putglyph(&g0, p0, &g_screen_s);

  uint32_t ch1[2] = { k1 == 0 ? 'B' : (k1 == 1 ? 0x6587 : 0x10EEEE), 0 };
  VTermGlyphInfo g1 = { .chars = ch1, .width = k1 == 1 ? 2 : 1 };
  VTermPos p1 = { r1, c1 };
  putglyph(&g1, p1, &g_screen_s);

  if(do_premove) {
    VTermRect top = { 0, 1, 0, 4 };
    premove(top, &g_screen_s);
  }
  vterm_screen_flush_damage(&g_screen_s);
}

#else
/* State-layer targets (TARGET_CSI, TARGET_OSC, TARGET_DCS, TARGET_ESCAPE). */
#include <stdio.h>
#define snprintf(...) 0
#include "state.c"
#undef snprintf

static VTermEncoding stub_enc = { .init = NULL, .decode = NULL };
VTermEncoding *vterm_lookup_encoding(VTermEncodingType t, char d) { (void)t; (void)d; return &stub_enc; }
void vterm_parser_set_callbacks(VTerm *vt, const VTermParserCallbacks *cb, void *u) { (void)vt; (void)cb; (void)u; }
void *vterm_allocator_malloc(VTerm *vt, size_t size) { (void)vt; void *p = calloc(1, size); __CPROVER_assume(p != NULL); return p; }
void vterm_allocator_free(VTerm *vt, void *ptr) { (void)vt; free(ptr); }
void vterm_push_output_bytes(VTerm *vt, const char *b, size_t l) { (void)vt; (void)b; (void)l; }
void vterm_push_output_vsprintf(VTerm *vt, const char *f, va_list a) { (void)vt; (void)f; (void)a; }
void vterm_push_output_sprintf(VTerm *vt, const char *f, ...) { (void)vt; (void)f; }
void vterm_push_output_sprintf_ctrl(VTerm *vt, unsigned char c, const char *f, ...) { (void)vt; (void)c; (void)f; }
void vterm_push_output_sprintf_str(VTerm *vt, unsigned char c, bool t, const char *f, ...) { (void)vt; (void)c; (void)t; (void)f; }
void vterm_state_newpen(VTermState *s) { (void)s; }
void vterm_state_resetpen(VTermState *s) { (void)s; }
void vterm_state_setpen(VTermState *s, const long a[], int n) { (void)s; (void)a; (void)n; }
int  vterm_state_getpen(VTermState *s, long a[], int n) { (void)s; (void)a; (void)n; return 0; }
void vterm_state_savepen(VTermState *s, int sv) { (void)s; (void)sv; }
int  vterm_unicode_can_extend(VTermState *s, const uint32_t *c, int n, uint32_t cp) { (void)s; (void)c; (void)n; (void)cp; return 0; }
int  vterm_unicode_cluster_width(VTermState *s, const uint32_t *c, int n) { (void)s; (void)c; (void)n; return 1; }
void vterm_scroll_rect(VTermRect r, int d, int g, int (*m)(VTermRect, VTermRect, void *), int (*e)(VTermRect, int, void *), void *u)
{ (void)r; (void)d; (void)g; (void)m; (void)e; (void)u; }

static int noop_putglyph(VTermGlyphInfo *i, VTermPos p, void *u) { (void)i; (void)p; (void)u; return 1; }
static int noop_movecursor(VTermPos p, VTermPos o, int v, void *u) { (void)p; (void)o; (void)v; (void)u; return 1; }
static int noop_scrollrect(VTermRect r, int d, int g, void *u) { (void)r; (void)d; (void)g; (void)u; return 1; }
static int noop_moverect(VTermRect d, VTermRect s, void *u) { (void)d; (void)s; (void)u; return 1; }
static int noop_erase(VTermRect r, int s, void *u) { (void)r; (void)s; (void)u; return 1; }
static int noop_setpenattr(VTermAttr a, VTermValue *v, void *u) { (void)a; (void)v; (void)u; return 1; }
static int noop_settermprop(VTermProp p, VTermValue *v, void *u) { (void)p; (void)v; (void)u; return 1; }
static int noop_bell(void *u) { (void)u; return 1; }
static int noop_setlineinfo(int r, const VTermLineInfo *n, const VTermLineInfo *o, void *u) { (void)r; (void)n; (void)o; (void)u; return 1; }
static int noop_sb_clear(void *u) { (void)u; return 1; }
static int noop_sel_set(VTermSelectionMask m, VTermStringFragment f, void *u) { (void)m; (void)f; (void)u; return 1; }
static int noop_sel_query(VTermSelectionMask m, void *u) { (void)m; (void)u; return 1; }

static const VTermStateCallbacks dummy_state_cbs = {
  .putglyph    = noop_putglyph,
  .movecursor  = noop_movecursor,
  .scrollrect  = noop_scrollrect,
  .moverect    = noop_moverect,
  .erase       = noop_erase,
  .setpenattr  = noop_setpenattr,
  .settermprop = noop_settermprop,
  .bell        = noop_bell,
  .setlineinfo = noop_setlineinfo,
  .sb_clear    = noop_sb_clear,
};

static const VTermSelectionCallbacks dummy_sel_cbs = {
  .set   = noop_sel_set,
  .query = noop_sel_query,
};

static VTerm g_vt;
static VTermState g_state;
static uint32_t g_combine[VTERM_MAX_CHARS_PER_CELL + 1];
static unsigned char g_tabstops[2];
static VTermLineInfo g_li_primary[4];
static VTermLineInfo g_li_alt[4];
static char g_tmpbuf[32];
static char g_selbuf[16];

static void init_mini(void)
{
  g_vt.rows = 4;
  g_vt.cols = 10;
  g_vt.mode.utf8 = 1;
  g_vt.tmpbuffer = g_tmpbuf;
  g_vt.tmpbuffer_len = sizeof(g_tmpbuf);
  g_vt.state = &g_state;

  g_state.vt = &g_vt;
  g_state.rows = 4;
  g_state.cols = 10;
  g_state.scrollregion_bottom = -1;
  g_state.scrollregion_right = -1;
  g_state.callbacks = &dummy_state_cbs;
  g_state.combine_chars = g_combine;
  g_state.tabstops = g_tabstops;
  g_state.lineinfos[BUFIDX_PRIMARY] = g_li_primary;
  g_state.lineinfos[BUFIDX_ALTSCREEN] = g_li_alt;
  g_state.lineinfo = g_li_primary;
  g_state.selection.callbacks = &dummy_sel_cbs;
  g_state.selection.buffer = g_selbuf;
  g_state.selection.buflen = sizeof(g_selbuf);
}

#if defined(TARGET_CSI)
void cover_state_csi(void)
{
  init_mini();
  g_state.pos.row = 1;
  g_state.pos.col = 2;
  g_state.mode.leftrightmargin = nondet_bool() ? 1 : 0;
  g_state.mode.origin = nondet_bool() ? 1 : 0;

  int lsel = nondet_int();
  __CPROVER_assume(lsel >= 0 && lsel <= 2);
  char leader[2] = { 0, 0 };
  if(lsel == 1) leader[0] = '?';
  else if(lsel == 2) leader[0] = '>';

  int isel = nondet_int();
  __CPROVER_assume(isel >= 0 && isel <= 5);
  char intermed[2] = { 0, 0 };
  if(isel == 1) intermed[0] = ' ';
  else if(isel == 2) intermed[0] = '!';
  else if(isel == 3) intermed[0] = '"';
  else if(isel == 4) intermed[0] = '$';
  else if(isel == 5) intermed[0] = '\'';

  int cmd = nondet_int();
  __CPROVER_assume(cmd >= 0x40 && cmd <= 0x7e);
  __CPROVER_assume(cmd != 'm');
  __CPROVER_assume(!(intermed[0] == '!' && cmd == 'p'));

  int argcount = nondet_int();
  __CPROVER_assume(argcount >= 1 && argcount <= 2);

  int a0 = nondet_int();
  int a1 = nondet_int();
  __CPROVER_assume((a0 >= 0 && a0 <= 2100) || a0 == (int)CSI_ARG_MISSING);
  __CPROVER_assume((a1 >= 0 && a1 <= 100) || a1 == (int)CSI_ARG_MISSING);

  __CPROVER_input("lrm", (int)g_state.mode.leftrightmargin);
  __CPROVER_input("origin", (int)g_state.mode.origin);
  __CPROVER_input("leader", (int)leader[0]);
  __CPROVER_input("intermed", (int)intermed[0]);
  __CPROVER_input("cmd", cmd);
  __CPROVER_input("argcount", argcount);
  __CPROVER_input("a0", a0);
  __CPROVER_input("a1", a1);

  long args[2] = { (long)a0, (long)a1 };
  on_csi(lsel ? leader : NULL, args, argcount, isel ? intermed : NULL, (char)cmd, &g_state);
}
#endif

#if defined(TARGET_OSC)
void cover_state_osc(void)
{
  init_mini();

  int cmd = nondet_int();
  __CPROVER_assume(cmd == 0 || cmd == 1 || cmd == 2 || cmd == 4 ||
                   cmd == 8 || cmd == 10 || cmd == 11 || cmd == 12 ||
                   cmd == 52 || cmd == 104);

  unsigned char b[4];
  for(int i = 0; i < 4; i++) {
    b[i] = nondet_uchar();
    __CPROVER_assume(b[i] >= 0x20 && b[i] <= 0x7e);
  }
  int len = nondet_int();
  __CPROVER_assume(len >= 0 && len <= 4);

  __CPROVER_input("cmd", cmd);
  __CPROVER_input("len", len);
  __CPROVER_input("b0", (int)b[0]); __CPROVER_input("b1", (int)b[1]);
  __CPROVER_input("b2", (int)b[2]); __CPROVER_input("b3", (int)b[3]);

  VTermStringFragment frag = {
    .str = (const char *)b,
    .len = (size_t)len,
    .initial = true,
    .final = true,
  };
  on_osc(cmd, frag, &g_state);
}
#endif

#if defined(TARGET_DCS)
void cover_state_dcs(void)
{
  init_mini();

  unsigned char b[3];
  for(int i = 0; i < 3; i++) {
    b[i] = nondet_uchar();
    __CPROVER_assume(b[i] >= 0x20 && b[i] <= 0x7e);
  }
  int len = nondet_int();
  __CPROVER_assume(len >= 0 && len <= 3);

  __CPROVER_input("len", len);
  __CPROVER_input("b0", (int)b[0]);
  __CPROVER_input("b1", (int)b[1]);
  __CPROVER_input("b2", (int)b[2]);

  VTermStringFragment frag = {
    .str = (const char *)b,
    .len = (size_t)len,
    .initial = true,
    .final = true,
  };
  on_dcs("$q", 2, frag, &g_state);
}
#endif

#if defined(TARGET_ESCAPE)
void cover_state_escape(void)
{
  init_mini();

  unsigned char b[2];
  b[0] = nondet_uchar();
  b[1] = nondet_uchar();
  __CPROVER_assume(b[0] >= 0x20 && b[0] <= 0x7e);
  __CPROVER_assume(b[1] >= 0x20 && b[1] <= 0x7e);
  int len = nondet_int();
  __CPROVER_assume(len >= 1 && len <= 2);

  __CPROVER_input("len", len);
  __CPROVER_input("b0", (int)b[0]);
  __CPROVER_input("b1", (int)b[1]);

  on_escape((const char *)b, (size_t)len, &g_state);
}
#endif

#endif
