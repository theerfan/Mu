#include "audio_engine.h"
#include "mu/metronome.h"
#include <android/log.h>
#include <time.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "MuAudio", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "MuAudio", __VA_ARGS__)

namespace mu {
namespace {
long long nowNs() { timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts); return ts.tv_sec * 1000000000LL + ts.tv_nsec; }
void makeClick(std::vector<float>& w, int sr, float hz) {
  const int n = (int)(0.03 * sr); w.assign(n, 0.f); unsigned lcg = 12345;
  for (int i = 0; i < n; ++i) {
    float t = (float)i / sr, env = std::exp(-t / 0.008f);
    lcg = lcg * 1664525u + 1013904223u; float nz = ((lcg >> 9) / 4194304.f - 1.f) * std::exp(-t / 0.0015f);
    w[i] = env * (0.8f * std::sin(2.f * (float)M_PI * hz * t)) + 0.4f * nz;
  }
}
}  // namespace

AudioEngine::AudioEngine() {
  for (int b = 0; b < 2; ++b) { clickFrame_[b].assign(kMaxClicks, 0); clickAccent_[b].assign(kMaxClicks, 0); clickCount_[b].store(0); }
}
AudioEngine::~AudioEngine() { close(); }

int AudioEngine::open(bool unprocessed, int inputId, int outputId, int channels) {
  close();
  auto openOut = [&](oboe::SharingMode mode, int count) {
    oboe::AudioStreamBuilder ob;
    ob.setDirection(oboe::Direction::Output)->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(mode)->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(count)->setDeviceId(outputId)->setFormatConversionAllowed(true)
        ->setUsage(oboe::Usage::Media)
        ->setContentType(oboe::ContentType::Music)->setDataCallback(this)->setErrorCallback(this);
    return ob.openStream(out_);
  };
  oboe::Result r = outputId ? openOut(oboe::SharingMode::Shared, 2)
                            : openOut(oboe::SharingMode::Exclusive, 1);
  if (r != oboe::Result::OK) r = openOut(oboe::SharingMode::Shared, 1);
  if (r != oboe::Result::OK) { LOGW("output open failed: %s", oboe::convertToText(r)); return (int)r; }
  outChannels_ = out_->getChannelCount();
  const int sr = out_->getSampleRate();
  sr_.store(sr, std::memory_order_release);
  out_->setBufferSizeInFrames(out_->getFramesPerBurst() * 2);
  outBufferFrames_ = out_->getBufferSizeInFrames();
  auto openIn = [&](oboe::InputPreset preset, oboe::SharingMode mode, int count) {
    oboe::AudioStreamBuilder ib;
    ib.setDirection(oboe::Direction::Input)->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(mode)->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(count)->setSampleRate(sr)->setDeviceId(inputId)->setFormatConversionAllowed(true)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setInputPreset(preset)->setSessionId(oboe::SessionId::Allocate);
    return ib.openStream(in_);
  };
  const auto fallback = inputId ? oboe::InputPreset::Generic : oboe::InputPreset::VoiceRecognition;
  auto tryInput = [&](int count) {
    auto result = openIn(unprocessed ? oboe::InputPreset::Unprocessed : fallback,
                         inputId ? oboe::SharingMode::Shared : oboe::SharingMode::Exclusive, count);
    if (result != oboe::Result::OK) result = openIn(fallback, oboe::SharingMode::Shared, count);
    return result;
  };
  channels = std::clamp(channels, 1, InputSelector::MaxChannels);
  r = tryInput(channels);
  if (r != oboe::Result::OK && channels > 2) r = tryInput(2);
  if (r != oboe::Result::OK && channels > 1) r = tryInput(1);
  if (r != oboe::Result::OK) { LOGW("input open failed: %s", oboe::convertToText(r)); out_->close(); out_.reset(); return (int)r; }
  inputPreset_ = (int)in_->getInputPreset(); sessionId_ = (int)in_->getSessionId();
  inChannels_ = in_->getChannelCount();
  if (inChannels_ < 1 || inChannels_ > InputSelector::MaxChannels ||
      outChannels_ < 1 || outChannels_ > 2 || in_->getSampleRate() != sr) {
    close();
    return (int)oboe::Result::ErrorInvalidFormat;
  }
  prepare(sr);
  LOGI("opened: sr=%d outBurst=%d outBuf=%d inPreset=%d session=%d", sr, out_->getFramesPerBurst(), outBufferFrames_, inputPreset_, sessionId_);
  return sr;
}

