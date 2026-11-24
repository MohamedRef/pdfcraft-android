#pragma once
#include <cstdint>
#include <vector>

namespace folio {
// Produces the original background estimator's three channels at the input size:
// mean component saturation, mean component value, and the eroded border-component mask.
std::vector<uint8_t> shadowRegions(const std::vector<uint8_t>& bgr,int width,int height);
}
