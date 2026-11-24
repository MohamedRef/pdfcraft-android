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


// A two-dimensional CvMat with caller-owned pixels has an external-data cv::Mat view.
// The generic resize overload accepts an empty destination size for scale-driven calls.
namespace folio_cv {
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
inline void scaled(CvMat& from,CvMat& to,double factor) {
    auto a=external(&from,false,true,0,nullptr),b=external(&to,false,true,0,nullptr);
    ArrayView in{0x1010000,0,&a,0,0},out{0x2010000,0,&b,0,0};
    if (std::nearbyint(from.cols*factor)<1 || std::nearbyint(from.rows*factor)<1) cvResize(&from,&to,1);
    else resizeImpl(in,out,{0,0},factor,factor,1);
}
}
