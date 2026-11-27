#include "page_field.hpp"
#include "page_warp.hpp"
#ifdef PDFCRAFT_PUBLIC_OPENCV
#include <opencv2/imgcodecs.hpp>
#endif

extern "C" JNIEXPORT jobject JNICALL
Java_org_folioscan_mobile_PagePrewarp_applyField(JNIEnv* env,jclass type,jobject original,jfloatArray prediction,jintArray code) {
    return folio_page::applyWarp(env,type,original,prediction,code,true);
}

namespace {
using namespace folio;
using namespace folio_page;
#ifndef PDFCRAFT_PUBLIC_OPENCV
using folio_cv::ArrayView;
#endif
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

#ifndef PDFCRAFT_PUBLIC_OPENCV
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
#endif

extern "C" void cvWarpPerspective(const void*,void*,const CvMat*,int,folio_page::Scalar);

extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_MagicProPageCache_trimFile(JNIEnv* env,jclass type,jstring source,jstring dest,jfloatArray normalized) {
    try {
        LocalPath srcPath(env,source),dstPath(env,dest);
#ifdef PDFCRAFT_PUBLIC_OPENCV
        auto src=cv::imread(srcPath.text,cv::IMREAD_COLOR);
        int h=src.rows,w=src.cols;
        auto data=src.data;
        size_t stride=src.step[0];
#else
        InputName name(srcPath.text);
        SourceMat src{folio_cv::readFile(name.value,1)};
        int h=matField<int>(src.view,8),w=matField<int>(src.view,12);
        auto data=matField<uint8_t*>(src.view,16);
        const auto* step=matField<const size_t*>(src.view,72);
        size_t stride=step ? *step : 0;
#endif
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
        require(folio_cv::homography(f,t,matrix),"Invalid crop homography");
        require(stride>=size_t(w)*3 && stride<=INT32_MAX,"Unsupported source stride");
        auto sourceBgr=header(w,h,16,data,int(stride)),targetBgr=header(dw,dh,16,cropped.data());
        cvWarpPerspective(&sourceBgr,&targetBgr,&matrix,9,{{255,255,255,0}});
#ifdef PDFCRAFT_PUBLIC_OPENCV
        require(cv::imwrite(dstPath.text,folio_cv::view(targetBgr)),"Cannot save trimmed page");
#else
        InputName output(dstPath.text);
        auto target=folio_cv::external(&targetBgr,false,true,0,nullptr);
        const ArrayView image{0x1010000,0,&target,0,0};
        // The original file entry creates a cv::String and empty vector of JPEG
        // options, then calls cv::imwrite directly with a Mat input (RVA 0x1bf78).
        require(folio_cv::writeFile(output.value,image,std::vector<int>{}),"Cannot save trimmed page");
#endif
    } catch (const std::exception& error) { report(env,error.what()); }
}

extern "C" JNIEXPORT jobject JNICALL
Java_org_folioscan_mobile_MagicProPageCache_readFull(JNIEnv* env,jclass type,jstring path) {
    try {
        LocalPath file(env,path);
#ifdef PDFCRAFT_PUBLIC_OPENCV
        auto decoded=cv::imread(file.text,cv::IMREAD_COLOR);
        int h=decoded.rows,w=decoded.cols;
        const auto* data=decoded.data;
        const auto* step=decoded.step.p;
#else
        InputName name(file.text);
        SourceMat decoded{folio_cv::readFile(name.value,1)};
        int h=matField<int>(decoded.view,8),w=matField<int>(decoded.view,12);
        const auto* data=matField<const uint8_t*>(decoded.view,16);
        const auto* step=matField<const size_t*>(decoded.view,72);
#endif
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
