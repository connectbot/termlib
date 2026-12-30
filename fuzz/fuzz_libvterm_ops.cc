/*
 * Stateful multi-operation fuzzer for libvterm.
 *
 * Drives arbitrary sequences of terminal writes, resizes (including 1x1 and
 * shrink/grow transitions), damage-merge mode switches, keyboard/mouse input,
 * resets, and screen queries/packing using FuzzedDataProvider.
 */
#include <fuzzer/FuzzedDataProvider.h>

#include <algorithm>
#include <cassert>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#include "vterm.h"
#include "compact-screen.h"

namespace {

struct OpsContext {
    int rows = 24;
    int cols = 80;
    bool popSuccess = true;
    size_t sink = 0;
};

int onDamage(VTermRect rect, void* user) {
    auto* ctx = static_cast<OpsContext*>(user);
    assert(rect.start_row >= 0 && rect.end_row <= ctx->rows);
    assert(rect.start_col >= 0 && rect.end_col <= ctx->cols);
    ctx->sink += static_cast<size_t>(rect.end_row - rect.start_row);
    return 1;
}

int onMoverect(VTermRect dest, VTermRect src, void* user) {
    auto* ctx = static_cast<OpsContext*>(user);
    assert(dest.start_row >= 0 && dest.end_row <= ctx->rows);
    assert(dest.start_col >= 0 && dest.end_col <= ctx->cols);
    assert(src.start_row >= 0 && src.end_row <= ctx->rows);
    assert(src.start_col >= 0 && src.end_col <= ctx->cols);
    return 1;
}

int onMovecursor(VTermPos pos, VTermPos /* oldpos */, int /* visible */, void* user) {
    auto* ctx = static_cast<OpsContext*>(user);
    assert(pos.row >= 0 && pos.row < ctx->rows);
    assert(pos.col >= 0 && pos.col < ctx->cols);
    return 1;
}

int onSbPushline(int cols, const VTermScreenCell* cells, void* user) {
    auto* ctx = static_cast<OpsContext*>(user);
    for (int i = 0; i < cols; ++i) {
        ctx->sink += cells[i].chars[0];
    }
    return 1;
}

int onSbPopline(int cols, VTermScreenCell* cells, void* user) {
    auto* ctx = static_cast<OpsContext*>(user);
    if (!ctx->popSuccess) return 0;
    std::memset(cells, 0, static_cast<size_t>(cols) * sizeof(*cells));
    for (int i = 0; i < cols; ++i) {
        cells[i].chars[0] = 'p';
        cells[i].width = 1;
    }
    return 1;
}

int onSelectionSet(VTermSelectionMask /* mask */, VTermStringFragment frag, void* user) {
    auto* ctx = static_cast<OpsContext*>(user);
    for (size_t i = 0; i < frag.len; ++i) {
        ctx->sink += static_cast<unsigned char>(frag.str[i]);
    }
    return 1;
}

int onSelectionQuery(VTermSelectionMask /* mask */, void* /* user */) {
    return 1;
}

void onOutput(const char* s, size_t len, void* user) {
    auto* ctx = static_cast<OpsContext*>(user);
    for (size_t i = 0; i < len; ++i) {
        ctx->sink += static_cast<unsigned char>(s[i]);
    }
}

} // namespace

