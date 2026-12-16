// Minimal JNI bridge to llama.cpp: load one GGUF model, run one greedy generation at a time.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <algorithm>
#include <string>
#include <vector>
#include "llama.h"

#define TAG "KiwiLlm"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {
struct Engine {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    llama_batch_ext *batch = nullptr;
    int n_ctx = 0;
    std::atomic<bool> cancel{false};
};

void log_quiet(ggml_log_level level, const char *text, void *) {
    if (level == GGML_LOG_LEVEL_WARN || level == GGML_LOG_LEVEL_ERROR) __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text);
}

// Length of the longest prefix of s that is complete UTF-8 (a token may end mid-character).
size_t utf8_complete(const std::string &s) {
    size_t i = s.size();
    size_t back = 0;
    while (i > 0 && back < 4) {
        unsigned char c = s[i - 1];
        if ((c & 0xC0) != 0x80) {
            size_t need = c < 0x80 ? 1 : (c >> 5) == 6 ? 2 : (c >> 4) == 14 ? 3 : (c >> 3) == 30 ? 4 : 1;
            return back + 1 >= need ? s.size() : i - 1;
        }
        --i; ++back;
    }
    return s.size();
}

jbyteArray bytes(JNIEnv *env, const std::string &s, size_t n) {
    jbyteArray a = env->NewByteArray((jsize) n);
    env->SetByteArrayRegion(a, 0, (jsize) n, reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

void fill(llama_batch_ext *batch, const llama_token *tokens, int n, llama_pos pos0) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < n; ++i) {
        int idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        llama_pos pos = pos0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
    }
    llama_batch_ext_set_output_logits(batch, n - 1, true);
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_nz_kiwi_caption_LlmTranslator_nativeLoad(JNIEnv *env, jclass, jstring jpath, jint n_ctx, jint threads) {
    llama_log_set(log_quiet, nullptr);
    llama_backend_init();
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(jpath, path);
    if (!model) { LOGE("model load failed"); return 0; }
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = n_ctx;
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) { LOGE("context init failed"); llama_model_free(model); return 0; }
    auto *e = new Engine();
    e->model = model; e->ctx = ctx; e->vocab = llama_model_get_vocab(model); e->n_ctx = n_ctx;
    e->batch = llama_batch_ext_init(ctx);
    return reinterpret_cast<jlong>(e);
}

extern "C" JNIEXPORT void JNICALL
Java_nz_kiwi_caption_LlmTranslator_nativeCancel(JNIEnv *, jclass, jlong h) {
    if (h) reinterpret_cast<Engine *>(h)->cancel = true;
}

// Returns the UTF-8 output, or null on error. callback.onText(byte[] soFar) returning false stops early.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_nz_kiwi_caption_LlmTranslator_nativeGenerate(JNIEnv *env, jclass, jlong h, jbyteArray jprompt,
                                                   jint max_tokens, jobject callback) {
    auto *e = reinterpret_cast<Engine *>(h);
    if (!e) return nullptr;
    e->cancel = false;
    jsize plen = env->GetArrayLength(jprompt);
    std::string prompt(plen, '\0');
    env->GetByteArrayRegion(jprompt, 0, plen, reinterpret_cast<jbyte *>(&prompt[0]));

    int n = -llama_tokenize(e->vocab, prompt.data(), (int) prompt.size(), nullptr, 0, false, true);
    if (n <= 0 || n + max_tokens > e->n_ctx) { LOGE("prompt too long: %d", n); return nullptr; }
    std::vector<llama_token> tokens(n);
    llama_tokenize(e->vocab, prompt.data(), (int) prompt.size(), tokens.data(), n, false, true);

    llama_memory_clear(llama_get_memory(e->ctx), true);
    auto sp = llama_sampler_chain_default_params();
    llama_sampler *smpl = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(e->vocab), 64, 1.05f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());

    jclass cls = env->GetObjectClass(callback);
    jmethodID onText = env->GetMethodID(cls, "onText", "([B)Z");
    std::string out;
    size_t emitted = 0;
    bool ok = true;
    int pos = 0;
    // Feed the prompt in n_batch chunks so a long context never exceeds the batch size.
    for (int i = 0; i < n && ok; i += 512) {
        int m = std::min(512, n - i);
        fill(e->batch, tokens.data() + i, m, pos);
        if (llama_process(e->ctx, LLAMA_PROCESS_TYPE_DECODE, e->batch)) { LOGE("prompt decode failed"); ok = false; }
        pos += m;
        if (e->cancel) ok = false;
    }
    for (int i = 0; ok && i < max_tokens; ++i) {
        llama_token t = llama_sampler_sample(smpl, e->ctx, -1);
        if (llama_vocab_is_eog(e->vocab, t)) break;
        char buf[256];
        int k = llama_token_to_piece(e->vocab, t, buf, sizeof(buf), 0, false);
        if (k > 0) out.append(buf, k);
        size_t done = utf8_complete(out);
        if (done > emitted) {
            jbyteArray a = bytes(env, out, done);
            jboolean go = env->CallBooleanMethod(callback, onText, a);
            env->DeleteLocalRef(a);
            emitted = done;
            if (env->ExceptionCheck() || !go) break;
        }
        if (e->cancel) break;
        fill(e->batch, &t, 1, pos++);
        if (llama_process(e->ctx, LLAMA_PROCESS_TYPE_DECODE, e->batch)) { LOGE("decode failed"); ok = false; }
    }
    llama_sampler_free(smpl);
    if (!ok && out.empty()) return nullptr;
    return bytes(env, out, utf8_complete(out));
}

extern "C" JNIEXPORT void JNICALL
Java_nz_kiwi_caption_LlmTranslator_nativeFree(JNIEnv *, jclass, jlong h) {
    auto *e = reinterpret_cast<Engine *>(h);
    if (!e) return;
    llama_batch_ext_free(e->batch);
    llama_free(e->ctx);
    llama_model_free(e->model);
    delete e;
}
