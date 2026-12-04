#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>

#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>

#define LOG_TAG "sena_bridge"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

// ---------------------------------------------------------------------------
// sena_android_* C ABI (see sena-rs: platform/android/app/src/main/cpp/include/sena.h)
//
// sena-rs has no GPU path on Android: sena_android_create discards the
// ANativeWindow*, so the JNI bridge hands over a null window and the host pulls
// RGBA frames through copyFrame. init_context / create / step / ... are
// resolved from the absolute path of the extracted runtime pack (librfvp
// pattern); sena_host_key / sena_host_mouse_button are optional extras.
// ---------------------------------------------------------------------------

using init_context_fn_t = void (*)(void* java_vm_ptr, void* context_ptr);
using create_fn_t = void* (*)(void* native_window_ptr,
                              uint32_t surface_width_px,
                              uint32_t surface_height_px,
                              double native_scale_factor,
                              const char* game_dir_utf8,
                              const char* nls_utf8,
                              const char* lang_utf8);
using messagebox_callback_fn_t = void (*)(void* user_data,
                                          uint64_t request_id,
                                          int32_t kind,
                                          const char* title_utf8,
                                          const char* message_utf8);
using set_messagebox_callback_fn_t = void (*)(void* handle,
                                              messagebox_callback_fn_t callback,
                                              void* user_data);
using submit_messagebox_result_fn_t = void (*)(void* handle, uint64_t request_id, int64_t value);
using step_fn_t = int32_t (*)(void* handle, uint32_t dt_ms);
using resize_fn_t = void (*)(void* handle, uint32_t surface_width_px, uint32_t surface_height_px);
using frame_rgba_fn_t = const uint8_t* (*)(void* handle);
using frame_dimension_fn_t = uint32_t (*)(void* handle);
using frame_generation_fn_t = uint64_t (*)(void* handle);
using touch_fn_t = void (*)(void* handle, int32_t phase, double x_px, double y_px);
using destroy_fn_t = void (*)(void* handle);
using set_audio_paused_fn_t = int32_t (*)(void* handle, int32_t paused);
using key_fn_t = void (*)(void* handle, const char* key_utf8, int32_t pressed);
using mouse_button_fn_t = void (*)(void* handle, uint32_t button, int32_t pressed);

struct SenaApi {
    init_context_fn_t init_context = nullptr;
    create_fn_t create = nullptr;
    set_messagebox_callback_fn_t set_messagebox_callback = nullptr;
    submit_messagebox_result_fn_t submit_messagebox_result = nullptr;
    step_fn_t step = nullptr;
    resize_fn_t resize = nullptr;
    frame_rgba_fn_t frame_rgba = nullptr;
    frame_dimension_fn_t frame_width = nullptr;
    frame_dimension_fn_t frame_height = nullptr;
    frame_generation_fn_t frame_generation = nullptr;
    touch_fn_t touch = nullptr;
    destroy_fn_t destroy = nullptr;
    set_audio_paused_fn_t set_audio_paused = nullptr;
    // Optional: absent builds degrade to touch-only input.
    key_fn_t key = nullptr;
    mouse_button_fn_t mouse_button = nullptr;
    bool ready = false;
};

static SenaApi g_api;
static std::once_flag g_api_once;
static void* g_lib_handle = nullptr;
// The host initializes the engine on the Activity UI thread. Android context lasts for the process.
static jobject g_android_context = nullptr;

// Absolute path of libsena.so (extracted runtime pack); supplied by Java before
// the first native call. Empty keeps the plain soname lookup for lib/ builds.
static std::mutex g_engine_library_path_mutex;
static std::string g_engine_library_path;

static std::string engine_library_path() {
    std::lock_guard<std::mutex> lock(g_engine_library_path_mutex);
    return g_engine_library_path;
}

static void set_engine_library_path(const std::string& path) {
    std::lock_guard<std::mutex> lock(g_engine_library_path_mutex);
    g_engine_library_path = path;
}

static JavaVM* g_java_vm = nullptr;

