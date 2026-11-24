#include "page_background.hpp"
#include "page_field.hpp"

namespace folio_cv {
const ArrayView& noArray() asm("_ZN2cv7noArrayEv");
void remapImpl(const ArrayView&,const ArrayView&,const ArrayView&,const ArrayView&,int,int,const folio_page::Scalar&)
    asm("_ZN2cv5remapERKNS_11_InputArrayERKNS_12_OutputArrayES2_S2_iiRKNS_7Scalar_IdEE");
}

namespace {
using namespace folio;
using namespace folio_page;
using Bytes = std::vector<uint8_t>;
using folio_cv::ArrayView;

float outputAspect(const std::vector<float>& xy) {
    // The ARM64 loads lane 1 of the single-channel column sum, which is always zero.
    double horizontalVariation=0;
    for (int x=1; x<grid; ++x) {
        size_t i=2*((grid/2)*grid+x)+1;
        horizontalVariation+=std::abs(xy[i]-xy[i-2]);
    }
    return float(horizontalVariation)/float(grid)+1.0f;
}

Bytes readBgr(const BitmapPixels& page,int w,int h) {
    Bytes result(3*area(w,h));
    for (int y=0; y<h; ++y) {
        const uint8_t* row=page.row(y);
        for (int x=0; x<w; ++x) {
            size_t i=3*(size_t(y)*w+x);
            result[i]=row[4*x+2]; result[i+1]=row[4*x+1]; result[i+2]=row[4*x];
        }
    }
    return result;
}

Bytes warpPage(Bytes& input,std::vector<float>& field,int w,int h) {
    size_t pixels=area(w,h);
    Bytes smallMask(samples),outside(pixels),output(3*pixels);
    for (int y=0; y<grid; ++y) for (int x=0; x<grid; ++x) {
        int i=y*grid+x;
        float dx=field[2*i],dy=field[2*i+1];
        smallMask[i]=(dx < -x || dx > grid-x || dy < -y || dy > grid-y) ? 255 : 0;
        field[2*i]=((dx+x)*w)/float(grid);
        field[2*i+1]=((dy+y)*h)/float(grid);
    }
    {
        std::vector<float> map(2*pixels);
        auto coarse=header(grid,grid,13,field.data()),full=header(w,h,13,map.data());
        cvResize(&coarse,&full,1);
        auto src=header(w,h,16,input.data()),dst=header(w,h,16,output.data());
        auto a=folio_cv::external(&src,false,true,0,nullptr),b=folio_cv::external(&dst,false,true,0,nullptr);
        auto f=folio_cv::external(&full,false,true,0,nullptr);
        ArrayView in{0x1010000,0,&a,0,0},out{0x2010000,0,&b,0,0},coords{0x1010000,0,&f,0,0};
        folio_cv::remapImpl(in,out,coords,folio_cv::noArray(),1,1,Scalar{});
    }
    auto from=header(grid,grid,0,smallMask.data()),to=header(w,h,0,outside.data());
    cvResize(&from,&to,0);
    fillOutside(output,input,outside,w,h);
    return output;
}

jobject writePage(JNIEnv* env,jclass type,Bytes& bgr,int w,int h,int outW,int outH) {
    area(outW,outH);
    jmethodID factory=env->GetStaticMethodID(type,"allocate","(II)Landroid/graphics/Bitmap;");
    require(factory,"Page bitmap factory missing");
    jobject result=env->CallStaticObjectMethod(type,factory,outW,outH);
    require(result && !env->ExceptionCheck(),"Cannot allocate corrected page");
    BitmapPixels out(env,result);
    auto from=header(w,h,16,bgr.data());
    Bytes sized;
    if (w!=outW || h!=outH) {
        sized.resize(3*area(outW,outH));
        auto to=header(outW,outH,16,sized.data());
        cvResize(&from,&to,1);
        bgr.swap(sized);
    }
    for (int y=0; y<outH; ++y) {
        uint8_t* row=out.row(y);
        for (int x=0; x<outW; ++x) {
            size_t i=3*(size_t(y)*outW+x);
            row[4*x]=bgr[i+2]; row[4*x+1]=bgr[i+1]; row[4*x+2]=bgr[i]; row[4*x+3]=255;
        }
    }
    return result;
}
}

