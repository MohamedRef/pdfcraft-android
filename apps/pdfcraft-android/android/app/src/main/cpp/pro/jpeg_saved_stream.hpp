#pragma once
#include "jpeg_trellis.hpp"
#include <stdexcept>

namespace folio_jpeg {
namespace saved_stream {
using Bytes = std::vector<uint8_t>;
inline void need(bool value) {
    if (!value)
        throw std::runtime_error("Unsupported saved JPEG stream");
}

struct Table {
    std::array<int, 17> counts{}, limit{}, start{};
    std::array<uint16_t, 256> code{};
    Costs width{};
    Bytes symbols;
    void index() {
        int n = 0, offset = 0;
        for (int i = 1; i <= 16; ++i) {
            start[i] = offset - n;
            limit[i] = n + counts[i];
            for (int j = 0; j < counts[i]; ++j) {
                need(size_t(offset) < symbols.size());
                uint8_t s = symbols[offset++];
                code[s] = uint16_t(n++);
                width[s] = uint8_t(i);
            }
            need(n <= (1 << i));
            n *= 2;
        }
        need(size_t(offset) == symbols.size());
    }
};
inline Table outputTable(const Histogram &frequencies) {
    auto values = huffmanOrder(frequencies);
    Table result;
    result.counts = values.counts;
    result.symbols = std::move(values.symbols);
    result.index();
    return result;
}

struct Reader {
    const uint8_t *pos;
    const uint8_t *end;
    int count = 0;
    uint32_t bits = 0;
    unsigned get(int n) {
        while (count < n) {
            need(pos != end);
            unsigned v = *pos++;
            if (v == 255) {
                need(pos != end && *pos++ == 0);
            }
            bits = bits * 256 + v;
            count += 8;
        }
        count -= n;
        return (bits >> count) & ((1u << n) - 1);
    }
    uint8_t symbol(const Table &t) {
        int code = 0;
        for (int len = 1; len <= 16; ++len) {
            code = 2 * code + int(get(1));
            if (code < t.limit[len])
                return t.symbols[t.start[len] + code];
        }
        throw std::runtime_error("Invalid saved JPEG Huffman code");
    }
};
struct Writer {
    Bytes &bytes;
    int count = 0;
    uint32_t bits = 0;
    void put(unsigned v, int n) {
        bits = (bits << n) | v;
        count += n;
        while (count >= 8) {
            count -= 8;
            uint8_t b = uint8_t(bits >> count);
            bytes.push_back(b);
            if (b == 255)
                bytes.push_back(0);
        }
    }
    void finish() {
        if (count) {
            int n = 8 - count;
            put((1u << n) - 1, n);
        }
    }
};
struct ImageScan {
    std::array<Table, 4> table;
    int scanTable[3][2]{}, blocks[3]{}, w = 0, h = 0, maxH = 0, maxV = 0;
    const uint8_t *start = nullptr;
    const uint8_t *end = nullptr;
    template <class Visit> void walk(Visit visit) const {
        Reader r{start, end};
        const int mcuX = (w + maxH * 8 - 1) / (maxH * 8), mcuY = (h + maxV * 8 - 1) / (maxV * 8);
        for (int y = 0; y < mcuY; ++y)
            for (int x = 0; x < mcuX; ++x)
                for (int c = 0; c < 3; ++c)
                    for (int n = 0; n < blocks[c]; ++n) {
                        int dc = scanTable[c][0], ac = scanTable[c][1];
                        auto s = r.symbol(table[dc]);
                        need(s <= 11);
                        visit(dc, s, r.get(s), int(s));
                        for (int k = 1; k < 64; ++k) {
                            s = r.symbol(table[ac]);
                            int run = s >> 4, sz = s & 15;
                            need(sz <= 10);
                            visit(ac, s, r.get(sz), sz);
                            if (s == 0)
                                break;
                            if (sz == 0)
                                need(s == 0xf0);
                            k += run;
                            need(k < 64);
                        }
                    }
        need(r.pos == r.end);
    }
};
inline int tableIndex(int id) {
    need(id == 0 || id == 1 || id == 16 || id == 17);
    return 2 * (id & 1) + (id >> 4);
}
inline void segment(Bytes &out, int tag, const uint8_t *a, const uint8_t *b) {
    size_t len = 2 + size_t(b - a);
    need(len <= 65535);
    out.insert(out.end(), {255, uint8_t(tag), uint8_t(len >> 8), uint8_t(len)});
    out.insert(out.end(), a, b);
}
// The generic encoder has already selected and quantized every DCT coefficient.
// Decode only the baseline symbols, and retain their amplitude bits verbatim while
// restoring the saved-image encoder's canonical Huffman ordering and marker layout.
inline Bytes rewrite(const uint8_t *encoded, size_t size) {
    need(size >= 4 && encoded[0] == 255 && encoded[1] == 216 && encoded[size - 2] == 255 &&
         encoded[size - 1] == 217);
    Bytes out{255, 216}, quant, sof, sos;
    ImageScan scan;
    const uint8_t *end = encoded + size - 2;
    const uint8_t *p = encoded + 2;
    while (p < end) {
        need(end - p >= 4 && p[0] == 255);
        int tag = p[1], len = 256 * p[2] + p[3];
        p += 4;
        need(len >= 2 && end - p >= len - 2);
        const uint8_t *next = p + len - 2;
        if (tag == 224)
            segment(out, tag, p, next);
        else if (tag == 219)
            quant.insert(quant.end(), p, next);
        else if (tag == 192) {
            need(len == 17 && p[0] == 8 && p[5] == 3);
            scan.h = 256 * p[1] + p[2];
            scan.w = 256 * p[3] + p[4];
            for (int c = 0; c < 3; ++c) {
                need(p[6 + 3 * c] == 1 + c);
                int h = p[7 + 3 * c] >> 4, v = p[7 + 3 * c] & 15;
                need(h > 0 && v > 0 && h <= 4 && v <= 4);
                scan.blocks[c] = h * v;
                scan.maxH = std::max(scan.maxH, h);
                scan.maxV = std::max(scan.maxV, v);
            }
            sof.assign(p, next);
        } else if (tag == 196) {
            while (p < next) {
                int id = tableIndex(*p++);
                auto &t = scan.table[id];
                need(next - p >= 16);
                int n = 0;
                for (int i = 1; i <= 16; ++i) {
                    t.counts[i] = *p++;
                    n += t.counts[i];
                }
                need(n > 0 && n <= 256 && next - p >= n);
                t.symbols.assign(p, p + n);
                p += n;
                t.index();
            }
        } else if (tag == 218) {
            need(len == 12 && p[0] == 3 && p[7] == 0 && p[8] == 63 && p[9] == 0);
            for (int c = 0; c < 3; ++c) {
                need(p[1 + c * 2] == 1 + c);
                int t = p[2 + c * 2];
                scan.scanTable[c][0] = tableIndex(t >> 4);
                scan.scanTable[c][1] = tableIndex(16 | (t & 15));
            }
            sos.assign(p, next);
            scan.start = next;
            scan.end = end;
            break;
        } else
            throw std::runtime_error("Unsupported JPEG marker in saved page");
        p = next;
    }
    need(scan.start && scan.w > 0 && scan.h > 0 && !quant.empty() && !sof.empty());
    std::array<Histogram, 4> stats{};
    std::array<Table, 4> tables;
    scan.walk([&](int t, uint8_t s, unsigned, int) { ++stats[t][s]; });
    Bytes huffman;
    for (int t = 0; t < 4; ++t) {
        tables[t] = outputTable(stats[t]);
        const auto &h = tables[t];
        huffman.push_back(uint8_t((t % 2) * 16 + t / 2));
        for (int i = 1; i <= 16; ++i)
            huffman.push_back(uint8_t(h.counts[i]));
        huffman.insert(huffman.end(), h.symbols.begin(), h.symbols.end());
    }
    segment(out, 219, quant.data(), quant.data() + quant.size());
    segment(out, 192, sof.data(), sof.data() + sof.size());
    segment(out, 196, huffman.data(), huffman.data() + huffman.size());
    segment(out, 218, sos.data(), sos.data() + sos.size());
    Writer writer{out};
    scan.walk([&](int t, uint8_t s, unsigned amplitude, int bits) {
        writer.put(tables[t].code[s], tables[t].width[s]);
        writer.put(amplitude, bits);
    });
    writer.finish();
    out.push_back(255);
    out.push_back(217);
    return out;
}
} // namespace saved_stream
} // namespace folio_jpeg
