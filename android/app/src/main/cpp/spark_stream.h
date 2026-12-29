#pragma once
#include <atomic>
#include <thread>
#include <string>
#include "mu/spark_audio.h"

namespace mu {
class AudioEngine;

// The Android UsbDeviceConnection owns the file descriptor and remains open
// through stop(). The only USB traffic here is isochronous PCM on the two
// audio endpoints. No HID, MIDI, firmware or system-wide driver changes.
class SparkStream {
 public:
  SparkStream(AudioEngine& engine, int fd, int maxInput)
      : engine_(engine), fd_(fd), maxInput_(maxInput) {}
  ~SparkStream() { stop(); }
  void start();
  void stop();
  std::string failure() const;
 private:
  void run();
  AudioEngine& engine_;
  const int fd_, maxInput_;
  std::atomic<bool> running_{false};
  std::atomic<const char*> failedStep_{nullptr};
  std::atomic<int> failedCode_{0};
  std::thread thread_;
};
} // namespace mu
