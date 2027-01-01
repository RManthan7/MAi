#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define TAG "MAiLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
llama_model * g_model = nullptr;
llama_context * g_ctx = nullptr;
std::string g_loaded_path;
std::atomic<bool> g_stop_flag{false};
std::once_flag g_backend_once;

constexpr int32_t CTX_SIZE = 1536;
constexpr int32_t N_THREADS = 4; // Tuned for Redmi 12 5G (Snapdragon 4 Gen 2)

std::string to_lower_copy(const std::string & s) {
    std::string out = s;
    for (char & c : out) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return out;
}

std::string jstring_to_std(JNIEnv * env, jstring js) {
    if (!js) return "";
    const char * chars = env->GetStringUTFChars(js, nullptr);
    if (!chars) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(js, chars);
    return out;
}

// Constructs a Java String from standard UTF-8 bytes so 4-byte emojis and Devanagari never
// trip ART CheckJNI's Modified UTF-8 validation in NewStringUTF.
jstring std_to_jstring_utf8(JNIEnv * env, const std::string & s) {
    jclass str_cls = env->FindClass("java/lang/String");
    if (!str_cls) return env->NewStringUTF("");
    jmethodID ctor = env->GetMethodID(str_cls, "<init>", "([BLjava/lang/String;)V");
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(s.size()));
    if (!bytes) {
        env->DeleteLocalRef(str_cls);
        return env->NewStringUTF("");
    }
    if (!s.empty()) {
        env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(s.size()),
                                reinterpret_cast<const jbyte *>(s.data()));
    }
    jstring charset = env->NewStringUTF("UTF-8");
    auto result = static_cast<jstring>(env->NewObject(str_cls, ctor, bytes, charset));
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(str_cls);
    return result;
}

// Extracts only complete valid UTF-8 codepoint prefixes so JNI NewStringUTF never aborts on
// multi-byte Hindi Devanagari or emoji sequences split across tokens.
size_t valid_utf8_prefix_len(const std::string & s) {
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        auto b = static_cast<unsigned char>(s[i]);
        size_t need = 0;
        if (b < 0x80) need = 1;
        else if ((b & 0xE0) == 0xC0) need = 2;
        else if ((b & 0xF0) == 0xE0) need = 3;
        else if ((b & 0xF8) == 0xF0) need = 4;
        else { i++; continue; }
        if (i + need > n) break;
        i += need;
    }
    return i;
}

size_t find_stop_marker(const std::string & s) {
    static const char * kStops[] = {"<|im_end|>", "<|endoftext|>", "<|im_start|>", "<|eot_id|>"};
    size_t best = std::string::npos;
    for (const char * marker : kStops) {
        size_t pos = s.find(marker);
        if (pos != std::string::npos && (best == std::string::npos || pos < best)) {
            best = pos;
        }
    }
    return best;
}

