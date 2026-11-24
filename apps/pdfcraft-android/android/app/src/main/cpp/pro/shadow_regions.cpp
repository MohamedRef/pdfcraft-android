#include "shadow_regions.hpp"
#include "pro_cpu.hpp"
#include "cv_abi.hpp"
#include <numeric>

namespace folio {
namespace {
struct Edge { float distance; int a,b; };

// The original equal-distance edge order influences the small-component pass. Its ARM64
// specialization uses an insertion cutoff of 30 and a five-sample pivot at 1,000 records.
bool sortSamples(std::initializer_list<Edge*> slots) {
    bool moved = false;
    for (auto it = slots.begin() + 1; it < slots.end(); ++it) {
        for (auto j = it; j > slots.begin() && (*j)->distance < (*(j-1))->distance; --j) {
            std::swap(**j, **(j-1));
            moved = true;
        }
    }
    return moved;
}

bool insertEdges(Edge* begin, Edge* end, bool limited) {
    auto count = end - begin;
    if (count < 2) return true;
    if (count == 2) {
        if (begin[1].distance < begin[0].distance) std::swap(begin[0], begin[1]);
        return true;
    }
    sortSamples({begin, begin + 1, begin + 2});
    int moves = 0;
    for (Edge* it = begin + 3; it < end; ++it) {
        Edge value = *it;
        Edge* dst = it;
        while (dst > begin && value.distance < (dst - 1)->distance) {
            *dst = *(dst - 1);
            --dst;
        }
        *dst = value;
        if (limited && it != dst && ++moves == 8) return it + 1 == end;
    }
    return true;
}

void sortRegionEdges(Edge* begin, Edge* end) {
    while (end - begin > 30) {
        auto n = end - begin;
        Edge* pivot = begin + n / 2;
        bool moved = n < 1000 ? sortSamples({begin, pivot, end - 1})
            : sortSamples({begin, begin + n / 4, pivot, pivot + n / 4, end - 1});
        Edge* low = begin;
        Edge* high = end - 1;
        if (begin->distance >= pivot->distance) {
            do { --high; } while (high != begin && high->distance >= pivot->distance);
            if (high == begin) {
                low = begin + 1;
                high = end - 1;
                if (high->distance <= begin->distance) {
                    while (low < high && low->distance <= begin->distance) ++low;
                    if (low == high) return;
                    std::swap(*low++, *high);
                }
                if (low == high) return;
                while (true) {
                    while (low->distance <= begin->distance) ++low;
                    do { --high; } while (high->distance > begin->distance);
                    if (low >= high) break;
                    std::swap(*low++, *high);
                }
                begin = low;
                continue;
            }
            std::swap(*begin, *high);
            moved = true;
        }
        ++low;
        if (low < high) {
            while (true) {
                while (low->distance < pivot->distance) ++low;
                do { --high; } while (high->distance >= pivot->distance);
                if (low > high) break;
                std::swap(*low, *high);
                moved = true;
                if (pivot == low) pivot = high;
                ++low;
            }
        }
        if (low != pivot && pivot->distance < low->distance) {
            std::swap(*low, *pivot);
            moved = true;
        }
        if (!moved) {
            bool left = insertEdges(begin, low, true);
            bool right = insertEdges(low + 1, end, true);
            if (left && right) return;
            if (left) { begin = low + 1; continue; }
            if (right) { end = low; continue; }
        }
        if (low - begin < end - (low + 1)) {
            sortRegionEdges(begin, low);
            begin = low + 1;
        } else {
            sortRegionEdges(low + 1, end);
            end = low;
        }
    }
    insertEdges(begin, end, false);
}

struct Components {
    std::vector<int> parent,rank,size;
    std::vector<float> threshold;
    explicit Components(int count): parent(count),rank(count),size(count,1),threshold(count,200.0f) {
        std::iota(parent.begin(),parent.end(),0);
    }
    int root(int n) {
        int head=n;
        while (parent[head]!=head) head=parent[head];
        parent[n]=head;
        return head;
    }
    int merge(int a,int b) {
        if (rank[b]<rank[a]) { parent[b]=a;size[a]+=size[b];return a; }
        parent[a]=b;size[b]+=size[a];if (rank[a]==rank[b]) ++rank[b];return b;
    }
};
CvMat matrix(int w,int h,int type,void* buffer) {
    CvMat m{};cvInitMatHeader(&m,h,w,type,buffer,0);return m;
}
struct Region { int64_t saturation=0,value=0;int pixels=0;bool border=false; };
}
std::vector<uint8_t> shadowRegions(const std::vector<uint8_t>& bgr,int width,int height) {
    require(bgr.size()==3*area(width,height),"Unexpected shadow input shape");
    int w=std::max(1,int(std::nearbyint(width*0.25))), h=std::max(1,int(std::nearbyint(height*0.25)));
    std::vector<uint8_t> reduced(3*area(w,h)),hsv(reduced.size());
    auto src=matrix(width,height,16,const_cast<uint8_t*>(bgr.data()));
    auto small=matrix(w,h,16,reduced.data());
    auto colors=matrix(w,h,16,hsv.data());
    folio_cv::scaled(src,small,0.25);
    cvCvtColor(&small,&colors,40);
    std::vector<float> input(reduced.begin(),reduced.end()), smooth(input.size());
    auto field=matrix(w,h,21,input.data()),blurred=matrix(w,h,21,smooth.data());
    folio_cv::gaussian(field,blurred,0,0.9,0.9);
    std::vector<Edge> edges;
    edges.reserve(4*area(w,h));
    auto add=[&](int x,int y,int x2,int y2) {
        int a=3*(y*w+x),b=3*(y2*w+x2);
        float db=smooth[a]-smooth[b],dg=smooth[a+1]-smooth[b+1],dr=smooth[a+2]-smooth[b+2];
        // The native graph reads the split planes in green, red, blue order.
        edges.push_back({std::sqrt(std::fma(db, db, std::fma(dr, dr, dg * dg))),y*w+x,y2*w+x2});
    };
    for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
        if(x+1<w)add(x,y,x+1,y);
        if(y+1<h)add(x,y,x,y+1);
        if(x+1<w && y+1<h)add(x,y,x+1,y+1);
        if(x+1<w && y>0)add(x,y,x+1,y-1);
    }
    if (edges.size() > 1) sortRegionEdges(edges.data(), edges.data() + edges.size());
    Components comp(w*h);
    for(const auto& e:edges) {
        int a=comp.root(e.a),b=comp.root(e.b);
        if(a!=b && e.distance<=comp.threshold[a] && e.distance<=comp.threshold[b]) {
            int r=comp.merge(a,b); comp.threshold[r]=e.distance+200.0f/float(comp.size[r]);
        }
    }
    for(const auto& e:edges) {
        int a=comp.root(e.a),b=comp.root(e.b);
        if(a!=b && (comp.size[a]<500 || comp.size[b]<500)) comp.merge(a,b);
    }
    std::vector<Region> stats(w*h);
    int64_t totalValue=0;
    for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
        int i=y*w+x;
        Region& r=stats[comp.root(i)];
        ++r.pixels; r.saturation+=hsv[3*i+1];r.value+=hsv[3*i+2];totalValue+=hsv[3*i+2];
        r.border|=x==0 || y==0 || x==w-1 || y==h-1;
    }
    int valueLimit=std::min<int64_t>(64,totalValue/(w*h));
    std::vector<uint8_t> regions(3*area(w,h)),mask(area(w,h));
    for(int i=0;i<w*h;i++) {
        Region& r=stats[comp.root(i)];
        regions[3*i]=r.saturation/r.pixels;regions[3*i+1]=r.value/r.pixels;
        mask[i]=(!r.border || regions[3*i+1]>=valueLimit)?255:0;
    }
    for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
        uint8_t minimum=255;
        for(int dy=-2;dy<=2;dy++) for(int dx=-2;dx<=2;dx++) {
            int xx=x+dx,yy=y+dy;
            if(xx>=0 && yy>=0 && xx<w && yy<h) minimum=std::min(minimum,mask[yy*w+xx]);
        }
        regions[(y*w+x)*3+2]=minimum;
    }
    std::vector<uint8_t> expanded(3*area(width,height));
    auto a=matrix(w,h,16,regions.data()),b=matrix(width,height,16,expanded.data());
    cvResize(&a,&b,1);
    return expanded;
}
}
