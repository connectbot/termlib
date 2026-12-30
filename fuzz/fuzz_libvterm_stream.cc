/*
 * Raw terminal byte-stream fuzzer for libvterm.
 *
 * Uses the first byte to select terminal geometry and split/mode flags, then
 * feeds the remaining bytes directly into vterm_input_write() so libFuzzer and
 * the VT dictionary mutate escape sequences directly.
 */
#include <cassert>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

#include "vterm.h"
#include "compact-screen.h"

namespace {

struct FuzzContext {
    VTerm* vt = nullptr;
    int rows = 24;
    int cols = 80;
    size_t sink = 0;
};

int onDamage(VTermRect rect, void* user) {
    auto* ctx = static_cast<FuzzContext*>(user);
    assert(rect.start_row >= 0 && rect.end_row <= ctx->rows);
    assert(rect.start_col >= 0 && rect.end_col <= ctx->cols);
    assert(rect.start_row <= rect.end_row && rect.start_col <= rect.end_col);
    ctx->sink += static_cast<size_t>(rect.end_row - rect.start_row);
    return 1;
}

int onMoverect(VTermRect dest, VTermRect src, void* user) {
    auto* ctx = static_cast<FuzzContext*>(user);
    assert(dest.start_row >= 0 && dest.end_row <= ctx->rows);
    assert(dest.start_col >= 0 && dest.end_col <= ctx->cols);
    assert(src.start_row >= 0 && src.end_row <= ctx->rows);
    assert(src.start_col >= 0 && src.end_col <= ctx->cols);
    ctx->sink += static_cast<size_t>(dest.end_col - dest.start_col);
    return 1;
}

int onMovecursor(VTermPos pos, VTermPos /* oldpos */, int /* visible */, void* user) {
    auto* ctx = static_cast<FuzzContext*>(user);
    assert(pos.row >= 0 && pos.row < ctx->rows);
    assert(pos.col >= 0 && pos.col < ctx->cols);
    ctx->sink += static_cast<size_t>(pos.row + pos.col);
    return 1;
}

int onSbPushline(int cols, const VTermScreenCell* cells, void* user) {
    auto* ctx = static_cast<FuzzContext*>(user);
    for (int i = 0; i < cols; ++i) {
        ctx->sink += cells[i].chars[0] + static_cast<size_t>(cells[i].width);
    }
    return 1;
}

int onSbPopline(int cols, VTermScreenCell* cells, void* /* user */) {
    std::memset(cells, 0, static_cast<size_t>(cols) * sizeof(*cells));
    for (int i = 0; i < cols; ++i) {
        cells[i].chars[0] = 'x';
        cells[i].width = 1;
    }
    return 1;
}

int onSelectionSet(VTermSelectionMask /* mask */, VTermStringFragment frag, void* user) {
    auto* ctx = static_cast<FuzzContext*>(user);
    for (size_t i = 0; i < frag.len; ++i) {
        ctx->sink += static_cast<unsigned char>(frag.str[i]);
    }
    return 1;
}

int onSelectionQuery(VTermSelectionMask /* mask */, void* /* user */) {
    return 1;
}

int onOscFallback(int /* cmd */, VTermStringFragment frag, void* user) {
    auto* ctx = static_cast<FuzzContext*>(user);
    for (size_t i = 0; i < frag.len; ++i) {
        ctx->sink += static_cast<unsigned char>(frag.str[i]);
    }
    return 1;
}

int onApcFallback(VTermStringFragment frag, void* user) {
    auto* ctx = static_cast<FuzzContext*>(user);
    for (size_t i = 0; i < frag.len; ++i) {
        ctx->sink += static_cast<unsigned char>(frag.str[i]);
    }
    return 1;
}

void onOutput(const char* s, size_t len, void* user) {
    auto* ctx = static_cast<FuzzContext*>(user);
    for (size_t i = 0; i < len; ++i) {
        ctx->sink += static_cast<unsigned char>(s[i]);
    }
}

} // namespace

