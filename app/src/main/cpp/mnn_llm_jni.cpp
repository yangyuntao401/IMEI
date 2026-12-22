// Minimal JNI bridge for MNN-LLM (libllm.so) used by LocalLlmTranslator.
#include <jni.h>
#include <android/log.h>
#include <sstream>
#include <string>
#include <vector>

#include "llm/llm.hpp"

using MNN::Transformer::Llm;

namespace {
constexpr const char* kTag = "MnnLlmJni";

std::string toString(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_immersion_learn_MnnLlm_nativeCreate(JNIEnv* env, jobject, jstring configPath) {
    const std::string path = toString(env, configPath);
    __android_log_print(ANDROID_LOG_INFO, kTag, "createLLM %s", path.c_str());
    Llm* llm = Llm::createLLM(path);
    if (llm == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "createLLM failed: %s", path.c_str());
        return 0;
    }
    // Keep the runtime on CPU with a bounded thread pool; the model is a 4-bit 1.5B model
    // intended for short subtitle translations, so a large KV/thread budget is unnecessary.
    llm->set_config("{\"backend_type\":\"cpu\",\"thread_num\":4,\"precision\":\"normal\",\"memory\":\"normal\"}");
    if (!llm->load()) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "load failed: %s", path.c_str());
        delete llm;
        return 0;
    }
    __android_log_print(ANDROID_LOG_INFO, kTag, "loaded %s", path.c_str());
    return reinterpret_cast<jlong>(llm);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_immersion_learn_MnnLlm_nativeGenerate(
        JNIEnv* env, jobject, jlong handle, jstring systemPrompt, jstring userPrompt, jint maxTokens) {
    auto* llm = reinterpret_cast<Llm*>(handle);
    if (llm == nullptr) {
        return env->NewStringUTF("");
    }
    const std::string system = toString(env, systemPrompt);
    const std::string user = toString(env, userPrompt);
    std::vector<std::pair<std::string, std::string>> messages;
    if (!system.empty()) messages.emplace_back("system", system);
    messages.emplace_back("user", user);

    std::ostringstream output;
    llm->response(messages, &output, "<eop>", maxTokens > 0 ? maxTokens : 128);
    llm->reset();
    const std::string result = output.str();
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_immersion_learn_MnnLlm_nativeDestroy(JNIEnv*, jobject, jlong handle) {
    auto* llm = reinterpret_cast<Llm*>(handle);
    if (llm == nullptr) return;
    delete llm;
    __android_log_print(ANDROID_LOG_INFO, kTag, "destroyed %p", llm);
}