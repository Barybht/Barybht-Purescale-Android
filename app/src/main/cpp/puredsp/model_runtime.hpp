#pragma once

#include "dsp_types.hpp"
#include <string>
#include <vector>

namespace purescale {

bool is_ncnn_linked();

std::vector<ModelWeightInfo> scan_installed_weights(const std::string& models_dir);

DspParams params_for_model(const std::string& model_id, int scale, bool grayscale_lock);

DspParams toggle_tool_params(const DspParams& current, EditorToolId tool, bool enable);

} // namespace purescale
