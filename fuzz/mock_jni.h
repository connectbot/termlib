/*
 * Lightweight in-process mock JNIEnv / JavaVM for native libFuzzer harnesses.
 *
 * Allocates exact-sized heap buffers for byte arrays, int arrays, and direct
 * ByteBuffers so AddressSanitizer detects out-of-bounds reads/writes across
 * the JNI boundary without JVM startup or signal-handler overhead.
 */
#ifndef TERMLIB_FUZZ_MOCK_JNI_H
#define TERMLIB_FUZZ_MOCK_JNI_H

#include <jni.h>

#include <algorithm>
#include <cstdarg>
#include <cstdint>
#include <cstring>
#include <functional>
#include <string>
#include <unordered_set>
#include <vector>

namespace mock_jni {

struct Object {
    enum class Kind {
        Class,
        Generic,
        ByteArray,
        IntArray,
        DirectBuffer,
    };

    Kind kind;
    std::string name;
    std::vector<uint8_t> bytes;
    std::vector<jint> ints;
    bool readOnly = false;
    int refCount = 1;
};

struct MethodID {
    std::string name;
    std::string sig;
};

class Environment {
public:
    std::function<jlong(bool kitty, const uint8_t* data, size_t len, bool initial, bool final, int row, int col)>
        onImageFragment;
    std::function<jint(jint kind, jint command, const uint8_t* data, size_t len, bool initial, bool final)>
        onTextFragment;
    std::function<jint(int cols, int start, int count, Object* buffer)> onPopScrollback;
    std::function<bool()> shouldThrowOnCallback;

    Environment() {
        std::memset(&nativeFns_, 0, sizeof(nativeFns_));
        std::memset(&invokeFns_, 0, sizeof(invokeFns_));

        nativeFns_.FindClass = &findClass;
        nativeFns_.ThrowNew = &throwNew;
        nativeFns_.ExceptionCheck = &exceptionCheck;
        nativeFns_.NewGlobalRef = &newGlobalRef;
        nativeFns_.DeleteGlobalRef = &deleteGlobalRef;
        nativeFns_.DeleteLocalRef = &deleteLocalRef;
        nativeFns_.NewObject = &newObject;
        nativeFns_.NewObjectV = &newObjectV;
        nativeFns_.GetMethodID = &getMethodID;
        nativeFns_.CallObjectMethod = &callObjectMethod;
        nativeFns_.CallObjectMethodV = &callObjectMethodV;
        nativeFns_.CallBooleanMethod = &callBooleanMethod;
        nativeFns_.CallBooleanMethodV = &callBooleanMethodV;
        nativeFns_.CallIntMethod = &callIntMethod;
        nativeFns_.CallIntMethodV = &callIntMethodV;
        nativeFns_.CallLongMethod = &callLongMethod;
        nativeFns_.CallLongMethodV = &callLongMethodV;
        nativeFns_.CallVoidMethod = &callVoidMethod;
        nativeFns_.CallVoidMethodV = &callVoidMethodV;
        nativeFns_.GetArrayLength = &getArrayLength;
        nativeFns_.NewByteArray = &newByteArray;
        nativeFns_.GetByteArrayElements = &getByteArrayElements;
        nativeFns_.ReleaseByteArrayElements = &releaseByteArrayElements;
        nativeFns_.GetByteArrayRegion = &getByteArrayRegion;
        nativeFns_.GetIntArrayRegion = &getIntArrayRegion;
        nativeFns_.SetByteArrayRegion = &setByteArrayRegion;
        nativeFns_.GetDirectBufferAddress = &getDirectBufferAddress;
        nativeFns_.GetDirectBufferCapacity = &getDirectBufferCapacity;

        invokeFns_.GetEnv = &getEnv;

        envHolder_.env.functions = &nativeFns_;
        envHolder_.owner = this;
        vmHolder_.vm.functions = &invokeFns_;
        vmHolder_.owner = this;

        cellBuffer_ = allocObject(Object::Kind::DirectBuffer);
        cellBuffer_->bytes.assign(64 * 1024, 0);
        callbacksObj_ = allocObject(Object::Kind::Generic);
    }

    ~Environment() {
        clearState();
        release(cellBuffer_);
        release(callbacksObj_);
        for (MethodID* mid : methodIds_) {
            delete mid;
        }
        // Clean up any leaked objects so LSan reports only real library leaks.
        std::vector<Object*> remaining(liveObjects_.begin(), liveObjects_.end());
        for (Object* obj : remaining) {
            delete obj;
        }
    }

