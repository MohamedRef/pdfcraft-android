#include "pro_cpu.hpp"
#include "cv_abi.hpp"
#include "curve_point_order.hpp"
#include <array>

namespace folio_curve {
constexpr int side = 240;
constexpr int samplesPerEdge = 20;
struct Point {
    int x, y;
    Point() = default;
    Point(int col,int row) : x(col), y(row) {}
    // findContours receives an indirect cv::Point_<int> offset, including (0,0).
    Point(const Point& p) : x(p.x), y(p.y) {}
    Point& operator=(const Point&) = default;
};
static_assert(sizeof(Point) == 8);
struct Scalar { double val[4]; };
using Array = folio_cv::ArrayView;
using Line = std::vector<Point>;
using Contours = std::vector<Line>;
using Outline = std::array<Point, 4*samplesPerEdge>;

void findContours(Array const&, Array const&, int, int, Point)
    asm("_ZN2cv12findContoursERKNS_17_InputOutputArrayERKNS_12_OutputArrayEiiNS_6Point_IiEE");
void approxPoly(Array const&, Array const&, double, bool)
    asm("_ZN2cv12approxPolyDPERKNS_11_InputArrayERKNS_12_OutputArrayEdb");
double arcLength(Array const&, bool) asm("_ZN2cv9arcLengthERKNS_11_InputArrayEb");
double contourArea(Array const&, bool) asm("_ZN2cv11contourAreaERKNS_11_InputArrayEb");
extern "C" void cvFillPoly(void*,Point**,const int*,int,Scalar,int,int);
extern "C" int cvSolve(const void*,const void*,void*,int);

CvMat bytes(std::vector<uint8_t>& data, int w, int h, int channels=1) {
    CvMat m{};
    cvInitMatHeader(&m,h,w,8*(channels-1),data.data(),w*channels);
    return m;
}

void resize(std::vector<uint8_t>& source,int w,int h,std::vector<uint8_t>& target,
            int dw,int dh,int channels,int method) {
    auto a=bytes(source,w,h,channels),b=bytes(target,dw,dh,channels);
    cvResize(&a,&b,method);
}

std::vector<float> prepare(jobject image,JNIEnv* env,int mw,int mh) {
    folio::BitmapPixels pixels(env,image);
    const int w=int(pixels.info.width), h=int(pixels.info.height);
    std::vector<uint8_t> bgr(folio::area(w,h)*3), work(folio::area(mw,mh)*3), square(side*side*3);
    for(int y=0;y<h;++y) {
        auto* rgb=pixels.row(y);
        for(int x=0;x<w;++x) {
            auto* dst=&bgr[3*(size_t(y)*w+x)];
            dst[0]=rgb[4*x+2]; dst[1]=rgb[4*x+1]; dst[2]=rgb[4*x];
        }
    }
    resize(bgr,w,h,work,mw,mh,3,1);
    resize(work,mw,mh,square,side,side,3,1);
    int valueSum=0;
    std::vector<float> input(3*side*side);
    for(int i=0;i<side*side;++i) {
        const auto* p=&square[3*i];
        valueSum+=std::max({p[0],p[1],p[2]});
        for(int c=0;c<3;++c) input[c*side*side+i]=p[c]/255.f;
    }
    if(valueSum<60*side*side || valueSum>225*side*side) return {};
    return input;
}

// OpenCV's 3x3 elliptical mask has the center and its four axial neighbors.
// The morphology default border acts as foreground for erosion and background for dilation.
void crossMorph(const std::vector<uint8_t>& in,std::vector<uint8_t>& out,bool dilate) {
    for(int y=0;y<side;++y) for(int x=0;x<side;++x) {
        int i=y*side+x;
        auto combine=[dilate](uint8_t a,uint8_t b){ return dilate?std::max(a,b):std::min(a,b); };
        uint8_t p=in[i];
        if(x>0) p=combine(p,in[i-1]);
        if(x+1<side) p=combine(p,in[i+1]);
        if(y>0) p=combine(p,in[i-side]);
        if(y+1<side) p=combine(p,in[i+side]);
        out[i]=p;
    }
}

bool largestPaper(const std::vector<float>& probabilities,int w,int h,Line& paper) {
    std::vector<uint8_t> square(side*side),eroded(square.size()),mask(folio::area(w,h));
    for(size_t i=0;i<square.size();++i) square[i]=probabilities[i]*255.f>=128.f ? 255:0;
    crossMorph(square,eroded,false);
    crossMorph(eroded,square,true);
    resize(square,side,side,mask,w,h,1,0);
    if(std::count(mask.begin(),mask.end(),uint8_t(255))*5<int(mask.size())) return false;
    auto header=bytes(mask,w,h);
    auto mat=folio_cv::external(&header,false,true,0,nullptr);
    Contours contours;
    Array input{0x3010000,0,&mat,0,0},output{int(0x8204000cU),0,&contours,0,0};
    findContours(input,output,0,1,{0,0}); // RETR_EXTERNAL, CHAIN_APPROX_NONE
    double largest=0; Line* best=nullptr;
    for(auto& line:contours) {
        double area=contourArea({int(0x8103000cU),0,&line,0,0},false);
        if(area>largest) { largest=area; best=&line; }
    }
    if(!best || best->size()<samplesPerEdge) return false;
    Line four;
    Array outline{int(0x8103000cU),0,best,0,0}, approx{int(0x8203000cU),0,&four,0,0};
    approxPoly(outline,approx,0.055*arcLength(outline,true),true);
    if(four.size()!=4) return false;
    paper.swap(*best);
    return true;
}

int cornerScore(Point p,int corner) {
    switch(corner) { case 0:return -p.x-p.y; case 1:return p.y-p.x;
                     case 2:return p.x+p.y; default:return p.x-p.y; }
}

void straightenEdge(Point* points) {
    // The ARM64 caller passes 19 for a 20-point edge. The helper uses point 18
    // for its step and leaves point 19 (the shared corner) intact.
    constexpr int count=samplesPerEdge-1;
    const Point start=points[0], end=points[count-1];
    const double dx=double(end.x-start.x)/(count+1);
    const double dy=double(end.y-start.y)/(count+1);
    for (int i=1;i<count;++i) points[i]={int(start.x+i*dx),int(start.y+i*dy)};
}

// Work from each full contour arc. In mode 1 the native routine fits y(x) on horizontal
// sides and x(y) on vertical sides, with degree four and a diagonal 0.0001 penalty.
bool fit(Line points,bool vertical,Point from,Point to,Point* output,double& ratio) {
    if(points.size()<2) return false;
    if(vertical) for(auto& p:points) std::swap(p.x,p.y);
    folio_curve_order::byX(points.data(),points.data()+points.size());
    int maxX=1,maxY=1;
    for(Point p:points) {maxX=std::max(p.x,maxX);maxY=std::max(p.y,maxY);}
    double lhs[5][5]{},rhs[5]{},coef[5]{};
    auto accumulate=[&](int x,int y) {
        double terms[9]{1.};
        for(int i=1;i<9;++i) terms[i]=terms[i-1]*x/maxX;
        for(int i=0;i<5;++i) {
            rhs[i]+=terms[i]*double(y)/maxY;
            for(int j=0;j<5;++j) lhs[i][j]+=terms[i+j];
        }
    };
    for(size_t i=0;i<points.size();++i) {
        Point p=points[i];
        if(i) {
            Point prev=points[i-1];
            int dx=p.x-prev.x,dy=p.y-prev.y,steps=std::max(std::abs(dx),std::abs(dy));
            float x=prev.x,y=prev.y;
            for(int k=0;k<steps;++k) {
                x+=float(dx)/steps; y+=float(dy)/steps;
                if((k&1)==0) accumulate(int(x),int(y));
            }
        }
        accumulate(p.x,p.y);
    }
    for(int i=2;i<5;++i) lhs[i][i]+=.0001;
    CvMat a{},b{},c{};
    cvInitMatHeader(&a,5,5,6,lhs,5*sizeof(double));
    cvInitMatHeader(&b,5,1,6,rhs,sizeof(double));
    cvInitMatHeader(&c,5,1,6,coef,sizeof(double));
    if(!cvSolve(&a,&b,&c,0)) return false;
    const int first=vertical?from.y:from.x, last=vertical?to.y:to.x;
    if(first==last) return false;
    double length=0;
    for(int i=0;i<samplesPerEdge;++i) {
        int at=std::min(first,last) + std::abs(last-first)*(first<last?i:samplesPerEdge-1-i)/(samplesPerEdge-1);
        double xx=double(at)/maxX,yy=coef[4];
        for(int j=3;j>=0;--j) yy=yy*xx+coef[j];
        double fitted=maxY*yy;
        if(!std::isfinite(fitted) || fitted>std::numeric_limits<int>::max()) return false;
        int ordinate=int(std::max(0.,fitted));
        output[i]=vertical?Point{ordinate,at}:Point{at,ordinate};
        if(at==first) output[i]=from;
        if(at==last) output[i]=to;
        if(i) length+=std::hypot(output[i-1].x-output[i].x,output[i-1].y-output[i].y);
    }
    ratio=length/std::hypot(from.x-to.x,from.y-to.y);
    return true;
}

bool sampleContour(const Line& paper,float invScale,int width,int height,Outline& result) {
    const int size=int(paper.size());
    std::array<int,4> corners{};
    for(int k=0;k<4;++k) for(int i=1;i<size;++i)
        if(cornerScore(paper[i],k)>cornerScore(paper[corners[k]],k)) corners[k]=i;
    auto distance=[size](int a,int b){ return (b-a+size)%size; };
    int steps=0; for(int k=0;k<4;++k) steps+=distance(corners[k],corners[(k+1)%4]);
    if(steps!=size && steps!=3*size) return false;
    int direction=steps==size?1:-1;
    auto scaled=[=](Point p){
        return Point{std::clamp(int(p.x*invScale+.5f),0,width-1),std::clamp(int(p.y*invScale+.5f),0,height-1)};
    };
    double greatestRatio=0;
    for(int k=0;k<4;++k) {
        int a=corners[k],b=corners[(k+1)%4];
        if(a==b) return false;
        Line edge;
        for(int j=a;;j=(j+direction+size)%size) {
            edge.push_back(scaled(paper[j]));
            if(j==b) break;
        }
        Point* out=result.data()+k*samplesPerEdge;
        double ratio=0;
        if(!fit(edge,(k%2)==0,edge.front(),edge.back(),out,ratio)) return false;
        greatestRatio=std::max(greatestRatio,ratio);
    }
    // The mask rasterizer clips to the image. A bowed side can legitimately
    // extend past the right or bottom edge before the overlap test.
    if(greatestRatio<1.005)
        for(int k=0;k<4;++k) straightenEdge(result.data()+k*samplesPerEdge);
    return true;
}
} // namespace

