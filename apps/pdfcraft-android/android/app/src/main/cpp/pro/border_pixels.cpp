#include "pro_cpu.hpp"

// Public OpenCV C matrix ABI. Both copies are ordinary matrices over storage owned by this code.
struct CvMat { int type, step; int* refcount; int hdr_refcount; void* data; int rows, cols; };
static_assert(sizeof(CvMat) == 40 && offsetof(CvMat, data) == 24);
extern "C" CvMat* cvInitMatHeader(CvMat*, int, int, int, void*, int);
extern "C" void cvResize(const void*, void*, int);

using namespace folio;
namespace {
void resizeBytes(std::vector<uint8_t>& source, int w, int h,
                 std::vector<uint8_t>& dest, int outW, int outH, int channels, int method) {
    CvMat in{}, out{};
    int type = 8 * (channels - 1);
    cvInitMatHeader(&in, h, w, type, source.data(), w * channels);
    cvInitMatHeader(&out, outH, outW, type, dest.data(), outW * channels);
    cvResize(&in, &out, method);
}
}

extern "C" void cvCvtColor(const void*,void*,int);

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_BookTurn_prepare(JNIEnv* env, jclass, jobject image, jdoubleArray blur) {
    try {
        constexpr int side = 320;
        require(blur && env->GetArrayLength(blur) == 1, "Missing turn frame observation");
        BitmapPixels page(env,image);
        const int w = page.info.width, h = page.info.height;
        float scale = std::min(float(side)/w,float(side)/h);
        int rw = std::max(1,int(w*scale)), rh = std::max(1,int(h*scale));
        std::vector<uint8_t> rgb(area(w,h)*3), fitted(area(rw,rh)*3), gray(area(rw,rh));
        for (int y=0;y<h;y++) for (int x=0;x<w;x++)
            std::memcpy(rgb.data() + 3*(size_t(y)*w+x),page.row(y)+4*x,3);
        resizeBytes(rgb,w,h,fitted,rw,rh,3,1);
        CvMat color{}, mono{};
        cvInitMatHeader(&color,rh,rw,16,fitted.data(),3*rw);
        cvInitMatHeader(&mono,rh,rw,0,gray.data(),rw);
        cvCvtColor(&color,&mono,7); // RGB to gray on the unpadded fitted view.
        auto neighbor = [](int p,int size) {
            if (size==1) return 0;
            return p<0 ? 1 : (p==size ? size-2 : p);
        };
        double sum=0,squares=0;
        for (int y=0;y<rh;y++) for (int x=0;x<rw;x++) {
            int i=y*rw+x;
            int lap=gray[y*rw+neighbor(x-1,rw)]+gray[y*rw+neighbor(x+1,rw)]
                +gray[neighbor(y-1,rh)*rw+x]+gray[neighbor(y+1,rh)*rw+x]-4*gray[i];
            sum+=lap;
            squares+=double(lap)*lap;
        }
        double n=double(gray.size()), mean=sum/n;
        double score=std::max(0.0,squares/n-mean*mean)/side;
        env->SetDoubleArrayRegion(blur,0,1,&score);
        int dx=(side-rw)/2, dy=(side-rh)/2;
        int left=int(dx-.1), top=int(dy-.1), right=int(dx+.1), bottom=int(dy+.1);
        int pw=rw+left+right, ph=rh+top+bottom;
        std::vector<uint8_t> padded(area(pw,ph)*3,114), square(side*side*3);
        for (int y=0;y<rh;y++)
            std::memcpy(padded.data()+3*(size_t(y+top)*pw+left),fitted.data()+3*size_t(y)*rw,3*rw);
        resizeBytes(padded,pw,ph,square,side,side,3,1);
        std::vector<float> nchw(3*side*side);
        for (int i=0;i<side*side;i++) for (int c=0;c<3;c++)
            nchw[c*side*side+i]=square[i*3+c]/255.0f;
        return toJava(env,nchw);
    } catch (const std::exception& error) { report(env,error.what()); return nullptr; }
}
