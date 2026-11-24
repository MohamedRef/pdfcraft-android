#include "page_background.hpp"
#include "page_field.hpp"
#include <array>

namespace folio_page {
namespace {
// The radius-50 worker uses the shrink-by-four branch, with a 32 percent trim.
constexpr int shrink = 4;
constexpr float radius = 12.5f;
// The ARM64 FCVTAS instruction rounds 12.5 - 4 to 9.
constexpr int half = 9;
constexpr int side = half * 2 + 1;
using Bytes = std::vector<uint8_t>;
using Plane = std::vector<float>;

Plane smoothChannel(const Bytes& bgr, int w, int h, int channel) {
    Plane horizontal(size_t(w)*h), vertical(horizontal.size());
    for (int y=0; y<h; ++y) {
        auto sample = [&](int x) { return 255.0f-bgr[3*(size_t(y)*w+x)+channel]; };
        for (int x=0; x<w; ++x)
            horizontal[y*w+x] = (sample(std::max(0,x-1)) + sample(x) + sample(std::min(x+1,w-1))) * 0.33333334f;
    }
    for (int y=0; y<h; ++y) for (int x=0; x<w; ++x)
        vertical[y*w+x] = (horizontal[std::max(0,y-1)*w+x] + horizontal[y*w+x] +
                           horizontal[std::min(y+1,h-1)*w+x]) * 0.33333334f;
    return vertical;
}

Plane coarseMinimum(const Plane& source, int w, int h, int sw, int sh) {
    Plane reduced(sw*sh, 3.4e38f);
    for (int y=0; y<h; ++y) for (int x=0; x<w; ++x) {
        float& v = reduced[(y/shrink)*sw+x/shrink];
        v = std::min(v,source[y*w+x]);
    }
    return reduced;
}

Plane rollingSurface(const Plane& input, int w, int h) {
    if (w==1) return input;
    std::array<float,side*side> ball{};
    for (int y=-half; y<=half; ++y) for (int x=-half; x<=half; ++x)
        ball[(y+half)*side+x+half] = std::sqrt(std::max(0.0f,radius*radius-float(x*x+y*y)));
    Plane output(input.size(),-3.4e38f);
    for (int cy=-half; cy<h+half; ++cy) for (int cx=-half; cx<w+half; ++cx) {
        int y0=std::max(0,cy-half), y1=std::min(h-1,cy+half);
        int x0=std::max(0,cx-half), x1=std::min(w-2,cx+half);
        float offset=3.4e38f;
        for (int y=y0; y<=y1; ++y) for (int x=x0; x<=x1; x+=2)
            offset=std::min(offset,input[y*w+x]-ball[(y-cy+half)*side+x-cx+half]);
        for (int y=y0; y<=y1; ++y) for (int x=x0; x<=x1; x+=2) {
            float peak=offset+ball[(y-cy+half)*side+x-cx+half];
            output[y*w+x]=std::max(output[y*w+x],peak);
            output[y*w+x+1]=std::max(output[y*w+x+1],peak);
        }
    }
    return output;
}

struct Weight { int first, second; float fraction; };
Weight weight(int at, int size) {
    if (size==1) return {0,0,1.0f};
    int first=std::min((at-shrink/2)/shrink,size-2);
    float part=1.0f-((float(at)+0.5f)/float(shrink)-(float(first)+0.5f));
    return {first,first+1,part};
}
float interpolate(float first,float second,float fraction) {
    return float(double(first*fraction)+(1.0-double(fraction))*double(second));
}

void denoiseChannel(Bytes& paper, int w, int h, int channel) {
    int sw=(w+shrink-1)/shrink, sh=(h+shrink-1)/shrink;
    auto surface=rollingSurface(coarseMinimum(smoothChannel(paper,w,h,channel),w,h,sw,sh),sw,sh);
    Plane rows(size_t(w)*sh);
    for (int x=0; x<w; ++x) {
        auto a=weight(x,sw);
        for (int y=0; y<sh; ++y)
            rows[y*w+x]=interpolate(surface[y*sw+a.first],surface[y*sw+a.second],a.fraction);
    }
    for (int y=0; y<h; ++y) {
        auto a=weight(y,sh);
        for (int x=0; x<w; ++x) {
            float v=interpolate(rows[a.first*w+x],rows[a.second*w+x],a.fraction);
            paper[3*(size_t(y)*w+x)+channel]=uint8_t(std::clamp(255.0f-v,0.0f,255.0f));
        }
    }
}
}

void denoisePaper(Bytes& paper,int width,int height) {
    folio::require(paper.size()==3*folio::area(width,height),"Invalid paper background dimensions");
    for (int c=0; c<3; ++c) denoiseChannel(paper,width,height,c);
}

void fillOutside(Bytes& warped,const Bytes& original,const Bytes& mask,int width,int height) {
    const size_t n=folio::area(width,height);
    folio::require(warped.size()==3*n && original.size()==3*n && mask.size()==n,"Invalid page fill buffers");
    if (std::none_of(mask.begin(),mask.end(),[](uint8_t bit){ return bit!=0; })) return;
    double scale=std::min(1.0,320.0/std::max(width,height));
    int w=std::max(1,int(std::nearbyint(scale*width))),h=std::max(1,int(std::nearbyint(scale*height)));
    Bytes paper(3*folio::area(w,h));
    auto small=header(w,h,16,paper.data());
    if (w==width && h==height) {
        std::copy(original.begin(),original.end(),paper.begin());
    } else {
        auto src=header(width,height,16,const_cast<uint8_t*>(original.data()));
        auto a=folio_cv::external(&src,false,true,0,nullptr),b=folio_cv::external(&small,false,true,0,nullptr);
        folio_cv::ArrayView in{0x1010000,0,&a,0,0},out{0x2010000,0,&b,0,0};
        if (std::nearbyint(scale*width)<1 || std::nearbyint(scale*height)<1) cvResize(&src,&small,0);
        else folio_cv::resizeImpl(in,out,{0,0},scale,scale,0);
    }
    denoisePaper(paper,w,h);
    Bytes full(n*3);
    auto fullMat=header(width,height,16,full.data());
    cvResize(&small,&fullMat,1);
    for (size_t i=0; i<n; ++i)
        if (mask[i]) std::memcpy(warped.data()+3*i,full.data()+3*i,3);
}
}