using namespace folio_curve;

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_CurvedOutline_prepare(JNIEnv* env,jclass,jobject image,jint w,jint h) {
    try {
        folio::require(w>=2 && h>=2 && w<=400 && h<=400,"Invalid outline working dimensions");
        auto input=prepare(image,env,w,h);
        return input.empty()?nullptr:folio::toJava(env,input);
    } catch(const std::exception& e){folio::report(env,e.what());return nullptr;}
}

extern "C" JNIEXPORT jintArray JNICALL
Java_org_folioscan_mobile_CurvedOutline_extract(JNIEnv* env,jclass,jfloatArray data,
                                                 jint mw,jint mh,jfloat scale,jint w,jint h) {
    try {
        folio::require(mw>=2 && mh>=2 && mw<=400 && mh<=400 && scale>0 && scale<=1,
                       "Invalid outline dimensions");
        Line contour; Outline outline;
        if(!largestPaper(folio::floats(env,data,side*side),mw,mh,contour) ||
           !sampleContour(contour,1.f/scale,w,h,outline)) return nullptr;
        std::array<jint,2*4*samplesPerEdge> flat{};
        for(size_t i=0;i<outline.size();++i) {flat[2*i]=outline[i].x;flat[2*i+1]=outline[i].y;}
        jintArray result=env->NewIntArray(flat.size());
        if(result) env->SetIntArrayRegion(result,0,flat.size(),flat.data());
        return result;
    } catch(const std::exception& e){folio::report(env,e.what());return nullptr;}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_folioscan_mobile_CurvedOutline_raster(JNIEnv* env,jclass,jintArray points,jint w,jint h,jboolean outside) {
    try {
        folio::require(points!=nullptr,"Missing page outline");
        auto length=env->GetArrayLength(points);
        folio::require(length==8 || length==160,"Invalid page outline");
        std::vector<jint> coords(length);
        env->GetIntArrayRegion(points,0,length,coords.data());
        folio::require(!env->ExceptionCheck(),"Could not read page outline");
        int count=length/2;
        Line line(count);
        for(int i=0;i<count;++i) line[i]={coords[2*i],coords[2*i+1]};
        std::vector<uint8_t> mask(folio::area(w,h),outside?255:0);
        auto header=bytes(mask,w,h);
        Point* data=line.data();
        cvFillPoly(&header,&data,&count,1,{{outside?0.:255.,0.,0.,0.}},8,0);
        jbyteArray result=env->NewByteArray(mask.size());
        if(result) env->SetByteArrayRegion(result,0,mask.size(),reinterpret_cast<jbyte*>(mask.data()));
        return result;
    } catch(const std::exception& e){folio::report(env,e.what());return nullptr;}
}

namespace {
extern "C" int cvFindHomography(const CvMat*,const CvMat*,CvMat*,int,double,CvMat*,int,double);
extern "C" void cvWarpPerspective(const void*,void*,const CvMat*,int,Scalar);

// The CV_WARP_FILL_OUTLIERS bit in OpenCV's C wrapper selects BORDER_CONSTANT.
// Its C++ worker receives INTER_LINEAR; the inverse transform is computed by OpenCV.
constexpr int linearWithConstantFill=1|8;
}

namespace {
bool perspective(JNIEnv* env, jobject source, jintArray corners, jobject target,
                 jintArray outline, std::vector<uint8_t>& warpedOutside) {
    folio::require(corners && env->GetArrayLength(corners) == 8, "Invalid page corners");
    folio::BitmapPixels input(env,source), output(env,target);
    int w = int(input.info.width), h = int(input.info.height);
    int dw = int(output.info.width), dh = int(output.info.height);
    std::array<jint,8> points{};
    env->GetIntArrayRegion(corners,0,8,points.data());
    folio::require(!env->ExceptionCheck(), "Cannot read page corners");
    std::array<float,8> from{}, to{{0,0,float(dw),0,float(dw),float(dh),0,float(dh)}};
    std::copy(points.begin(),points.end(),from.begin());
    double coefficients[9]{};
    CvMat src{}, dst{}, matrix{};
    cvInitMatHeader(&src,4,1,13,from.data(),2*sizeof(float));
    cvInitMatHeader(&dst,4,1,13,to.data(),2*sizeof(float));
    cvInitMatHeader(&matrix,3,3,6,coefficients,3*sizeof(double));
    if (!cvFindHomography(&src,&dst,&matrix,0,3.,nullptr,2000,.995)) return false;

    if (outline) {
        folio::require(env->GetArrayLength(outline) == 160, "Invalid page outline");
        std::array<jint,160> contour{};
        env->GetIntArrayRegion(outline,0,160,contour.data());
        folio::require(!env->ExceptionCheck(), "Cannot read page outline");
        std::vector<uint8_t> outside(folio::area(w,h),255);
        warpedOutside.resize(folio::area(dw,dh));
        std::array<Point,80> boundary{};
        for (size_t i=0;i<boundary.size();++i) boundary[i]={contour[2*i],contour[2*i+1]};
        Point* coords=boundary.data();
        int count=int(boundary.size());
        auto maskIn=bytes(outside,w,h),maskOut=bytes(warpedOutside,dw,dh);
        cvFillPoly(&maskIn,&coords,&count,1,{{0.,0.,0.,0.}},8,0);
        cvWarpPerspective(&maskIn,&maskOut,&matrix,linearWithConstantFill,{{255.,0.,0.,0.}});
    }
    CvMat colorSource{}, colorDest{};
    cvInitMatHeader(&colorSource,h,w,24,input.data,int(input.info.stride));
    cvInitMatHeader(&colorDest,dh,dw,24,output.data,int(output.info.stride));
    cvWarpPerspective(&colorSource,&colorDest,&matrix,linearWithConstantFill,{{255.,255.,255.,255.}});
    return true;
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_folioscan_mobile_CurvedOutline_rectify(JNIEnv* env,jclass,jobject source,
                                                 jintArray corners,jintArray dense,jobject target) {
    try {
        std::vector<uint8_t> mask;
        if (!dense || !perspective(env,source,corners,target,dense,mask)) return nullptr;
        auto result=env->NewByteArray(jsize(mask.size()));
        if(result) env->SetByteArrayRegion(result,0,jsize(mask.size()),reinterpret_cast<jbyte*>(mask.data()));
        return result;
    } catch(const std::exception& e){folio::report(env,e.what());return nullptr;}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_folioscan_mobile_CurvedOutline_rectifyPage(JNIEnv* env,jclass,jobject source,
                                                     jintArray corners,jobject target) {
    try {
        std::vector<uint8_t> unused;
        return perspective(env,source,corners,target,nullptr,unused) ? JNI_TRUE : JNI_FALSE;
    } catch(const std::exception& e){folio::report(env,e.what());return JNI_FALSE;}
}

// The legacy Book coordinate provider consumes the first plane of the same two-plane
// graph. Its aspect-preserving 600- then 400-pixel image preparation is shared.
extern "C" jfloatArray Java_org_folioscan_mobile_LearnedCorners_prepare(JNIEnv*,jclass,jobject,jint,jint,jint);
extern "C" jbyteArray Java_org_folioscan_mobile_LearnedCorners_resizeMap(JNIEnv*,jclass,jfloatArray,jint,jint,jint,jint);

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_BookSpread_prepare(JNIEnv* env,jclass type,jobject image,jint w,jint h) {
    return Java_org_folioscan_mobile_LearnedCorners_prepare(env,type,image,w,h,1);
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_folioscan_mobile_BookSpread_outlinePlane(JNIEnv* env,jclass type,jfloatArray data,jint side,jint w,jint h) {
    return Java_org_folioscan_mobile_LearnedCorners_resizeMap(env,type,data,side,w,h,0);
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_folioscan_mobile_BookSpread_grayPixels(JNIEnv* env,jclass,jobject source,jint w,jint h) {
    try {
        folio::BitmapPixels input(env,source);
        int sw=int(input.info.width),sh=int(input.info.height);
        CvMat in{},small{},gray{};
        std::vector<uint8_t> sized(4*folio::area(w,h)),pixels(folio::area(w,h));
        cvInitMatHeader(&in,sh,sw,24,input.data,int(input.info.stride));
        cvInitMatHeader(&small,h,w,24,sized.data(),4*w);
        cvInitMatHeader(&gray,h,w,0,pixels.data(),w);
        cvResize(&in,&small,1);
        cvCvtColor(&small,&gray,11); // RGBA to gray
        auto result=env->NewByteArray(jsize(pixels.size()));
        if(result) env->SetByteArrayRegion(result,0,jsize(pixels.size()),reinterpret_cast<jbyte*>(pixels.data()));
        return result;
    } catch(const std::exception& e){folio::report(env,e.what());return nullptr;}
}

// Boundary fingers are handled only by the Book output entry. The scanner option-2
// mask acceptance and the ordinary unmasked fallback have no such postprocess.
extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_BookSpread_fillEdgeFingers(JNIEnv* env,jclass,jobject page) {
    try {
        folio::BitmapPixels image(env,page);
        const int w=int(image.info.width), h=int(image.info.height);
        const size_t n=folio::area(w,h);
        std::vector<uint8_t> mask(n,0);
        {
            std::vector<uint8_t> hsv(3*n);
            CvMat rgba{}, out{};
            cvInitMatHeader(&rgba,h,w,24,image.data,int(image.info.stride));
            cvInitMatHeader(&out,h,w,16,hsv.data(),3*w);
            cvCvtColor(&rgba,&out,41);
            size_t skin=0;
            for(int y=0;y<h;++y) {
                auto* row=image.row(y);
                for(int x=0;x<w;++x) {
                    size_t i=size_t(y)*w+x;
                    int hue=hsv[3*i], saturation=hsv[3*i+1];
                    const auto* rgb=row+4*x;
                    if((hue<=25 || hue>=161) && saturation>=45 && saturation<=173 &&
                       rgb[0]>rgb[1]+15 && rgb[0]>rgb[2]) {
                        mask[i]=255; ++skin;
                    }
                }
            }
            if(!skin || skin*15>n) return;
        }
        std::vector<uint8_t> dilated(n,0);
        for(int y=0;y<h;++y) {
            size_t row=size_t(y)*w;
            int count=0;
            for(int xx=0;xx<std::min(7,w);++xx) count+=mask[row+xx]!=0;
            for(int x=0;x<w;++x) {
                if(x+7<w) count+=mask[row+x+7]!=0;
                if(x-8>=0) count-=mask[row+x-8]!=0;
                if(count>0) dilated[row+x]=255;
            }
        }
        auto header=bytes(dilated,w,h);
        auto mat=folio_cv::external(&header,false,true,0,nullptr);
        Contours contours;
        Array in{0x3010000,0,&mat,0,0},out{int(0x8204000cU),0,&contours,0,0};
        findContours(in,out,0,2,{0,0});
        std::fill(mask.begin(),mask.end(),0);
        auto selected=bytes(mask,w,h);
        bool any=false;
        for(auto& contour:contours) {
            if(contour.size()<3) continue;
            int x0=w, x1=0, y0=h, y1=0;
            double twiceArea=0,cx=0,cy=0;
            Point last=contour.back();
            for(Point point:contour) {
                double cross=double(last.x)*point.y-double(point.x)*last.y;
                twiceArea+=cross; cx+=(last.x+point.x)*cross; cy+=(last.y+point.y)*cross;
                x0=std::min(x0,point.x); x1=std::max(x1,point.x);
                y0=std::min(y0,point.y); y1=std::max(y1,point.y);
                last=point;
            }
            if(std::abs(twiceArea)<=200) continue;
            cx/=3*twiceArea; cy/=3*twiceArea;
            if(cx>=.2*w && cx<=.8*w && cy>=.2*h && cy<=.8*h) continue;
            int bw=x1-x0,bh=y1-y0,limit=int(.3*std::max(w,h));
            if(bw<=20 || bh<=20 || bw>=limit || bh>=limit || bw>=10*bh || bh>=10*bw ||
               (x0>=10 && y0>=10 && x1<=w-10 && y1<=h-10)) continue;
            Point* points=contour.data();
            int count=int(contour.size());
            cvFillPoly(&selected,&points,&count,1,{{255.,0.,0.,0.}},8,0);
            any=true;
        }
        if(!any) return;
        // The two native donor searches carry their last successful row across the
        // raster. A window of entirely zero minima keeps that row for this column.
        int lastBelow = 0, lastAbove = 0;
        for(int top=0;top<h;++top) {
            for(int x=0;x<w;++x) {
                if(!mask[size_t(top)*w+x]) continue;
                int bottom=top;
                do { mask[size_t(bottom)*w+x]=0; ++bottom; }
                while(bottom<h && mask[size_t(bottom)*w+x]);

                bool below=top<75;
                int start=below?std::min(h-1,bottom+50):top-50;
                int stop=below?std::min(h-1,start+24):top-74;
                int step=below?1:-1, score=0;
                int& sample=below?lastBelow:lastAbove;
                for(int r=start;;r+=step) {
                    const auto* rgb=image.row(r)+4*x;
                    int light=std::min({int(rgb[0]),int(rgb[1]),int(rgb[2])});
                    if(light>score) {score=light;sample=r;}
                    if(r==stop) break;
                }
                uint8_t rgb[3];
                std::copy_n(image.row(sample)+4*x,3,rgb);
                for(int r=std::max(0,top-5);r<std::min(h,bottom+5);++r)
                    std::copy_n(rgb,3,image.row(r)+4*x);
            }
        }
    } catch(const std::exception& e){folio::report(env,e.what());}
}