extern "C" JNIEXPORT jobject JNICALL
Java_org_folioscan_mobile_PagePrewarp_applyField(JNIEnv* env,jclass type,jobject original,jfloatArray prediction,jintArray code) {
    try {
        require(code && env->GetArrayLength(code)==1,"Missing page progress code");
        auto xy=smoothField(floats(env,prediction,2*samples));
        float score=fieldConfidence(xy);
        int w,h;
        Bytes bgr;
        {
            BitmapPixels image(env,original);
            w=image.info.width; h=image.info.height;
            jint status=(score==0.0f || w/h>=3 || h/w>=3) ? 0 : score<0.5f ? 1 : score<5.0f ? 2 : 3;
            env->SetIntArrayRegion(code,0,1,&status);
            require(!env->ExceptionCheck(),"Cannot publish page warp status");
            if (status<2) return original;
            bgr=readBgr(image,w,h);
        }
        float ratio=outputAspect(xy);
        require(std::isfinite(ratio) && ratio>=1.0f && double(w)*double(ratio)<=INT32_MAX,"Invalid corrected page aspect ratio");
        auto warped=warpPage(bgr,xy,w,h);
        return writePage(env,type,warped,w,h,int(float(w)*ratio),h);
    } catch (const std::exception& error) {
        report(env,error.what());
        return nullptr;
    }
}

namespace {
struct LocalPath {
    JNIEnv* env;
    jstring path;
    const char* text;
    LocalPath(JNIEnv* env,jstring path): env(env),path(path),text(env->GetStringUTFChars(path,nullptr)) {
        require(text,"Unable to access image path");
    }
    ~LocalPath() { env->ReleaseStringUTFChars(path,text); }
};
}

namespace folio_cv {
struct StringStorage { void* data=nullptr; size_t length=0; };
char* allocateString(StringStorage*,size_t) asm("_ZN2cv6String8allocateEm");
void releaseString(StringStorage*) asm("_ZN2cv6String10deallocateEv");
MatView readFile(const StringStorage&,int) asm("_ZN2cv6imreadERKNS_6StringEi");
bool writeFile(const StringStorage&,const ArrayView&,const std::vector<int>&)
    asm("_ZN2cv7imwriteERKNS_6StringERKNS_11_InputArrayERKNSt6__ndk16vectorIiNS6_9allocatorIiEEEE");
void createMat(MatView*,int,const int*,int) asm("_ZN2cv3Mat6createEiPKii");
}

// The native file entry uses cv::imread, which applies the image's EXIF orientation.
namespace {
struct InputName {
    folio_cv::StringStorage value;
    explicit InputName(const char* path) {
        auto size=std::strlen(path);
        require(size>0,"Empty source path");
        std::memcpy(folio_cv::allocateString(&value,size),path,size);
    }
    ~InputName() { folio_cv::releaseString(&value); }
};
struct SourceMat {
    folio_cv::MatView view;
    ~SourceMat() {
        // Resize this unique two-dimensional Mat to zero to release its reference-counted storage.
        const int empty[2]={0,0};
        folio_cv::createMat(&view,2,empty,16);
    }
};
template<class T> T matField(const folio_cv::MatView& view,size_t off) {
    T v;
    std::memcpy(&v,view.storage+off,sizeof(v));
    return v;
}
}

extern "C" int cvFindHomography(const CvMat*,const CvMat*,CvMat*,int,double,CvMat*,int,double);
extern "C" void cvWarpPerspective(const void*,void*,const CvMat*,int,folio_page::Scalar);

extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_MagicProPageCache_trimFile(JNIEnv* env,jclass type,jstring source,jstring dest,jfloatArray normalized) {
    try {
        LocalPath srcPath(env,source),dstPath(env,dest);
        InputName name(srcPath.text);
        SourceMat src{folio_cv::readFile(name.value,1)};
        int h=matField<int>(src.view,8),w=matField<int>(src.view,12);
        auto data=matField<uint8_t*>(src.view,16);
        require(data && h>0 && w>0,"Cannot decode source JPEG");
        require(normalized && env->GetArrayLength(normalized)==8,"Missing page crop");
        jmethodID geometry=env->GetStaticMethodID(type,"trimGeometry","([FII)[I");
        require(geometry,"Missing trim geometry method");
        auto points=static_cast<jintArray>(env->CallStaticObjectMethod(type,geometry,normalized,w,h));
        require(points && !env->ExceptionCheck(),"Cannot compute crop dimensions");
        jint q[10];
        env->GetIntArrayRegion(points,0,10,q);
        require(!env->ExceptionCheck(),"Cannot read crop");
        int dw=q[8],dh=q[9];
        std::vector<uint8_t> cropped(3*area(dw,dh));
        float from[8],to[8]={0,0,float(dw),0,float(dw),float(dh),0,float(dh)};
        std::copy(q,q+8,from);
        auto f=header(1,4,13,from),t=header(1,4,13,to);
        double coefficients[9]={};
        auto matrix=header(3,3,6,coefficients);
        require(cvFindHomography(&f,&t,&matrix,0,3.0,nullptr,2000,.995)!=0,"Invalid crop homography");
        const size_t* step=matField<const size_t*>(src.view,72);
        require(step && *step<=INT32_MAX,"Unsupported source stride");
        auto sourceBgr=header(w,h,16,data,int(*step)),targetBgr=header(dw,dh,16,cropped.data());
        cvWarpPerspective(&sourceBgr,&targetBgr,&matrix,9,{{255,255,255,0}});
        InputName output(dstPath.text);
        auto target=folio_cv::external(&targetBgr,false,true,0,nullptr);
        const ArrayView image{0x1010000,0,&target,0,0};
        // The original file entry creates a cv::String and empty vector of JPEG
        // options, then calls cv::imwrite directly with a Mat input (RVA 0x1bf78).
        require(folio_cv::writeFile(output.value,image,std::vector<int>{}),"Cannot save trimmed page");
    } catch (const std::exception& error) { report(env,error.what()); }
}

extern "C" JNIEXPORT jobject JNICALL
Java_org_folioscan_mobile_MagicProPageCache_readFull(JNIEnv* env,jclass type,jstring path) {
    try {
        LocalPath file(env,path);
        InputName name(file.text);
        SourceMat decoded{folio_cv::readFile(name.value,1)};
        int h=matField<int>(decoded.view,8),w=matField<int>(decoded.view,12);
        const auto* data=matField<const uint8_t*>(decoded.view,16);
        const auto* step=matField<const size_t*>(decoded.view,72);
        area(w,h);
        require(data && step && *step>=size_t(w)*3,"Cannot decode cached page");
        jmethodID factory=env->GetStaticMethodID(type,"allocate","(II)Landroid/graphics/Bitmap;");
        require(factory,"Missing JPEG bitmap factory");
        jobject image=env->CallStaticObjectMethod(type,factory,w,h);
        require(image && !env->ExceptionCheck(),"Cannot allocate JPEG bitmap");
        BitmapPixels page(env,image);
        for (int y=0;y<h;++y) {
            const uint8_t* bgr=data+size_t(y)*(*step);
            uint8_t* rgba=page.row(y);
            for (int x=0;x<w;++x) {
                rgba[4*x]=bgr[3*x+2]; rgba[4*x+1]=bgr[3*x+1];
                rgba[4*x+2]=bgr[3*x]; rgba[4*x+3]=255;
            }
        }
        return image;
    } catch (const std::exception& error) {
        report(env,error.what());
        return nullptr;
    }
}
