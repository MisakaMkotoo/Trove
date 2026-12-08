#include "custom_io_bridge.h"

#include <algorithm>
#include <cerrno>
#include <cstring>

extern "C" {
#include <libavutil/error.h>
#include <libavutil/mem.h>
}

namespace tune::player {

ScopedJniEnv::ScopedJniEnv(JavaVM *vm) : jvm(vm) {
    if (jvm == nullptr) return;
    const jint status = jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    if (status == JNI_EDETACHED) {
        JavaVMAttachArgs args{JNI_VERSION_1_6, "tune-ffmpeg-avio", nullptr};
        if (jvm->AttachCurrentThread(&env, &args) == JNI_OK) {
            attached = true;
        } else {
            env = nullptr;
        }
    } else if (status != JNI_OK) {
        env = nullptr;
    }
}

ScopedJniEnv::~ScopedJniEnv() {
    if (attached && jvm != nullptr) {
        jvm->DetachCurrentThread();
    }
}

ScopedJniThreadAttachment::ScopedJniThreadAttachment(JavaVM *vm) : jvm(vm) {
    if (jvm == nullptr) return;
    JNIEnv *env = nullptr;
    if (jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_EDETACHED) {
        JavaVMAttachArgs args{JNI_VERSION_1_6, "tune-ffmpeg-decode", nullptr};
        if (jvm->AttachCurrentThread(&env, &args) == JNI_OK) {
            attached = true;
        }
    }
}

ScopedJniThreadAttachment::~ScopedJniThreadAttachment() {
    if (attached && jvm != nullptr) {
        jvm->DetachCurrentThread();
    }
}

bool is_io_cancelled(const CustomIoBridge *bridge) {
    if (bridge == nullptr) return true;
    if (bridge->cancelled.load(std::memory_order_acquire)) return true;
    return bridge->stopping != nullptr && bridge->stopping->load(std::memory_order_acquire);
}

int avio_interrupt_cb(void *opaque) {
    auto *bridge = static_cast<CustomIoBridge *>(opaque);
    return is_io_cancelled(bridge) ? 1 : 0;
}

int avio_read_packet(void *opaque, uint8_t *buf, int buf_size) {
    auto *bridge = static_cast<CustomIoBridge *>(opaque);
    if (is_io_cancelled(bridge) || buf == nullptr || buf_size <= 0) return AVERROR_EXIT;
    ScopedJniEnv jni(bridge->jvm);
    if (jni.env == nullptr || bridge->source_ref == nullptr || bridge->read_method == nullptr) {
        return AVERROR(EIO);
    }
    const int max_bytes = std::min(buf_size, bridge->shared_buf_cap);
    if (max_bytes <= 0) return AVERROR(EIO);
    const jint read_count = jni.env->CallIntMethod(bridge->source_ref, bridge->read_method, static_cast<jint>(max_bytes));
    if (jni.env->ExceptionCheck()) {
        jni.env->ExceptionClear();
        return AVERROR(EIO);
    }
    if (read_count == -2 || is_io_cancelled(bridge)) return AVERROR_EXIT;
    if (read_count == 0) return AVERROR_EOF;
    if (read_count < 0 || read_count > max_bytes) return AVERROR(EIO);
    std::memcpy(buf, bridge->shared_buf, static_cast<size_t>(read_count));
    return static_cast<int>(read_count);
}

int64_t avio_seek(void *opaque, int64_t offset, int whence) {
    auto *bridge = static_cast<CustomIoBridge *>(opaque);
    if (is_io_cancelled(bridge)) return AVERROR_EXIT;
    int mode = -1;
    if (whence == AVSEEK_SIZE) {
        mode = kSeekModeSize;
    } else {
        const int base_whence = whence & ~AVSEEK_FORCE;
        if (base_whence == SEEK_SET) mode = kSeekModeSet;
        else if (base_whence == SEEK_CUR) mode = kSeekModeCur;
        else if (base_whence == SEEK_END) mode = kSeekModeEnd;
        else return AVERROR(EINVAL);
    }
    ScopedJniEnv jni(bridge->jvm);
    if (jni.env == nullptr || bridge->source_ref == nullptr || bridge->seek_method == nullptr) {
        return AVERROR(EIO);
    }
    const jlong result = jni.env->CallLongMethod(
            bridge->source_ref,
            bridge->seek_method,
            static_cast<jlong>(offset),
            static_cast<jint>(mode));
    if (jni.env->ExceptionCheck()) {
        jni.env->ExceptionClear();
        return AVERROR(EIO);
    }
    if (result == -2 || is_io_cancelled(bridge)) return AVERROR_EXIT;
    if (result < 0) return AVERROR(EIO);
    return static_cast<int64_t>(result);
}

void abort_custom_io_seek(JNIEnv *env, CustomIoBridge *bridge, uint64_t seek_gen) {
    if (env == nullptr || bridge == nullptr || bridge->source_ref == nullptr ||
            bridge->abort_seek_method == nullptr) {
        return;
    }
    env->CallVoidMethod(bridge->source_ref, bridge->abort_seek_method, static_cast<jlong>(seek_gen));
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void begin_custom_io_seek(CustomIoBridge *bridge, uint64_t seek_gen) {
    if (bridge == nullptr || bridge->source_ref == nullptr || bridge->begin_seek_method == nullptr) {
        return;
    }
    ScopedJniEnv jni(bridge->jvm);
    if (jni.env != nullptr) {
        jni.env->CallVoidMethod(bridge->source_ref, bridge->begin_seek_method, static_cast<jlong>(seek_gen));
        if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
    }
}

void end_custom_io_seek(CustomIoBridge *bridge, uint64_t seek_gen) {
    if (bridge == nullptr || bridge->source_ref == nullptr || bridge->end_seek_method == nullptr) {
        return;
    }
    ScopedJniEnv jni(bridge->jvm);
    if (jni.env != nullptr) {
        jni.env->CallVoidMethod(bridge->source_ref, bridge->end_seek_method, static_cast<jlong>(seek_gen));
        if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
    }
}

void cancel_custom_io(CustomIoBridge *bridge) {
    if (bridge == nullptr) return;
    bridge->cancelled.store(true, std::memory_order_release);
    ScopedJniEnv jni(bridge->jvm);
    if (jni.env != nullptr && bridge->source_ref != nullptr && bridge->cancel_method != nullptr) {
        jni.env->CallVoidMethod(bridge->source_ref, bridge->cancel_method);
        if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
    }
}

void free_custom_io(CustomIoBridge *&bridge) {
    if (bridge == nullptr) return;
    ScopedJniEnv jni(bridge->jvm);
    if (jni.env != nullptr && bridge->source_ref != nullptr) {
        if (bridge->close_method != nullptr) {
            jni.env->CallVoidMethod(bridge->source_ref, bridge->close_method);
            if (jni.env->ExceptionCheck()) jni.env->ExceptionClear();
        }
        jni.env->DeleteGlobalRef(bridge->source_ref);
        bridge->source_ref = nullptr;
    }
    if (bridge->avio != nullptr) {
        av_freep(&bridge->avio->buffer);
        avio_context_free(&bridge->avio);
    }
    delete bridge;
    bridge = nullptr;
}

CustomIoBridge *create_custom_io(
        JNIEnv *env,
        jobject source,
        jobject direct_buffer,
        std::atomic<bool> *stopping,
        std::string &error) {
    if (env == nullptr || source == nullptr || direct_buffer == nullptr) {
        error = "Invalid stream bridge";
        return nullptr;
    }
    auto *shared_buf = static_cast<uint8_t *>(env->GetDirectBufferAddress(direct_buffer));
    const jlong shared_cap = env->GetDirectBufferCapacity(direct_buffer);
    if (shared_buf == nullptr || shared_cap <= 0) {
        error = "Invalid direct stream buffer";
        return nullptr;
    }
    jclass source_cls = env->GetObjectClass(source);
    if (source_cls == nullptr) {
        error = "Missing stream source class";
        return nullptr;
    }
    jmethodID read_mid = env->GetMethodID(source_cls, "read", "(I)I");
    jmethodID seek_mid = env->GetMethodID(source_cls, "seek", "(JI)J");
    jmethodID abort_seek_mid = env->GetMethodID(source_cls, "abortReadForSeek", "(J)V");
    jmethodID begin_seek_mid = env->GetMethodID(source_cls, "beginSeek", "(J)V");
    jmethodID end_seek_mid = env->GetMethodID(source_cls, "endSeek", "(J)V");
    jmethodID cancel_mid = env->GetMethodID(source_cls, "cancel", "()V");
    jmethodID close_mid = env->GetMethodID(source_cls, "close", "()V");
    env->DeleteLocalRef(source_cls);
    if (env->ExceptionCheck() || read_mid == nullptr || seek_mid == nullptr ||
            abort_seek_mid == nullptr || begin_seek_mid == nullptr ||
            end_seek_mid == nullptr || cancel_mid == nullptr || close_mid == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        error = "Stream source methods are missing";
        return nullptr;
    }
    JavaVM *jvm = nullptr;
    if (env->GetJavaVM(&jvm) != JNI_OK || jvm == nullptr) {
        error = "Unable to resolve JavaVM";
        return nullptr;
    }
    auto *bridge = new CustomIoBridge();
    bridge->jvm = jvm;
    bridge->source_ref = env->NewGlobalRef(source);
    bridge->read_method = read_mid;
    bridge->seek_method = seek_mid;
    bridge->abort_seek_method = abort_seek_mid;
    bridge->begin_seek_method = begin_seek_mid;
    bridge->end_seek_method = end_seek_mid;
    bridge->cancel_method = cancel_mid;
    bridge->close_method = close_mid;
    bridge->shared_buf = shared_buf;
    bridge->shared_buf_cap = static_cast<int>(std::min<jlong>(shared_cap, kAvioBufferSize));
    bridge->stopping = stopping;
    if (bridge->source_ref == nullptr) {
        free_custom_io(bridge);
        error = "Unable to pin stream source";
        return nullptr;
    }
    auto *avio_buf = static_cast<unsigned char *>(av_malloc(kAvioBufferSize));
    if (avio_buf == nullptr) {
        free_custom_io(bridge);
        error = "Out of memory allocating AVIO buffer";
        return nullptr;
    }
    bridge->avio = avio_alloc_context(
            avio_buf,
            kAvioBufferSize,
            0,
            bridge,
            avio_read_packet,
            nullptr,
            avio_seek);
    if (bridge->avio == nullptr) {
        av_free(avio_buf);
        free_custom_io(bridge);
        error = "Unable to allocate AVIOContext";
        return nullptr;
    }
    return bridge;
}

}  // namespace tune::player