int AudioEngine::openSpark(int fd, int maxInput) {
  close();
  if (fd < 0 || maxInput < 88 || maxInput > spark::MaxPacket) return -1;
  inChannels_ = 1;
  outChannels_ = spark::OutputChannels;
  sessionId_ = inputPreset_ = 0;
  outBufferFrames_ = spark::Frames * spark::QueueDepth;
  sr_.store(spark::Rate);
  prepare(spark::Rate);
  spark_ = std::make_unique<SparkStream>(*this, fd, maxInput);
  return spark::Rate;
}

void AudioEngine::prepare(int sr) {
  inBuf_.assign(8192 * inChannels_, 0.f);
  selector_ = {};
  monitorGain_.store(0.f);
  monitor_.reset();
  capturedFrames_.store(0);
  selected_.store(0); level_.store(0.f);
  for (auto& peak : peaks_) peak.store(0.f);
  tVoiced_.store(false); tDb_.store(-100.f); tFreq_.store(0.f); tConf_.store(0.f);
  beatHi_ = metronome(sr, true); beatLo_ = metronome(sr, false);
  // Keep calibration and Sound check transients identical to previous builds.
  makeClick(clickHi_, sr, 1760.f); makeClick(clickLo_, sr, 1175.f);
  play_ = std::make_unique<PlayAnalyzer>(sr);
  tuner_ = std::make_unique<Tuner>(sr);
  collector_ = std::make_unique<OnsetCollector>(sr);
  waiter_ = std::make_unique<WaitDetector>(sr);
  vocal_ = std::make_unique<VocalTracker>(sr);
}

bool AudioEngine::start() {
  if (!spark_ && (!out_ || !in_)) return false;
  stop();
  disconnected_.store(false); inCounter_ = 0; analysisCounter_ = 0;
  framesWritten_ = spark_ ? 0 : out_->getFramesWritten();  // stream counters continue across stop/start; the clock follows them
  framesWrittenA_.store(framesWritten_, std::memory_order_release);
  inOffset_.store(spark_ ? 0 : in_->getFramesRead(), std::memory_order_release);
  tsValid_.store(false); activeBank_.store(-1); clickBank_ = -1; backingPlaying_.store(false);
  bandG_ = 0.f; guideG_ = 0.f;
  // Reopening at a new sample rate may have reallocated the click waveforms.
  clickWave_ = nullptr; clickLen_ = clickPos_ = 0;
  toneTotal_ = tonePos_ = 0; toneSeenSeq_ = toneSeq_.load();
  requestedMode_.store(0); activeMode_.store(0);
  ring_.clear();
  running_.store(true);
  thread_ = std::thread(&AudioEngine::analysisLoop, this);
  if (spark_) { spark_->start(); return true; }
  if (in_->requestStart() != oboe::Result::OK || out_->requestStart() != oboe::Result::OK) { stop(); return false; }
  return true;
}

void AudioEngine::stop() {
  if (spark_) spark_->stop();
  if (out_) out_->requestStop();
  if (in_) in_->requestStop();
  running_.store(false);
  if (thread_.joinable()) thread_.join();
}

void AudioEngine::close() {
  stop();
  spark_.reset();
  if (out_) { out_->close(); out_.reset(); }
  if (in_) { in_->close(); in_.reset(); }
  clearCheck();
}

EngineStatus AudioEngine::status() {
  EngineStatus s; s.sampleRate = sampleRate(); s.outBufferFrames = outBufferFrames_; s.inputPreset = inputPreset_; s.sessionId = sessionId_;
  s.framesWritten = framesWrittenA_.load(); s.droppedSamples = (long long)ring_.dropped();
  s.timestampsValid = tsValid_.load(); s.disconnected = disconnected_.load();
  if (spark_) s.outBurst = spark::Frames;
  if (out_) {
    s.outBurst = out_->getFramesPerBurst();
    auto x = out_->getXRunCount(); if (x) s.xruns = x.value();
    auto l = out_->calculateLatencyMillis(); if (l) s.outLatencyMs = l.value();
    s.exclusiveOut = out_->getSharingMode() == oboe::SharingMode::Exclusive;
  }
  if (in_) {
    auto l = in_->calculateLatencyMillis(); if (l) s.inLatencyMs = l.value();
    s.exclusiveIn = in_->getSharingMode() == oboe::SharingMode::Exclusive;
  }
  return s;
}

