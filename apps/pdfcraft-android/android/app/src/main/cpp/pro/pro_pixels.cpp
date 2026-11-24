#include "pro_cpu.hpp"

#include "cv_abi.hpp"
using namespace folio;
namespace {
constexpr int U8=0, U16=2, I16=3, F32=5;
CvMat header(int w,int h,int type,void* pixels,int stride=0) {
    CvMat mat{};
    cvInitMatHeader(&mat,h,w,type,pixels,stride);
    return mat;
}
template<class T> std::vector<T> resized(const T* input,int w,int h,int dstW,int dstH,int type) {
    std::vector<T> out(area(dstW,dstH));
    auto source=header(w,h,type,const_cast<T*>(input));
    auto dest=header(dstW,dstH,type,out.data());
    cvResize(&source,&dest,1);
    return out;
}
void blurLegacy(std::vector<uint8_t>& input, int side) {
    std::vector<uint8_t> filtered(input.size());
    auto src=header(side,side,U8,input.data()),dst=header(side,side,U8,filtered.data());
    folio_cv::gaussian(src,dst,5,3.0,3.0);
    input.swap(filtered);
}
template<class T> std::vector<T> fullMap(std::vector<float> values,int side,int w,int h,int type,bool reciprocal) {
    if (reciprocal) for (auto& v:values) v = v == 0.0f ? 0.0f : 256.0f/v;
    std::vector<T> quant(values.size());
    auto src=header(side,3*side,F32,values.data());
    auto dest=header(side,3*side,type,quant.data());
    cvConvertScale(&src,&dest,reciprocal ? 1.0 : 256.0,0.0);
    // Each of the three original 16-bit matrices is one tall vertical RGB stack.
    return resized(quant.data(),side,3*side,w,3*h,type);
}
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_ProCpu_samplePixels(JNIEnv* env,jclass,jobject image,jint width,jint height,jboolean bgr,jint interpolation) {
    try {
        BitmapPixels pixels(env,image);
        size_t plane=area(width,height);
        std::vector<uint8_t> input(area(pixels.info.width,pixels.info.height)*3), small(plane*3);
        for (unsigned y=0;y<pixels.info.height;y++) {
            auto* row=pixels.row(y);
            for (unsigned x=0;x<pixels.info.width;x++) {
                size_t i=(size_t(y)*pixels.info.width+x)*3;
                // Reconstruct the three-channel source before resizing so its OpenCV kernel matches.
                input[i]=row[4*x+2]; input[i+1]=row[4*x+1]; input[i+2]=row[4*x];
            }
        }
        auto src=header(pixels.info.width,pixels.info.height,U8+2*8,input.data());
        auto dst=header(width,height,U8+2*8,small.data());
        require(interpolation==1 || interpolation==3,"Unknown model resize mode");
        cvResize(&src,&dst,interpolation);
        std::vector<float> out(3*plane);
        for (size_t i=0;i<plane;i++) for (int c=0;c<3;c++)
            out[c*plane+i]=small[3*i+(bgr ? c : 2-c)];
        return toJava(env,out);
    } catch (const std::exception& e) { report(env,e.what()); return nullptr; }
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_ProCpu_resizePlanes(JNIEnv* env,jclass,jfloatArray data,jint side,jint destSide,jint channels) {
    try {
        require(channels==3,"Expected three planar channels");
        const size_t from=area(side,side),to=area(destSide,destSide);
        auto src=floats(env,data,3*from);
        std::vector<float> out(3*to);
        for (int c=0;c<3;c++) {
            auto a=header(side,side,F32,src.data()+c*from);
            auto b=header(destSide,destSide,F32,out.data()+c*to);
            cvResize(&a,&b,1);
        }
        return toJava(env,out);
    } catch (const std::exception& e) { report(env,e.what()); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_ProCpu_composeNew(JNIEnv* env,jclass,jobject image,jfloatArray bg,jfloatArray coarse,jfloatArray fine) {
    try {
        BitmapPixels pixels(env,image);
        const int w=pixels.info.width,h=pixels.info.height;
        size_t plane=area(w,h);
        auto gain=fullMap<uint16_t>(floats(env,bg,3*480*480),480,w,h,U16,true);
        auto low=fullMap<int16_t>(floats(env,coarse,3*360*360),360,w,h,I16,false);
        auto high=fullMap<int16_t>(floats(env,fine,3*1024*1024),1024,w,h,I16,false);
        for (int y=0;y<h;y++) {
            auto* row=pixels.row(y);
            for (int x=0;x<w;x++) for (int c=0;c<3;c++) {
                size_t i=c*plane+size_t(y)*w+x;
                int corrected=low[i]+((int(gain[i])*row[x*4+c])>>8)+high[i];
                row[x*4+c]=std::clamp(corrected,0,255);
            }
        }
    } catch (const std::exception& e) { report(env,e.what()); }
}

extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_ProCpu_composeLegacy(JNIEnv* env,jclass,jobject image,jfloatArray bg,jfloatArray residual) {
    try {
        BitmapPixels pixels(env,image);
        int w=pixels.info.width,h=pixels.info.height;
        auto base=floats(env,bg,3*480*480), offsets=floats(env,residual,3*1024*1024);
        std::vector<uint8_t> gain(480*480),code(1024*1024);
        for (int c=0;c<3;c++) {
            for (size_t i=0;i<gain.size();i++)
                gain[i]=static_cast<uint8_t>(std::clamp(255.0f*base[c*gain.size()+i],0.0f,255.0f));
            for (size_t i=0;i<code.size();i++) {
                float scaled=(offsets[c*code.size()+i]*0.5f+0.5f)*255.0f+0.5f;
                code[i]=static_cast<uint8_t>(static_cast<int>(scaled));
            }
            blurLegacy(code,1024);
            auto den=resized(gain.data(),480,480,w,h,U8);
            auto bias=resized(code.data(),1024,1024,w,h,U8);
            for (int y=0;y<h;y++) {
                auto* row=pixels.row(y);
                for (int x=0;x<w;x++) {
                    size_t i=size_t(y)*w+x;
                    float ratio=float(row[4*x+c])/float(den[i]);
                    // AArch64 FCVTZS saturates positive infinity and produces zero for NaN.
                    int normalized=std::isnan(ratio) ? 0 : std::isinf(ratio) ? 65535 : int(ratio*255.0f+0.5f);
                    row[4*x+c]=std::clamp(normalized+2*int(bias[i])-255,0,255);
                }
            }
        }
    } catch (const std::exception& e) { report(env,e.what()); }
}

extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_ProCpu_removeBackground(JNIEnv* env,jclass,jobject image,jfloatArray background) {
    try {
        BitmapPixels pixels(env,image);
        int w=pixels.info.width,h=pixels.info.height;
        auto source=floats(env,background,3*480*480);
        std::vector<uint8_t> quant(480*480);
        for (int c=0;c<3;c++) {
            for (size_t i=0;i<quant.size();i++)
                quant[i]=static_cast<uint8_t>(std::clamp(255.0f*source[c*quant.size()+i],0.0f,255.0f));
            auto den=resized(quant.data(),480,480,w,h,U8);
            for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
                uint8_t& value=pixels.row(y)[4*x+c];
                float corrected=(float(value)*255.0f)/float(den[size_t(y)*w+x])+0.5f;
                value=std::isnan(corrected) ? 0 : static_cast<uint8_t>(std::min(corrected,255.0f));
            }
        }
    } catch (const std::exception& e) { report(env,e.what()); }
}

namespace {
constexpr int DS=360;
struct CvScalar { double val[4]; };
extern "C" void cvAvgSdv(const void*,CvScalar*,CvScalar*,const void*);

std::vector<float> smoothDewarp(const std::vector<float>& planar) {
    std::vector<float> interleaved(planar.size()),field(planar.size());
    for (int i=0;i<DS*DS;i++) {
        interleaved[2*i]=planar[i]; interleaved[2*i+1]=planar[DS*DS+i];
    }
    auto a=header(DS,DS,F32+8,interleaved.data()),b=header(DS,DS,F32+8,field.data());
    folio_cv::gaussian(a,b,29,-1.0,0.0);
    return field;
}
float confidence(std::vector<float>& field) {
    float lo=field[0],hi=field[0];
    // The Mat iterator advances by the 8-byte two-float element and compares the first float.
    for (size_t i=0;i<field.size();i+=2) { lo=std::min(lo,field[i]); hi=std::max(hi,field[i]); }
    if (std::abs(lo)+std::abs(hi)>50.0f) return 0;
    CvScalar mean{},sd{};
    auto mat=header(DS,DS,F32+8,field.data());
    cvAvgSdv(&mat,&mean,&sd,nullptr);
    return float(sd.val[0]+sd.val[1]);
}
struct Canvas {
    double left,top,right,bottom;
    int w,h;
};
Canvas canvas(const std::vector<float>& field,int w,int h) {
    float l=field[0],r=field[2*(DS-1)],t=field[1],b=field[2*(DS-1)*DS+1];
    double horizontalChange=0;
    for (int i=0;i<DS;i++) {
        l=std::max(l,field[2*i*DS]);
        r=std::min(r,field[2*(i*DS+DS-1)]);
        t=std::max(t,field[2*i+1]);
        b=std::min(b,field[2*((DS-1)*DS+i)+1]);
        if (i>0) {
            int p=2*((DS/2)*DS+i)+1;
            horizontalChange+=std::abs(field[p]-field[p-2]);
        }
    }
    // In this build the vertical scalar uses channel 1 of a single-plane sum (zero).
    // The horizontal scalar uses channel 0. ARM64 loads at 0x2bac4 and 0x2be38.
    float ratio=(float(horizontalChange)/360.0f+1.0f);
    Canvas out{std::min(2.0*l/359.0-1.0,-0.92),std::min(2.0*t/359.0-1.0,-0.92),
               std::max(2.0*(359.0+r)/359.0-1.0,0.92),std::max(2.0*(359.0+b)/359.0-1.0,0.92),w,h};
    if (ratio>=1.0f) out.w=int(ratio*float(w)); else out.h=int(float(h)/ratio);
    area(out.w,out.h);
    return out;
}
std::vector<float> coordinateMap(std::vector<float> field,int w,int h,const Canvas& bounds) {
    for (int y=0;y<DS;y++) for (int x=0;x<DS;x++) {
        size_t i=size_t(2*(y*DS+x));
        float sx=field[i]+float(x),sy=field[i+1]+float(y);
        field[i]=(sx+sx)/359.0f-1.0f;
        field[i+1]=(sy+sy)/359.0f-1.0f;
    }
    std::vector<float> map(2*area(w,h));
    auto a=header(DS,DS,F32+8,field.data()), b=header(w,h,F32+8,map.data());
    cvResize(&a,&b,1);
    const double cx=(bounds.left+bounds.right)*0.5,cy=(bounds.top+bounds.bottom)*0.5;
    const double rx=(bounds.right-bounds.left)*0.5,ry=(bounds.bottom-bounds.top)*0.5;
    for (size_t i=0;i<map.size();i+=2) {
        map[i]=float((double(map[i])-cx)/rx);
        map[i+1]=float((double(map[i+1])-cy)/ry);
    }
    return map;
}
float imageSample(const BitmapPixels& page,int x,int y,int c) {
    if (x<0 || y<0 || x>=int(page.info.width) || y>=int(page.info.height)) return 255.0f;
    return float(page.row(y)[4*x+c]);
}
std::vector<uint8_t> gather(const BitmapPixels& page,const std::vector<float>& map) {
    int w=page.info.width,h=page.info.height;
    std::vector<uint8_t> image(area(w,h)*3);
    for (size_t p=0;p<map.size()/2;p++) {
        float x=(map[2*p]+1.0f)*float(w-1)*0.5f, y=(map[2*p+1]+1.0f)*float(h-1)*0.5f;
        // ARM64 FCVTMS selects the lower sample cell, including points between -1 and zero.
        int x0=int(std::floor(x)),y0=int(std::floor(y)),x1=x0+1,y1=y0+1;
        for (int c=0;c<3;c++) {
            float p00=(float(x1)-x)*(float(y1)-y)*imageSample(page,x0,y0,c);
            float p10=(x-float(x0))*(float(y1)-y)*imageSample(page,x1,y0,c);
            float p01=(float(x1)-x)*(y-float(y0))*imageSample(page,x0,y1,c);
            float p11=(x-float(x0))*(y-float(y0))*imageSample(page,x1,y1,c);
            image[p*3+c]=static_cast<uint8_t>(int(p00+p10+p01+p11));
        }
    }
    return image;
}
jobject createPage(JNIEnv* env,int width,int height) {
    jclass bitmap=env->FindClass("android/graphics/Bitmap"),config=env->FindClass("android/graphics/Bitmap$Config");
    require(bitmap && config,"Missing bitmap class");
    jfieldID field=env->GetStaticFieldID(config,"ARGB_8888","Landroid/graphics/Bitmap$Config;");
    jmethodID create=env->GetStaticMethodID(bitmap,"createBitmap","(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;");
    require(field && create,"Missing bitmap factory");
    jobject result=env->CallStaticObjectMethod(bitmap,create,width,height,env->GetStaticObjectField(config,field));
    require(result && !env->ExceptionCheck(),"Cannot allocate warped page");
    return result;
}
}

extern "C" JNIEXPORT jobject JNICALL
Java_org_folioscan_mobile_ProCpu_applyDewarpField(JNIEnv* env,jclass,jobject source,jfloatArray data) {
    try {
        auto field=smoothDewarp(floats(env,data,2*DS*DS));
        if (confidence(field)<0.5f) return env->NewLocalRef(source);
        BitmapPixels page(env,source);
        int w=page.info.width,h=page.info.height;
        auto bounds=canvas(field,w,h);
        auto pixels=gather(page,coordinateMap(std::move(field),w,h,bounds));
        std::vector<uint8_t> resizedPage(3*area(bounds.w,bounds.h));
        auto in=header(w,h,U8+16,pixels.data()),out=header(bounds.w,bounds.h,U8+16,resizedPage.data());
        cvResize(&in,&out,1);
        jobject result=createPage(env,bounds.w,bounds.h);
        BitmapPixels target(env,result);
        for (int y=0;y<bounds.h;y++) for (int x=0;x<bounds.w;x++) {
            auto* row=target.row(y)+4*x;
            std::memcpy(row,resizedPage.data()+3*(size_t(y)*bounds.w+x),3);
            row[3]=255;
        }
        return result;
    } catch (const std::exception& e) { report(env,e.what()); return nullptr; }
}

extern "C" JNIEXPORT jint JNICALL
Java_org_folioscan_mobile_NoShadowClassifier_sceneFromHsv(JNIEnv* env,jclass,jfloatArray input,jint w,jint h) {
    try {
        size_t count=area(w,h);
        auto planar=floats(env,input,3*count);
        std::vector<uint8_t> bgr(count*3),hsv(count*3);
        for (size_t i=0;i<count;i++) for (int c=0;c<3;c++) bgr[3*i+c]=uint8_t(planar[c*count+i]);
        auto src=header(w,h,U8+16,bgr.data()),dst=header(w,h,U8+16,hsv.data());
        cvCvtColor(&src,&dst,40);
        uint64_t hueSum=0;
        for (size_t i=0;i<count;i++) hueSum+=hsv[i*3];
        int darkLimit=std::min(64,int(double(hueSum)/double(count)));
        int dark=0,bright=0,saturated=0;
        for (size_t i=0;i<count;i++) {
            uint8_t saturation=hsv[3*i+1],value=hsv[3*i+2];
            dark+=value<darkLimit; bright+=value>=80; saturated+=saturation>=60;
        }
        double unit=1.0/double(count);
        bool retain=dark*unit>=0.1 ? bright*unit<=0.85 || dark*unit>=0.14 : bright*unit<0.7 || saturated*unit>0.65;
        return retain?4:3;
    } catch (const std::exception& e) { report(env,e.what()); return 0; }
}

extern "C" JNIEXPORT jobject JNICALL
Java_org_folioscan_mobile_LegacyShadow_resize(JNIEnv* env,jclass,jobject source,jint w,jint h,jdouble factor) {
    try {
        BitmapPixels orig(env,source);
        const int sw=orig.info.width,sh=orig.info.height;
        std::vector<uint8_t> bgr(area(sw,sh)*3),small(area(w,h)*3);
        for (int y=0;y<sh;y++) for (int x=0;x<sw;x++)
            std::memcpy(bgr.data()+3*(size_t(y)*sw+x),orig.row(y)+4*x,3);
        auto a=header(sw,sh,U8+16,bgr.data()), b=header(w,h,U8+16,small.data());
        if (factor>0) folio_cv::scaled(a,b,factor); else cvResize(&a,&b,1);
        jobject result=createPage(env,w,h);
        BitmapPixels dst(env,result);
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            std::memcpy(dst.row(y)+4*x,small.data()+3*(size_t(y)*w+x),3);
            dst.row(y)[4*x+3]=255;
        }
        return result;
    } catch (const std::exception& e) { report(env,e.what()); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_LegacyShadow_detail(JNIEnv* env,jclass,jobject image) {
    try {
        BitmapPixels page(env,image);
        int w=page.info.width,h=page.info.height,small=std::min(w,h);
        int side=small<=400?4:small<=1600?8:16, half=side/2;
        if (h<half) return;
        // Original integral image uses replicated borders and an even window anchored at its midpoint.
        int iw=w+side, ih=h+side;
        std::vector<int64_t> summed(area(iw,ih));
        for (int c=0;c<3;c++) {
            for (int y=1;y<ih;y++) {
                int64_t running=0;
                uint8_t* row=page.row(std::clamp(y-1-half,0,h-1));
                for (int x=1;x<iw;x++) {
                    running+=row[4*std::clamp(x-1-half,0,w-1)+c];
                    summed[size_t(y)*iw+x]=running+summed[size_t(y-1)*iw+x];
                }
            }
            for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
                size_t a=size_t(y)*iw+x,b=size_t(y+side)*iw+x;
                int mean=int((summed[b+side]-summed[b]-summed[a+side]+summed[a])/(side*side));
                uint8_t& src=page.row(y)[4*x+c];
                int delta=int(src)-mean;
                int correction=delta< -20?2*delta:delta< -9?delta:delta/2;
                src=std::clamp(int(src)+correction,0,255);
            }
        }
    } catch (const std::exception& e) { report(env,e.what()); }
}
