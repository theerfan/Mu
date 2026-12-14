#include "mu/vocal.h"
#include <algorithm>
#include <cmath>

namespace mu {
namespace {
int pow2Ceil(double v) { int n = 1; while (n < v) n <<= 1; return n; }
}  // namespace

VocalTracker::VocalTracker(int sr)
    : sr_(sr),
      W_(pow2Ceil(sr * 0.045)),
      hop_(std::max(256, sr / 60)),
      yin_(sr, pow2Ceil(sr * 0.045), 65.f, 1200.f, 0.22f) {
  const size_t ringLen = (size_t)pow2Ceil(W_ * 2.0);
  ring_.assign(ringLen, 0.f);
  ringMask_ = ringLen - 1;
  win_.assign((size_t)W_, 0.f);
  yin_.voicedConfidence = 0.45f;
}

void VocalTracker::reset() {
  std::fill(ring_.begin(), ring_.end(), 0.f);
  total_ = 0;
  sinceLast_ = 0;
  recentMidi_[0] = recentMidi_[1] = recentMidi_[2] = -1.f;
  recentCount_ = 0;
}

int VocalTracker::process(const float* x, int n, double t0, VocalFrame* out, int maxOut) {
  if (n <= 0 || maxOut <= 0) return 0;
  int written = 0;
  for (int i = 0; i < n; ++i) {
    ring_[(size_t)total_ & ringMask_] = x[i];
    ++total_;
    ++sinceLast_;
    if (sinceLast_ < hop_) continue;
    sinceLast_ = 0;
    if (total_ < W_ || written >= maxOut) continue;

    // Copy latest W_ samples from the ring into contiguous scratch and compute RMS.
    double e = 0.0;
    const long long start = total_ - W_;
    for (int k = 0; k < W_; ++k) {
      const float v = ring_[(size_t)(start + k) & ringMask_];
      win_[(size_t)k] = v;
      e += (double)v * v;
    }
    const float rmsDb = (float)(10.0 * std::log10(e / W_ + 1e-12));

    VocalFrame f;
    // Center of the analysis window on the song timeline.
    const double centerOffsetSamples = (double)i - (double)W_ * 0.5;
    f.songTime = (float)(t0 + centerOffsetSamples / sr_);
    f.rmsDb = rmsDb;

    if (rmsDb > -52.f) {
      const gdsp::PitchResult p = yin_.process(win_.data());
      if (p.voiced && p.freqHz >= 65.f && p.freqHz <= 1200.f && p.confidence >= 0.45f) {
        const float rawMidi = gdsp::freqToMidi(p.freqHz);
        // 3-frame median filter removes single-frame glottal/octave spikes while keeping vibrato crisp.
        if (recentCount_ < 3) {
          recentMidi_[recentCount_++] = rawMidi;
        } else {
          recentMidi_[0] = recentMidi_[1];
          recentMidi_[1] = recentMidi_[2];
          recentMidi_[2] = rawMidi;
        }
        float smoothed = rawMidi;
        if (recentCount_ == 3) {
          float a = recentMidi_[0], b = recentMidi_[1], c = recentMidi_[2];
          if (a > b) std::swap(a, b);
          if (b > c) std::swap(b, c);
          if (a > b) std::swap(a, b);
          // Only apply median when the middle sample is within 2 semitones of raw OR it suppresses a spike.
          smoothed = b;
        }
        f.voiced = true;
        f.midi = smoothed;
        f.freqHz = 440.f * std::pow(2.f, (smoothed - 69.f) / 12.f);
        f.confidence = p.confidence;
      } else {
        recentCount_ = 0;
      }
    } else {
      recentCount_ = 0;
    }
    out[written++] = f;
  }
  return written;
}

}  // namespace mu