// Only stream metadata and atomics. Meter polling never queries timestamps.
void AudioEngine::captureInfo(float* info) const {
  info[0] = in_ && in_->usesAAudio() ? in_->getDeviceId() : 0;
  info[1] = out_ && out_->usesAAudio() ? out_->getDeviceId() : 0;
  info[2] = inChannels_;
  info[3] = selected_.load() + 1;
  info[4] = level_.load();
  info[5] = capturedFrames_.load();
  for (int i = 0; i < InputSelector::MaxChannels; ++i) info[6 + i] = peaks_[i].load();
}

void AudioEngine::waitCallbackIdle() {
  for (int i = 0; i < 200 && inCallback_.load(std::memory_order_acquire) > 0; ++i)
    std::this_thread::sleep_for(std::chrono::milliseconds(1));
}

void AudioEngine::pushCapture(int n, long long fr) {
  selector_.process(inBuf_.data(), n, inChannels_, channel_.load(), gain_.load(), sampleRate(),
                    monitorGain_.load() > 0.f ? &monitor_ : nullptr);
  selected_.store(selector_.selected);
  level_.store(selector_.level);
  for (int i = 0; i < inChannels_; ++i) peaks_[i].store(selector_.peaks[i]);
  capturedFrames_.fetch_add(n);
  const size_t pushed = ring_.push(inBuf_.data(), (size_t)n);
  inCounter_ += (long long)pushed;
  if ((int)pushed < n) {
    inOffset_.store(fr - inCounter_, std::memory_order_release);
  }
  pairSeq_.fetch_add(1, std::memory_order_acq_rel);
  pairIn_.store(fr, std::memory_order_relaxed); pairOut_.store(framesWritten_, std::memory_order_relaxed);
  pairSeq_.fetch_add(1, std::memory_order_acq_rel);
}

