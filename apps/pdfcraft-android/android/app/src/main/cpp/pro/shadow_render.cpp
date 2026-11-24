#include "pro_cpu.hpp"
#include "cv_abi.hpp"
#include "shadow_regions.hpp"
#include <array>
#include <numeric>
#include <limits>

namespace {
using namespace folio;
CvMat mat(int w,int h,int type,void* data) {
    CvMat a{};cvInitMatHeader(&a,h,w,type,data,0);return a;
}
std::vector<uint8_t> resizeBytes(std::vector<uint8_t>& src,int w,int h,int toW,int toH,int channels) {
    std::vector<uint8_t> out(channels*area(toW,toH));
    auto a=mat(w,h,(channels-1)*8,src.data()),b=mat(toW,toH,(channels-1)*8,out.data());
    cvResize(&a,&b,1);return out;
}
void whiteBalance(std::vector<uint8_t>& bgr) {
    std::array<int64_t,3> sum{};
    for(size_t i=0;i<bgr.size();i++) sum[i%3]+=bgr[i];
    double total=double(sum[0]+sum[1]+sum[2]);
    for(int c=0;c<3;c++) {
        float gain=sum[c] ? float(total/(3.0*double(sum[c]))) : 0;
        for(size_t i=c;i<bgr.size();i+=3) bgr[i]=uint8_t(std::clamp(int(std::nearbyint(bgr[i]*gain)),0,255));
    }
}
std::vector<float> preSmooth(const std::vector<uint8_t>& v,int w,int h) {
    std::vector<float> horiz(v.size()),out(v.size());
    for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
        float a=255-v[y*w+std::max(0,x-1)],b=255-v[y*w+x],c=255-v[y*w+std::min(w-1,x+1)];
        horiz[y*w+x]=(b+a+c)*0.33333334f;
    }
    for(int y=0;y<h;y++) for(int x=0;x<w;x++)
        out[y*w+x]=(horiz[y*w+x]+horiz[std::max(0,y-1)*w+x]+horiz[std::min(h-1,y+1)*w+x])*0.33333334f;
    return out;
}
// This path receives a page capped at 600; its rolling sphere radius therefore never exceeds 5.
std::vector<uint8_t> estimateValue(const std::vector<uint8_t>& bgr,int w,int h,const std::vector<uint8_t>& regions) {
    require(w>=2 && h>=1,"Background image is too narrow");
    std::vector<uint8_t> value(area(w,h));
    for(size_t i=0;i<value.size();i++) value[i]=std::max({bgr[3*i],bgr[3*i+1],bgr[3*i+2]});
    auto input=preSmooth(value,w,h);
    double radius=std::max(1.0,std::max(w,h)/120.0);
    int half=int(radius-int(radius*24)/100), side=half*2+1;
    std::vector<float> ball(side*side),rolled(value.size(),-3.4e38f);
    for(int y=-half;y<=half;y++) for(int x=-half;x<=half;x++)
        ball[(y+half)*side+x+half]=std::sqrt(float(std::max(0.0,radius*radius-x*x-y*y)));
    // The original samples every second horizontal position and writes the same envelope to each pair.
    for(int cy=-half;cy<h+half;cy++) for(int cx=-half;cx<w+half;cx++) {
        int x0=std::max(0,cx-half), x1=std::min(w-2,cx+half);
        int y0=std::max(0,cy-half), y1=std::min(h-1,cy+half);
        if (x0>x1) continue;
        float offset=3.4e38f;
        for(int y=y0;y<=y1;y++) for(int x=x0;x<=x1;x+=2)
            offset=std::min(offset,input[y*w+x]-ball[(y-cy+half)*side+x-cx+half]);
        for(int y=y0;y<=y1;y++) for(int x=x0;x<=x1;x+=2) {
            float surface=offset+ball[(y-cy+half)*side+x-cx+half];
            rolled[y*w+x]=std::max(rolled[y*w+x],surface);
            rolled[y*w+x+1]=std::max(rolled[y*w+x+1],surface);
        }
    }
    std::array<uint8_t,256> lut{};
    for (size_t i=0;i<lut.size();i++) lut[i]=uint8_t(float(std::pow(double(i)/255.0,double(1.1f))*255.0));
    uint64_t sum=0;
    for(size_t i=0;i<value.size();i++) {
        int index=int(std::lround(255.0f-rolled[i]));
        value[i]=lut[std::clamp(index,0,255)];sum+=value[i];
    }
    uint8_t mean=uint8_t(sum/value.size());
    for(size_t i=0;i<value.size();i++) if(regions[3*i+1]<=15) value[i]=mean;
    return value;
}
void recoverColor(std::vector<uint8_t>& bgr,const std::vector<uint8_t>& back) {
    double mean=double(std::accumulate(back.begin(),back.end(),uint64_t(0)))/back.size();
    std::array<float,256> lut{};
    // ELF 0x2f09c..0x2f0e0 loads 10/255 separately from the intercept 4.
    constexpr double saturationSlope = 10.0 / 255.0;
    for (size_t i=0;i<lut.size();i++) {
        lut[i]=float(1.0/(std::exp(std::fma(-double(i),saturationSlope,4.0))+1.0));
    }
    for(size_t i=0;i<back.size();i++) {
        auto* p=bgr.data()+3*i;
        int hi=std::max({p[0],p[1],p[2]}),lo=std::min({p[0],p[1],p[2]}),delta=hi-lo;
        int base=back[i]?int(double(hi)*255.0/double(back[i])):(hi?std::numeric_limits<int>::max():0);
        if(delta==0) {std::fill_n(p,3,uint8_t(std::min(base,255)));continue;}
        double light=mean>0?std::min(1.0,(2.0/mean)*hi):1.0;
        float saturation=float(light*double(float(double(delta)/hi)));
        // FCVTAS selects the nearest index, with half values rounded away from zero.
        int idx=int(std::lround(double(saturation)*255.0));
        float influence=lut[std::clamp(idx,0,255)], high=float(base);
        for(int c=0;c<3;c++) {
            int out=base;
            if (p[c]==lo) out=int(std::fma(-influence,high,high));
            else if(p[c]!=hi) {
                float fraction=float((1.0/delta)*double(p[c]-lo));
                float relative=std::fma(fraction,high,-high);
                out=int(std::fma(relative,influence,high));
            }
            p[c]=uint8_t(std::clamp(out,0,255));
        }
    }
}
std::vector<uint8_t> classTwo(std::vector<uint8_t> bgr,int w,int h) {
    whiteBalance(bgr);
    int sw=w,sh=h;
    if(std::max(w,h)>600) {if(w>=h){sw=600;sh=std::max(1,600*h/w);}else{sh=600;sw=std::max(1,600*w/h);}}
    auto small=resizeBytes(bgr,w,h,sw,sh,3);
    auto regions=shadowRegions(small,sw,sh);
    auto background=estimateValue(small,sw,sh,regions);
    auto full=resizeBytes(background,sw,sh,w,h,1);
    recoverColor(bgr,full);
    return bgr;
}
std::vector<uint8_t> classThree(std::vector<uint8_t> bgr,int w,int h) {
    auto regions=shadowRegions(bgr,w,h);
    // In this path cv::resize receives scale factors of 0.1 and an empty target size.
    // For a 10:1 linear resize each target centre lies halfway between two source pixels.
    int dw=std::max(1,int(std::nearbyint(w*0.1))),dh=std::max(1,int(std::nearbyint(h*0.1)));
    auto value=[&](int x,int y) {
        size_t i=3*(size_t(std::clamp(y,0,h-1))*w+std::clamp(x,0,w-1));
        return float(std::max({bgr[i],bgr[i+1],bgr[i+2]}));
    };
    std::vector<float> base(area(dw,dh)),offset(base.size(),0.0f),state(base.size());
    for(int y=0;y<dh;y++) for(int x=0;x<dw;x++) {
        int sx=10*x+4,sy=10*y+4;
        base[y*dw+x]=0.25f*(value(sx,sy)+value(sx+1,sy)+value(sx,sy+1)+value(sx+1,sy+1));
    }
    for(int step=0;step<2*std::max(dw,dh);step++) {
        float high=0;
        for(size_t i=0;i<state.size();i++) {state[i]=offset[i]+base[i];high=std::max(high,state[i]);}
        double decay=std::exp(-double(step));
        for(int y=1;y<dh-2;y++) for(int x=1;x<dw-2;x++) {
            int i=y*dw+x;float centre=state[i];
            float negative=std::min(state[i-dw]-centre,0.0f)+std::min(state[i+dw]-centre,0.0f)+
                    std::min(state[i+1]-centre,0.0f)+std::min(state[i-1]-centre,0.0f);
            float updated=float(double(offset[i])+decay*(double(high)-centre)+double(negative)*0.2);
            offset[i]=std::max(0.0f,updated);
        }
    }
    std::vector<float> enlarged(area(w,h));
    auto a=mat(dw,dh,5,state.data()),b=mat(w,h,5,enlarged.data());
    cvResize(&a,&b,1);
    std::vector<uint8_t> back(enlarged.size());
    auto out=mat(w,h,0,back.data());cvConvertScale(&b,&out,1.0,0.0);
    uint64_t sum=0,n=0;
    for(size_t i=0;i<back.size();i++) if(regions[3*i+2]) {sum+=back[i];++n;}
    int mean=n?int(sum/n):0;
    for(size_t i=0;i<back.size();i++) if(!regions[3*i+2]) back[i]=uint8_t((mean+back[i])>>1);
    // Original 0x37f80 also computes a Laplacian into a separate scratch Mat. It returns the
    // unmodified base Mat after its CV_8U conversion. The additional working array is dead output.
    recoverColor(bgr,back);
    return bgr;
}

}
extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_LegacyShadow_restoreColor(JNIEnv* env,jclass,jobject image,jint kind) {
    try {
        folio::BitmapPixels page(env,image);
        int w=page.info.width,h=page.info.height;
        std::vector<uint8_t> bgr(3*folio::area(w,h));
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) for(int c=0;c<3;c++)
            bgr[3*(size_t(y)*w+x)+c]=page.row(y)[4*x+2-c];
        folio::require(kind==2 || kind==3,"Unsupported legacy shadow class");
        bgr=kind==2?classTwo(std::move(bgr),w,h):classThree(std::move(bgr),w,h);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) for(int c=0;c<3;c++)
            page.row(y)[4*x+2-c]=bgr[3*(size_t(y)*w+x)+c];
    } catch (const std::exception& e) { folio::report(env,e.what()); }
}