static void* load_symbol(const char* sym) {
    void* p = dlsym(g_lib_handle, sym);
    if (!p) {
        LOGE("dlsym failed: %s (%s)", sym, dlerror());
    }
    return p;
}

static void load_api_once() {
    std::call_once(g_api_once, []() {
        const std::string configured = engine_library_path();
        const char* library = configured.empty() ? "libsena.so" : configured.c_str();
        g_lib_handle = dlopen(library, RTLD_NOW);
        if (!g_lib_handle) {
            LOGE("dlopen %s failed: %s", library, dlerror());
            return;
        }
        g_api.init_context =
            reinterpret_cast<init_context_fn_t>(load_symbol("sena_android_init_context"));
        g_api.create = reinterpret_cast<create_fn_t>(load_symbol("sena_android_create"));
        g_api.set_messagebox_callback = reinterpret_cast<set_messagebox_callback_fn_t>(
            load_symbol("sena_android_set_native_messagebox_callback"));
        g_api.submit_messagebox_result = reinterpret_cast<submit_messagebox_result_fn_t>(
            load_symbol("sena_android_submit_messagebox_result"));
        g_api.step = reinterpret_cast<step_fn_t>(load_symbol("sena_android_step"));
        g_api.resize = reinterpret_cast<resize_fn_t>(load_symbol("sena_android_resize"));
        g_api.frame_rgba = reinterpret_cast<frame_rgba_fn_t>(load_symbol("sena_android_frame_rgba"));
        g_api.frame_width =
            reinterpret_cast<frame_dimension_fn_t>(load_symbol("sena_android_frame_width"));
        g_api.frame_height =
            reinterpret_cast<frame_dimension_fn_t>(load_symbol("sena_android_frame_height"));
        g_api.frame_generation = reinterpret_cast<frame_generation_fn_t>(
            load_symbol("sena_android_frame_generation"));
        g_api.touch = reinterpret_cast<touch_fn_t>(load_symbol("sena_android_touch"));
        g_api.destroy = reinterpret_cast<destroy_fn_t>(load_symbol("sena_android_destroy"));
        g_api.set_audio_paused =
            reinterpret_cast<set_audio_paused_fn_t>(load_symbol("sena_host_set_audio_paused"));

        g_api.key = reinterpret_cast<key_fn_t>(load_symbol("sena_host_key"));
        g_api.mouse_button =
            reinterpret_cast<mouse_button_fn_t>(load_symbol("sena_host_mouse_button"));

        g_api.ready = g_api.init_context && g_api.create && g_api.set_messagebox_callback &&
                      g_api.submit_messagebox_result && g_api.step && g_api.resize &&
                      g_api.frame_rgba && g_api.frame_width && g_api.frame_height &&
                      g_api.frame_generation && g_api.touch &&
                      g_api.destroy && g_api.set_audio_paused;
        if (!g_api.ready) {
            LOGE("missing one or more required sena_android_*/sena_host_set_audio_paused symbols");
        }
        if (!g_api.key || !g_api.mouse_button) {
            LOGW("sena_host_key/sena_host_mouse_button missing; keyboard and right click stay disabled");
        }
        LOGI("sena_* symbols resolved (core=%d)", g_api.ready ? 1 : 0);
    });
}

static std::string jstring_to_string(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return std::string();
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return std::string();
    }
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

// ---------------------------------------------------------------------------
// Messagebox callback: one Java listener per process (single :sena host).
// The pinned engine calls back synchronously inside step on the Activity UI thread.
// Java posts result submission until step returns.
// ---------------------------------------------------------------------------

static std::mutex g_callback_mutex;
static jobject g_callback_ref = nullptr;
static jmethodID g_callback_method = nullptr;
static jlong g_callback_handle = 0;

