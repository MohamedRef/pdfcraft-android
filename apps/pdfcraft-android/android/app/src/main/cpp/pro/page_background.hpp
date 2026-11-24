#pragma once
#include <cstdint>
#include <vector>

namespace folio_page {
void denoisePaper(std::vector<uint8_t>& bgr, int width, int height);
void fillOutside(std::vector<uint8_t>& warped, const std::vector<uint8_t>& original,
                 const std::vector<uint8_t>& mask, int width, int height);
}
