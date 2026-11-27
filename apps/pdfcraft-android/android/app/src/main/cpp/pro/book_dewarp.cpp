#include "page_field.hpp"
#include "page_background.hpp"
#ifdef PDFCRAFT_PUBLIC_OPENCV
#include <opencv2/photo.hpp>
#endif

namespace folio_book {
using folio::area;
using folio_page::header;
using folio_page::grid;
using folio_page::samples;
using Bytes = std::vector<uint8_t>;
#ifndef PDFCRAFT_PUBLIC_OPENCV
using folio_cv::ArrayView;
#endif
using folio_page::Scalar;

extern "C" void cvDilate(const void*, void*, void*, int);
extern "C" void cvAddWeighted(const void*,double,const void*,double,double,void*);
#ifndef PDFCRAFT_PUBLIC_OPENCV
void inpaint(const ArrayView&,const ArrayView&,const ArrayView&,double,int)
    asm("_ZN2cv7inpaintERKNS_11_InputArrayES2_RKNS_12_OutputArrayEdi");
const ArrayView& noArray() asm("_ZN2cv7noArrayEv");
void remap(const ArrayView&,const ArrayView&,const ArrayView&,const ArrayView&,int,int,const Scalar&)
    asm("_ZN2cv5remapERKNS_11_InputArrayERKNS_12_OutputArrayES2_S2_iiRKNS_7Scalar_IdEE");
#endif

Bytes maskBytes(JNIEnv* env,jbyteArray mask,size_t count) {
    folio::require(mask && size_t(env->GetArrayLength(mask))==count,"Invalid book mask");
    Bytes bytes(count);
    env->GetByteArrayRegion(mask,0,jsize(count),reinterpret_cast<jbyte*>(bytes.data()));
    folio::require(!env->ExceptionCheck(),"Cannot read book mask");
    return bytes;
}
Bytes bgr(const folio::BitmapPixels& leaf) {
    Bytes color(3*area(leaf.info.width,leaf.info.height));
    for (unsigned y=0;y<leaf.info.height;y++) for (unsigned x=0;x<leaf.info.width;x++) {
        auto* px=leaf.row(y)+4*x;
        auto* to=color.data()+3*(size_t(y)*leaf.info.width+x);
        to[0]=px[2]; to[1]=px[1]; to[2]=px[0];
    }
    return color;
}
Bytes resizeBytes(Bytes& pixels,int w,int h,int width,int height,int channels,int interp,double scale=0) {
    if (w==width && h==height) return pixels;
    Bytes smaller(area(width,height)*channels);
    int type=8*(channels-1);
    auto src=header(w,h,type,pixels.data()),dst=header(width,height,type,smaller.data());
    if (scale>0 && std::nearbyint(w*scale)>=1 && std::nearbyint(h*scale)>=1) {
        folio_cv::resizeScaled(src,dst,scale,interp);
    } else cvResize(&src,&dst,interp);
    return smaller;
}
void repairExterior(folio::BitmapPixels& leaf,Bytes& mask) {
    if (std::none_of(mask.begin(),mask.end(),[](uint8_t v){return v!=0;})) return;
    int w=leaf.info.width,h=leaf.info.height;
    double scale=std::min(1.0,320.0/std::max(w,h));
    int sw=std::max(1,int(std::nearbyint(w*scale))),sh=std::max(1,int(std::nearbyint(h*scale)));
    Bytes color=bgr(leaf),smallColor=resizeBytes(color,w,h,sw,sh,3,0,scale);
    Bytes smallMask=resizeBytes(mask,w,h,sw,sh,1,0,scale), dilated(area(sw,sh)), fixed(area(sw,sh)*3);
    auto m=header(sw,sh,0,smallMask.data()),d=header(sw,sh,0,dilated.data());
    // Six centered 3x3 rectangular dilations have the same support as one 13x13 rectangle.
    cvDilate(&m,&d,nullptr,6);
    auto s=header(sw,sh,16,smallColor.data()),f=header(sw,sh,16,fixed.data());
#ifdef PDFCRAFT_PUBLIC_OPENCV
    auto target=folio_cv::view(f);
    cv::inpaint(folio_cv::view(s),folio_cv::view(d),target,5.0,cv::INPAINT_TELEA);
#else
    auto sm=folio_cv::external(&s,false,true,0,nullptr),dm=folio_cv::external(&d,false,true,0,nullptr);
    auto fm=folio_cv::external(&f,false,true,0,nullptr);
    ArrayView source{0x1010000,0,&sm,0,0},outside{0x1010000,0,&dm,0,0},dest{0x2010000,0,&fm,0,0};
    inpaint(source,outside,dest,5.0,1);
#endif
    folio_page::denoisePaper(fixed,sw,sh);
    auto full=resizeBytes(fixed,sw,sh,w,h,3,1);
    for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
        size_t i=size_t(y)*w+x;
        if (!mask[i]) continue;
        uint8_t* pixel=leaf.row(y)+4*x;
        for (int c=0;c<3;c++) pixel[c]=full[3*i+2-c];
    }
}
struct PageMap {
    std::vector<float> xy;
    Bytes outside;
    int width,height;
};
void mapAxis(const std::vector<float>& field,int axis,double low,double high,int extent,
             std::vector<float>& xy,Bytes& invalid) {
    std::vector<float> position(samples),displacement(samples),coordinate(samples);
    for (int i=0;i<samples;i++) {
        position[i]=float(axis==0 ? i%grid : i/grid);
        displacement[i]=field[2*i+axis];
    }
    auto a=header(grid,grid,5,position.data()),b=header(grid,grid,5,displacement.data());
    auto out=header(grid,grid,5,coordinate.data());
    const double halfRange=(high-low)*.5, center=(low+high)*.5;
    const double scale=double(2.f/(grid-1))/halfRange;
    // The original OpenCV MatExpr folds the two scale factors and the scalar offsets.
    cvAddWeighted(&a,scale,&b,scale,(-1.-center)/halfRange,&out);
    for (int i=0;i<samples;i++)
        if (coordinate[i]<-1.f || coordinate[i]>1.f) invalid[i]=255;
    const double halfExtent=float(extent)*.5f;
    cvConvertScale(&out,&out,halfExtent,halfExtent);
    for (int i=0;i<samples;i++) xy[2*i+axis]=coordinate[i];
}
PageMap coordinates(const std::vector<float>& field,int w,int h) {
    float left=field.front(),top=field[1],right=field[2*(grid-1)],bottom=field[2*(samples-grid)+1];
    double across=0,down=0;
    for (int i=0;i<grid;i++) {
        left=std::max(left,field[2*i*grid]); right=std::min(right,field[2*(i*grid+grid-1)]);
        top=std::max(top,field[2*i+1]); bottom=std::min(bottom,field[2*(samples-grid+i)+1]);
        if (i==0) continue;
        int x=2*(i*grid+grid/2),y=2*(grid*grid/2+i)+1;
        down+=std::abs(field[x]-field[x-2*grid]);
        across+=std::abs(field[y]-field[y-2]);
    }
    double l=std::min(2.*left/(grid-1)-1.,-.97),t=std::min(2.*top/(grid-1)-1.,-.97);
    double r=std::max(2.*(grid-1.+right)/(grid-1)-1.,.97),b=std::max(2.*(grid-1.+bottom)/(grid-1)-1.,.97);
    float ratio=(float(across)/grid+1.f)/(float(down)/grid+1.f);
    PageMap result{{}, {},ratio>=1.f?int(w*ratio):w,ratio<1.f?int(h/ratio):h};
    area(result.width,result.height);
    std::vector<float> small(2*samples);
    Bytes invalid(samples);
    mapAxis(field,0,l,r,w,small,invalid);
    mapAxis(field,1,t,b,h,small,invalid);
    result.xy.resize(2*area(w,h));
    auto src=header(grid,grid,13,small.data()),dst=header(w,h,13,result.xy.data());
    cvResize(&src,&dst,1);
    result.outside=resizeBytes(invalid,grid,grid,w,h,1,0);
    return result;
}
Bytes remapped(Bytes& source,int channels,int w,int h,PageMap& map,bool replicate) {
    Bytes dest(source.size());
    auto a=header(w,h,8*(channels-1),source.data()),b=header(w,h,8*(channels-1),dest.data());
    auto xy=header(w,h,13,map.xy.data());
#ifdef PDFCRAFT_PUBLIC_OPENCV
    auto dst=folio_cv::view(b);
    cv::remap(folio_cv::view(a),dst,folio_cv::view(xy),cv::noArray(),cv::INTER_LINEAR,
              replicate ? cv::BORDER_REPLICATE : cv::BORDER_CONSTANT);
#else
    auto s=folio_cv::external(&a,false,true,0,nullptr),d=folio_cv::external(&b,false,true,0,nullptr);
    auto m=folio_cv::external(&xy,false,true,0,nullptr);
    ArrayView in{0x1010000,0,&s,0,0},out{0x2010000,0,&d,0,0},field{0x1010000,0,&m,0,0};
    remap(in,out,field,noArray(),1,replicate?1:0,Scalar{});
#endif
    return dest;
}
jobject clipped(JNIEnv* env,Bytes& color,Bytes& inside,int w,int h) {
    int x0=w,y0=h,x1=-1,y1=-1;
    for (int y=0;y<h;y++) for (int x=0;x<w;x++) if (inside[size_t(y)*w+x]) {
        x0=std::min(x0,x); x1=std::max(x1,x); y0=std::min(y0,y); y1=std::max(y1,y);
    }
    folio::require(x0<=x1 && y0<=y1,"Empty book outline after rectification");
    jclass bitmap=env->FindClass("android/graphics/Bitmap"),config=env->FindClass("android/graphics/Bitmap$Config");
    jfieldID format=env->GetStaticFieldID(config,"ARGB_8888","Landroid/graphics/Bitmap$Config;");
    jmethodID factory=env->GetStaticMethodID(bitmap,"createBitmap","(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;");
    jobject image=env->CallStaticObjectMethod(bitmap,factory,x1-x0+1,y1-y0+1,env->GetStaticObjectField(config,format));
    folio::require(image && !env->ExceptionCheck(),"Cannot allocate corrected page");
    folio::BitmapPixels pixels(env,image);
    for(int y=y0;y<=y1;y++) for (int x=x0;x<=x1;x++) {
        size_t i=3*(size_t(y)*w+x);
        auto* px=pixels.row(y-y0)+4*(x-x0);
        px[0]=color[i+2]; px[1]=color[i+1]; px[2]=color[i]; px[3]=255;
    }
    return image;
}
}