static void bridge_messagebox_callback(void*, uint64_t request_id, int32_t kind,
                                       const char* title_utf8, const char* message_utf8) {
    JavaVM* vm = g_java_vm;
    if (vm == nullptr) {
        LOGW("messagebox callback without JavaVM; dropped");
        return;
    }
    JNIEnv* env = nullptr;
    bool attached = false;
    const jint state = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (state == JNI_EDETACHED) {
        if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
            LOGE("messagebox callback: AttachCurrentThread failed");
            return;
        }
        attached = true;
    } else if (state != JNI_OK) {
        LOGE("messagebox callback: GetEnv failed (%d)", state);
        return;
    }
    jobject callback = nullptr;
    jmethodID method = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_callback_mutex);
        if (g_callback_ref != nullptr) callback = env->NewLocalRef(g_callback_ref);
        method = g_callback_method;
    }
    if (callback != nullptr && method != nullptr) {
        jstring title = env->NewStringUTF(title_utf8 != nullptr ? title_utf8 : "");
        jstring message = title == nullptr ? nullptr
            : env->NewStringUTF(message_utf8 != nullptr ? message_utf8 : "");
        if (message != nullptr) {
            env->CallVoidMethod(callback, method, static_cast<jlong>(request_id),
                                static_cast<jint>(kind), title, message);
        } else {
            LOGE("messagebox callback: NewStringUTF failed");
        }
        if (message != nullptr) env->DeleteLocalRef(message);
        if (title != nullptr) env->DeleteLocalRef(title);
    }
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
    if (callback != nullptr) env->DeleteLocalRef(callback);
    if (attached) {
        vm->DetachCurrentThread();
    }
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_java_vm = vm;
    return JNI_VERSION_1_6;
}