    JNIEnv* jniEnv() { return &envHolder_.env; }
    JavaVM* javaVM() { return &vmHolder_.vm; }
    jobject callbacks() { return reinterpret_cast<jobject>(callbacksObj_); }
    Object* cellBuffer() { return cellBuffer_; }

    void clearException() { hasException_ = false; }
    bool hasException() const { return hasException_; }

    void clearState() {
        hasException_ = false;
        cellBuffer_->readOnly = false;
        std::fill(cellBuffer_->bytes.begin(), cellBuffer_->bytes.end(), 0);
        onImageFragment = nullptr;
        onTextFragment = nullptr;
        onPopScrollback = nullptr;
        shouldThrowOnCallback = nullptr;
    }

    jbyteArray makeByteArray(const uint8_t* data, size_t len) {
        Object* obj = allocObject(Object::Kind::ByteArray);
        obj->bytes.assign(data, data + len);
        return reinterpret_cast<jbyteArray>(obj);
    }

    jintArray makeIntArray(const jint* data, size_t len) {
        Object* obj = allocObject(Object::Kind::IntArray);
        obj->ints.assign(data, data + len);
        return reinterpret_cast<jintArray>(obj);
    }

    jobject makeDirectBuffer(const uint8_t* data, size_t len, bool readOnly = false) {
        Object* obj = allocObject(Object::Kind::DirectBuffer);
        if (data && len) {
            obj->bytes.assign(data, data + len);
        } else {
            obj->bytes.assign(len, 0);
        }
        obj->readOnly = readOnly;
        return reinterpret_cast<jobject>(obj);
    }

    void freeRef(jobject ref) {
        if (ref) release(reinterpret_cast<Object*>(ref));
    }

private:
    struct EnvHolder {
        JNIEnv env;
        Environment* owner;
    };
    struct VMHolder {
        JavaVM vm;
        Environment* owner;
    };

    static Environment* self(JNIEnv* env) {
        return reinterpret_cast<EnvHolder*>(env)->owner;
    }
    static Environment* self(JavaVM* vm) {
        return reinterpret_cast<VMHolder*>(vm)->owner;
    }

    Object* allocObject(Object::Kind kind, std::string name = {}) {
        auto* obj = new Object();
        obj->kind = kind;
        obj->name = std::move(name);
        liveObjects_.insert(obj);
        return obj;
    }

    void retain(Object* obj) {
        if (obj) ++obj->refCount;
    }

    void release(Object* obj) {
        if (!obj) return;
        if (--obj->refCount <= 0) {
            liveObjects_.erase(obj);
            delete obj;
        }
    }

    static jint JNICALL getEnv(JavaVM* vm, void** penv, jint /* version */) {
        *penv = self(vm)->jniEnv();
        return JNI_OK;
    }

    static jclass JNICALL findClass(JNIEnv* env, const char* name) {
        return reinterpret_cast<jclass>(self(env)->allocObject(Object::Kind::Class, name ? name : ""));
    }

    static jint JNICALL throwNew(JNIEnv* env, jclass /* clazz */, const char* /* msg */) {
        self(env)->hasException_ = true;
        return 0;
    }

    static jboolean JNICALL exceptionCheck(JNIEnv* env) {
        return self(env)->hasException_ ? JNI_TRUE : JNI_FALSE;
    }

    static jobject JNICALL newGlobalRef(JNIEnv* env, jobject ref) {
        auto* obj = reinterpret_cast<Object*>(ref);
        self(env)->retain(obj);
        return ref;
    }

    static void JNICALL deleteGlobalRef(JNIEnv* env, jobject ref) {
        self(env)->release(reinterpret_cast<Object*>(ref));
    }

    static void JNICALL deleteLocalRef(JNIEnv* env, jobject ref) {
        self(env)->release(reinterpret_cast<Object*>(ref));
    }

    static jmethodID JNICALL getMethodID(JNIEnv* env, jclass /* clazz */, const char* name, const char* sig) {
        auto* mid = new MethodID{name ? name : "", sig ? sig : ""};
        self(env)->methodIds_.push_back(mid);
        return reinterpret_cast<jmethodID>(mid);
    }

    static jobject JNICALL newObjectV(JNIEnv* env, jclass /* clazz */, jmethodID /* mid */, va_list /* args */) {
        return reinterpret_cast<jobject>(self(env)->allocObject(Object::Kind::Generic));
    }

    static jobject JNICALL newObject(JNIEnv* env, jclass clazz, jmethodID mid, ...) {
        va_list args;
        va_start(args, mid);
        jobject res = newObjectV(env, clazz, mid, args);
        va_end(args);
        return res;
    }

