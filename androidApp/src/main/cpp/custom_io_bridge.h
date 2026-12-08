#pragma once

#include <jni.h>

#include <atomic>
#include <cstdint>
#include <string>

extern "C" {
#include <libavformat/avio.h>
}

namespace tune::player {

constexpr int kAvioBufferSize = 64 * 1024;
constexpr int kSeekModeSet = 0;
constexpr int kSeekModeCur = 1;
constexpr int kSeekModeEnd = 2;
constexpr int kSeekModeSize = 3;

struct CustomIoBridge {
    JavaVM *jvm = nullptr;
    jobject source_ref = nullptr;
    jmethodID read_method = nullptr;
    jmethodID seek_method = nullptr;
    jmethodID abort_seek_method = nullptr;
    jmethodID begin_seek_method = nullptr;
    jmethodID end_seek_method = nullptr;
    jmethodID cancel_method = nullptr;
    jmethodID close_method = nullptr;
    uint8_t *shared_buf = nullptr;
    int shared_buf_cap = 0;
    AVIOContext *avio = nullptr;
    std::atomic<bool> *stopping = nullptr;
    std::atomic<bool> cancelled{false};
};

struct ScopedJniEnv {
    JavaVM *jvm = nullptr;
    JNIEnv *env = nullptr;
    bool attached = false;

    explicit ScopedJniEnv(JavaVM *vm);
    ~ScopedJniEnv();

    ScopedJniEnv(const ScopedJniEnv &) = delete;
    ScopedJniEnv &operator=(const ScopedJniEnv &) = delete;
};

struct ScopedJniThreadAttachment {
    JavaVM *jvm = nullptr;
    bool attached = false;

    explicit ScopedJniThreadAttachment(JavaVM *vm);
    ~ScopedJniThreadAttachment();

    ScopedJniThreadAttachment(const ScopedJniThreadAttachment &) = delete;
    ScopedJniThreadAttachment &operator=(const ScopedJniThreadAttachment &) = delete;
};

bool is_io_cancelled(const CustomIoBridge *bridge);
int avio_interrupt_cb(void *opaque);
int avio_read_packet(void *opaque, uint8_t *buf, int buf_size);
int64_t avio_seek(void *opaque, int64_t offset, int whence);

void abort_custom_io_seek(JNIEnv *env, CustomIoBridge *bridge, uint64_t seek_gen);
void begin_custom_io_seek(CustomIoBridge *bridge, uint64_t seek_gen);
void end_custom_io_seek(CustomIoBridge *bridge, uint64_t seek_gen);
void cancel_custom_io(CustomIoBridge *bridge);
void free_custom_io(CustomIoBridge *&bridge);

CustomIoBridge *create_custom_io(
    JNIEnv *env,
    jobject source,
    jobject direct_buffer,
    std::atomic<bool> *stopping,
    std::string &error);

}  // namespace tune::player
