/*
 * libFuzzer target for the ConnectBot Terminal JNI bridge (Terminal.cpp).
 *
 * Uses MockJNIEnv so every JNI entrypoint (nativeInit, nativeWriteInputArray,
 * nativeWriteInputBuffer, nativeResize, nativeGetCells, nativeDispatchKey,
 * nativeDispatchCharacter, nativePaste, nativeSetPaletteColors,
 * nativeSetDefaultColors, nativeSetBoldHighbright, nativeDestroy) and all
 * callback paths (OSC/APC/Kitty/iTerm2 images, scrollback push/pop, hyperlinks,
 * simulated Java exceptions) are fuzzed natively under ASan + UBSan.
 */
#include <fuzzer/FuzzedDataProvider.h>

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#include "mock_jni.h"

extern "C" {
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* reserved);
JNIEXPORT void JNICALL JNI_OnUnload(JavaVM* vm, void* reserved);
JNIEXPORT jlong JNICALL Java_org_connectbot_terminal_TerminalNative_nativeInit(
    JNIEnv* env, jobject thiz, jobject callbacks, jint cursorShape, jboolean cursorBlink);
JNIEXPORT jint JNICALL Java_org_connectbot_terminal_TerminalNative_nativeDestroy(
    JNIEnv* env, jobject thiz, jlong ptr);
JNIEXPORT jint JNICALL Java_org_connectbot_terminal_TerminalNative_nativeWriteInputBuffer(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jobject buffer, jint length);
JNIEXPORT jint JNICALL Java_org_connectbot_terminal_TerminalNative_nativeWriteInputArray(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jbyteArray data, jint offset, jint length);
JNIEXPORT jint JNICALL Java_org_connectbot_terminal_TerminalNative_nativeResize(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jint rows, jint cols);
JNIEXPORT jboolean JNICALL Java_org_connectbot_terminal_TerminalNative_nativeDispatchKey(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jint modifiers, jint key);
JNIEXPORT jboolean JNICALL Java_org_connectbot_terminal_TerminalNative_nativeDispatchCharacter(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jint modifiers, jint character);
JNIEXPORT void JNICALL Java_org_connectbot_terminal_TerminalNative_nativePaste(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jbyteArray data);
JNIEXPORT jint JNICALL Java_org_connectbot_terminal_TerminalNative_nativeGetCells(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jobject buffer, jint requests, jboolean compact);
JNIEXPORT jint JNICALL Java_org_connectbot_terminal_TerminalNative_nativeSetPaletteColors(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jintArray colors, jint count);
JNIEXPORT jint JNICALL Java_org_connectbot_terminal_TerminalNative_nativeSetDefaultColors(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jint fgColor, jint bgColor);
JNIEXPORT jint JNICALL Java_org_connectbot_terminal_TerminalNative_nativeSetBoldHighbright(
    JNIEnv* env, jobject thiz, jlong ptr, jobject callbacks, jboolean enabled);
}

namespace {

struct GlobalJniFixture {
    mock_jni::Environment env;
    GlobalJniFixture() {
        JNI_OnLoad(env.javaVM(), nullptr);
    }
    ~GlobalJniFixture() {
        JNI_OnUnload(env.javaVM(), nullptr);
    }
};

GlobalJniFixture& fixture() {
    static GlobalJniFixture instance;
    return instance;
}

} // namespace

