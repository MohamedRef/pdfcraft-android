#include "pro_cpu.hpp"
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <array>
#include <map>
#include <memory>

namespace {
using namespace folio;
struct Reader {
    std::vector<uint8_t> bytes;
    size_t pos=0;
    template<class T> T read() {
        require(pos+sizeof(T)<=bytes.size(), "Truncated classifier data");
        T value;
        std::memcpy(&value,bytes.data()+pos,sizeof(T));
        pos+=sizeof(T);
        return value;
    }
    std::vector<float> parameters(size_t n) {
        require(n<500000 && pos+4*n<=bytes.size(), "Truncated classifier coefficients");
        std::vector<float> values(n);
        std::memcpy(values.data(),bytes.data()+pos,4*n);
        pos+=4*n;
        return values;
    }
};
Reader asset(AAssetManager* assets,const char* path) {
    std::unique_ptr<AAsset,decltype(&AAsset_close)> a(AAssetManager_open(assets,path,AASSET_MODE_BUFFER),AAsset_close);
    require(bool(a),"Local No Shadow model data are missing");
    auto size=AAsset_getLength64(a.get());
    require(size>0 && size<=500000,"Invalid No Shadow asset length");
    Reader r;
    r.bytes.resize(size_t(size));
    require(AAsset_read(a.get(),r.bytes.data(),r.bytes.size())==size,"Cannot read No Shadow asset");
    return r;
}
struct Tensor { int c,h,w; std::vector<float> v; };
using Params=std::map<int,int>;
int get(const Params& p,int k,int fallback=0) { auto i=p.find(k);return i==p.end()?fallback:i->second; }
Tensor convolution(const Tensor& src,const Params& p,Reader& r,bool depthwise) {
    int outC=get(p,0),kernel=get(p,1),stride=get(p,3),pad=get(p,4),groups=depthwise?src.c:1;
    int outW=(src.w+2*pad-kernel)/stride+1,outH=(src.h+2*pad-kernel)/stride+1;
    int perGroup=src.c/groups;
    require(outC>0 && outC<=128 && (kernel==1 || kernel==3) && (stride==1 || stride==2) &&
            get(p,5)==1 && get(p,6)==outC*perGroup*kernel*kernel && (!depthwise || get(p,7)==src.c),
            "Unsupported local convolution shape");
    require(r.read<int>()==0,"Unexpected classifier weight encoding");
    auto weights=r.parameters(get(p,6)),bias=r.parameters(outC);
    Tensor dst{outC,outH,outW,std::vector<float>(size_t(outC)*area(outW,outH))};
    for (int oc=0;oc<outC;oc++) {
        float* out=dst.v.data()+size_t(oc)*outH*outW;
        std::fill_n(out,outH*outW,bias[oc]);
        for (int ic=0;ic<perGroup;ic++) {
            int channel=depthwise?oc:ic;
            const float* input=src.v.data()+size_t(channel)*src.h*src.w;
            const float* coeff=weights.data()+size_t(oc*perGroup+ic)*kernel*kernel;
            for (int ky=0;ky<kernel;ky++) for (int kx=0;kx<kernel;kx++) {
                const float weight=coeff[ky*kernel+kx];
                for (int y=0;y<outH;y++) {
                    int sy=y*stride-pad+ky;
                    if (sy<0 || sy>=src.h) continue;
                    for (int x=0;x<outW;x++) {
                        int sx=x*stride-pad+kx;
                        if (sx>=0 && sx<src.w) out[y*outW+x]+=weight*input[sy*src.w+sx];
                    }
                }
            }
        }
    }
    return dst;
}
Tensor pool(const Tensor& src,const Params& p) {
    bool global=get(p,4)!=0;
    int k=global?src.w:get(p,1), stride=global?src.w:get(p,2);
    require(src.w==src.h && ((global && get(p,0)==1) || (!global && k==2 && stride==2 && get(p,0)==0)),
            "Unsupported classifier pooling shape");
    int size=(src.w-k)/stride+1;
    Tensor dst{src.c,size,size,std::vector<float>(size_t(src.c)*size*size)};
    for (int c=0;c<src.c;c++) for (int y=0;y<size;y++) for (int x=0;x<size;x++) {
        float result=global?0.0f:std::numeric_limits<float>::lowest();
        for (int ky=0;ky<k;ky++) for (int kx=0;kx<k;kx++) {
            float value=src.v[(c*src.h+y*stride+ky)*src.w+x*stride+kx];
            result=global?result+value:std::max(result,value);
        }
        dst.v[(c*size+y)*size+x]=global?result/float(k*k):result;
    }
    return dst;
}
Tensor dense(const Tensor& src,const Params& p,Reader& r) {
    int outputs=get(p,0),inputs=int(src.v.size());
    require((outputs==2 || outputs==256) && get(p,1)==1 && inputs*outputs==get(p,2),"Invalid classifier dense shape");
    require(r.read<int>()==0,"Unexpected dense weight encoding");
    auto weights=r.parameters(size_t(inputs)*outputs),bias=r.parameters(outputs);
    Tensor dst{outputs,1,1,std::move(bias)};
    for (int o=0;o<outputs;o++) for (int i=0;i<inputs;i++) dst.v[o]+=src.v[i]*weights[o*inputs+i];
    return dst;
}
std::vector<float> score(Reader graph,Reader weights,Tensor input) {
    require(graph.read<int>()==7767517 && graph.read<int>()==35 && graph.read<int>()==35,"Unexpected No Shadow topology");
    for (int layer=0;layer<35;layer++) {
        int type=graph.read<int>(),numInputs=graph.read<int>(),numOutputs=graph.read<int>();
        require(numInputs==(layer==0?0:1) && numOutputs==1,"Unexpected model connectivity");
        if (numInputs) require(graph.read<int>()==layer-1,"Nonsequential model input");
        require(graph.read<int>()==layer,"Unexpected output blob");
        Params p;
        for (int id=graph.read<int>();id!=-233;id=graph.read<int>()) { require(id>=0 && id<=20,"Unknown classifier parameter");p[id]=graph.read<int>(); }
        switch (type) {
            case 16: break; // Input
            case 6: case 42: input=convolution(input,p,weights,type==42);break;
            case 26: for (float& x:input.v) x=std::max(0.0f,x);break;
            case 21: input=pool(input,p);break;
            case 27: input.c=int(input.v.size()); input.h=1; input.w=1;break;
            case 15: input=dense(input,p,weights);break;
            case 32: {
                require(input.v.size()==2 && layer==34,"Unexpected classifier output");
                float max=std::max(input.v[0],input.v[1]);
                float a=std::exp(input.v[0]-max), b=std::exp(input.v[1]-max), total=a+b;
                input.v[0]=a/total; input.v[1]=b/total;
                break;
            }
            default: throw std::runtime_error("Unknown No Shadow classifier layer");
        }
    }
    require(graph.pos==graph.bytes.size() && weights.pos==weights.bytes.size(),"Extra classifier data");
    return input.v;
}
}
extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_NoShadowClassifier_classify(JNIEnv* env,jclass,jobject manager,jfloatArray samples) {
    try {
        AAssetManager* am=AAssetManager_fromJava(env,manager);
        folio::require(am,"Missing asset manager");
        auto output=score(asset(am,"pro-graphs/no-shadow.param.bin"),asset(am,"pro-graphs/no-shadow.weights.bin"),
                          {3,224,224,folio::floats(env,samples,3*224*224)});
        return folio::toJava(env,output);
    } catch (const std::exception& e) { folio::report(env,e.what()); return nullptr; }
}