// ---------------- audio callback (real-time) ----------------
oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream*, void* data, int32_t frames) {
  inCallback_.fetch_add(1);
  const auto replay = replayStart_.load();
  float* o = static_cast<float*>(data);
  if (in_) {
    auto res = in_->read(inBuf_.data(), std::min<int32_t>(frames * 2, 8192), 0);
    if (!res && res.error() != oboe::Result::ErrorWouldBlock && res.error() != oboe::Result::ErrorTimeout)
      disconnected_.store(true);
    if (res && res.value() > 0) pushCapture(res.value(), in_->getFramesRead());
  }
  const float monitorGain = monitorGain_.load();
  if (monitorGain == 0.f) monitor_.reset();
  const int bank = activeBank_.load(std::memory_order_acquire);
  if (bank != clickBank_) { clickBank_ = bank; clickCursor_ = 0; clickWave_ = nullptr; }
  const bool diagnostic = bank >= 0 && diagnostic_[bank];
  const int cnt = bank >= 0 ? clickCount_[bank].load(std::memory_order_acquire) : 0;
  const long long* cf = bank >= 0 ? clickFrame_[bank].data() : nullptr;
  const uint8_t* ca = bank >= 0 ? clickAccent_[bank].data() : nullptr;
  const float gain = clickGain_.load(std::memory_order_relaxed);

  const int bBank = backingBank_.load(std::memory_order_acquire);
  const bool backing = bBank >= 0 && backingPlaying_.load(std::memory_order_acquire);
  const long long bOrigin = backing ? (songStartFrame_.load(std::memory_order_relaxed) - backingPreroll_[bBank]) : 0;
  const long long bStart = backingStartFrame_.load(std::memory_order_relaxed);
  const float bT = bandGain_.load(std::memory_order_relaxed), gT = guideGain_.load(std::memory_order_relaxed);
  const int16_t* bPtr = backing ? band_[bBank].data() : nullptr;
  const int16_t* gPtr = backing ? guide_[bBank].data() : nullptr;
  const long long nBand = backing ? (long long)band_[bBank].size() : 0;
  const long long nGuide = backing ? (long long)guide_[bBank].size() : 0;

  if (!backing) bandG_ = guideG_ = 0.f;
  const long long bEnd = backingEndFrame_.load(std::memory_order_relaxed);
  const unsigned tSeq = toneSeq_.load(std::memory_order_acquire);
  if (tSeq != toneSeenSeq_) {
    toneSeenSeq_ = tSeq;
    toneFreq_ = toneReqFreq_.load(std::memory_order_relaxed);
    toneGain_ = toneReqGain_.load(std::memory_order_relaxed);
    toneTotal_ = std::max(1, (int)(toneReqDur_.load(std::memory_order_relaxed) * sampleRate()));
    tonePos_ = 0;
    tonePhase_ = 0.0;
  }
  const double toneSr = (double)sampleRate();

  for (int i = 0; i < frames; ++i) {
    const long long f = framesWritten_ + i;
    while (clickCursor_ < cnt && cf[clickCursor_] <= f) {
      if (cf[clickCursor_] >= f - 2) {
        const bool accent = ca[clickCursor_];
        const auto& wave = diagnostic ? (accent ? clickHi_ : clickLo_) : (accent ? beatHi_ : beatLo_);
        clickWave_ = wave.data();
        clickLen_ = (int)wave.size(); clickPos_ = 0;
        clickAmp_ = accent ? gain : (diagnostic ? .7f : .82f) * gain;
      }
      ++clickCursor_;
    }
    float s = 0.f;
    if (clickWave_ && clickPos_ < clickLen_) s = clickWave_[clickPos_++] * clickAmp_;
    if (monitorGain > 0.f) s += monitor_.next(monitorGain);
    if (backing && f >= bStart && (bEnd < 0 || f < bEnd)) {
      bandG_ += 0.0005f * (bT - bandG_); guideG_ += 0.0005f * (gT - guideG_);   // ~40 ms glide, no zipper noise
      const long long k = f - bOrigin;
      if (k >= 0 && k < nBand) s += bPtr[k] * (bandG_ / 32768.f);
      if (k >= 0 && k < nGuide) s += gPtr[k] * (guideG_ / 32768.f);
    }
    if (tonePos_ < toneTotal_) {
      const float t = (float)tonePos_ / (float)toneSr;
      const float dur = (float)toneTotal_ / (float)toneSr;
      const float env = std::min(1.f, t / 0.015f) * std::min(1.f, (dur - t) / 0.08f) * std::exp(-t / std::max(0.4f, dur));
      tonePhase_ += 2.0 * M_PI * toneFreq_ / toneSr;
      s += toneGain_ * env * (float)(0.65 * std::sin(tonePhase_) + 0.25 * std::sin(2.0 * tonePhase_) + 0.10 * std::sin(3.0 * tonePhase_));
      ++tonePos_;
    }
    if (replay >= 0 && f >= replay && (size_t)(f - replay) < checkSamples_.size())
      s += checkSamples_[f - replay] * (0.65f / 32768.f);
    const float sample = disconnected_.load() ? 0.f : std::clamp(s, -1.f, 1.f);
    o[i * outChannels_] = sample;
    if (outChannels_ == 2) o[i * 2 + 1] = sample;
  }
  framesWritten_ += frames;
  framesWrittenA_.store(framesWritten_, std::memory_order_release);
  inCallback_.fetch_sub(1, std::memory_order_acq_rel);
  return oboe::DataCallbackResult::Continue;
}

// ---------------- clock mapping ----------------
void AudioEngine::refreshTimestamps() {
  if (!in_ || !out_) return;
  auto ri = in_->getTimestamp(CLOCK_MONOTONIC);
  auto ro = out_->getTimestamp(CLOCK_MONOTONIC);
  if (ri && ro) {
    tsSeq_.fetch_add(1, std::memory_order_acq_rel);
    inTsPos_.store(ri.value().position, std::memory_order_relaxed); inTsNs_.store(ri.value().timestamp, std::memory_order_relaxed);
    outTsPos_.store(ro.value().position, std::memory_order_relaxed); outTsNs_.store(ro.value().timestamp, std::memory_order_relaxed);
    tsSeq_.fetch_add(1, std::memory_order_acq_rel);
    tsValid_.store(true);
  } else {
    tsValid_.store(false);
  }
}

