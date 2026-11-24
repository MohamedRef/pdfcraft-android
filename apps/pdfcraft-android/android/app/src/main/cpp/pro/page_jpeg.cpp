#include "pro_cpu.hpp"
#include "jpeg_saved_stream.hpp"
#include <array>
#include <csetjmp>
#include <cstdlib>
#include <dlfcn.h>
#include <memory>

namespace {
// Public compressor prefix of the ARM64 IJG 9f library supplied by the local OCR AAR.
// jpeg_CreateCompress checks both the API version and the complete struct size before use.
struct JpegError {
    void (*fatal)(void*);
    alignas(8) unsigned char remaining[248];
    std::jmp_buf escape;
};
struct Compressor;
struct Component {
    int id,index,hSampling,vSampling,quantIndex,dcIndex,acIndex;
    unsigned blocksWide,blocksHigh;
    int horizontalSize,verticalSize;
};
using TransformRow=void(*)(Compressor*,Component*,uint8_t**,int16_t*,unsigned,unsigned);
struct ForwardDct {
    void (*startPass)(Compressor*);
    TransformRow forward[10];
};
struct Compressor {
    JpegError* error;
    void* memory;
    void* progress;
    void* appContext;
    int isDecompressor, state;
    void* destination;
    unsigned width,height;
    int channels,space;
    alignas(8) unsigned char beforeQuantTables[0x70-0x40];
    uint16_t* quantTables[4];
    unsigned char beforeEntropyOptions[0x128-0x90];
    int optimizeCoding;
    int ccirSampling,fancyDownsampling;
    unsigned char beforeDct[0x228-0x134];
    ForwardDct* dct;
    unsigned char afterDct[0x248-0x230];
};
static_assert(sizeof(Compressor)==0x248 && offsetof(Compressor,width)==0x30 && offsetof(Compressor,space)==0x3c
              && offsetof(Compressor,optimizeCoding)==0x128 && offsetof(Compressor,dct)==0x228
              && offsetof(Compressor,fancyDownsampling)==0x130 && offsetof(Compressor,quantTables)==0x70 && offsetof(Component,blocksWide)==0x1c);

struct Codec {
    void* lib=dlopen("libjpeg.so",RTLD_NOW|RTLD_LOCAL);
    template<class Function> Function get(const char* name) {
        auto fn=lib?reinterpret_cast<Function>(dlsym(lib,name)):nullptr;
        folio::require(fn!=nullptr,"Cannot load the bundled IJG JPEG encoder");
        return fn;
    }
    using Dest = void(*)(Compressor*,unsigned char**,unsigned long*);
    using Table = void(*)(Compressor*,int,const unsigned int*,int,int);
    using Rows = unsigned(*)(Compressor*,unsigned char**,unsigned);
    void* (*errorManager)(void*)=get<decltype(errorManager)>("jpeg_std_error");
    void (*create)(Compressor*,int,size_t)=get<decltype(create)>("jpeg_CreateCompress");
    void (*destroy)(Compressor*)=get<decltype(destroy)>("jpeg_destroy_compress");
    void (*defaults)(Compressor*)=get<decltype(defaults)>("jpeg_set_defaults");
    void (*quality)(Compressor*,int,int)=get<decltype(quality)>("jpeg_set_quality");
    int (*scale)(int)=get<decltype(scale)>("jpeg_quality_scaling");
    Dest destination=get<Dest>("jpeg_mem_dest");
    Table table=get<Table>("jpeg_add_quant_table");
    void (*start)(Compressor*,int)=get<decltype(start)>("jpeg_start_compress");
    Rows rows=get<Rows>("jpeg_write_scanlines");
    void (*finish)(Compressor*)=get<decltype(finish)>("jpeg_finish_compress");
};
struct Encoding {
    Compressor compressor{};
    JpegError errors{};
    unsigned char* encoded=nullptr;
    unsigned long length=0;
    ~Encoding() { std::free(encoded); }
};
void fail(void* context) {
    auto* compressor=static_cast<Compressor*>(context);
    std::longjmp(compressor->error->escape,1);
}
using Table=std::array<unsigned,64>;
Table readTable(JNIEnv* env,jintArray array) {
    Table table{};
    if (array) {
        folio::require(env->GetArrayLength(array)==64,"Invalid JPEG table size");
        std::array<jint,64> values{};
        env->GetIntArrayRegion(array,0,64,values.data());
        folio::require(!env->ExceptionCheck(),"Cannot read JPEG table");
        for (int i=0;i<64;i++) {
            folio::require(values[i]>=1 && values[i]<=65535,"JPEG quantizer out of range");
            table[i]=unsigned(values[i]);
        }
    }
    return table;
}
struct ProfilePass {
    struct Channel {
        folio_jpeg::Histogram dcCount{},acCount{};
        folio_jpeg::Costs dcCost{},acCost{};
        folio_jpeg::Quantizer quant;
        int predictor=0;
        unsigned row=0;
    };
    std::array<Channel,3> channels{};
    std::vector<folio_jpeg::Block> raw;
    std::vector<folio_jpeg::DcTrace> trace;
    bool gatherStats=true;
    explicit ProfilePass(unsigned maxBlocks):raw(maxBlocks),trace(maxBlocks) {}
    void finalizeStats() {
        for (auto& ch:channels) {
            ch.dcCost=folio_jpeg::huffmanLengths(ch.dcCount);
            ch.acCost=folio_jpeg::huffmanLengths(ch.acCount);
            ch.predictor=0; ch.row=0;
        }
        gatherStats=false;
    }
};

void transformRow(Compressor* c,Component* component,uint8_t** rows,int16_t* output,unsigned col,unsigned count) {
    auto* pass=static_cast<ProfilePass*>(c->appContext);
    // IJG's optimized sequential path calls this on one entire real component row
    // before adding right and lower dummy MCU blocks (IJG 9f ARM64 RVA 0xf050).
    if (!pass || component->index<0 || component->index>2 || !count || count>pass->raw.size() ||
        col || count!=component->blocksWide || component->vSampling<1 ||
        component->horizontalSize!=8 || component->verticalSize!=8) fail(c);
    auto& ch=pass->channels[component->index];
    for (unsigned x=0;x<count;++x) {
        auto& raw=pass->raw[x];
        raw=folio_jpeg::transform(rows,8*x,ch.quant.table[0]);
        if (pass->gatherStats)
            folio_jpeg::gather(raw,ch.quant.table,output+64*x,ch.dcCount,ch.acCount,ch.predictor);
    }
    if (!pass->gatherStats) {
        if (ch.row%unsigned(component->vSampling)==0) ch.predictor=0;
        folio_jpeg::selectRow(pass->raw,count,ch.quant,ch.dcCost,ch.acCost,ch.predictor,output,pass->trace);
    }
    ++ch.row;
}

bool encode(const Codec& api,Encoding& state,const folio::BitmapPixels& pixels,int quality,
            const Table& luma,const Table& chroma,ProfilePass* pass,uint8_t* row) {
    auto& c=state.compressor;
    api.errorManager(&state.errors);
    state.errors.fatal=fail;
    c.error=&state.errors;
    // All owned allocations live in the caller. The JPEG C library reports failures via error_exit.
    if (setjmp(state.errors.escape)) {
        if (c.memory) api.destroy(&c);
        return false;
    }
    api.create(&c,90,sizeof(c));
    c.width=pixels.info.width;
    c.height=pixels.info.height;
    c.channels=3;
    c.space=2; // JCS_RGB, sampled as YCbCr by jpeg_set_defaults.
    api.defaults(&c);
    if (pass) c.optimizeCoding=1;
    api.quality(&c,quality,1);
    if (luma[0]) {
        // The original 6b compressor uses 8x8 DCTs after chroma reduction.
        // IJG 9f otherwise selects 16x16 input DCTs for Cb/Cr (RVA 0x17768).
        c.fancyDownsampling=0;
        int scale=api.scale(quality);
        api.table(&c,0,luma.data(),scale,1);
        api.table(&c,1,chroma.data(),scale,1);
    }
    api.destination(&c,&state.encoded,&state.length);
    c.appContext=pass;
    api.start(&c,1);
    if (pass) {
        if (!c.dct || !c.quantTables[0] || !c.quantTables[1]) fail(&c);
        for (int i=0;i<3;++i) {
            folio_jpeg::Quant actual;
            std::copy_n(c.quantTables[i?1:0],64,actual.data());
            pass->channels[i].quant.setup(actual);
            c.dct->forward[i]=transformRow;
        }
    }
    for (unsigned y=0;y<pixels.info.height;y++) {
        const uint8_t* source=pixels.row(y);
        for(unsigned x=0;x<pixels.info.width;x++) std::memcpy(row+3*x,source+4*x,3);
        if (api.rows(&c,&row,1)!=1) { api.destroy(&c); return false; }
    }
    if (!pass || !pass->gatherStats) api.finish(&c);
    api.destroy(&c);
    return true;
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_folioscan_mobile_LearnedJpeg_encodeRgb(JNIEnv* env,jclass,jobject image,jint quality,jintArray first,jintArray second,jboolean optimizeHuffman) {
    try {
        static const Codec api{};
        folio::BitmapPixels pixels(env,image);
        auto luma=readTable(env,first),chroma=readTable(env,second);
        std::vector<uint8_t> row(size_t(pixels.info.width)*3);
        std::unique_ptr<ProfilePass> profile;
        if (optimizeHuffman) {
            profile=std::make_unique<ProfilePass>((pixels.info.width+7)/8);
            Encoding gather;
            // The first pass collects the original single-component symbol counts. It
            // stores its marker prefix in an owned buffer and discards the temporary scan.
            gather.length=65536;
            gather.encoded=static_cast<unsigned char*>(std::malloc(gather.length));
            folio::require(gather.encoded!=nullptr,"Cannot allocate JPEG header");
            folio::require(encode(api,gather,pixels,quality,luma,chroma,profile.get(),row.data()),"JPEG statistics failed");
            profile->finalizeStats();
        }
        Encoding state;
        folio::require(encode(api,state,pixels,quality,luma,chroma,profile.get(),row.data()),"JPEG compression failed");
        folio::require(state.length>0 && state.length<=unsigned(std::numeric_limits<jsize>::max()),"JPEG page too large");
        std::vector<uint8_t> saved;
        const uint8_t* output=state.encoded;
        size_t length=state.length;
        if (optimizeHuffman) {
            saved=folio_jpeg::saved_stream::rewrite(output,length);
            output=saved.data();
            length=saved.size();
        }
        folio::require(length<=size_t(std::numeric_limits<jsize>::max()),"JPEG output too large");
        jbyteArray out=env->NewByteArray(jsize(length));
        if (out) env->SetByteArrayRegion(out,0,jsize(length),reinterpret_cast<const jbyte*>(output));
        return out;
    } catch (const std::exception& e) { folio::report(env,e.what()); return nullptr; }
}
