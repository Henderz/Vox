// SPDX-License-Identifier: GPL-3.0-only
// Runs the cleanup model with the ONNX Runtime library that comes with sherpa-onnx. Nothing is logged here, because the
// token IDs are what was said.

#include <dlfcn.h>
#include <jni.h>

#include <cstdint>
#include <vector>

#include "onnxruntime/onnxruntime_c_api.h"

namespace {

constexpr const char *INPUTS[] = {"input_ids", "attention_mask"};
constexpr const char *OUTPUTS[] = {"action_logits", "left_punct_proj", "right_punct_proj", "case_logits", "span_logits"};
constexpr size_t INPUT_COUNT = 2;
constexpr size_t OUTPUT_COUNT = 5;

struct Model {
    const OrtApi *api = nullptr;
    OrtEnv *env = nullptr;
    OrtSession *session = nullptr;
    OrtMemoryInfo *memoryInfo = nullptr;

    ~Model() {
        if (!api) return;
        if (session) api->ReleaseSession(session);
        if (memoryInfo) api->ReleaseMemoryInfo(memoryInfo);
        if (env) api->ReleaseEnv(env);
    }

    // the message is ignored
    bool ok(OrtStatus *status) const {
        if (!status) return true;
        api->ReleaseStatus(status);
        return false;
    }
};

// The library stays loaded, sherpa-onnx uses it too.
const OrtApi *findApi() {
    void *library = dlopen("libonnxruntime.so", RTLD_NOW | RTLD_LOCAL);
    if (!library) return nullptr;
    using GetApiBase = const OrtApiBase *(*)();
    const auto getApiBase = reinterpret_cast<GetApiBase>(dlsym(library, "OrtGetApiBase"));
    return getApiBase ? getApiBase()->GetApi(ORT_API_VERSION) : nullptr;
}

bool configure(const Model &model, OrtSessionOptions *options, int threads) {
    const OrtApi *api = model.api;
    return model.ok(api->SetIntraOpNumThreads(options, threads))
        && model.ok(api->SetInterOpNumThreads(options, 1))
        && model.ok(api->SetSessionGraphOptimizationLevel(options, ORT_ENABLE_ALL))
        // waiting threads must not keep the CPU busy between phrases
        && model.ok(api->AddSessionConfigEntry(options, "session.intra_op.allow_spinning", "0"))
        // would copy the weights to memory, but like this Android can read them from the file again when it needs the memory
        && model.ok(api->AddSessionConfigEntry(options, "session.disable_prepacking", "1"))
        // texts have different lengths, so memory that is kept for the next run would only grow
        && model.ok(api->DisableCpuMemArena(options))
        && model.ok(api->DisableMemPattern(options));
}

bool load(Model &model, const char *path, int threads) {
    model.api = findApi();
    if (!model.api) return false;
    const OrtApi *api = model.api;
    if (!model.ok(api->CreateEnv(ORT_LOGGING_LEVEL_FATAL, "vox-cleanup", &model.env))) return false;
    OrtSessionOptions *options = nullptr;
    if (!model.ok(api->CreateSessionOptions(&options))) return false;
    const bool loaded = configure(model, options, threads)
        && model.ok(api->CreateSession(model.env, path, options, &model.session))
        && model.ok(api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &model.memoryInfo));
    api->ReleaseSessionOptions(options);
    return loaded;
}

// Appends the values of a [1, tokens, width] output.
bool append(const Model &model, const OrtValue *value, int64_t tokens, int64_t width, std::vector<float> &result) {
    const OrtApi *api = model.api;
    OrtTensorTypeAndShapeInfo *info = nullptr;
    if (!model.ok(api->GetTensorTypeAndShape(value, &info))) return false;
    size_t dimensions = 0;
    int64_t shape[3] = {0, 0, 0};
    ONNXTensorElementDataType type = ONNX_TENSOR_ELEMENT_DATA_TYPE_UNDEFINED;
    const bool valid = model.ok(api->GetTensorElementType(info, &type)) && type == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT
        && model.ok(api->GetDimensionsCount(info, &dimensions)) && dimensions == 3
        && model.ok(api->GetDimensions(info, shape, 3))
        && shape[0] == 1 && shape[1] == tokens && shape[2] == width;
    api->ReleaseTensorTypeAndShapeInfo(info);
    if (!valid) return false;
    const void *data = nullptr;
    if (!model.ok(api->GetTensorData(value, &data))) return false;
    const auto *values = static_cast<const float *>(data);
    result.insert(result.end(), values, values + tokens * width);
    return true;
}

bool run(const Model &model, std::vector<int64_t> &ids, const std::vector<jint> &widths, std::vector<float> &result) {
    const OrtApi *api = model.api;
    std::vector<int64_t> mask(ids.size(), 1);
    const int64_t shape[] = {1, static_cast<int64_t>(ids.size())};
    const size_t bytes = ids.size() * sizeof(int64_t);
    OrtValue *inputs[INPUT_COUNT] = {};
    OrtValue *outputs[OUTPUT_COUNT] = {};
    bool done = model.ok(api->CreateTensorWithDataAsOrtValue(model.memoryInfo, ids.data(), bytes, shape, 2,
            ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &inputs[0]))
        && model.ok(api->CreateTensorWithDataAsOrtValue(model.memoryInfo, mask.data(), bytes, shape, 2,
            ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &inputs[1]))
        && model.ok(api->Run(model.session, nullptr, INPUTS, inputs, INPUT_COUNT, OUTPUTS, OUTPUT_COUNT, outputs));
    for (size_t i = 0; done && i < OUTPUT_COUNT; i++) done = append(model, outputs[i], shape[1], widths[i], result);
    for (OrtValue *value : outputs) if (value) api->ReleaseValue(value);
    for (OrtValue *value : inputs) if (value) api->ReleaseValue(value);
    return done;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_helium314_keyboard_latin_dictation_cleanup_OnnxTagger_load(JNIEnv *env, jclass, jstring path, jint threads) {
    const char *chars = env->GetStringUTFChars(path, nullptr);
    if (!chars) return 0;
    auto *model = new Model();
    const bool loaded = load(*model, chars, threads);
    env->ReleaseStringUTFChars(path, chars);
    if (loaded) return reinterpret_cast<jlong>(model);
    delete model;
    return 0;
}

// Returns the values of all outputs one after the other, or null if it did not work.
extern "C" JNIEXPORT jfloatArray JNICALL
Java_helium314_keyboard_latin_dictation_cleanup_OnnxTagger_run(JNIEnv *env, jclass, jlong handle, jlongArray ids, jintArray widths) {
    const auto *model = reinterpret_cast<const Model *>(handle);
    const jsize count = env->GetArrayLength(ids);
    if (!model || count == 0 || env->GetArrayLength(widths) != static_cast<jsize>(OUTPUT_COUNT)) return nullptr;
    std::vector<int64_t> tokens(count);
    env->GetLongArrayRegion(ids, 0, count, reinterpret_cast<jlong *>(tokens.data()));
    std::vector<jint> outputWidths(OUTPUT_COUNT);
    env->GetIntArrayRegion(widths, 0, OUTPUT_COUNT, outputWidths.data());
    std::vector<float> result;
    if (!run(*model, tokens, outputWidths, result)) return nullptr;
    jfloatArray array = env->NewFloatArray(static_cast<jsize>(result.size()));
    if (array) env->SetFloatArrayRegion(array, 0, static_cast<jsize>(result.size()), result.data());
    return array;
}

extern "C" JNIEXPORT void JNICALL
Java_helium314_keyboard_latin_dictation_cleanup_OnnxTagger_release(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Model *>(handle);
}