    static jobject JNICALL callObjectMethodV(JNIEnv* env, jobject /* obj */, jmethodID mid, va_list /* args */) {
        auto* s = self(env);
        auto* m = reinterpret_cast<MethodID*>(mid);
        if (m && m->name == "cellBuffer") {
            s->retain(s->cellBuffer_);
            return reinterpret_cast<jobject>(s->cellBuffer_);
        }
        return nullptr;
    }

    static jobject JNICALL callObjectMethod(JNIEnv* env, jobject obj, jmethodID mid, ...) {
        va_list args;
        va_start(args, mid);
        jobject res = callObjectMethodV(env, obj, mid, args);
        va_end(args);
        return res;
    }

    static jboolean JNICALL callBooleanMethodV(JNIEnv* /* env */, jobject obj, jmethodID mid, va_list /* args */) {
        auto* m = reinterpret_cast<MethodID*>(mid);
        auto* o = reinterpret_cast<Object*>(obj);
        if (m && m->name == "isReadOnly" && o) {
            return o->readOnly ? JNI_TRUE : JNI_FALSE;
        }
        return JNI_FALSE;
    }

    static jboolean JNICALL callBooleanMethod(JNIEnv* env, jobject obj, jmethodID mid, ...) {
        va_list args;
        va_start(args, mid);
        jboolean res = callBooleanMethodV(env, obj, mid, args);
        va_end(args);
        return res;
    }

    static jint JNICALL callIntMethodV(JNIEnv* env, jobject /* obj */, jmethodID mid, va_list args) {
        auto* s = self(env);
        if (s->shouldThrowOnCallback && s->shouldThrowOnCallback()) {
            s->hasException_ = true;
            return 0;
        }
        auto* m = reinterpret_cast<MethodID*>(mid);
        if (m && m->name == "popScrollbackLine" && s->onPopScrollback) {
            jint cols = va_arg(args, jint);
            jint start = va_arg(args, jint);
            jint count = va_arg(args, jint);
            jobject buf = va_arg(args, jobject);
            return s->onPopScrollback(cols, start, count, reinterpret_cast<Object*>(buf));
        }
        if (m && m->name == "onTextFragment" && s->onTextFragment) {
            jint kind = va_arg(args, jint);
            jint command = va_arg(args, jint);
            auto* arr = reinterpret_cast<Object*>(va_arg(args, jobject));
            bool initial = va_arg(args, int) != 0;
            bool final = va_arg(args, int) != 0;
            (void)va_arg(args, jint); // row
            (void)va_arg(args, jint); // col
            const uint8_t* ptr = arr && !arr->bytes.empty() ? arr->bytes.data() : nullptr;
            size_t len = arr ? arr->bytes.size() : 0;
            return s->onTextFragment(kind, command, ptr, len, initial, final);
        }
        return 1;
    }

    static jint JNICALL callIntMethod(JNIEnv* env, jobject obj, jmethodID mid, ...) {
        va_list args;
        va_start(args, mid);
        jint res = callIntMethodV(env, obj, mid, args);
        va_end(args);
        return res;
    }

    static jlong JNICALL callLongMethodV(JNIEnv* env, jobject /* obj */, jmethodID mid, va_list args) {
        auto* s = self(env);
        if (s->shouldThrowOnCallback && s->shouldThrowOnCallback()) {
            s->hasException_ = true;
            return 0;
        }
        auto* m = reinterpret_cast<MethodID*>(mid);
        if (m && m->name == "onImageFragment" && s->onImageFragment) {
            bool kitty = va_arg(args, int) != 0;
            auto* arr = reinterpret_cast<Object*>(va_arg(args, jobject));
            bool initial = va_arg(args, int) != 0;
            bool final = va_arg(args, int) != 0;
            int row = va_arg(args, int);
            int col = va_arg(args, int);
            const uint8_t* ptr = arr && !arr->bytes.empty() ? arr->bytes.data() : nullptr;
            size_t len = arr ? arr->bytes.size() : 0;
            return s->onImageFragment(kitty, ptr, len, initial, final, row, col);
        }
        return 0;
    }

    static jlong JNICALL callLongMethod(JNIEnv* env, jobject obj, jmethodID mid, ...) {
        va_list args;
        va_start(args, mid);
        jlong res = callLongMethodV(env, obj, mid, args);
        va_end(args);
        return res;
    }

    static void JNICALL callVoidMethodV(JNIEnv* env, jobject /* obj */, jmethodID /* mid */, va_list /* args */) {
        auto* s = self(env);
        if (s->shouldThrowOnCallback && s->shouldThrowOnCallback()) {
            s->hasException_ = true;
        }
    }