// Output frame (presentation timeline) at which input frame streamIdx was captured.
double AudioEngine::outputFrameOfInput(long long streamIdx) {
  const int sr = sampleRate();
  if (tsValid_.load()) {
    long long ip, in, op, on; unsigned s0, s1;
    do {
      s0 = tsSeq_.load(std::memory_order_acquire);
      ip = inTsPos_.load(std::memory_order_relaxed); in = inTsNs_.load(std::memory_order_relaxed);
      op = outTsPos_.load(std::memory_order_relaxed); on = outTsNs_.load(std::memory_order_relaxed);
      s1 = tsSeq_.load(std::memory_order_acquire);
    } while (s0 != s1 || (s0 & 1));
    // Subtract CLOCK_MONOTONIC timestamps as 64-bit integers first to avoid float cancellation on long-uptime devices.
    const double dtNs = (double)(in - on) + (double)(streamIdx - ip) * 1e9 / sr;
    return (double)op + dtNs * sr / 1e9;
  }
  // Fallback without timestamps: the input frame read in the callback that wrote output frame pairOut is
  // heard about one output buffer later. Latency calibration absorbs the remaining error.
  long long pi, po; unsigned s0, s1;
  do {
    s0 = pairSeq_.load(std::memory_order_acquire);
    pi = pairIn_.load(std::memory_order_relaxed); po = pairOut_.load(std::memory_order_relaxed);
    s1 = pairSeq_.load(std::memory_order_acquire);
  } while (s0 != s1 || (s0 & 1));
  return (double)(po + (streamIdx - pi) - outBufferFrames_);
}

double AudioEngine::songTime() {
  const int sr = sampleRate();
  if (sr <= 0) return 0.0;
  const long long start = songStartFrame_.load();
  double of;
  if (tsValid_.load()) {
    long long op, on; unsigned s0, s1;
    do {
      s0 = tsSeq_.load(std::memory_order_acquire);
      op = outTsPos_.load(std::memory_order_relaxed); on = outTsNs_.load(std::memory_order_relaxed);
      s1 = tsSeq_.load(std::memory_order_acquire);
    } while (s0 != s1 || (s0 & 1));
    of = (double)op + (double)(nowNs() - on) * sr / 1e9;
  } else {
    of = (double)(framesWrittenA_.load() - outBufferFrames_);
  }
  return (of - (double)start) / sr;
}