extern "C" int LLVMFuzzerTestOneInput(const uint8_t* data, size_t size) {
    if (size < 2) return 0;

    static constexpr int kSizes[][2] = {
        {24, 80}, {3, 1}, {1, 1}, {4, 5}, {9, 16}, {2, 2}, {10, 79}, {5, 20},
    };
    const uint8_t cfg = data[0];
    const int rows = kSizes[cfg & 7][0];
    const int cols = kSizes[cfg & 7][1];
    const bool utf8 = (cfg & 8) == 0;
    const bool splitWrites = (cfg & 16) != 0;
    const VTermDamageSize merge = static_cast<VTermDamageSize>((cfg >> 5) & 3);

    data += 1;
    size -= 1;

    FuzzContext ctx;
    ctx.rows = rows;
    ctx.cols = cols;

    VTerm* vt = vterm_new(rows, cols);
    ctx.vt = vt;
    vterm_set_utf8(vt, utf8 ? 1 : 0);
    vterm_output_set_callback(vt, onOutput, &ctx);

    VTermState* state = vterm_obtain_state(vt);
    VTermScreen* screen = vterm_obtain_screen(vt);
    vterm_screen_enable_altscreen(screen, 1);

    VTermScreenCallbacks scb{};
    scb.damage = onDamage;
    scb.moverect = onMoverect;
    scb.movecursor = onMovecursor;
    scb.sb_pushline = onSbPushline;
    scb.sb_popline = onSbPopline;
    vterm_screen_set_callbacks(screen, &scb, &ctx);

    VTermStateFallbacks fb{};
    fb.osc = onOscFallback;
    fb.apc = onApcFallback;
    vterm_state_set_unrecognised_fallbacks(state, &fb, &ctx);

    char selbuf[64];
    VTermSelectionCallbacks selcb{onSelectionSet, onSelectionQuery};
    vterm_state_set_selection_callbacks(state, &selcb, &ctx, selbuf, sizeof(selbuf));

    vterm_screen_set_damage_merge(screen, merge);
    vterm_screen_reset(screen, 1);

    if (splitWrites && size > 1) {
        size_t pos = 0;
        size_t step = 1;
        while (pos < size) {
            const size_t n = std::min(step, size - pos);
            // Copy into exact-sized buffer so ASan traps any 1-byte over-read.
            std::vector<char> chunk(data + pos, data + pos + n);
            vterm_input_write(vt, chunk.data(), chunk.size());
            vterm_screen_flush_damage(screen);
            pos += n;
            step = (step * 3) % 31 + 1;
        }
    } else {
        std::vector<char> exact(data, data + size);
        vterm_input_write(vt, exact.data(), exact.size());
        vterm_screen_flush_damage(screen);
    }

    VTermPos cursor{};
    vterm_state_get_cursorpos(state, &cursor);
    assert(cursor.row >= 0 && cursor.row < rows);
    assert(cursor.col >= 0 && cursor.col < cols);

    // Exercise screen readback and compact packing on the final state.
    int32_t palette[256] = {};
    uint8_t packed[4096];
    for (int r = 0; r < rows; ++r) {
        int count = cols;
        ctx.sink += vterm_screen_pack_row(screen, {r, 0}, &count, packed, sizeof(packed), palette);
        bool cont = false;
        count = cols;
        ctx.sink += vterm_screen_pack_scrollback(screen, {r, 0}, &count, packed, sizeof(packed), palette, &cont);
        ctx.sink += static_cast<size_t>(vterm_screen_is_eol(screen, {r, 0}));
    }

    VTermScreenCell cell{};
    vterm_screen_get_cell(screen, cursor, &cell);
    VTermRect extent{0, 0, -1, -1};
    vterm_screen_get_attrs_extent(screen, &extent, cursor, VTERM_ALL_ATTRS_MASK);

    char textBuf[256];
    vterm_screen_get_text(screen, textBuf, sizeof(textBuf), {0, rows, 0, cols});

    vterm_free(vt);
    return 0;
}
