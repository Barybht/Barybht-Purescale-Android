#pragma once

#include "dsp_types.hpp"

namespace purescale {

struct IlluminantGains {
    float r = 1.0f;
    float g = 1.0f;
    float b = 1.0f;
    int kelvin = 5600;
};

IlluminantGains estimate_shades_of_gray(const float* r, const float* g, const float* b, int count);

// Stretches luminance between 0.5 and 99.5 percentiles, then lifts mean toward 0.45 with gamma. Never darkens.
void apply_auto_brighten(float* r, float* g, float* b, float* luma, int count, float strength);

// Applies temperature (cool..warm) and tint (green..magenta) channel gains.
void apply_temp_tint(float* r, float* g, float* b, int count, float temperature, float tint);

// Returns true when almost all sampled pixels lie near the neutral gray axis.
bool detect_grayscale(const uint8_t* rgba, int count);

} // namespace purescale
