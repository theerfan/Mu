// Continuous vocal pitch-contour tracker (platform-free, allocation-free after construction).
// Emits ~60 Hz VocalFrame snapshots (latency-corrected songTime, smoothed fractional MIDI, loudness dBFS)
// for real-time pitch lanes, vocal range detection, and post-run vocal coaching.
#pragma once
#include <cstdint>
#include <vector>
#include "gdsp.h"

namespace mu {

struct VocalFrame {
  float songTime = 0.f;    // latency-corrected time on song timeline (s)
  float freqHz = 0.f;      // smoothed fundamental Hz (0 if unvoiced)
  float midi = -1.f;       // continuous fractional MIDI (e.g. 60.25 = C4 + 25 cents; -1 if unvoiced)
  float confidence = 0.f;  // YIN voicing confidence in [0, 1]
  float rmsDb = -100.f;    // frame RMS level in dBFS
  bool voiced = false;
};

class VocalTracker {
 public:
  explicit VocalTracker(int sampleRate);
  void reset();
  // Feed n mic samples whose first sample corresponds to song time t0.
  // Writes up to maxOut frames into out and returns the count written. Allocation-free.
  int process(const float* x, int n, double t0, VocalFrame* out, int maxOut);
  int sampleRate() const { return sr_; }
  int hop() const { return hop_; }

 private:
  int sr_, W_, hop_;
  gdsp::YinPitch yin_;
  std::vector<float> ring_;
  size_t ringMask_ = 0;
  std::vector<float> win_;
  long long total_ = 0;
  int sinceLast_ = 0;
  float recentMidi_[3] = {-1.f, -1.f, -1.f};
  int recentCount_ = 0;
};

}  // namespace mu
