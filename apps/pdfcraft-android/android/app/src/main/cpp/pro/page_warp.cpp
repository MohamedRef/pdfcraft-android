#include "page_warp.hpp"
#include "page_background.hpp"
#include "page_field.hpp"

#ifndef PDFCRAFT_PUBLIC_OPENCV
namespace folio_cv {
const ArrayView& noArray() asm("_ZN2cv7noArrayEv");
void remapImpl(const ArrayView&,const ArrayView&,const ArrayView&,const ArrayView&,int,int,const folio_page::Scalar&)
    asm("_ZN2cv5remapERKNS_11_InputArrayERKNS_12_OutputArrayES2_S2_iiRKNS_7Scalar_IdEE");
}
#endif

namespace {
using namespace folio;
using namespace folio_page;
using Bytes = std::vector<uint8_t>;
#ifndef PDFCRAFT_PUBLIC_OPENCV
using folio_cv::ArrayView;
#endif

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

Bytes warpPage(Bytes& input,std::vector<float>& field,int w,int h,bool fillMargins) {
    size_t pixels=area(w,h);
    Bytes smallMask(fillMargins ? samples : 0),output(3*pixels);
    for (int y=0; y<grid; ++y) for (int x=0; x<grid; ++x) {
        int i=y*grid+x;
        float dx=field[2*i],dy=field[2*i+1];
        if (fillMargins) smallMask[i]=(dx < -x || dx > grid-x || dy < -y || dy > grid-y) ? 255 : 0;
        field[2*i]=((dx+x)*w)/float(grid);
        field[2*i+1]=((dy+y)*h)/float(grid);
    }
    {
        std::vector<float> map(2*pixels);
        auto coarse=header(grid,grid,13,field.data()),full=header(w,h,13,map.data());
        cvResize(&coarse,&full,1);
        auto src=header(w,h,16,input.data()),dst=header(w,h,16,output.data());
#ifdef PDFCRAFT_PUBLIC_OPENCV
        auto target=folio_cv::view(dst);
        cv::remap(folio_cv::view(src), target, folio_cv::view(full), cv::noArray(),
                  cv::INTER_LINEAR, cv::BORDER_REPLICATE);
#else
        auto a=folio_cv::external(&src,false,true,0,nullptr),b=folio_cv::external(&dst,false,true,0,nullptr);
        auto f=folio_cv::external(&full,false,true,0,nullptr);
        ArrayView in{0x1010000,0,&a,0,0},out{0x2010000,0,&b,0,0},coords{0x1010000,0,&f,0,0};
        folio_cv::remapImpl(in,out,coords,folio_cv::noArray(),1,1,Scalar{});
#endif
    }
    if (fillMargins) {
        Bytes outside(pixels);
        auto from=header(grid,grid,0,smallMask.data()),to=header(w,h,0,outside.data());
        cvResize(&from,&to,0);
        fillOutside(output,input,outside,w,h);
    }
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

jobject folio_page::applyWarp(JNIEnv* env,jclass type,jobject original,jfloatArray prediction,jintArray code,bool fillMargins) {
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
        auto warped=warpPage(bgr,xy,w,h,fillMargins);
        return writePage(env,type,warped,w,h,int(float(w)*ratio),h);
    } catch (const std::exception& error) {
        report(env,error.what());
        return nullptr;
    }
}