// ---------------- analysis thread ----------------
void AudioEngine::analysisLoop() {
  std::vector<float> buf(1024);
  std::vector<Judgement> js(64);
  std::vector<VocalFrame> vfs(32);
  auto lastTs = std::chrono::steady_clock::now() - std::chrono::seconds(1);
  while (running_.load()) {
    const int req = requestedMode_.load(std::memory_order_acquire);
    if (req != activeMode_.load(std::memory_order_relaxed)) activeMode_.store(req, std::memory_order_release);
    auto now = std::chrono::steady_clock::now();
    if (now - lastTs > std::chrono::milliseconds(50)) { refreshTimestamps(); lastTs = now; }
    const size_t n = ring_.pop(buf.data(), buf.size());
    if (n == 0) { std::this_thread::sleep_for(std::chrono::milliseconds(2)); continue; }
    const long long streamIdx = analysisCounter_ + inOffset_.load(std::memory_order_acquire);
    analysisCounter_ += (long long)n;
    const Mode mode = (Mode)req;
    if (mode == Mode::Idle) continue;
    if (mode == Mode::Tuner) {
      if (!tuner_) continue;
      gdsp::PitchResult p; float db = -100;
      if (tuner_->feed(buf.data(), (int)n, p, db)) {
        tFreq_.store(p.freqHz); tConf_.store(p.confidence); tDb_.store(db); tVoiced_.store(p.voiced);
      }
      continue;
    }
    if (mode == Mode::Wait) {
      // Latch a match until the UI consumes it and starts the next target.
      if (!waiter_ || wMatched_.load(std::memory_order_relaxed)) continue;
      WaitStatus ws;
      if (waiter_->feed(buf.data(), (int)n, ws)) {
        wMatched_.store(ws.matched, std::memory_order_relaxed);
        wHeard_.store(ws.heardAttempt, std::memory_order_relaxed);
        wMidi_.store(ws.detMidi, std::memory_order_relaxed);
        wCents_.store(ws.cents, std::memory_order_relaxed);
        wMissing_.store(ws.missingPc, std::memory_order_relaxed);
        wExtra_.store(ws.extraPc, std::memory_order_relaxed);
        waitSeq_.fetch_add(1, std::memory_order_release);
      }
      continue;
    }
    const int sr = sampleRate();
    double t0 = (outputFrameOfInput(streamIdx) - (double)songStartFrame_.load()) / sr;
    if (mode == Mode::Check) {
      // Use the same mono samples and clock mapping as scoring, before its timing offset.
      const auto start = (long long)std::llround(t0 * sr);
      for (int i = 0; i < (int)n; ++i) {
        const auto index = start + i;
        if (index < 0 || (size_t)index >= checkSamples_.size()) continue;
        const float sample = std::clamp(buf[i], -1.f, 1.f);
        checkSamples_[index] = (int16_t)(sample * 32767.f);
        const auto bin = (index * 100 / sr) * 3;
        checkLevels_[bin] += sample * sample;
        checkLevels_[bin + 1] = std::max(checkLevels_[bin + 1], std::abs(sample));
      }
      if (t0 >= checkPluckAt_ && start < (long long)checkSamples_.size()) {
        gdsp::PitchResult p; float db = -100;
        if (tuner_->feed(buf.data(), (int)n, p, db) && p.voiced)
          checkLevels_[(start * 100 / sr) * 3 + 2] = p.freqHz;
      }
    } else if (mode == Mode::Calibrate) {
      if (collector_) collector_->process(buf.data(), (int)n, t0);
    } else if (mode == Mode::Play) {
      if (!play_) continue;
      t0 -= userOffsetSec_.load();
      const int k = play_->process(buf.data(), (int)n, t0, js.data(), (int)js.size());
      if (k > 0) judgements_.push(js.data(), (size_t)k);
    } else if (mode == Mode::Vocal) {
      if (!vocal_) continue;
      t0 -= userOffsetSec_.load();
      const int k = vocal_->process(buf.data(), (int)n, t0, vfs.data(), (int)vfs.size());
      if (k > 0) vocalFrames_.push(vfs.data(), (size_t)k);
    }
  }
  activeMode_.store(requestedMode_.load());
}

bool AudioEngine::setModeSync(Mode m) {
  requestedMode_.store((int)m, std::memory_order_release);
  if (!running_.load()) { activeMode_.store((int)m); return true; }
  for (int i = 0; i < 500; ++i) {
    if (activeMode_.load(std::memory_order_acquire) == (int)m) return true;
    std::this_thread::sleep_for(std::chrono::milliseconds(1));
  }
  LOGW("mode switch to %d timed out", (int)m);
  return false;
}

// ---------------- UI commands ----------------
void AudioEngine::scheduleClicks(const double* t, const bool* accent, int n, long long songStart, float gain, bool diagnostic) {
  // A quick stop/restart can happen between callbacks. Keep alternating even when
  // activeBank_ was cleared so the callback resets its cursor on the new schedule.
  const int bank = lastScheduledBank_ == 0 ? 1 : 0;
  waitCallbackIdle();
  lastScheduledBank_ = bank;
  diagnostic_[bank] = diagnostic;
  const int sr = sampleRate();
  n = std::min(n, kMaxClicks);
  for (int i = 0; i < n; ++i) {
    clickFrame_[bank][i] = songStart + (long long)std::llround(t[i] * sr);
    clickAccent_[bank][i] = accent[i] ? 1 : 0;
  }
  clickCount_[bank].store(n, std::memory_order_release);
  clickGain_.store(gain);
  activeBank_.store(bank, std::memory_order_release);
}

void AudioEngine::setBacking(std::vector<int16_t>&& band, std::vector<int16_t>&& guide, double prerollSec) {
  const int cur = backingBank_.load(std::memory_order_acquire);
  const int next = cur == 0 ? 1 : 0;
  // Write into the inactive bank; wait for any callback that might still hold the previous bank index to finish.
  backingPlaying_.store(false, std::memory_order_release);
  waitCallbackIdle();
  band_[next] = std::move(band);
  guide_[next] = std::move(guide);
  backingPreroll_[next] = (long long)std::llround(prerollSec * sampleRate());
  backingBank_.store(next, std::memory_order_release);
}

