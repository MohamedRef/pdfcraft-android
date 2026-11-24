#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <vector>

namespace folio_jpeg {
using Block = std::array<int16_t,64>;
using Quant = std::array<uint16_t,64>;
using Costs = std::array<uint8_t,256>;
using Histogram = std::array<int64_t,257>;
constexpr int zig[64] = {
     0, 1, 8,16, 9, 2, 3,10,17,24,32,25,18,11, 4, 5,
    12,19,26,33,40,48,41,34,27,20,13, 6, 7,14,21,28,
    35,42,49,56,57,50,43,36,29,22,15,23,30,37,44,51,
    58,59,52,45,38,31,39,46,53,60,61,54,47,55,62,63
};

inline int category(int magnitude) {
    return magnitude ? 32-__builtin_clz(unsigned(magnitude)) : 0;
}

// White runs are traversed in JPEG zigzag order in the spatial 8x8 block.
inline void protectWhite(Block& s, int dcQuant) {
    int whites=0, sum=0;
    for (int v:s) { whites+=v>=127; sum+=v; }
    if (!whites || whites==64) return;
    int cap=127+std::min({31,2*dcQuant,(127*64-sum)/whites});
    for (int first=0;first<64;) {
        if (s[zig[first]]<127) { ++first; continue; }
        int last=first;
        while (last<63 && s[zig[last+1]]>=127) ++last;
        int before=s[zig[std::max(0,first-1)]], after=s[zig[std::min(63,last+1)]];
        int left=std::max(127-before,before-s[zig[std::max(0,first-2)]]);
        int right=std::max(127-after,after-s[zig[std::min(63,last+2)]]);
        if (!first) left=right;
        if (last==63) right=left;
        int n=last-first+1;
        float inv=1.f/float(n+1), t=inv;
        for (int j=first;j<=last;++j,t+=inv) {
            float sq=t*t, cube=t*sq, twice=cube+cube, triple=3.f*sq;
            float leftTerm=(t+(cube-(sq+sq)))*float(n*left);
            float baseLeft=((twice-triple)+1.f)*127.f, baseRight=(triple-twice)*127.f;
            float value=(cube-sq)*float(-n*right)+(baseRight+(leftTerm+baseLeft));
            s[zig[j]]=int16_t(std::min(cap,int(std::ceil(value))));
        }
        first=last+2;
    }
}

// The ARM64 NEON worker (0x670f0) adds and subtracts in signed 16-bit lanes,
// then widens for the constant multiplies. A white-protected block can wrap
// in the column pass before any coefficient is quantized.
inline void transformLine(int16_t* p,int stride,bool row) {
    const int16_t a=p[0]+p[7*stride], b=p[stride]+p[6*stride];
    const int16_t c=p[2*stride]+p[5*stride], d=p[3*stride]+p[4*stride];
    const int16_t e=p[3*stride]-p[4*stride], f=p[2*stride]-p[5*stride];
    const int16_t g=p[stride]-p[6*stride], h=p[0]-p[7*stride];
    const int16_t outer=a+d, inner=b+c, u=a-d, v=b-c;
    const int16_t dc=outer+inner, fourth=outer-inner, rotation=u+v;
    const int16_t eg=e+g, fh=f+h, eh=e+h, fg=f+g;
    int even=rotation*4433, cross=(eg+fh)*9633;
    int y=cross-eg*16069, z=cross-fh*3196;
    int t=-eh*7373, w=-fg*20995;
    int shift=row?11:15, bias=1<<(shift-1);
    auto store=[&](int k,int fixed){p[k*stride]=int16_t((fixed+bias)>>shift);};
    p[0]=int16_t(row?dc*4:(dc+2)>>2);
    p[4*stride]=int16_t(row?fourth*4:(fourth+2)>>2);
    store(2,even+u*6270); store(6,even-v*15137);
    store(7,t+e*2446+y); store(5,w+f*16819+z);
    store(3,w+g*25172+y); store(1,t+h*12299+z);
}

inline Block transform(uint8_t** rows,unsigned column,int dcQuant) {
    Block s;
    for (int y=0;y<8;++y)
        for (int x=0;x<8;++x) s[8*y+x]=int16_t(int(rows[y][column+x])-128);
    protectWhite(s,dcQuant);
    for (int y=0;y<8;++y) transformLine(s.data()+8*y,1,true);
    for (int x=0;x<8;++x) transformLine(s.data()+x,8,false);
    return s;
}

inline int rounded(int coefficient,unsigned q) {
    int magnitude=(std::abs(coefficient)+int(4*q))/int(8*q);
    return coefficient<0?-magnitude:magnitude;
}
inline void gather(const Block& raw,const Quant& q,int16_t* dest,Histogram& dc,Histogram& ac,int& predictor) {
    for (int i=0;i<64;++i) dest[i]=int16_t(rounded(raw[i],q[i]));
    ++dc[category(std::abs(dest[0]-predictor))];
    predictor=dest[0];
    int run=0;
    for (int k=1;k<64;++k) {
        int value=dest[zig[k]];
        if (value==0) { ++run; continue; }
        while (run>=16) { ++ac[0xf0]; run-=16; }
        ++ac[run*16+category(std::abs(value))];
        run=0;
    }
    if (run) ++ac[0];
}

// Length-limited canonical Huffman table. At equal frequencies, the original
// 0x366d4 merge chooses the larger symbol number. Symbol 256 reserves the all-ones code.
struct HuffmanOrder {
    std::array<int,17> counts{};
    std::vector<uint8_t> symbols;
};

inline HuffmanOrder huffmanOrder(Histogram freq) {
    std::array<int,257> lengths{}, link;
    std::array<int,64> counts{};
    link.fill(-1); freq[256]=1;
    for (;;) {
        int a=-1,b=-1;
        for (int i=0;i<=256;++i) {
            if (!freq[i]) continue;
            if (a<0 || freq[i]<=freq[a]) { b=a; a=i; }
            else if (b<0 || freq[i]<=freq[b]) b=i;
        }
        if (b<0) break;
        freq[a]+=freq[b]; freq[b]=0;
        ++lengths[a];
        while (link[a]>=0) { a=link[a]; ++lengths[a]; }
        link[a]=b; ++lengths[b];
        while (link[b]>=0) { b=link[b]; ++lengths[b]; }
    }
    for (int n:lengths) if (n) ++counts[n];
    for (int i=63;i>16;--i) {
        while (counts[i]) {
            int j=i-2;
            while (!counts[j]) --j;
            counts[i]-=2; ++counts[i-1]; counts[j+1]+=2; --counts[j];
        }
    }
    int longest=16;
    while (longest>0 && !counts[longest]) --longest;
    if (longest) --counts[longest];
    HuffmanOrder result;
    std::copy_n(counts.begin(),17,result.counts.begin());
    for (int length=1; length<64; ++length)
        for (int symbol=0; symbol<256; ++symbol)
            if (lengths[symbol]==length) result.symbols.push_back(uint8_t(symbol));
    return result;
}

inline Costs huffmanLengths(const Histogram& frequencies) {
    auto order=huffmanOrder(frequencies);
    Costs cost{};
    size_t symbol=0;
    for (int length=1; length<=16; ++length)
        for (int i=0; i<order.counts[length]; ++i)
            cost[order.symbols[symbol++]]=uint8_t(length);
    return cost;
}

struct Quantizer {
    Quant table{};
    std::array<float,64> reciprocal{};
    void setup(const Quant& input) {
        table=input;
        for (int i=0;i<64;++i) reciprocal[i]=float(1.0/(double(table[i])*table[i]));
    }
};

inline float blockWeight(const Block& raw) {
    float energy=0;
    for (int i=1;i<64;++i) energy+=float(int(raw[i])*raw[i]);
    return float(std::exp2(14.75)/(std::exp2(16.5)+double(energy/63.f)));
}

inline void selectAc(const Block& raw,const Quantizer& q,const Costs& ac,float weight,int16_t* out) {
    constexpr float infinity=1e38f;
    std::array<float,64> prefix{},cost{};
    std::array<uint8_t,64> parent{};
    std::array<int16_t,64> chosen{};
    std::array<uint8_t,64> reached{};
    int reachedCount=1;
    for (int k=1;k<64;++k) {
        int index=zig[k], magnitude=std::abs(int(raw[index])), divisor=q.table[index]*8;
        float inverse=q.reciprocal[index];
        prefix[k]=weight*float(magnitude*magnitude)*inverse+prefix[k-1];
        cost[k]=infinity;
        int roundedMag=std::min(1023,(magnitude+divisor/2)/divisor);
        if (!roundedMag) continue;
        int bits=category(roundedMag);
        float penalties[11]; int values[11];
        for (int n=1;n<=bits;++n) {
            values[n]=n==bits?roundedMag:(1<<n)-1;
            int error=values[n]*divisor-magnitude;
            penalties[n]=weight*float(error*error)*inverse;
        }
        for (int p=0;p<reachedCount;++p) {
            int previous=reached[p], run=k-1-previous, zrl=run/16;
            if (zrl && !ac[0xf0]) continue;
            float path=(prefix[k-1]-prefix[previous])+cost[previous];
            for (int n=1;n<=bits;++n) {
                int codeSize=ac[(run%16)*16+n];
                if (!codeSize) continue;
                float candidate=(penalties[n]+float(n+zrl*int(ac[0xf0])+codeSize))+path;
                if (candidate<cost[k]) {
                    cost[k]=candidate; parent[k]=uint8_t(previous);
                    chosen[k]=int16_t(raw[index]<0?-values[n]:values[n]);
                }
            }
        }
        if (chosen[k]) reached[reachedCount++]=uint8_t(k);
    }
    int ending=0;
    float best=prefix[63]+float(ac[0]);
    for (int p=1;p<reachedCount;++p) {
        int k=reached[p];
        float candidate=(cost[k]+prefix[63])-prefix[k];
        if (k<63) candidate+=float(ac[0]);
        if (candidate<best) { ending=k; best=candidate; }
    }
    std::fill(out+1,out+64,int16_t(0));
    while (ending) { out[zig[ending]]=chosen[ending]; ending=parent[ending]; }
}

struct DcTrace { std::array<int16_t,9> value; std::array<uint8_t,9> parent; };
inline void selectRow(const std::vector<Block>& raw,unsigned width,const Quantizer& q,const Costs& dc,
                      const Costs& ac,int& predictor,int16_t* out,std::vector<DcTrace>& trace) {
    const int div=8*q.table[0], count=std::min(9,(60/q.table[0]+2)|1);
    std::array<float,9> previous{},next{};
    for (unsigned x=0;x<width;++x) {
        const float weight=blockWeight(raw[x]); int magnitude=std::abs(int(raw[x][0]));
        int center=(magnitude+div/2)/div;
        for (int i=0;i<count;++i) {
            int value=std::clamp(center-count/2+i,-1023,1023), residual=value*div-magnitude;
            float distance=(q.reciprocal[0]*weight)*float(residual*residual);
            if (raw[x][0]<0) value=-value;
            trace[x].value[i]=int16_t(value);
            int choices=x?count:1;
            for (int k=0;k<choices;++k) {
                int before=x?trace[x-1].value[k]:predictor;
                int len=category(std::abs(value-before));
                float candidate=distance+float(len+dc[len]);
                if (x) candidate=previous[k]+candidate;
                if (!k || candidate<next[i]) { next[i]=candidate; trace[x].parent[i]=uint8_t(k); }
            }
        }
        previous=next;
        selectAc(raw[x],q,ac,weight,out+64*x);
    }
    int selected=0;
    for (int i=1;i<count;++i) if (previous[i]<previous[selected]) selected=i;
    for (unsigned x=width;x--;) {
        out[64*x]=trace[x].value[selected];
        selected=trace[x].parent[selected];
    }
    predictor=out[(width-1)*64];
}
} // namespace folio_jpeg
