#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <limits>
#include <vector>

#ifdef __ANDROID__
#include "pro/pro_cpu.hpp"
#endif

namespace {
// Rectify only the proposed page and a margin in which its outer silhouette can move.
constexpr int margin = 32, span = 224, side = span + 2 * margin;
using Quad = std::array<float, 8>;
using Bytes = std::vector<uint8_t>;

template<size_t N> int median(std::array<int,N> v) {
    std::nth_element(v.begin(), v.begin() + N/2, v.end());
    return v[N/2];
}
template<size_t N> int middle(const std::array<int,side>& v, int first) {
    std::array<int,N> window;
    std::copy_n(v.begin()+first,N,window.begin());
    return median(window);
}

struct View {
    const Bytes& image;
    int turn;
    int at(int x, int y) const {
        switch (turn) {
            case 1: return image[x*side+side-1-y];
            case 2: return image[(side-1-y)*side+side-1-x];
            case 3: return image[(side-1-x)*side+y];
            default: return image[y*side+x];
        }
    }
};

struct Profile {
    std::array<int,side> x{}, strength{};
    Profile(View blurred, int direction) {
        int edge = direction > 0 ? margin : margin+span;
        for (int y=16; y<side-10; ++y) {
            int high = -1024;
            for (int p=edge-24; p<=edge+24; ++p) {
                int contrast = blurred.at(p+direction*2,y) + blurred.at(p+direction*4,y)
                        - blurred.at(p-direction*2,y) - blurred.at(p-direction*4,y);
                if (contrast>high) { high=contrast; x[y]=p; }
            }
            strength[y]=high/2;
        }
    }
};

struct Jump { int y, width; };

std::vector<Jump> jumps(View raw, const Profile& s, int direction, bool outward) {
    std::vector<Jump> result;
    int begin=outward ? margin+25 : margin+25+50;
    int limit=outward ? margin+span-31 : margin+span+5;
    for (int y=begin; y<limit; ++y) {
        int before=outward ? middle<7>(s.x,y-9) : middle<5>(s.x,y-7);
        int after=outward ? middle<7>(s.x,y+3) : middle<5>(s.x,y+3);
        int change=(before-after)*direction*(outward ? 1 : -1);
        if (change<(outward ? 6 : 2) || change>23) continue;
        bool stable=true;
        int tolerance=outward ? 3 : 4;
        for (int i=3; i<=(outward ? 8 : 7); ++i) {
            if (std::abs(s.x[y-i]-before)>tolerance || std::abs(s.x[y+i]-after)>tolerance) stable=false;
        }
        if (!stable) continue;
        int contrast=std::min(middle<5>(s.strength,y-7),middle<5>(s.strength,y+3));
        if (contrast<(outward ? 18 : 13)) continue;
        if (outward) {
            // A real ledge changes background into paper in the strip between the two sides.
            int abrupt=0;
            for (int i=-3;i<=1;++i) abrupt=std::max(abrupt,direction*(s.x[y+i]-s.x[y+i+3]));
            if (abrupt<.67*change) continue;
            int x=(before+after)/2;
            std::array<int,5> above{},below{};
            for (int i=0;i<5;++i) { above[i]=raw.at(x,y-7+i); below[i]=raw.at(x,y+3+i); }
            if (median(below)-median(above)<.54*contrast) continue;
        }
        if (result.empty() || y-result.back().y>6) result.push_back({y,change});
        else if (change>result.back().width) result.back()={y,change};
    }
    return result;
}

struct Seam {
    float score=-100;
    int near=0, slope=0;
};

Seam seam(View raw, int y, int direction, bool terminal) {
    Seam best;
    int origin=direction>0 ? margin : margin+span;
    for (int slope=-20; slope<=20; slope+=2) {
        for (int near=y-3; near<=y+4; ++near) {
            if (std::min(near,near+slope)<14 || std::max(near,near+slope)>side-14) continue;
            std::array<int,15> strips;
            std::array<int,105> upper,lower,upperNoise,lowerNoise;
            for (int i=0; i<15; ++i) {
                std::array<int,7> gradients;
                for (int j=0; j<7; ++j) {
                    int index=i*7+j, u=4+index*2, x=origin+direction*u;
                    int v=near+int(std::nearbyint(slope*u/double(span)));
                    gradients[j]=raw.at(x,v+2)-raw.at(x,v-3);
                    upper[index]=raw.at(x,v-8); lower[index]=raw.at(x,v+9);
                    upperNoise[index]=std::abs(upper[index]-raw.at(x,v-12));
                    lowerNoise[index]=std::abs(lower[index]-raw.at(x,v+13));
                }
                strips[i]=median(gradients);
            }
            for (int sign : {-1,1}) {
                int votes=0, sum=0, first=-255,last=-255;
                for (int i=0;i<15;++i) {
                    int value=sign*strips[i];
                    votes+=value>2; sum+=std::clamp(value,-6,18);
                    if (i<3) first=std::max(first,value);
                    if (i>=12) last=std::max(last,value);
                }
                float score=(sum+4*votes)/15.f-.09f*std::abs(slope)-.12f*std::abs(near-y);
                if (score<=best.score || votes<(terminal ? 12 : 5) || std::min(first,last)<(terminal ? 6 : 2)) continue;
                int difference=std::abs(median(upper)-median(lower));
                if (difference>(terminal ? 22 : 24) || median(upperNoise)>18 || median(lowerNoise)>18) continue;
                best={score,near,slope};
            }
        }
    }
    return best;
}

// Match a second, recessed edge on the far side. Its positive shadow gradient must
// stay on the paper side of the backing outline throughout the proposed leaf.
struct Recess { int top=0, bottom=0; float support=0, strength=0; };
Recess recessed(View raw,const Profile& sideEdge,int top,int bottom,int into) {
    Recess best;
    int start=middle<7>(sideEdge.x,top+3), end=middle<7>(sideEdge.x,bottom-10);
    for (int a=3; a<=19; a+=2) for(int b=3; b<=19; b+=2) {
        int x1=start+into*a,x2=end+into*b, votes=0, valid=0;
        std::array<int,23> changes{};
        for (int i=0;i<23;++i){
            double f=(i+1)/24.;
            int y=int(std::round(top+(bottom-top)*f)),x=int(std::round(x1+(x2-x1)*f));
            int inset=(x-sideEdge.x[y])*into;
            if (inset>=3 && inset<=22) ++valid;
            int value=0;
            for(int j=-1;j<=1;++j) value+=raw.at(x+into*2,y+j)-raw.at(x-into*2,y+j);
            changes[i]=value/3;
            if(changes[i]>=3) ++votes;
        }
        if (valid<20)continue;
        float support=votes/23.f; int strength=median(changes);
        if (strength+8*support>best.strength+8*best.support) best={x1,x2,support,float(strength)};
    }
    return best;
}
bool front(const Bytes& image, Quad& result) {
    Bytes blur(side*side);
    for (int y=1;y<side-1;++y) for (int x=1;x<side-1;++x) {
        int sum=0;
        for (int i=-1;i<=1;++i) {
            const auto* row=&image[(y+i)*side+x];
            sum+=row[-1]+row[0]+row[1];
        }
        blur[y*side+x]=(sum+4)/9;
    }
    float best=0;
    for (int turn=0;turn<4;++turn) {
        View raw{image,turn}, smooth{blur,turn};
        for (int direction : {1,-1}) {
            Profile edge(smooth,direction);
            auto starts=jumps(raw,edge,direction,true);
            if (starts.empty()) continue;
            auto ends=jumps(raw,edge,direction,false);
            if (ends.empty()) continue;
            for (Jump start:starts) {
                Seam top=seam(raw,start.y,direction,false);
                if (top.score<2.7f) continue;
                for (Jump end:ends) {
                    int height=end.y-start.y;
                    if (height<51 || height>178) continue;
                    Seam bottom=seam(raw,end.y,direction,true);
                    if (bottom.score<14 || top.score+bottom.score<=best) continue;
                    int topL=top.near, topR=top.near+top.slope;
                    int endL=bottom.near, endR=bottom.near+bottom.slope;
                    if (direction<0) { std::swap(topL,topR); std::swap(endL,endR); }
                    if (std::min(endL-topL,endR-topR)<.68f*height ||
                        std::max(endL-topL,endR-topR)>1.4f*height) continue;
                    Profile far(smooth,-direction);
                    const Profile& left=direction>0 ? edge : far;
                    const Profile& right=direction<0 ? edge : far;
                    auto inner=recessed(raw,far,direction>0 ? topR : topL,direction>0 ? endR : endL,-direction);
                    if (inner.support<.65f || inner.strength<4) continue;
                    Quad q={float(middle<7>(left.x,topL+3)),float(topL),float(middle<7>(right.x,topR+3)),float(topR),
                            float(middle<7>(right.x,endR-9)),float(endR),float(middle<7>(left.x,endL-9)),float(endL)};
                    int topVertex=direction>0 ? 1 : 0, endVertex=direction>0 ? 2 : 3;
                    q[2*topVertex]=float(inner.top);q[2*endVertex]=float(inner.bottom);
                    for (int i=0;i<4;++i) {
                        float x=q[2*i], yy=q[2*i+1];
                        for (int r=0;r<turn;++r) { float t=x; x=side-1-yy; yy=t; }
                        int j=(i+turn)%4;
                        result[2*j]=(x-margin)/span; result[2*j+1]=(yy-margin)/span;
                    }
                    best=top.score+bottom.score;
                }
            }
        }
    }
    return best>0;
}
} // namespace
namespace {
// Projective transform from the unit square onto the model quadrilateral.
struct Projection {
    double a,b,c,d,e,f,g,h;
    bool set(const Quad& q) {
        double dx1=q[2]-q[4], dx2=q[6]-q[4], dy1=q[3]-q[5], dy2=q[7]-q[5];
        double sx=q[0]-q[2]+q[4]-q[6], sy=q[1]-q[3]+q[5]-q[7];
        double den=dx1*dy2-dx2*dy1;
        if (!std::isfinite(den) || std::abs(den)<1e-7) return false;
        g=(sx*dy2-dx2*sy)/den; h=(dx1*sy-sx*dy1)/den;
        a=q[2]-q[0]+g*q[2]; b=q[6]-q[0]+h*q[6]; c=q[0];
        d=q[3]-q[1]+g*q[3]; e=q[7]-q[1]+h*q[7]; f=q[1];
        for (double u : {-.15,1.15}) for (double v : {-.15,1.15}) {
            if (!(1+g*u+h*v>1e-4)) return false;
        }
        return true;
    }
    void map(double u,double v,double& x,double& y) const {
        double inv=1.0/(g*u+h*v+1);
        x=(a*u+b*v+c)*inv; y=(d*u+e*v+f)*inv;
    }
};

bool selectSheet(const uint8_t* rgba, int w, int h, size_t stride, const Quad& parent, Quad& output) {
    if (w<2 || h<2) return false;
    Projection projection;
    if (!projection.set(parent)) return false;
    Bytes tile(side*side);
    for (int y=0;y<side;++y) for (int x=0;x<side;++x) {
        double u,v;
        projection.map((x-margin)/double(span),(y-margin)/double(span),u,v);
        u=std::clamp(u*w,0.0,double(w-2)); v=std::clamp(v*h,0.0,double(h-2));
        int xx=int(u),yy=int(v);
        const uint8_t* pixel=rgba+size_t(yy)*stride+4*xx;
        auto gray=[](const uint8_t* p) { return .299*p[0]+.587*p[1]+.114*p[2]; };
        double dx=u-xx,dy=v-yy;
        tile[y*side+x]=uint8_t(std::lround((1-dy)*((1-dx)*gray(pixel)+dx*gray(pixel+4))+
                dy*((1-dx)*gray(pixel+stride)+dx*gray(pixel+stride+4))));
    }
    Quad candidate{};
    if (!front(tile,candidate)) return false;
    for (int i=0;i<4;++i) {
        double u,v;
        projection.map(candidate[i*2],candidate[i*2+1],u,v);
        output[i*2]=float(std::clamp(u,0.0,1.0));
        output[i*2+1]=float(std::clamp(v,0.0,1.0));
    }
    return true;
}
} // namespace

#ifdef __ANDROID__
extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_LearnedCorners_00024Foreground_select(JNIEnv* env,jclass,jobject image,jfloatArray proposed) {
    try {
        folio::BitmapPixels pixels(env,image);
        Quad parent{},output{};
        if (!proposed || env->GetArrayLength(proposed)!=8) return nullptr;
        env->GetFloatArrayRegion(proposed,0,8,parent.data());
        if (env->ExceptionCheck() || !selectSheet(pixels.row(0),pixels.info.width,pixels.info.height,pixels.info.stride,parent,output)) return nullptr;
        jfloatArray result=env->NewFloatArray(8);
        if (result) env->SetFloatArrayRegion(result,0,8,output.data());
        return result;
    } catch (const std::exception& error) {
        folio::report(env,error.what());
        return nullptr;
    }
}
#endif