extern "C" int LLVMFuzzerTestOneInput(const uint8_t* data, size_t size) {
    auto& env = fixture().env;
    env.clearState();

    FuzzedDataProvider fdp(data, size);

    const jint cursorShape = fdp.ConsumeIntegralInRange<jint>(0, 4);
    const jboolean cursorBlink = fdp.ConsumeBool() ? JNI_TRUE : JNI_FALSE;
    const jlong ptr = Java_org_connectbot_terminal_TerminalNative_nativeInit(
        env.jniEnv(), nullptr, env.callbacks(), cursorShape, cursorBlink);
    if (!ptr) return 0;

    int curRows = 24;
    int curCols = 80;

    // Configure fuzzed callback responses for inline images, OSC 8 hyperlinks, and scrollback pop.
    env.onTextFragment = [](jint kind, jint command, const uint8_t* data, size_t len,
                            bool /* initial */, bool final) -> jint {
        // Mirror Kotlin's OSC 8 contract: return 2 when a non-empty hyperlink URL is
        // opened so Terminal.cpp enables mScreenCallbacks.hyperlink_cells, and 1 when closed.
        if (kind == 0 && command == 8 && final) {
            const bool hasUrl = data && len > 1 && std::memchr(data, ';', len) != nullptr &&
                                data[len - 1] != ';';
            return hasUrl ? 2 : 1;
        }
        return 1;
    };

    env.onImageFragment = [&fdp](bool /* kitty */, const uint8_t* /* data */, size_t /* len */,
                                 bool /* initial */, bool final, int /* row */, int /* col */) -> jlong {
        if (!final || fdp.remaining_bytes() < 3) return 0;
        if (!fdp.ConsumeBool()) return -1; // decline image
        const jlong rows = fdp.ConsumeIntegralInRange<jlong>(0, 8);
        const jlong cols = fdp.ConsumeIntegralInRange<jlong>(0, 16);
        const jlong reserve = fdp.ConsumeBool() ? 1 : 0;
        return (rows << 32) | (cols << 1) | reserve;
    };

    env.onPopScrollback = [&fdp](int /* cols */, int /* start */, int count,
                                 mock_jni::Object* buf) -> jint {
        if (!buf || fdp.remaining_bytes() < 2 || !fdp.ConsumeBool()) return 0;
        constexpr int kCellStride = 20;
        constexpr int kCellBytes = kCellStride * sizeof(jint);
        const bool badWidth = fdp.ConsumeIntegralInRange<int>(0, 15) == 0;
        for (int i = 0; i < count && static_cast<size_t>((i + 1) * kCellBytes) <= buf->bytes.size(); ++i) {
            jint record[kCellStride]{};
            record[0] = 'a' + (i % 26);
            record[16] = badWidth ? fdp.ConsumeIntegralInRange<jint>(-1, 4) : 1;
            std::memcpy(buf->bytes.data() + i * kCellBytes, record, kCellBytes);
        }
        return 1;
    };

    for (int step = 0; step < 48 && fdp.remaining_bytes() > 0; ++step) {
        env.clearException();
        const uint8_t op = fdp.ConsumeIntegralInRange<uint8_t>(0, 10);
        switch (op) {
            case 0:
            case 1:
            case 2: {
                // nativeWriteInputArray (both valid and boundary/invalid slices)
                const std::string payload = fdp.ConsumeRandomLengthString(512);
                jbyteArray arr = env.makeByteArray(
                    reinterpret_cast<const uint8_t*>(payload.data()), payload.size());
                jint offset = 0;
                jint length = static_cast<jint>(payload.size());
                if (fdp.ConsumeIntegralInRange<int>(0, 15) == 0) {
                    offset = fdp.ConsumeIntegralInRange<jint>(-2, static_cast<jint>(payload.size()) + 2);
                    length = fdp.ConsumeIntegralInRange<jint>(-2, static_cast<jint>(payload.size()) + 2);
                }
                Java_org_connectbot_terminal_TerminalNative_nativeWriteInputArray(
                    env.jniEnv(), nullptr, ptr, env.callbacks(), arr, offset, length);
                env.freeRef(arr);
                break;
            }
            case 3: {
                // nativeWriteInputBuffer (direct ByteBuffer)
                const std::string payload = fdp.ConsumeRandomLengthString(256);
                jobject buf = env.makeDirectBuffer(
                    reinterpret_cast<const uint8_t*>(payload.data()), payload.size());
                jint length = static_cast<jint>(payload.size());
                if (fdp.ConsumeIntegralInRange<int>(0, 15) == 0) {
                    length = fdp.ConsumeIntegralInRange<jint>(-2, static_cast<jint>(payload.size()) + 4);
                }
                Java_org_connectbot_terminal_TerminalNative_nativeWriteInputBuffer(
                    env.jniEnv(), nullptr, ptr, env.callbacks(), buf, length);
                env.freeRef(buf);
                break;
            }
            case 4: {
                // nativeResize (including invalid dimensions and 1-column screens)
                const jint rows = fdp.ConsumeIntegralInRange<jint>(-1, 32);
                const jint cols = fdp.ConsumeIntegralInRange<jint>(-1, 100);
                if (Java_org_connectbot_terminal_TerminalNative_nativeResize(
                        env.jniEnv(), nullptr, ptr, env.callbacks(), rows, cols) == 0) {
                    curRows = rows;
                    curCols = cols;
                }
                break;
            }
            case 5: {
                // nativeGetCells (both compact and full, valid and invalid headers)
                const bool compact = fdp.ConsumeBool();
                const bool readOnly = fdp.ConsumeIntegralInRange<int>(0, 15) == 0;
                const size_t bufSize = fdp.ConsumeIntegralInRange<int>(0, 15) == 0 ? 128 : 64 * 1024;
                jobject buf = env.makeDirectBuffer(nullptr, bufSize, readOnly);
                auto* raw = reinterpret_cast<mock_jni::Object*>(buf);
                const jint requests = fdp.ConsumeIntegralInRange<jint>(-1, 16);
                if (requests > 0 && raw->bytes.size() >= static_cast<size_t>(requests) * 16) {
                    for (jint i = 0; i < requests; ++i) {
                        jint hdr[4] = {
                            fdp.ConsumeIntegralInRange<jint>(-1, curRows),
                            fdp.ConsumeIntegralInRange<jint>(-1, curCols),
                            fdp.ConsumeIntegralInRange<jint>(-1, curCols + 1),
                            0,
                        };
                        std::memcpy(raw->bytes.data() + i * 16, hdr, sizeof(hdr));
                    }
                }
                Java_org_connectbot_terminal_TerminalNative_nativeGetCells(
                    env.jniEnv(), nullptr, ptr, env.callbacks(), buf, requests,
                    compact ? JNI_TRUE : JNI_FALSE);
                env.freeRef(buf);
                break;
            }
            case 6: {
                Java_org_connectbot_terminal_TerminalNative_nativeDispatchKey(
                    env.jniEnv(), nullptr, ptr, env.callbacks(),
                    fdp.ConsumeIntegralInRange<jint>(0, 7),
                    fdp.ConsumeIntegralInRange<jint>(-2, 600));
                break;
            }
            case 7: {
                Java_org_connectbot_terminal_TerminalNative_nativeDispatchCharacter(
                    env.jniEnv(), nullptr, ptr, env.callbacks(),
                    fdp.ConsumeIntegralInRange<jint>(0, 7),
                    fdp.ConsumeIntegral<jint>());
                break;
            }
            case 8: {
                const std::string text = fdp.ConsumeRandomLengthString(128);
                jbyteArray arr = env.makeByteArray(
                    reinterpret_cast<const uint8_t*>(text.data()), text.size());
                Java_org_connectbot_terminal_TerminalNative_nativePaste(
                    env.jniEnv(), nullptr, ptr, env.callbacks(), arr);
                env.freeRef(arr);
                break;
            }
            case 9: {
                const size_t n = fdp.ConsumeIntegralInRange<size_t>(0, 20);
                std::vector<jint> colors(n);
                for (size_t i = 0; i < n; ++i) {
                    colors[i] = fdp.ConsumeIntegral<jint>();
                }
                jintArray arr = env.makeIntArray(colors.data(), colors.size());
                const jint count = fdp.ConsumeIntegralInRange<jint>(-1, 20);
                Java_org_connectbot_terminal_TerminalNative_nativeSetPaletteColors(
                    env.jniEnv(), nullptr, ptr, env.callbacks(), arr, count);
                env.freeRef(arr);
                break;
            }
            case 10: {
                Java_org_connectbot_terminal_TerminalNative_nativeSetDefaultColors(
                    env.jniEnv(), nullptr, ptr, env.callbacks(),
                    fdp.ConsumeIntegral<jint>(), fdp.ConsumeIntegral<jint>());
                Java_org_connectbot_terminal_TerminalNative_nativeSetBoldHighbright(
                    env.jniEnv(), nullptr, ptr, env.callbacks(),
                    fdp.ConsumeBool() ? JNI_TRUE : JNI_FALSE);
                break;
            }
        }
    }

    env.clearException();
    Java_org_connectbot_terminal_TerminalNative_nativeDestroy(env.jniEnv(), nullptr, ptr);
    return 0;
}