extern "C" int LLVMFuzzerTestOneInput(const uint8_t* data, size_t size) {
    FuzzedDataProvider fdp(data, size);

    OpsContext ctx;
    ctx.rows = fdp.ConsumeIntegralInRange<int>(1, 32);
    ctx.cols = fdp.ConsumeIntegralInRange<int>(1, 100);

    VTerm* vt = vterm_new(ctx.rows, ctx.cols);
    vterm_set_utf8(vt, fdp.ConsumeBool() ? 1 : 0);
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

    char selbuf[64];
    VTermSelectionCallbacks selcb{onSelectionSet, onSelectionQuery};
    vterm_state_set_selection_callbacks(state, &selcb, &ctx, selbuf, sizeof(selbuf));

    vterm_screen_set_damage_merge(screen, VTERM_DAMAGE_SCROLL);
    vterm_screen_reset(screen, 1);

    int32_t palette[256] = {};

    for (int step = 0; step < 64 && fdp.remaining_bytes() > 0; ++step) {
        const uint8_t op = fdp.ConsumeIntegralInRange<uint8_t>(0, 12);
        switch (op) {
            case 0:
            case 1:
            case 2:
            case 3: {
                // Feed terminal bytes (weighted highest to drive parser/state).
                const std::string chunk = fdp.ConsumeRandomLengthString(512);
                if (!chunk.empty()) {
                    std::vector<char> exact(chunk.begin(), chunk.end());
                    vterm_input_write(vt, exact.data(), exact.size());
                }
                break;
            }
            case 4: {
                // Resize terminal (including 1-column / 1-row extremes).
                const int newRows = fdp.ConsumeIntegralInRange<int>(1, 32);
                const int newCols = fdp.ConsumeIntegralInRange<int>(1, 100);
                ctx.popSuccess = fdp.ConsumeBool();
                ctx.rows = newRows;
                ctx.cols = newCols;
                vterm_set_size(vt, newRows, newCols);
                break;
            }
            case 5: {
                vterm_screen_flush_damage(screen);
                break;
            }
            case 6: {
                const auto merge = static_cast<VTermDamageSize>(fdp.ConsumeIntegralInRange<int>(0, 3));
                vterm_screen_set_damage_merge(screen, merge);
                break;
            }
            case 7: {
                vterm_set_utf8(vt, fdp.ConsumeBool() ? 1 : 0);
                break;
            }
            case 8: {
                vterm_screen_reset(screen, fdp.ConsumeBool() ? 1 : 0);
                break;
            }
            case 9: {
                // Keyboard input
                const auto mod = static_cast<VTermModifier>(fdp.ConsumeIntegralInRange<int>(0, 7));
                if (fdp.ConsumeBool()) {
                    vterm_keyboard_unichar(vt, fdp.ConsumeIntegral<uint32_t>(), mod);
                } else {
                    const auto key = static_cast<VTermKey>(fdp.ConsumeIntegralInRange<int>(0, VTERM_KEY_MAX + 5));
                    vterm_keyboard_key(vt, key, mod);
                }
                break;
            }
            case 10: {
                // Mouse input (including large coordinates / modifiers)
                const int row = fdp.ConsumeIntegralInRange<int>(0, 1 << 27);
                const int col = fdp.ConsumeIntegralInRange<int>(0, 1 << 27);
                const auto mod = static_cast<VTermModifier>(fdp.ConsumeIntegralInRange<int>(0, 7));
                vterm_mouse_move(vt, row, col, mod);
                vterm_mouse_button(vt, fdp.ConsumeIntegralInRange<int>(0, 8), fdp.ConsumeBool(), mod);
                break;
            }
            case 11: {
                // Screen queries (including out-of-bounds rects/positions)
                const VTermRect rect{
                    fdp.ConsumeIntegralInRange<int>(-2, ctx.rows + 2),
                    fdp.ConsumeIntegralInRange<int>(-2, ctx.rows + 2),
                    fdp.ConsumeIntegralInRange<int>(-2, ctx.cols + 2),
                    fdp.ConsumeIntegralInRange<int>(-2, ctx.cols + 2),
                };
                uint32_t chars[32];
                vterm_screen_get_chars(screen, chars, 32, rect);
                char text[64];
                vterm_screen_get_text(screen, text, sizeof(text), rect);
                const VTermPos pos{
                    fdp.ConsumeIntegralInRange<int>(-2, ctx.rows + 2),
                    fdp.ConsumeIntegralInRange<int>(-2, ctx.cols + 2),
                };
                vterm_screen_is_eol(screen, pos);
                VTermRect ext = rect;
                vterm_screen_get_attrs_extent(screen, &ext, pos, VTERM_ALL_ATTRS_MASK);
                uint8_t packed[256];
                int count = fdp.ConsumeIntegralInRange<int>(-2, ctx.cols + 2);
                vterm_screen_pack_row(screen, pos, &count, packed, sizeof(packed), palette);
                break;
            }
            case 12: {
                // Image cell reservation + selection send
                const int imgRows = fdp.ConsumeIntegralInRange<int>(0, 8);
                const int imgCols = fdp.ConsumeIntegralInRange<int>(0, 16);
                vterm_state_place_image(state, imgRows, imgCols, fdp.ConsumeBool() ? 1 : 0);
                break;
            }
        }

        VTermPos cursor{};
        vterm_state_get_cursorpos(state, &cursor);
        assert(cursor.row >= 0 && cursor.row < ctx.rows);
        assert(cursor.col >= 0 && cursor.col < ctx.cols);
    }

    vterm_screen_flush_damage(screen);
    vterm_free(vt);
    return 0;
}
