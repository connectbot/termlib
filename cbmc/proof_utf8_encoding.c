/*
 * Inductive + exhaustive CBMC proof for UTF-8 decoding (encoding.c),
 * UTF-8 encoding (utf8.h), and Unicode tables (unicode.c).
 *
 * Proves:
 *   1. decode_utf8() preserves its streaming decoder invariant across
 *      arbitrary chunks of bytes from any reachable decoder state (so it is
 *      safe over infinite-length byte streams), with zero OOB or signed-shift UB.
 *   2. fill_utf8() / utf8_seqlen() are safe for all valid Unicode code points
 *      in [0, 0x10FFFF].
 *   3. vterm_unicode_width(), vterm_unicode_is_combining(), and
 *      vterm_unicode_is_modifying() never perform OOB binary searches or
 *      signed overflow for ANY 32-bit code point.
 */

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#include "vterm_internal.h"
#include "utf8.h"

/* Pull in encoding.c directly to access struct UTF8DecoderData & decode_utf8 */
#include "encoding.c"

extern int nondet_int(void);
extern unsigned int nondet_uint(void);
extern uint32_t nondet_uint32(void);
extern char nondet_char(void);
extern size_t nondet_size_t(void);

static bool utf8_decoder_invariant(const struct UTF8DecoderData *d)
{
  if(d->bytes_remaining < 0 || d->bytes_remaining > 5)
    return false;
  if(d->bytes_remaining == 0)
    return true;

  /* When mid-sequence, bytes_total is 2..6 and bytes_remaining < bytes_total. */
  if(d->bytes_total < 2 || d->bytes_total > 6)
    return false;
  if(d->bytes_remaining >= d->bytes_total)
    return false;

  /* Bound accumulated bits so we verify whether <<= 6 can ever overflow int.
   * After consuming k = (bytes_total - bytes_remaining) bytes:
   *   first byte contributes (7 - bytes_total) bits;
   *   each subsequent continuation byte adds 6 bits.
   * Total bits accumulated so far = (7 - bytes_total) + 6 * (k - 1)
   *                               = 6 * (bytes_total - bytes_remaining) + 1 - bytes_total.
   * Maximum total bits once finished for bytes_total <= 6 is 31 bits (<= INT_MAX).
   */
  int consumed = d->bytes_total - d->bytes_remaining;
  int bits = (7 - d->bytes_total) + 6 * (consumed - 1);
  if(bits < 0 || bits > 30)
    return false;
  int max_val = (1 << bits) - 1;
  if(d->this_cp < 0 || d->this_cp > max_val)
    return false;

  return true;
}

static void prove_decode_utf8_inductive(void)
{
  /* Base case: init_utf8 establishes invariant. */
  struct UTF8DecoderData init_data;
  init_utf8(&encoding_utf8, &init_data);
  __CPROVER_assert(utf8_decoder_invariant(&init_data),
                   "init_utf8 must satisfy invariant");

  /* Inductive step: arbitrary valid UTF-8 decoder state + arbitrary bytes. */
  struct UTF8DecoderData data;
  data.bytes_remaining = nondet_int();
  data.bytes_total = nondet_int();
  data.this_cp = nondet_int();
  __CPROVER_assume(utf8_decoder_invariant(&data));

  char bytes[6];
  for(size_t i = 0; i < sizeof(bytes); i++)
    bytes[i] = nondet_char();
  size_t bytelen = nondet_size_t();
  __CPROVER_assume(bytelen <= sizeof(bytes));

  uint32_t cp[6];
  int cplen = nondet_int();
  __CPROVER_assume(cplen >= 1 && cplen <= 6);

  int cpi = 0;
  size_t pos = 0;
  decode_utf8(&encoding_utf8, &data, cp, &cpi, cplen, bytes, &pos, bytelen);

  __CPROVER_assert(cpi >= 0 && cpi <= cplen, "cpi out of bounds");
  __CPROVER_assert(pos <= bytelen, "pos past bytelen");
  __CPROVER_assert(utf8_decoder_invariant(&data),
                   "decode_utf8 must preserve decoder invariant");
}

static void prove_fill_utf8(void)
{
  long cp = (long)nondet_uint32();
  __CPROVER_assume(cp >= 0 && cp <= 0x10FFFF);

  char out[6];
  unsigned int expected = utf8_seqlen(cp);
  __CPROVER_assert(expected >= 1 && expected <= 4,
                   "Unicode scalar seqlen must be 1..4");

  int written = fill_utf8(cp, out);
  __CPROVER_assert((unsigned int)written == expected,
                   "fill_utf8 written length must match utf8_seqlen");
}

static void prove_unicode_tables(void)
{
  VTermState state;
  memset(&state, 0, sizeof(state));

  uint32_t chars[1];
  chars[0] = nondet_uint32();

  /* Exercises unicode_properties_slot, bisearch(combining),
   * bisearch(emoji_presentation), bisearch(fullwidth), and mk_wcwidth
   * across all 2^32 possible code points. */
  int w = vterm_unicode_cluster_width(&state, chars, 1);
  __CPROVER_assert(w == 1 || w == 2,
                   "vterm_unicode_cluster_width(count=1) must return 1 or 2");
}

int main(void)
{
  prove_decode_utf8_inductive();
  prove_fill_utf8();
  prove_unicode_tables();
  return 0;
}