bool AudioEngine::beginCheck(double pluckAt, double duration) {
  if (!running_.load() || !tuner_ || !(pluckAt > 0 && pluckAt < duration && duration <= 10)) return false;
  if (!clearCheck()) return false;
  checkPluckAt_ = pluckAt;
  checkSamples_.assign((size_t)(duration * sampleRate()), 0);
  checkLevels_.assign((size_t)std::ceil(duration * 100) * 3, 0.f);
  tuner_->reset();
  return setModeSync(Mode::Check);
}

std::vector<float> AudioEngine::finishCheck() {
  if (activeMode_.load() != (int)Mode::Check || !setModeSync(Mode::Idle)) return {};
  activeBank_.store(-1);
  for (size_t i = 0; i < checkLevels_.size(); i += 3)
    checkLevels_[i] = std::sqrt(checkLevels_[i] * 100 / sampleRate());
  return std::move(checkLevels_);
}

bool AudioEngine::replayCheck() {
  if (!running_.load() || disconnected() || activeMode_.load() != (int)Mode::Idle || checkSamples_.empty()) return false;
  replayStart_.store(framesWrittenA_.load() + sampleRate() / 25);
  return true;
}

bool AudioEngine::clearCheck() {
  replayStart_.store(-1);
  if ((requestedMode_.load() == (int)Mode::Check || activeMode_.load() == (int)Mode::Check)
      && !setModeSync(Mode::Idle)) return false;
  if (checkSamples_.empty()) return true;
  // A callback that already saw the old replay pointer must finish before we erase the clip.
  waitCallbackIdle();
  if (inCallback_.load() != 0) return false;
  std::fill(checkSamples_.begin(), checkSamples_.end(), 0);
  checkSamples_.clear();
  checkLevels_.clear();
  return true;
}

void AudioEngine::startTuner() {
  if (!tuner_) return;
  activeBank_.store(-1, std::memory_order_release);
  backingPlaying_.store(false, std::memory_order_release);
  if (!setModeSync(Mode::Idle)) return;
  tuner_->reset();
  tVoiced_.store(false); tDb_.store(-100.f); tFreq_.store(0.f); tConf_.store(0.f);
  setModeSync(Mode::Tuner);
}

bool AudioEngine::tuner(float out[4]) {
  out[0] = tFreq_.load(); out[1] = tConf_.load(); out[2] = tDb_.load(); out[3] = tVoiced_.load() ? 1.f : 0.f;
  return activeMode_.load() == (int)Mode::Tuner;
}

void AudioEngine::startWait(const int* midis, int n, bool requireAttack) {
  if (!waiter_ || !running_.load()) return;
  activeBank_.store(-1, std::memory_order_release);
  backingPlaying_.store(false, std::memory_order_release);
  setModeSync(Mode::Idle);
  waiter_->setTarget(midis, n, requireAttack);
  wMatched_.store(false, std::memory_order_relaxed);
  wHeard_.store(false, std::memory_order_relaxed);
  wMidi_.store(-1, std::memory_order_relaxed);
  wCents_.store(0.f, std::memory_order_relaxed);
  wMissing_.store(-1, std::memory_order_relaxed);
  wExtra_.store(-1, std::memory_order_relaxed);
  waitSeq_.fetch_add(1, std::memory_order_release);
  setModeSync(Mode::Wait);
}

bool AudioEngine::pollWait(float out[7]) {
  const unsigned seq = waitSeq_.load(std::memory_order_acquire);
  out[0] = wMatched_.load(std::memory_order_relaxed) ? 1.f : 0.f;
  out[1] = wHeard_.load(std::memory_order_relaxed) ? 1.f : 0.f;
  out[2] = (float)wMidi_.load(std::memory_order_relaxed);
  out[3] = wCents_.load(std::memory_order_relaxed);
  out[4] = (float)wMissing_.load(std::memory_order_relaxed);
  out[5] = (float)wExtra_.load(std::memory_order_relaxed);
  out[6] = (float)seq;
  return activeMode_.load(std::memory_order_acquire) == (int)Mode::Wait;
}

