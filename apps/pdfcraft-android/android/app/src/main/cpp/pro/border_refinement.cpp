#include "pro_cpu.hpp"
#include "cv_abi.hpp"
#include <array>

extern "C" void cvFitLine(const void*,int,double,double,double,float*);

namespace {
struct Point { int x, y; };
struct Corner { float x, y; };
struct Polar { float radius, angle; };
struct Line { float a, b, c; };

bool initialCorner(Polar u, Polar v, Corner& point) {
    double cu=std::cos(double(u.angle)), su=std::sin(double(u.angle));
    double cv=std::cos(double(v.angle)), sv=std::sin(double(v.angle));
    double determinant=cu*sv-su*cv;
    if (determinant==0) return false;
    point={float((sv*u.radius-su*v.radius)/determinant),
           float((cu*v.radius-cv*u.radius)/determinant)};
    return true;
}

std::vector<Point> sampleSide(Point a, Point b, bool horizontal, int width, int height) {
    if ((horizontal && a.x>b.x) || (!horizontal && a.y>b.y)) std::swap(a,b);
    int major=horizontal?b.x-a.x:b.y-a.y;
    int delta=horizontal?b.y-a.y:b.x-a.x;
    int sign=delta<0?-1:1;
    double increment=major?5.0*std::abs(delta)/major:0;
    std::vector<Point> samples;
    double remainder=0;
    for (int d=0;d<=major;d+=5) {
        if (a.x>=0 && a.x<width && a.y>=0 && a.y<height) samples.push_back(a);
        remainder+=increment;
        int step=remainder<.5?0:remainder<1.5?1:remainder<2.5?2:remainder<3.5?3:remainder<4.5?4:5;
        remainder-=step;
        a.x+=horizontal?5:sign*step;
        a.y+=horizontal?sign*step:5;
    }
    return samples;
}

Line refineSide(Polar polar,bool frame,Corner first,Corner last,Point center,
                const std::vector<uint8_t>& mask,int width,int height) {
    Line normal{std::cos(polar.angle),std::sin(polar.angle),-polar.radius};
    if (frame) return normal;
    Point a{int(first.x),int(first.y)}, b{int(last.x),int(last.y)};
    bool horizontal=std::abs(b.x-a.x)>=std::abs(b.y-a.y);
    auto along=sampleSide(a,b,horizontal,width,height);
    if (along.size()<=20) return normal;
    int centerAxis=horizontal?center.y:center.x;
    float midpoint=.5f*float(horizontal?a.y+b.y:a.x+b.x);
    int step=centerAxis<=midpoint?1:-1;
    int limit=horizontal?height:width;
    std::vector<Point> supports;
    for (size_t i=10;i+10<along.size();i++) {
        Point sample=along[i];
        int base=horizontal?sample.y:sample.x;
        int low=std::max(0,base-10), high=std::min(limit,base+10);
        int start=step>0?low:high, end=step>0?high:low;
        int strongest=-1, chosen=start;
        // The last transverse sample is one step before the opposite limit.
        for (int at=start;at!=end;at+=step) {
            size_t offset=horizontal?size_t(at)*width+sample.x:size_t(sample.y)*width+at;
            if (offset>=mask.size()) continue;
            int value=mask[offset];
            if (value>strongest) {
                strongest=value;
                chosen=at;
            }
            if (value>.7*strongest && std::abs(at-centerAxis)<std::abs(chosen-centerAxis)) chosen=at;
        }
        if (strongest>=(horizontal?104:103))
            supports.push_back(horizontal?Point{sample.x,chosen}:Point{chosen,sample.y});
    }
    if (supports.size()<6) return normal;
    static_assert(sizeof(Point)==2*sizeof(int));
    CvMat points{};
    cvInitMatHeader(&points,int(supports.size()),1,12,supports.data(),sizeof(Point)); // CV_32SC2
    float fitted[4];
    cvFitLine(&points,2,0,.01,.01,fitted); // DIST_L2, vx/vy followed by x0/y0.
    return {fitted[1],-fitted[0],fitted[0]*fitted[3]-fitted[2]*fitted[1]};
}

void intersect(Line u,Line v,Corner& result) {
    float determinant=u.a*v.b-u.b*v.a;
    if (determinant!=0)
        result={(u.b*v.c-u.c*v.b)/determinant,(u.c*v.a-u.a*v.c)/determinant};
}
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_BorderMask_refineWinner(JNIEnv* env,jclass,jbyteArray input,
        jint width,jint height,jfloatArray polarData,jint frameMask) {
    try {
        size_t size=folio::area(width,height);
        folio::require(input && size_t(env->GetArrayLength(input))==size && polarData
                && env->GetArrayLength(polarData)==8,"Invalid border-refinement input");
        std::vector<uint8_t> mask(size);
        env->GetByteArrayRegion(input,0,jsize(size),reinterpret_cast<jbyte*>(mask.data()));
        float values[8];
        env->GetFloatArrayRegion(polarData,0,8,values);
        if (env->ExceptionCheck()) return nullptr;
        std::array<Polar,4> polar;
        for (int i=0;i<4;i++) polar[i]={values[i*2],values[i*2+1]};
        std::array<Corner,4> corners;
        for (int i=0;i<4;i++) {
            if (!initialCorner(polar[i],polar[(i+1)&3],corners[i])) return nullptr;
        }
        Point center{int((corners[0].x+corners[1].x+corners[2].x+corners[3].x)*.25f),
                     int((corners[0].y+corners[1].y+corners[2].y+corners[3].y)*.25f)};
        std::array<Line,4> normal;
        for (int i=0;i<4;i++) {
            int side=(i+1)&3;
            normal[i]=refineSide(polar[side],(frameMask&(1<<side))!=0,corners[i],corners[side],
                                 center,mask,width,height);
        }
        for (int i=0;i<4;i++) intersect(normal[i],normal[(i+1)&3],corners[i]);
        std::vector<float> result;
        for (Corner p:corners) { result.push_back(p.x); result.push_back(p.y); }
        return folio::toJava(env,result);
    } catch (const std::exception& e) { folio::report(env,e.what()); return nullptr; }
}
