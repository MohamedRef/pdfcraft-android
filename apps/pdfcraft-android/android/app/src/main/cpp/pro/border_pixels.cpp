#include "pro_cpu.hpp"

// Public OpenCV C matrix ABI. Both copies are ordinary matrices over storage owned by this code.
struct CvMat { int type, step; int* refcount; int hdr_refcount; void* data; int rows, cols; };
static_assert(sizeof(CvMat) == 40 && offsetof(CvMat, data) == 24);
extern "C" CvMat* cvInitMatHeader(CvMat*, int, int, int, void*, int);
extern "C" void cvResize(const void*, void*, int);

using namespace folio;
namespace {
constexpr int modelSize = 240;
void resizeBytes(std::vector<uint8_t>& source, int w, int h,
                 std::vector<uint8_t>& dest, int outW, int outH, int channels, int method) {
    CvMat in{}, out{};
    int type = 8 * (channels - 1);
    cvInitMatHeader(&in, h, w, type, source.data(), w * channels);
    cvInitMatHeader(&out, outH, outW, type, dest.data(), outW * channels);
    cvResize(&in, &out, method);
}
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_folioscan_mobile_LearnedCorners_prepare(JNIEnv* env, jclass, jobject bitmap,
                                                 jint workW, jint workH, jint mode) {
    try {
        BitmapPixels pixels(env, bitmap);
        const auto w = pixels.info.width, h = pixels.info.height;
        std::vector<uint8_t> bgr(area(w, h) * 3);
        for (unsigned y = 0; y < h; ++y) {
            const auto* s = pixels.row(y);
            auto* d = bgr.data() + size_t(y) * w * 3;
            for (unsigned x = 0; x < w; ++x) {
                d[x*3] = s[x*4+2]; d[x*3+1] = s[x*4+1]; d[x*3+2] = s[x*4];
            }
        }
        size_t count = area(workW, workH);
        std::vector<uint8_t> analysis(count * 3);
        const bool book = mode == 1;
        resizeBytes(bgr, w, h, analysis, workW, workH, 3, book ? 1 : 3);
        if (mode == 2) {
            uint64_t valueSum = 0;
            for (size_t p = 0; p < analysis.size(); p += 3)
                valueSum += std::max(analysis[p], std::max(analysis[p+1],analysis[p+2]));
            if (valueSum < 30 * count) return nullptr;
        }
        if (book && std::max(workW,workH) > 400) {
            // getEdge stores the scale as float, then converts both products with ARM64 fcvtas.
            float factor = static_cast<float>(400.0 / std::max(workW,workH));
            int bw = std::max(1, int(std::lround(workW * factor)));
            int bh = std::max(1, int(std::lround(workH * factor)));
            std::vector<uint8_t> smaller(area(bw,bh) * 3);
            resizeBytes(analysis,workW,workH,smaller,bw,bh,3,1);
            analysis.swap(smaller);
            workW = bw;
            workH = bh;
        }
        const size_t plane = modelSize * modelSize;
        std::vector<uint8_t> square(plane * 3);
        resizeBytes(analysis, workW, workH, square, modelSize, modelSize, 3, 1);
        std::vector<float> nchw(3 * plane);
        for (size_t p = 0; p < plane; p++) for (int c = 0; c < 3; c++)
            nchw[c*plane + p] = square[3*p + c] / 255.0f;
        return toJava(env, nchw);
    } catch (const std::exception& e) { report(env, e.what()); return nullptr; }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_folioscan_mobile_LearnedCorners_resizeMap(JNIEnv* env, jclass, jfloatArray data,
                                                   jint inputSide, jint width, jint height, jint channel) {
    try {
        const size_t plane = area(inputSide,inputSide);
        require(data && (channel == 0 || channel == 1) && env->GetArrayLength(data) == jsize(plane*2),
                "Expected two NCHW border planes");
        std::vector<float> probability(plane);
        env->GetFloatArrayRegion(data, jsize(channel*plane), jsize(plane), probability.data());
        if (env->ExceptionCheck()) return nullptr;
        std::vector<uint8_t> bytes(plane), resized(area(width, height));
        for (size_t p = 0; p < plane; p++) {
            float v = probability[p] * 255.0f;
            bytes[p] = v >= 255.0f ? 255 : v > 0.0f ? uint8_t(v) : 0;
        }
        resizeBytes(bytes, inputSide, inputSide, resized, width, height, 1, 1);
        jbyteArray result = env->NewByteArray(jsize(resized.size()));
        if (result) env->SetByteArrayRegion(result, 0, jsize(resized.size()),
                                             reinterpret_cast<jbyte*>(resized.data()));
        return result;
    } catch (const std::exception& e) { report(env, e.what()); return nullptr; }
}

extern "C" void cvSmooth(const void*, void*, int, int, int, double, double);
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_folioscan_mobile_BorderMask_blurForEdges(JNIEnv* env, jclass, jbyteArray input, jint w, jint h) {
    try {
        const size_t n = area(w,h);
        require(input && size_t(env->GetArrayLength(input)) == n && w >= 3 && h >= 3, "Invalid border mask");
        std::vector<uint8_t> src(n);
        env->GetByteArrayRegion(input,0,jsize(n),reinterpret_cast<jbyte*>(src.data()));
        const int stride=w+4, rows=h+4;
        std::vector<uint8_t> padded(area(stride,rows)), blurred(padded.size());
        auto reflect = [](int p,int s) { return p<0 ? -p : p>=s ? 2*s-2-p : p; };
        for (int y=0;y<rows;y++) for (int x=0;x<stride;x++)
            padded[size_t(y)*stride+x]=src[size_t(reflect(y-2,h))*w+reflect(x-2,w)];
        CvMat a{},b{};
        cvInitMatHeader(&a,rows,stride,0,padded.data(),stride);
        cvInitMatHeader(&b,rows,stride,0,blurred.data(),stride);
        cvSmooth(&a,&b,2,5,5,1.0,1.0);
        for (int y=0;y<h;y++) memcpy(src.data()+size_t(y)*w,blurred.data()+size_t(y+2)*stride+2,w);
        jbyteArray result=env->NewByteArray(jsize(n));
        if (result) env->SetByteArrayRegion(result,0,jsize(n),reinterpret_cast<jbyte*>(src.data()));
        return result;
    } catch (const std::exception& e) { report(env,e.what()); return nullptr; }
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

extern "C" JNIEXPORT void JNICALL
Java_org_folioscan_mobile_CameraPreviewFrame_decodeNv21(JNIEnv* env, jclass, jbyteArray data, jobject target) {
    try {
        BitmapPixels pixels(env, target);
        int w = pixels.info.width, h = pixels.info.height;
        require((w & 1) == 0 && (h & 1) == 0, "Expected an even-sized camera frame");
        size_t count = area(w,h);
        require(data && size_t(env->GetArrayLength(data)) == count + count/2, "Invalid NV21 frame");
        std::vector<uint8_t> packed(count + count/2), bgr(count * 3);
        env->GetByteArrayRegion(data, 0, jsize(packed.size()), reinterpret_cast<jbyte*>(packed.data()));
        if (env->ExceptionCheck()) return;
        CvMat yuv{}, color{}, rgba{};
        cvInitMatHeader(&yuv, h + h/2, w, 0, packed.data(), w);
        cvInitMatHeader(&color, h, w, 16, bgr.data(), w * 3);
        cvInitMatHeader(&rgba, h, w, 24, pixels.data, pixels.info.stride);
        cvCvtColor(&yuv, &color, 93); // getMatfromData mode 0: NV21 to BGR.
        cvCvtColor(&color, &rgba, 2);
    } catch (const std::exception& e) { report(env, e.what()); }
}