void AudioEngine::startClicks(const double* t, const bool* accent, int n, double leadInSec, float gain, bool collect) {
  setModeSync(Mode::Idle);
  const int sr = sampleRate();
  const long long start = framesWrittenA_.load() + (long long)(leadInSec * sr);
  songStartFrame_.store(start);
  backingPlaying_.store(false, std::memory_order_release);
  scheduleClicks(t, accent, n, start, gain, true);
  if (collect && collector_) { collector_->reset(); setModeSync(Mode::Calibrate); }
}

int AudioEngine::onsets(double* out, int max) {
  setModeSync(Mode::Idle);
  if (!collector_ || max <= 0) return 0;
  const int n = std::min(max, collector_->count());
  std::copy(collector_->onsets(), collector_->onsets() + n, out);
  return n;
}

void AudioEngine::loadSong(const ExpectedEvent* ev, int n) {
  setModeSync(Mode::Idle);
  if (play_) play_->setSong(ev, n);
}

bool AudioEngine::startPlay(const double* clickT, const bool* accent, int n, double leadInSec, float gain,
                            double muteBackingBeforeSec, double muteAfterSec) {
  if (!running_.load() || !play_) return false;
  setModeSync(Mode::Idle);
  play_->reset();
  judgements_.clear();
  const int sr = sampleRate();
  const long long start = framesWrittenA_.load() + (long long)(leadInSec * sr);
  songStartFrame_.store(start);
  backingStartFrame_.store(start + (long long)std::llround(muteBackingBeforeSec * sr));
  if (muteAfterSec >= 0.0) {
    while (n > 0 && clickT[n - 1] >= muteAfterSec - 1e-6) --n;
    backingEndFrame_.store(start + (long long)std::llround(muteAfterSec * sr));
  } else backingEndFrame_.store(-1);
  scheduleClicks(clickT, accent, n, start, gain);
  backingPlaying_.store(true, std::memory_order_release);
  return setModeSync(Mode::Play);
}

bool AudioEngine::startVocal(const double* clickT, const bool* accent, int n, double leadInSec, float gain,
                             double muteBackingBeforeSec, bool withBacking) {
  if (!running_.load() || !vocal_) return false;
  setModeSync(Mode::Idle);
  vocal_->reset();
  vocalFrames_.clear();
  const int sr = sampleRate();
  const long long start = framesWrittenA_.load() + (long long)(leadInSec * sr);
  songStartFrame_.store(start);
  backingStartFrame_.store(start + (long long)std::llround(muteBackingBeforeSec * sr));
  backingEndFrame_.store(-1);
  if (n > 0) scheduleClicks(clickT, accent, n, start, gain);
  else activeBank_.store(-1, std::memory_order_release);
  backingPlaying_.store(withBacking, std::memory_order_release);
  return setModeSync(Mode::Vocal);
}

int AudioEngine::pollVocal(VocalFrame* out, int max) { return (int)vocalFrames_.pop(out, (size_t)max); }

void AudioEngine::playTone(float freqHz, float durSec, float gain) {
  if (freqHz < 40.f || freqHz > 2500.f || durSec <= 0.f) return;
  toneReqFreq_.store(freqHz, std::memory_order_relaxed);
  toneReqDur_.store(std::min(durSec, 4.0f), std::memory_order_relaxed);
  toneReqGain_.store(std::clamp(gain, 0.f, 0.8f), std::memory_order_relaxed);
  toneSeq_.fetch_add(1, std::memory_order_release);
}

int AudioEngine::poll(Judgement* out, int max) { return (int)judgements_.pop(out, (size_t)max); }

int AudioEngine::finishPlay(Judgement* out, int max) {
  setModeSync(Mode::Idle);
  if (max <= 0) return 0;
  int k = (int)judgements_.pop(out, (size_t)max);
  if (!play_) return k;
  return k + play_->finish(out + k, max - k);
}

void AudioEngine::stopAll() {
  replayStart_.store(-1);
  activeBank_.store(-1, std::memory_order_release);
  backingPlaying_.store(false, std::memory_order_release);
  setModeSync(Mode::Idle);
}

}  // namespace mu
