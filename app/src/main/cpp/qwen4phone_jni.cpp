#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cstdint>
#include <string>
#include <vector>
#include <mutex>
#include "llama.h"

#define LOG_TAG "Qwen4Phone"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static std::mutex g_mutex;
static llama_model * g_model = nullptr;
static llama_context * g_ctx = nullptr;
static llama_sampler * g_sampler = nullptr;
static int32_t g_threads = 4;

static std::string jstring_to_string(JNIEnv * env, jstring value) {
    if (!value) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

static void unload_locked() {
    if (g_sampler) { llama_sampler_free(g_sampler); g_sampler = nullptr; }
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_offgrid_qwen4phone_NativeEngine_nativeVersion(JNIEnv * env, jobject) {
    return env->NewStringUTF(llama_version());
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_offgrid_qwen4phone_NativeEngine_nativeLoad(
        JNIEnv * env, jobject, jstring modelPath, jint contextSize, jint threads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
    const std::string path = jstring_to_string(env, modelPath);
    if (path.empty()) return env->NewStringUTF("ERROR: Model path is empty");

    llama_backend_init();
    g_threads = std::max(2, std::min(threads, 8));

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.use_mmap = true;
    LOGI("Loading GGUF model from %s", path.c_str());
    g_model = llama_model_load_from_file(path.c_str(), mp);
    if (!g_model) {
        return env->NewStringUTF("ERROR: llama.cpp could not load the GGUF model. Check shard naming, model architecture and available memory.");
    }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(std::max(512, std::min(contextSize, 8192)));
    cp.n_batch = 512;
    cp.n_ubatch = 256;
    cp.n_threads = g_threads;
    cp.n_threads_batch = g_threads;
    g_ctx = llama_init_from_model(g_model, cp);
    if (!g_ctx) {
        unload_locked();
        return env->NewStringUTF("ERROR: Model loaded, but context allocation failed. Try a smaller context.");
    }
    g_sampler = llama_sampler_init_greedy();
    char desc[256] = {};
    llama_model_desc(g_model, desc, sizeof(desc));
    std::string ok = std::string("READY: ") + desc +
        " | context=" + std::to_string(llama_n_ctx(g_ctx)) +
        " | threads=" + std::to_string(g_threads);
    LOGI("%s", ok.c_str());
    return env->NewStringUTF(ok.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_offgrid_qwen4phone_NativeEngine_nativeGenerate(
        JNIEnv * env, jobject, jstring promptValue, jint maxTokens) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx || !g_sampler) return env->NewStringUTF("ERROR: Load a model first.");
    const std::string prompt = jstring_to_string(env, promptValue);
    if (prompt.empty()) return env->NewStringUTF("");

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    std::vector<llama_token> tokens(std::max<size_t>(prompt.size() + 16, 128));
    int32_t n = llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                               tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    if (n < 0) {
        tokens.resize(static_cast<size_t>(-n));
        n = llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                           tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    }
    if (n <= 0) return env->NewStringUTF("ERROR: Prompt tokenization failed.");
    tokens.resize(static_cast<size_t>(n));

    llama_memory_clear(llama_get_memory(g_ctx), true);
    llama_sampler_reset(g_sampler);
    llama_batch batch = llama_batch_init(static_cast<int32_t>(tokens.size()), 0, 1);
    for (int32_t i = 0; i < n; ++i) {
        batch.token[i] = tokens[static_cast<size_t>(i)];
        batch.pos[i] = i;
        batch.n_seq_id[i] = 1;
        batch.seq_id[i][0] = 0;
        batch.logits[i] = (i == n - 1);
    }
    batch.n_tokens = n;
    if (llama_decode(g_ctx, batch) != 0) {
        llama_batch_free(batch);
        return env->NewStringUTF("ERROR: Prompt evaluation failed.");
    }

    std::string output;
    const int limit = std::max(1, std::min(static_cast<int>(maxTokens), 512));
    int32_t pos = n;
    char piece[4096];
    for (int i = 0; i < limit && pos < static_cast<int32_t>(llama_n_ctx(g_ctx)); ++i) {
        const llama_token token = llama_sampler_sample(g_sampler, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        const int32_t len = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, true);
        if (len > 0) output.append(piece, static_cast<size_t>(len));

        batch.n_tokens = 1;
        batch.token[0] = token;
        batch.pos[0] = pos++;
        batch.n_seq_id[0] = 1;
        batch.seq_id[0][0] = 0;
        batch.logits[0] = true;
        if (llama_decode(g_ctx, batch) != 0) break;
    }
    llama_batch_free(batch);
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_ai_offgrid_qwen4phone_NativeEngine_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
}

extern "C" JNIEXPORT void JNICALL
Java_ai_offgrid_qwen4phone_NativeEngine_nativeShutdown(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
    llama_backend_free();
}
