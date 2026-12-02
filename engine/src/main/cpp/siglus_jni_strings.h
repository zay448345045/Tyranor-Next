#pragma once

#include <jni.h>

#include <cstring>
#include <limits>
#include <string>

namespace siglus_jni {

// The Rust C strings use standard UTF-8. JNI's UTF helpers use modified UTF-8.
inline std::string to_utf8(JNIEnv* env, jstring value) {
    if (value == nullptr || env->ExceptionCheck()) return {};
    jclass string_class = env->GetObjectClass(value);
    if (string_class == nullptr) return {};
    jmethodID encode = env->GetMethodID(string_class, "getBytes", "(Ljava/lang/String;)[B");
    env->DeleteLocalRef(string_class);
    if (encode == nullptr) return {};
    jstring charset = env->NewStringUTF("UTF-8");
    if (charset == nullptr) return {};
    auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(value, encode, charset));
    env->DeleteLocalRef(charset);
    if (env->ExceptionCheck() || bytes == nullptr) return {};
    std::string result(env->GetArrayLength(bytes), '\0');
    if (!result.empty()) {
        env->GetByteArrayRegion(bytes, 0, static_cast<jsize>(result.size()),
                                reinterpret_cast<jbyte*>(result.data()));
    }
    env->DeleteLocalRef(bytes);
    // The C ABI cannot represent embedded NUL.
    if (env->ExceptionCheck() || result.find('\0') != std::string::npos) return {};
    return result;
}

inline jstring from_utf8(JNIEnv* env, const char* value) {
    if (value == nullptr || env->ExceptionCheck()) return nullptr;
    const size_t length = std::strlen(value);
    if (length > static_cast<size_t>(std::numeric_limits<jsize>::max())) return nullptr;
    const auto size = static_cast<jsize>(length);
    jbyteArray bytes = env->NewByteArray(size);
    if (bytes == nullptr) return nullptr;
    env->SetByteArrayRegion(bytes, 0, size, reinterpret_cast<const jbyte*>(value));
    jclass string_class = env->ExceptionCheck() ? nullptr : env->FindClass("java/lang/String");
    jmethodID decode = string_class == nullptr
            ? nullptr : env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
    jstring charset = decode == nullptr ? nullptr : env->NewStringUTF("UTF-8");
    auto result = charset == nullptr
            ? nullptr : static_cast<jstring>(env->NewObject(string_class, decode, bytes, charset));
    if (charset != nullptr) env->DeleteLocalRef(charset);
    if (string_class != nullptr) env->DeleteLocalRef(string_class);
    env->DeleteLocalRef(bytes);
    return result;
}

}
