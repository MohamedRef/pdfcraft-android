// Android bitmap sampling glue for the Rust foreground-sheet scanner. Keep the full
// bitmap in place and copy only the bounded rectified luminance tile across UniFFI.
#include "bitmap_pixels.hpp"
#include <array>

namespace {
constexpr int margin = 32, span = 224, side = span + 2 * margin;
using Quad = std::array<float, 8>;
using Bytes = std::vector<uint8_t>;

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

bool selectSheet(JNIEnv* env, jclass bridge, const uint8_t* rgba, int w, int h, size_t stride, const Quad& parent, Quad& output) {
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
    jbyteArray gray = env->NewByteArray(jsize(tile.size()));
    if (!gray) return false;
    env->SetByteArrayRegion(gray, 0, jsize(tile.size()), reinterpret_cast<const jbyte*>(tile.data()));
    if (env->ExceptionCheck()) return false;
    jmethodID decide = env->GetStaticMethodID(bridge, "selectTile", "([B)[F");
    if (!decide) return false;
    auto corners = static_cast<jfloatArray>(env->CallStaticObjectMethod(bridge, decide, gray));
    if (env->ExceptionCheck() || !corners || env->GetArrayLength(corners) != 8) return false;
    Quad candidate{};
    env->GetFloatArrayRegion(corners, 0, 8, candidate.data());
    if (env->ExceptionCheck()) return false;
    for (int i=0;i<4;++i) {
        double u,v;
        projection.map(candidate[i*2],candidate[i*2+1],u,v);
        output[i*2]=float(std::clamp(u,0.0,1.0));
        output[i*2+1]=float(std::clamp(v,0.0,1.0));
    }
    return true;
}
} // namespace

extern "C" JNIEXPORT jfloatArray JNICALL
Java_io_github_artcraftandroid_pdfcraft_scanner_ForegroundSheet_select(JNIEnv* env,jclass bridge,jobject image,jfloatArray proposed) {
    try {
        pdfcraft::BitmapPixels pixels(env,image);
        Quad parent{},output{};
        if (!proposed || env->GetArrayLength(proposed)!=8) return nullptr;
        env->GetFloatArrayRegion(proposed,0,8,parent.data());
        if (env->ExceptionCheck() || !selectSheet(env,bridge,pixels.row(0),pixels.info.width,pixels.info.height,pixels.info.stride,parent,output)) return nullptr;
        jfloatArray result=env->NewFloatArray(8);
        if (result) env->SetFloatArrayRegion(result,0,8,output.data());
        return result;
    } catch (const std::exception& error) {
        pdfcraft::report(env,error.what());
        return nullptr;
    }
}