    static void JNICALL callVoidMethod(JNIEnv* env, jobject obj, jmethodID mid, ...) {
        va_list args;
        va_start(args, mid);
        callVoidMethodV(env, obj, mid, args);
        va_end(args);
    }

    static jsize JNICALL getArrayLength(JNIEnv* /* env */, jarray array) {
        auto* obj = reinterpret_cast<Object*>(array);
        if (!obj) return 0;
        if (obj->kind == Object::Kind::IntArray) return static_cast<jsize>(obj->ints.size());
        return static_cast<jsize>(obj->bytes.size());
    }

    static jbyteArray JNICALL newByteArray(JNIEnv* env, jsize len) {
        if (len < 0) {
            self(env)->hasException_ = true;
            return nullptr;
        }
        Object* obj = self(env)->allocObject(Object::Kind::ByteArray);
        obj->bytes.assign(static_cast<size_t>(len), 0);
        return reinterpret_cast<jbyteArray>(obj);
    }

    static jbyte* JNICALL getByteArrayElements(JNIEnv* /* env */, jbyteArray array, jboolean* isCopy) {
        auto* obj = reinterpret_cast<Object*>(array);
        if (isCopy) *isCopy = JNI_TRUE;
        if (!obj) return nullptr;
        // Allocate an exact-sized copy so ASan traps any OOB read past size.
        auto* copy = new jbyte[std::max<size_t>(1, obj->bytes.size())];
        if (!obj->bytes.empty()) {
            std::memcpy(copy, obj->bytes.data(), obj->bytes.size());
        }
        return copy;
    }

    static void JNICALL releaseByteArrayElements(JNIEnv* /* env */, jbyteArray /* array */, jbyte* elems, jint /* mode */) {
        delete[] elems;
    }

    static void JNICALL getByteArrayRegion(JNIEnv* env, jbyteArray array, jsize start, jsize len, jbyte* buf) {
        auto* obj = reinterpret_cast<Object*>(array);
        if (!obj || start < 0 || len < 0 || static_cast<size_t>(start) + static_cast<size_t>(len) > obj->bytes.size()) {
            self(env)->hasException_ = true;
            return;
        }
        if (len > 0) {
            std::memcpy(buf, obj->bytes.data() + start, static_cast<size_t>(len));
        }
    }

    static void JNICALL getIntArrayRegion(JNIEnv* env, jintArray array, jsize start, jsize len, jint* buf) {
        auto* obj = reinterpret_cast<Object*>(array);
        if (!obj || start < 0 || len < 0 || static_cast<size_t>(start) + static_cast<size_t>(len) > obj->ints.size()) {
            self(env)->hasException_ = true;
            return;
        }
        if (len > 0) {
            std::memcpy(buf, obj->ints.data() + start, static_cast<size_t>(len) * sizeof(jint));
        }
    }

    static void JNICALL setByteArrayRegion(JNIEnv* env, jbyteArray array, jsize start, jsize len, const jbyte* buf) {
        auto* obj = reinterpret_cast<Object*>(array);
        if (!obj || start < 0 || len < 0 || static_cast<size_t>(start) + static_cast<size_t>(len) > obj->bytes.size()) {
            self(env)->hasException_ = true;
            return;
        }
        if (len > 0) {
            std::memcpy(obj->bytes.data() + start, buf, static_cast<size_t>(len));
        }
    }

    static void* JNICALL getDirectBufferAddress(JNIEnv* /* env */, jobject buf) {
        auto* obj = reinterpret_cast<Object*>(buf);
        if (!obj || obj->kind != Object::Kind::DirectBuffer || obj->bytes.empty()) return nullptr;
        return obj->bytes.data();
    }

    static jlong JNICALL getDirectBufferCapacity(JNIEnv* /* env */, jobject buf) {
        auto* obj = reinterpret_cast<Object*>(buf);
        if (!obj || obj->kind != Object::Kind::DirectBuffer) return -1;
        return static_cast<jlong>(obj->bytes.size());
    }

    JNINativeInterface_ nativeFns_;
    JNIInvokeInterface_ invokeFns_;
    EnvHolder envHolder_;
    VMHolder vmHolder_;
    Object* cellBuffer_ = nullptr;
    Object* callbacksObj_ = nullptr;
    bool hasException_ = false;
    std::vector<MethodID*> methodIds_;
    std::unordered_set<Object*> liveObjects_;
};

} // namespace mock_jni

#endif // TERMLIB_FUZZ_MOCK_JNI_H