/** Absolute path of libsena.so (extracted runtime pack); must precede any other native call. */
extern "C" JNIEXPORT void JNICALL
Java_com_core_sena_NativeSena_nativeSetEngineLibraryPath(JNIEnv* env, jclass, jstring path) {
    set_engine_library_path(jstring_to_string(env, path));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_core_sena_NativeSena_nativeInitAndroidContext(JNIEnv* env, jclass, jobject app_context) {
    if (g_android_context != nullptr) return JNI_TRUE;
    if (g_java_vm == nullptr) {
        env->GetJavaVM(&g_java_vm);
    }
    load_api_once();
    if (g_api.init_context == nullptr) {
        LOGE("nativeInitAndroidContext: sena_android_init_context unavailable");
        return JNI_FALSE;
    }
    if (app_context == nullptr) {
        LOGW("nativeInitAndroidContext: null context");
        return JNI_FALSE;
    }
    // sena-rs keeps this reference for the process lifetime (GlobalRef required).
    g_android_context = env->NewGlobalRef(app_context);
    if (g_android_context == nullptr) {
        LOGE("nativeInitAndroidContext: NewGlobalRef failed");
        return JNI_FALSE;
    }
    g_api.init_context(reinterpret_cast<void*>(g_java_vm), reinterpret_cast<void*>(g_android_context));
    LOGI("sena android context initialized");
    return JNI_TRUE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_core_sena_NativeSena_nativeCreate(JNIEnv* env, jclass, jstring game_root, jstring nls,
                                           jstring lang, jint width, jint height) {
    load_api_once();
    if (!g_api.ready) {
        LOGE("nativeCreate: engine symbols unavailable");
        return 0;
    }
    std::string dir = jstring_to_string(env, game_root);
    if (dir.empty()) {
        LOGE("nativeCreate: empty game root");
        return 0;
    }
    std::string nls_value = jstring_to_string(env, nls);
    std::string lang_value = jstring_to_string(env, lang);
    void* handle = g_api.create(nullptr, static_cast<uint32_t>(width > 0 ? width : 1),
                                static_cast<uint32_t>(height > 0 ? height : 1), 1.0, dir.c_str(),
                                nls_value.empty() ? nullptr : nls_value.c_str(),
                                lang_value.empty() ? nullptr : lang_value.c_str());
    if (handle == nullptr) {
        LOGE("nativeCreate: engine returned null handle");
        return 0;
    }
    return reinterpret_cast<jlong>(handle);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_core_sena_NativeSena_nativeStep(JNIEnv*, jclass, jlong handle, jint dt_ms) {
    if (g_api.step == nullptr || handle == 0) {
        return 1;
    }
    return g_api.step(reinterpret_cast<void*>(handle), static_cast<uint32_t>(dt_ms > 0 ? dt_ms : 0));
}

extern "C" JNIEXPORT void JNICALL
Java_com_core_sena_NativeSena_nativeResize(JNIEnv*, jclass, jlong handle, jint width, jint height) {
    if (g_api.resize == nullptr || handle == 0 || width <= 0 || height <= 0) return;
    g_api.resize(reinterpret_cast<void*>(handle), static_cast<uint32_t>(width), static_cast<uint32_t>(height));
}

extern "C" JNIEXPORT void JNICALL
Java_com_core_sena_NativeSena_nativeTouch(JNIEnv*, jclass, jlong handle, jint phase, jfloat x,
                                          jfloat y) {
    if (g_api.touch == nullptr || handle == 0) {
        return;
    }
    g_api.touch(reinterpret_cast<void*>(handle), phase, static_cast<double>(x),
                static_cast<double>(y));
}

extern "C" JNIEXPORT void JNICALL
Java_com_core_sena_NativeSena_nativeDestroy(JNIEnv* env, jclass, jlong handle) {
    if (handle == 0) {
        return;
    }
    load_api_once();
    // Unregister and release the listener before the engine drops the handle.
    jobject callback = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_callback_mutex);
        if (g_callback_handle == handle) {
            callback = g_callback_ref;
            g_callback_ref = nullptr;
            g_callback_method = nullptr;
            g_callback_handle = 0;
        }
    }
    if (callback != nullptr) {
        if (g_api.set_messagebox_callback != nullptr) {
            g_api.set_messagebox_callback(reinterpret_cast<void*>(handle), nullptr, nullptr);
        }
        env->DeleteGlobalRef(callback);
    }
    if (g_api.destroy == nullptr) {
        return;
    }
    g_api.destroy(reinterpret_cast<void*>(handle));
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_core_sena_NativeSena_nativeFrameGeneration(JNIEnv*, jclass, jlong handle) {
    if (g_api.frame_generation == nullptr || handle == 0) {
        return 0;
    }
    return static_cast<jlong>(g_api.frame_generation(reinterpret_cast<void*>(handle)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_core_sena_NativeSena_nativeFrameWidth(JNIEnv*, jclass, jlong handle) {
    if (g_api.frame_width == nullptr || handle == 0) {
        return 0;
    }
    return static_cast<jint>(g_api.frame_width(reinterpret_cast<void*>(handle)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_core_sena_NativeSena_nativeFrameHeight(JNIEnv*, jclass, jlong handle) {
    if (g_api.frame_height == nullptr || handle == 0) {
        return 0;
    }
    return static_cast<jint>(g_api.frame_height(reinterpret_cast<void*>(handle)));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_core_sena_NativeSena_nativeCopyFrame(JNIEnv* env, jclass, jlong handle,
                                              jobject buffer) {
    if (g_api.frame_rgba == nullptr || g_api.frame_width == nullptr ||
        g_api.frame_height == nullptr || handle == 0 || buffer == nullptr) {
        return JNI_FALSE;
    }
    const uint8_t* pixels = g_api.frame_rgba(reinterpret_cast<void*>(handle));
    if (pixels == nullptr) {
        return JNI_FALSE;
    }
    const uint32_t width = g_api.frame_width(reinterpret_cast<void*>(handle));
    const uint32_t height = g_api.frame_height(reinterpret_cast<void*>(handle));
    if (width == 0 || height == 0) {
        return JNI_FALSE;
    }
    void* destination = env->GetDirectBufferAddress(buffer);
    const jlong capacity = env->GetDirectBufferCapacity(buffer);
    if (destination == nullptr || capacity < 0 || static_cast<uint64_t>(capacity) / 4 / height < width) {
        LOGE("nativeCopyFrame: direct buffer too small for %ux%u", width, height);
        return JNI_FALSE;
    }
    const size_t expected = static_cast<size_t>(width) * height * 4u;
    memcpy(destination, pixels, expected);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_core_sena_NativeSena_nativeSubmitMessageboxResult(JNIEnv*, jclass, jlong handle,
                                                           jlong request_id, jlong value) {
    if (g_api.submit_messagebox_result == nullptr || handle == 0) {
        return JNI_FALSE;
    }
    g_api.submit_messagebox_result(reinterpret_cast<void*>(handle),
                                   static_cast<uint64_t>(request_id), static_cast<int64_t>(value));
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_core_sena_NativeSena_nativeSetMessageboxCallback(JNIEnv* env, jclass, jlong handle,
                                                          jobject callback) {
    if (handle == 0) {
        LOGW("nativeSetMessageboxCallback: null handle");
        return;
    }
    load_api_once();
    if (g_java_vm == nullptr) {
        env->GetJavaVM(&g_java_vm);
    }
    jobject previous = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_callback_mutex);
        previous = g_callback_ref;
        g_callback_ref = nullptr;
        g_callback_method = nullptr;
        g_callback_handle = 0;
    }
    if (g_api.set_messagebox_callback != nullptr) {
        // Stop engine-side delivery before releasing the previous listener.
        g_api.set_messagebox_callback(reinterpret_cast<void*>(handle), nullptr, nullptr);
    }
    if (previous != nullptr) {
        env->DeleteGlobalRef(previous);
    }
    if (callback == nullptr) {
        return;
    }
    jobject global = env->NewGlobalRef(callback);
    if (global == nullptr) {
        LOGE("nativeSetMessageboxCallback: NewGlobalRef failed");
        return;
    }
    jclass cls = env->GetObjectClass(callback);
    jmethodID method = nullptr;
    if (cls != nullptr) {
        method =
            env->GetMethodID(cls, "onMessage", "(JILjava/lang/String;Ljava/lang/String;)V");
        env->DeleteLocalRef(cls);
    }
    if (method == nullptr) {
        LOGE("nativeSetMessageboxCallback: missing onMessage(JILjava/lang/String;Ljava/lang/String;)V");
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
        env->DeleteGlobalRef(global);
        return;
    }
    {
        std::lock_guard<std::mutex> lock(g_callback_mutex);
        g_callback_ref = global;
        g_callback_method = method;
        g_callback_handle = handle;
    }
    if (g_api.set_messagebox_callback == nullptr) {
        LOGW("nativeSetMessageboxCallback: symbol unavailable; engine uses default behaviour");
        return;
    }
    g_api.set_messagebox_callback(reinterpret_cast<void*>(handle), &bridge_messagebox_callback,
                                  nullptr);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_core_sena_NativeSena_nativeSetAudioPaused(JNIEnv*, jclass, jlong handle,
                                                   jboolean paused) {
    if (g_api.set_audio_paused == nullptr || handle == 0) {
        return JNI_FALSE;
    }
    const int32_t result = g_api.set_audio_paused(reinterpret_cast<void*>(handle),
                                                  paused == JNI_TRUE ? 1 : 0);
    return result != 0 ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_core_sena_NativeSena_nativeKey(JNIEnv* env, jclass, jlong handle, jstring key,
                                        jboolean pressed) {
    if (g_api.key == nullptr || handle == 0) {
        return;
    }
    std::string name = jstring_to_string(env, key);
    if (name.empty()) {
        return;
    }
    g_api.key(reinterpret_cast<void*>(handle), name.c_str(), pressed == JNI_TRUE ? 1 : 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_core_sena_NativeSena_nativeMouseButton(JNIEnv*, jclass, jlong handle, jint button,
                                                jboolean pressed) {
    if (g_api.mouse_button == nullptr || handle == 0) {
        return;
    }
    g_api.mouse_button(reinterpret_cast<void*>(handle),
                       static_cast<uint32_t>(button > 0 ? button : 0),
                       pressed == JNI_TRUE ? 1 : 0);
}
