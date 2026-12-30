/*
 * Exhaustive CBMC proof for parser.c's multi-byte fast paths:
 *   1. ascii_string_blocks() SWAR 8-byte ASCII scanner (up to 16 symbolic bytes).
 *   2. parse_short_sgr() fast-path SGR parser (up to 6 symbolic bytes).
 */

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#include "vterm_internal.h"
#include "parser.c"

extern char nondet_char(void);
extern size_t nondet_size_t(void);

static int cb_csi(const char *leader, const long args[], int argcount,
                  const char *intermed, char command, void *user)
{
  (void)user;
  __CPROVER_assert(leader == NULL, "short SGR must not have leader");
  __CPROVER_assert(intermed == NULL, "short SGR must not have intermed");
  __CPROVER_assert(command == 'm', "short SGR command must be 'm'");
  __CPROVER_assert(argcount == 1, "short SGR must pass 1 arg");
  __CPROVER_assert(args[0] >= 0 && args[0] <= 999, "short SGR arg out of 0..999");
  return 1;
}

static const VTermParserCallbacks fast_callbacks = {
  .csi = cb_csi,
};

int main(void)
{
  /* 1. Verify ascii_string_blocks() SWAR scanner on 0..16 symbolic bytes. */
  char buf[16];
  for(size_t i = 0; i < sizeof(buf); i++)
    buf[i] = nondet_char();

  size_t len = nondet_size_t();
  __CPROVER_assume(len <= sizeof(buf));

  size_t skipped = ascii_string_blocks(buf, len);
  __CPROVER_assert(skipped <= len, "ascii_string_blocks skipped past len");
  __CPROVER_assert((skipped % sizeof(uint64_t)) == 0,
                   "ascii_string_blocks must advance in 8-byte blocks");

  /* Every byte skipped by the SWAR loop MUST be printable ASCII [0x20, 0x7e]. */
  for(size_t i = 0; i < sizeof(buf); i++) {
    if(i < skipped) {
      unsigned char c = (unsigned char)buf[i];
      __CPROVER_assert(c >= 0x20 && c < 0x7f,
                       "SWAR fast path skipped a non-printable or control byte");
    }
  }

  /* 2. Verify parse_short_sgr() on 0..6 symbolic bytes. */
  VTerm vt;
  memset(&vt, 0, sizeof(vt));
  vt.parser.state = NORMAL;
  vterm_parser_set_callbacks(&vt, &fast_callbacks, NULL);

  size_t sgr_len = nondet_size_t();
  __CPROVER_assume(sgr_len <= 6);

  size_t end = parse_short_sgr(&vt, buf, sgr_len);
  __CPROVER_assert(end == 0 || (end >= 3 && end < sgr_len),
                   "parse_short_sgr returned out-of-range end offset");
  if(end > 0) {
    __CPROVER_assert(buf[1] == '[' && buf[end] == 'm',
                     "parse_short_sgr matched non-SGR bytes");
  }

  return 0;
}
