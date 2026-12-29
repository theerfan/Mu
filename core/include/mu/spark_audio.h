#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

// Spark GO USB 10d6:0211. USB Audio 1.0, full-speed, signed little-endian PCM16.
// Each transfer spans ten 1 ms packets, exactly 441 output frames at 44.1 kHz.
namespace mu::spark {
constexpr int Rate = 44100;
constexpr int Packets = 10;
constexpr int Frames = Rate / 100;
constexpr int MaxPacket = 192;
constexpr int OutputChannels = 2;
constexpr int QueueDepth = 3;
constexpr int outputBytes(int packet) { return (packet == Packets - 1 ? 45 : 44) * 4; }

inline void encode(const float* stereo, uint8_t* bytes) {
  for (int k = 0; k < Frames * OutputChannels; ++k) {
    const int value = (int)std::lrint(std::clamp(stereo[k], -1.f, 1.f) * 32767.f);
    bytes[2*k] = (uint8_t)value;
    bytes[2*k+1] = (uint8_t)((uint16_t)value >> 8);
  }
}

// USB reserves a fixed stride for each capture packet. Actual lengths can vary.
// The inspected GO advertises only 88 bytes per ms on IN (44 samples), even
// though its clock is advertised as 44.1 kHz. Keep capture aligned to playback.
inline bool decode(const uint8_t* bytes, int stride, const int* lengths, float* mono) {
  if (stride < 88 || stride > MaxPacket) return false;
  float samples[Packets * MaxPacket / 2];
  int n = 0;
  for (int i = 0; i < Packets; ++i) {
    const int length = lengths[i];
    if (length < 0 || length > stride || (length & 1)) return false;
    const auto* p = bytes + i * stride;
    for (int k = 0; k < length; k += 2) samples[n++] = (int16_t)(p[k] | p[k+1] << 8) / 32768.f;
  }
  // Drop malformed/short transfers instead of stretching stale data into a note.
  if (n < Frames - 3 || n > Frames + 3) return false;
  if (n == Frames) {
    std::copy_n(samples, Frames, mono);
  } else {
    for (int i = 0; i < Frames; ++i) {
      const float x = (float)i * n / Frames;
      const int k = (int)x;
      mono[i] = samples[k] + (samples[std::min(k+1, n-1)] - samples[k]) * (x-k);
    }
  }
  return true;
}
} // namespace mu::spark
