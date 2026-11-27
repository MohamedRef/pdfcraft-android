#pragma once
#include <cstddef>
#include <cmath>
// Stable OpenCV C matrix header and generic image primitives, exported by the supplied libopencv.
struct CvMat { int type, step; int* refcount; int hdr_refcount; void* data; int rows, cols; };
static_assert(sizeof(CvMat) == 40 && offsetof(CvMat,data) == 24);
extern "C" {
CvMat* cvInitMatHeader(CvMat*,int,int,int,void*,int);
void cvResize(const void*,void*,int);
void cvCvtColor(const void*,void*,int);
void cvSmooth(const void*,void*,int,int,int,double,double);
void cvConvertScale(const void*,void*,double,double);
}


// Public APKs build against the typed API of the upstream Android OpenCV SDK.
#ifdef PDFCRAFT_PUBLIC_OPENCV
#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/calib3d.hpp>
namespace folio_cv {
inline cv::Mat view(const CvMat& m) {
    return cv::Mat(m.rows, m.cols, CV_MAT_TYPE(m.type), m.data, size_t(m.step));
}
inline bool homography(CvMat& from,CvMat& to,CvMat& matrix) {
    auto result=cv::findHomography(view(from),view(to),0);
    if (result.empty()) return false;
    auto dest=view(matrix);
    result.copyTo(dest);
    return true;
}
inline void resizeScaled(CvMat& from,CvMat& to,double factor,int method) {
    auto dst=view(to);
    cv::resize(view(from),dst,{},factor,factor,method);
}
inline void gaussian(CvMat& from,CvMat& to,int side,double sigmaX,double sigmaY) {
    auto dst=view(to);
    cv::GaussianBlur(view(from),dst,{side,side},sigmaX,sigmaY,cv::BORDER_REFLECT_101);
}
}
#else
extern "C" int cvFindHomography(const CvMat*,const CvMat*,CvMat*,int,double,CvMat*,int,double);
// A two-dimensional CvMat with caller-owned pixels has an external-data cv::Mat view.
// The generic resize overload accepts an empty destination size for scale-driven calls.
namespace folio_cv {
inline bool homography(CvMat& from,CvMat& to,CvMat& matrix) {
    return cvFindHomography(&from,&to,&matrix,0,3.,nullptr,2000,.995)!=0;
}
struct MatView { alignas(8) unsigned char storage[96]; ~MatView() {} };
struct ArrayView { int flags; int padding; void* object; int width; int height; };
static_assert(sizeof(ArrayView) == 24 && offsetof(ArrayView,object) == 8 && offsetof(ArrayView,width) == 16);

// This OpenCV build passes C++ Size_<int> indirectly on AArch64 because its copy
// constructor is user-provided. A trivial pair packs both dimensions into one register.
struct Size {
    int w, h;
    Size(int width,int height) : w(width), h(height) {}
    Size(const Size& other) : w(other.w), h(other.h) {}
};
static_assert(sizeof(Size) == 8);
MatView external(const void*,bool,bool,int,void*) asm("_ZN2cv10cvarrToMatEPKvbbiPNS_10AutoBufferIdLm136EEE");
void resizeImpl(const ArrayView&,const ArrayView&,Size,double,double,int)
    asm("_ZN2cv6resizeERKNS_11_InputArrayERKNS_12_OutputArrayENS_5Size_IiEEddi");
void gaussianImpl(const ArrayView&,const ArrayView&,Size,double,double,int)
    asm("_ZN2cv12GaussianBlurERKNS_11_InputArrayERKNS_12_OutputArrayENS_5Size_IiEEddi");
inline void gaussian(CvMat& from,CvMat& to,int side,double sigmaX,double sigmaY) {
    auto a=external(&from,false,true,0,nullptr),b=external(&to,false,true,0,nullptr);
    ArrayView in{0x1010000,0,&a,0,0},out{0x2010000,0,&b,0,0};
    gaussianImpl(in,out,{side,side},sigmaX,sigmaY,4);
}
inline void resizeScaled(CvMat& from,CvMat& to,double factor,int method) {
    auto a=external(&from,false,true,0,nullptr),b=external(&to,false,true,0,nullptr);
    ArrayView in{0x1010000,0,&a,0,0},out{0x2010000,0,&b,0,0};
    resizeImpl(in,out,{0,0},factor,factor,method);
}
}
#endif
namespace folio_cv {
inline void scaled(CvMat& from,CvMat& to,double factor) {
    if (std::nearbyint(from.cols*factor)<1 || std::nearbyint(from.rows*factor)<1) cvResize(&from,&to,1);
    else resizeScaled(from,to,factor,1);
}
}
