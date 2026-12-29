#pragma once
#include <algorithm>
#include <cmath>

namespace mu {

// USB interfaces may provide one dry channel and one processed channel. Summing
// them can cancel the signal. Pick a channel before applying analysis-only gain.
struct InputSelector {
  static constexpr int MaxChannels = 8;
  float peaks[MaxChannels] = {};
  float level = 0;
  int selected = 0;  // zero-based

  // Called from the audio callback. Compact interleaved samples to mono in place.
  // A short peak hold and 6 dB margin avoid switching at every zero crossing.
  void process(float* x, int frames, int channels, int requested, float gain, int sr) {
    const float decay = std::exp(-10.f * frames / sr);
    for (int ch = 0; ch < channels; ++ch) {
      float peak = peaks[ch] * decay;
      for (int i = 0; i < frames; ++i) peak = std::max(peak, std::abs(x[i * channels + ch]));
      peaks[ch] = peak;
    }
    if (requested >= 1 && requested <= channels) {
      selected = requested - 1;
    } else {
      const int best = (int)(std::max_element(peaks, peaks + channels) - peaks);
      if (peaks[best] > 2.f * peaks[selected]) selected = best;
    }
    level = peaks[selected] * gain;
    for (int i = 0; i < frames; ++i)
      x[i] = std::clamp(x[i * channels + selected] * gain, -1.f, 1.f);
  }
};
}  // namespace mu
