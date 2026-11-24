#include "pro_cpu.hpp"
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <memory>
#include <string>

// Declarations for the public generic runtime functions exported by the pinned ARM64 build.
// Both layouts below correspond to its 64-bit Android libc++ ABI, see the parity audit.
namespace MNN {
class Session;
struct ScheduleConfig {
    uintptr_t savedTensorNames[3]{};
    int type = 0;
    int numThread = 1;
    uintptr_t pathLists[6]{};
    int pathFlags = 0;
    int backupType = 0;
    uintptr_t reserved = 0;
    void* backendConfig = nullptr;
};
static_assert(offsetof(ScheduleConfig,type)==24 && offsetof(ScheduleConfig,backendConfig)==96);
class Tensor {
    alignas(8) uint8_t members[0x48];
public:
    enum DimensionType { TENSORFLOW, CAFFE };
    Tensor(const Tensor*, DimensionType, bool);
    ~Tensor();
    int size() const;
    bool copyFromHostTensor(const Tensor*);
    bool copyToHostTensor(Tensor*) const;
    float* host() const { float* data; std::memcpy(&data, members+16, sizeof(data)); return data; }
};
class Interpreter {
public:
    static Interpreter* createFromBuffer(const void*,size_t);
    ~Interpreter();
    Session* createSession(ScheduleConfig const&);
    Tensor* getSessionInput(const Session*,const char*);
    Tensor* getSessionOutput(const Session*,const char*);
    int runSession(Session*) const;
};
}

namespace {
struct DeleteInterpreter {
    void operator()(MNN::Interpreter* model) const {
        if (!model) return;
        model->~Interpreter();
        ::operator delete(static_cast<void*>(model));
    }
};
}
using namespace folio;
extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_ProCpu_forwardCpu(JNIEnv* env, jclass, jobject manager, jstring graph,
                                         jfloatArray data, jint outputCount, jint threads) {
    try {
        require(manager && graph && data && outputCount >= 0, "Invalid graph request");
        const char* chars = env->GetStringUTFChars(graph,nullptr);
        require(chars!=nullptr, "Cannot read graph name");
        std::string name(chars);
        env->ReleaseStringUTFChars(graph,chars);
        require(name=="radar" || name=="background" || name=="coarse" || name=="fine" || name=="legacy" || name=="dewarp" || name=="page-border" || name=="book-turn" ||
                name=="book-curve-outline" || name=="page-dewarp-true" || name=="page-dewarp-false",
                "Unknown graph");
        const std::string path = "pro-graphs/" + name + ".mnn";
        AAssetManager* androidAssets = AAssetManager_fromJava(env,manager);
        require(androidAssets != nullptr, "Missing Android asset manager");
        std::unique_ptr<AAsset,decltype(&AAsset_close)> asset(
                AAssetManager_open(androidAssets,path.c_str(),AASSET_MODE_BUFFER),&AAsset_close);
        require(bool(asset),"Local pretrained graph missing");
        auto length = AAsset_getLength64(asset.get());
        const void* bytes = AAsset_getBuffer(asset.get());
        require(bytes && length>0 && length<16000000,"Invalid pretrained graph");
        // Constructor creates one CPU session for this invocation. No image procedure is linked.
        std::unique_ptr<MNN::Interpreter,DeleteInterpreter> model(MNN::Interpreter::createFromBuffer(bytes,size_t(length)));
        require(bool(model), "MNN could not load trained graph");
        uint32_t backend[6]{};
        MNN::ScheduleConfig schedule;
        require(threads == 1 || threads == 4, "Unsupported local scanner session size");
        schedule.numThread = threads;
        schedule.backendConfig = backend;
        MNN::Session* session = model->createSession(schedule);
        require(session,"MNN could not create CPU session");
        auto* input = model->getSessionInput(session,nullptr);
        auto* output = model->getSessionOutput(session,nullptr);
        require(input && output,"MNN graph has no default input or output");
        MNN::Tensor hostInput(input,MNN::Tensor::CAFFE,true);
        MNN::Tensor hostOutput(output,MNN::Tensor::CAFFE,true);
        int inputCount = env->GetArrayLength(data);
        if (outputCount == 0 && name == "page-border") {
            int bytes = hostOutput.size();
            require(bytes > 0 && bytes <= 4*1024*1024 && bytes%4 == 0,"Border tensor length out of bounds");
            outputCount = bytes / 4;
        }
        require(hostInput.host() && hostOutput.host() && hostInput.size()==int64_t(inputCount)*4 &&
                hostOutput.size()==int64_t(outputCount)*4,"MNN graph tensor shape differs from the model inventory");
        env->GetFloatArrayRegion(data,0,inputCount,hostInput.host());
        require(!env->ExceptionCheck() && input->copyFromHostTensor(&hostInput),"MNN input copy failed");
        require(model->runSession(session)==0,"MNN CPU inference failed");
        require(output->copyToHostTensor(&hostOutput),"MNN output copy failed");
        jfloatArray result = env->NewFloatArray(outputCount);
        if (result) env->SetFloatArrayRegion(result,0,outputCount,hostOutput.host());
        return result;
    } catch (const std::exception& error) { report(env,error.what()); return nullptr; }
}