using namespace folio_book;

extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_BookDewarp_prepare(JNIEnv* env,jclass,jobject image,jbyteArray raw) {
    try {
        folio::BitmapPixels leaf(env,image);
        auto mask=maskBytes(env,raw,area(leaf.info.width,leaf.info.height));
        repairExterior(leaf,mask);
    } catch (const std::exception& e) { folio::report(env,e.what()); }
}

extern "C" JNIEXPORT jobject JNICALL
Java_org_folioscan_mobile_BookDewarp_transform(JNIEnv* env,jclass,jobject image,jbyteArray raw,jfloatArray planes,jboolean fill) {
    try {
        folio::BitmapPixels leaf(env,image);
        int w=leaf.info.width,h=leaf.info.height;
        auto inside=maskBytes(env,raw,area(w,h));
        for (auto& v:inside) v=255-v;
        auto color=bgr(leaf);
        auto field=folio_page::smoothField(folio::floats(env,planes,2*samples));
        if (w/h<3 && h/w<3 && folio_page::fieldConfidence(field)>=.5f) {
            auto map=coordinates(field,w,h);
            auto warped=remapped(color,3,w,h,map,fill);
            if (fill) {
                // The reference estimates the background from the already remapped color page.
                auto reference=warped;
                folio_page::fillOutside(warped,reference,map.outside,w,h);
            }
            auto paper=remapped(inside,1,w,h,map,false);
            color=resizeBytes(warped,w,h,map.width,map.height,3,1);
            inside=resizeBytes(paper,w,h,map.width,map.height,1,1);
            w=map.width; h=map.height;
        }
        return clipped(env,color,inside,w,h);
    } catch (const std::exception& e) { folio::report(env,e.what()); return nullptr; }
}