bool ensure_model_loaded(const std::string & path, std::string & err_out) {
    std::call_once(g_backend_once, []() {
        llama_backend_init();
    });

    if (g_model != nullptr && g_ctx != nullptr &&
        path.rfind("/proc/self/fd/", 0) != 0 && g_loaded_path == path) {
        return true;
    }

    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_loaded_path.clear();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;

    LOGI("Loading GGUF model: %s", path.c_str());
    g_model = llama_model_load_from_file(path.c_str(), mparams);
    if (!g_model) {
        err_out = "Failed to load GGUF model from path: " + path;
        LOGE("%s", err_out.c_str());
        return false;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = CTX_SIZE;
    cparams.n_batch = 256;
    cparams.n_threads = N_THREADS;
    cparams.n_threads_batch = N_THREADS;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        llama_model_free(g_model);
        g_model = nullptr;
        err_out = "Failed to initialize llama.cpp context.";
        LOGE("%s", err_out.c_str());
        return false;
    }

    g_loaded_path = path;
    LOGI("Model loaded cleanly (ctx=%d, threads=%d)", CTX_SIZE, N_THREADS);
    return true;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_mai_assistant_engine_GgufLocalRunner_nativeIsReady(JNIEnv *, jobject) {
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_mai_assistant_engine_GgufLocalRunner_nativeStop(JNIEnv *, jobject) {
    g_stop_flag.store(true);
}

JNIEXPORT void JNICALL
Java_com_mai_assistant_engine_GgufLocalRunner_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_loaded_path.clear();
}

JNIEXPORT jstring JNICALL
Java_com_mai_assistant_engine_GgufLocalRunner_nativeGenerateStream(
    JNIEnv * env,
    jobject /* thiz */,
    jstring jModelPath,
    jstring jFormattedPrompt,
    jint maxTokens,
    jobject jCallback
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop_flag.store(false);

    const std::string model_path = jstring_to_std(env, jModelPath);
    const std::string full_prompt = jstring_to_std(env, jFormattedPrompt);

    std::string load_err;
    if (!ensure_model_loaded(model_path, load_err)) {
        return env->NewStringUTF(("ERROR:" + load_err).c_str());
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    const llama_token eos_tok = llama_vocab_eos(vocab);
    const llama_token eot_tok = llama_vocab_eot(vocab);

    llama_kv_cache_clear(g_ctx);

    // Tokenize pre-formatted ChatML prompt with parse_special=true and add_special=false
    // so <|im_start|> / <|im_end|> map cleanly to special tokens without stray BOS tokens.
    int32_t max_prompt_tokens = static_cast<int32_t>(full_prompt.size()) + 64;
    std::vector<llama_token> tokens(max_prompt_tokens);
    int32_t n_tokens = llama_tokenize(
        vocab,
        full_prompt.c_str(),
        static_cast<int32_t>(full_prompt.size()),
        tokens.data(),
        max_prompt_tokens,
        false,
        true
    );
    if (n_tokens < 0) {
        return env->NewStringUTF("ERROR:Prompt tokenization failed.");
    }
    tokens.resize(n_tokens);

    // Keep room for generation inside context window
    const int32_t limit = maxTokens > 0 ? maxTokens : 192;
    const int32_t max_prompt_budget = CTX_SIZE - std::min(limit, CTX_SIZE / 2) - 32;
    if (n_tokens > max_prompt_budget && max_prompt_budget > 64) {
        tokens.erase(tokens.begin(), tokens.begin() + (n_tokens - max_prompt_budget));
    }

    // Evaluate prompt in batches of 256 for low peak RAM
    const size_t chunk_size = 256;
    for (size_t i = 0; i < tokens.size(); i += chunk_size) {
        if (g_stop_flag.load()) {
            return env->NewStringUTF("");
        }
        size_t len = std::min(chunk_size, tokens.size() - i);
        llama_batch batch = llama_batch_get_one(tokens.data() + i, static_cast<int32_t>(len));
        if (llama_decode(g_ctx, batch) != 0) {
            return env->NewStringUTF("ERROR:llama_decode failed during prompt evaluation.");
        }
    }

    // Tuned sampling chain for small 1.5B instruct models (Qwen2.5-1.5B-Instruct)
    const auto seed = static_cast<uint32_t>(
        std::chrono::steady_clock::now().time_since_epoch().count() & 0xFFFFFFFFu
    );
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, 1.15f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.60f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(seed));

    jmethodID on_token_method = nullptr;
    if (jCallback != nullptr) {
        jclass cb_cls = env->GetObjectClass(jCallback);
        on_token_method = env->GetMethodID(cb_cls, "onToken", "(Ljava/lang/String;)Z");
        env->DeleteLocalRef(cb_cls);
    }

    std::string full_output;
    std::string utf8_pending;
    char piece_buf[256];

    for (int32_t step = 0; step < limit; ++step) {
        if (g_stop_flag.load()) break;

        llama_token next_tok = llama_sampler_sample(smpl, g_ctx, -1);
        llama_sampler_accept(smpl, next_tok);

        if (llama_vocab_is_eog(vocab, next_tok) ||
            (eos_tok >= 0 && next_tok == eos_tok) ||
            (eot_tok >= 0 && next_tok == eot_tok)) {
            break;
        }

        int32_t n = llama_token_to_piece(vocab, next_tok, piece_buf, sizeof(piece_buf), 0, true);
        if (n > 0) {
            std::string piece(piece_buf, n);
            if (find_stop_marker(piece) != std::string::npos) {
                break;
            }
            full_output.append(piece);
            size_t stop_pos = find_stop_marker(full_output);
            if (stop_pos != std::string::npos) {
                full_output.erase(stop_pos);
                break;
            }
            utf8_pending.append(piece);

            const size_t safe_len = valid_utf8_prefix_len(utf8_pending);
            if (safe_len > 0 && on_token_method != nullptr) {
                std::string emit = utf8_pending.substr(0, safe_len);
                utf8_pending.erase(0, safe_len);
                jstring jpiece = std_to_jstring_utf8(env, emit);
                jboolean keep_going = env->CallBooleanMethod(jCallback, on_token_method, jpiece);
                env->DeleteLocalRef(jpiece);
                if (!keep_going || env->ExceptionCheck()) {
                    if (env->ExceptionCheck()) env->ExceptionClear();
                    break;
                }
            }
        }

        llama_batch batch = llama_batch_get_one(&next_tok, 1);
        if (llama_decode(g_ctx, batch) != 0) break;
    }

    // Flush any remaining complete bytes
    if (!utf8_pending.empty() && on_token_method != nullptr) {
        size_t stop_pos = find_stop_marker(utf8_pending);
        if (stop_pos != std::string::npos) utf8_pending.erase(stop_pos);
        const size_t safe_len = valid_utf8_prefix_len(utf8_pending);
        if (safe_len > 0) {
            jstring jpiece = std_to_jstring_utf8(env, utf8_pending.substr(0, safe_len));
            env->CallBooleanMethod(jCallback, on_token_method, jpiece);
            env->DeleteLocalRef(jpiece);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    }

    size_t final_stop = find_stop_marker(full_output);
    if (final_stop != std::string::npos) full_output.erase(final_stop);

    llama_sampler_free(smpl);
    return std_to_jstring_utf8(env, full_output);
}

} // extern "C"
