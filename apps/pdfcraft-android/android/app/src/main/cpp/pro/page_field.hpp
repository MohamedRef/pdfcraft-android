#pragma once
#include "cv_abi.hpp"
#include "pro_cpu.hpp"

namespace folio_page {
constexpr int grid = 240;
constexpr int samples = grid * grid;
struct Scalar { double val[4]; };
extern "C" void cvAvgSdv(const void*, Scalar*, Scalar*, const void*);

inline CvMat header(int w, int h, int type, void* data, int stride=0) {
    CvMat mat{};
    cvInitMatHeader(&mat, h, w, type, data, stride);
    return mat;
}

inline std::vector<float> smoothField(const std::vector<float>& planar) {
    folio::require(planar.size() == 2*samples, "Invalid page displacement tensor");
    std::vector<float> xy(2*samples), blurred(2*samples);
    for (int i=0; i<samples; ++i) {
        xy[2*i] = planar[i];
        xy[2*i+1] = planar[samples+i];
    }
    auto a=header(grid,grid,13,xy.data()), b=header(grid,grid,13,blurred.data());
    folio_cv::gaussian(a,b,39,-1.0,0.0);
    return blurred;
}

inline float fieldConfidence(std::vector<float>& xy) {
    float lo=xy.front(), hi=lo;
    for (size_t i=0; i<xy.size(); i+=2) {
        lo=std::min(lo,xy[i]); hi=std::max(hi,xy[i]);
    }
    if (std::abs(lo)+std::abs(hi)>50.0f) return 0;
    Scalar mean{},sd{};
    auto mat=header(grid,grid,13,xy.data());
    cvAvgSdv(&mat,&mean,&sd,nullptr);
    return float(sd.val[0]+sd.val[1]);
}
}
