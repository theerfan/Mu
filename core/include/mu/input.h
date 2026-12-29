#pragma once
#include <algorithm>
#include <cmath>

namespace mu {

// Capture and playback run on one audio thread. The GO delivers separate
// packets, so retain a short FIFO and drop stale input if playback lags.
class GuitarMonitor {
 public:
  void reset() { read_ = write_ = 0; gain_ = 0.f; }
  void push(const float* input, int frames, int channels, int selected, int rate) {
    for (int i = 0; i < frames; ++i)
      samples_[write_++ % Capacity] = input[i * channels + selected];
    const unsigned limit = std::min<unsigned>(Capacity, std::max(frames, rate / 50));
    if (write_ - read_ > limit) read_ = write_ - limit;
  }
  float next(float target) {
    if (read_ == write_) return 0.f;
    gain_ += .008f * (target - gain_);
    return samples_[read_++ % Capacity] * gain_;
  }
 private:
  static constexpr unsigned Capacity = 8192;
  float samples_[Capacity]{};
  unsigned read_ = 0, write_ = 0;
  float gain_ = 0.f;
};

// USB interfaces may provide one dry channel and one processed channel. Summing
// them can cancel the signal. Pick a channel before applying analysis-only gain.
struct InputSelector {
  static constexpr int MaxChannels = 8;
  float peaks[MaxChannels] = {};
  float level = 0;
  int selected = 0;  // zero-based

  // Called from the audio callback. Compact interleaved samples to mono in place.
  // A short peak hold and 6 dB margin avoid switching at every zero crossing.
  void process(float* x, int frames, int channels, int requested, float gain, int sr, GuitarMonitor* monitor = nullptr) {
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
    // The monitor taps the selected channel before detection gain or clipping.
    if (monitor) monitor->push(x, frames, channels, selected, sr);
    level = peaks[selected] * gain;
    for (int i = 0; i < frames; ++i)
      x[i] = std::clamp(x[i * channels + selected] * gain, -1.f, 1.f);
  }
};
}  // namespace mu
