#pragma once
#include <algorithm>
#include <cmath>
#include <vector>

namespace mu {
// Short, damped wooden knock. Build both sounds when opening the stream so
// the callback only has to read samples. Keep the first beat slightly higher.
inline std::vector<float> metronome(int rate, bool accent) {
  const double hz = accent ? 880. : 710.;
  std::vector<float> wave(rate * 65 / 1000);
  float peak = 0.f;
  for (size_t i = 0; i < wave.size(); ++i) {
    const double t = double(i) / rate;
    const double p = 6.283185307179586 * hz * t;
    const double envelope = (1. - std::exp(-t / .00055)) *
        std::min(1., double(wave.size() - 1 - i) / (.006 * rate));
    wave[i] = static_cast<float>(envelope * (
        std::sin(p) * std::exp(-t / .013) +
        .42 * std::sin(1.56 * p) * std::exp(-t / .007) +
        .20 * std::sin(2.48 * p) * std::exp(-t / .003)));
    peak = std::max(peak, std::abs(wave[i]));
  }
  if (peak > 0.f) for (float& v : wave) v /= peak;
  return wave;
}
} // namespace mu
