// Android audio shell: Oboe full-duplex (output callback drives the clock and pulls mic input non-blocking),
// a lock-free SPSC ring to an analysis thread, and the mucore analyzers on that thread.
// Audio callback: no allocation, locks, logging or JNI. UI <-> engine: atomics + SPSC queues.
#pragma once
#include <oboe/Oboe.h>
#include <atomic>
#include <memory>
#include <thread>
#include <vector>
#include "mu/practice.h"
#include "mu/input.h"
#include "spark_stream.h"
#include "mu/spsc.h"
#include "mu/synth.h"
#include "mu/vocal.h"

namespace mu {

enum class Mode : int { Idle = 0, Tuner = 1, Calibrate = 2, Play = 3, Wait = 4, Vocal = 5, Check = 6 };

struct EngineStatus {
  int sampleRate = 0, outBufferFrames = 0, outBurst = 0, inputPreset = 0, sessionId = 0;
  long long xruns = 0, droppedSamples = 0, framesWritten = 0;
  bool timestampsValid = false, disconnected = false, exclusiveOut = false, exclusiveIn = false;
  double outLatencyMs = -1, inLatencyMs = -1;
};

class AudioEngine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
 public:
  AudioEngine();
  ~AudioEngine();
  int open(bool unprocessed, int inputId, int outputId, int channels);  // returns the sample rate, or a negative oboe::Result
  int openSpark(int fd, int maxInput);
  std::string sparkFailure() const { return spark_ ? spark_->failure() : std::string{}; }
  bool start();
  void stop();
  void close();
  EngineStatus status();
  void setCapture(int channel, float gain) { channel_.store(channel); gain_.store(gain); }
  void setMonitorGain(float gain) { monitorGain_.store(std::clamp(gain, 0.f, 1.f)); }
  void captureInfo(float* info) const;
  bool disconnected() const { return disconnected_.load(); }

  // ---- UI-thread commands ----
  void setUserOffsetMs(float ms) { userOffsetSec_.store(ms / 1000.0); }
  void startTuner();
  bool beginCheck(double pluckAt, double duration);
  std::vector<float> finishCheck();
  bool replayCheck();
  bool clearCheck();
  bool tuner(float out[4]);  // freq, confidence, level dB, voiced
  // Wait Mode: stops clicks/backing and listens for the target note/chord.
  void startWait(const int* midis, int n, bool requireAttack);
  // out = [matched, heardAttempt, detMidi, cents, missingPc, extraPc, seq]; returns false if not in Wait mode.
  bool pollWait(float out[7]);
  // Schedule clicks at song times (s) with song time 0 = now + leadIn. collect = record mic onsets (calibration).
  void startClicks(const double* t, const bool* accent, int n, double leadInSec, float gain, bool collect);
  int onsets(double* out, int max);
  void loadSong(const ExpectedEvent* ev, int n);
  bool startPlay(const double* clickT, const bool* accent, int n, double leadInSec, float clickGain,
                 double muteBackingBeforeSec = -100.0, double muteAfterSec = -1.0);
  // Vocal mode: streams ~60 Hz VocalFrames while playing optional clicks & prerendered piano/band backing.
  bool startVocal(const double* clickT, const bool* accent, int n, double leadInSec, float clickGain,
                  double muteBackingBeforeSec = -100.0, bool withBacking = true);
  int pollVocal(VocalFrame* out, int max);
  // Instant warm reference tone (3-harmonic piano-like sine with smooth envelope) for singing/range/wait mode.
  void playTone(float freqHz, float durSec, float gain);
  // Backing: two prerendered mono tracks (band, guide) whose sample 0 is song time -prerollSec, mixed under the
  // clicks while a song plays. Double-buffered so it never races with the audio callback.
  void setBacking(std::vector<int16_t>&& band, std::vector<int16_t>&& guide, double prerollSec);
  void setBackingGains(float band, float guide) { bandGain_.store(band); guideGain_.store(guide); }
  int sampleRate() const { return sr_.load(std::memory_order_acquire); }
  int poll(Judgement* out, int max);
  int finishPlay(Judgement* out, int max);
  void stopAll();
  double songTime();

  // ---- Oboe callbacks ----
  oboe::DataCallbackResult onAudioReady(oboe::AudioStream* s, void* data, int32_t frames) override;
  void onErrorAfterClose(oboe::AudioStream* s, oboe::Result r) override { disconnected_.store(true); }

 private:
  friend class SparkStream;
  std::unique_ptr<SparkStream> spark_;
  void prepare(int sr);
  void pushCapture(int n, long long fr);
  void analysisLoop();
  bool setModeSync(Mode m);
  void waitCallbackIdle();
  void refreshTimestamps();
  double outputFrameOfInput(long long streamIdx);
  void scheduleClicks(const double* t, const bool* accent, int n, long long songStart, float gain, bool diagnostic = false);

  std::shared_ptr<oboe::AudioStream> out_, in_;
  std::atomic<int> sr_{48000};
  // callback-owned
  std::vector<float> inBuf_;
  int inChannels_ = 1, outChannels_ = 1;
  InputSelector selector_;
  GuitarMonitor monitor_;
  std::atomic<float> monitorGain_{0.f};
  std::atomic<int> channel_{0}, selected_{0};
  std::atomic<float> gain_{1.f}, level_{0.f}, peaks_[InputSelector::MaxChannels]{};
  std::atomic<long long> capturedFrames_{0};
  long long framesWritten_ = 0, inCounter_ = 0;
  int clickBank_ = -1, clickCursor_ = 0; const float* clickWave_ = nullptr; int clickPos_ = 0, clickLen_ = 0; float clickAmp_ = 0;
  // shared
  SpscQueue<float> ring_{1 << 17};
  SpscQueue<Judgement> judgements_{1024};
  SpscQueue<VocalFrame> vocalFrames_{512};
  std::atomic<long long> framesWrittenA_{0}, inOffset_{0}, xruns_{0};
  std::atomic<long long> songStartFrame_{0}, backingStartFrame_{0}, backingEndFrame_{-1};
  std::atomic<double> userOffsetSec_{0};
  std::atomic<bool> disconnected_{false}, running_{false}, tsValid_{false};
  std::atomic<int> inCallback_{0};
  // click schedule, double-buffered: UI fills the inactive bank, then publishes it
  int lastScheduledBank_ = -1;
  static constexpr int kMaxClicks = 20064;  // beatTimes limit plus count-in
  std::vector<long long> clickFrame_[2]; std::vector<uint8_t> clickAccent_[2];
  std::atomic<int> clickCount_[2]; std::atomic<int> activeBank_{-1}; std::atomic<float> clickGain_{0.5f};
  bool diagnostic_[2]{};
  std::vector<float> clickHi_, clickLo_, beatHi_, beatLo_;
  // backing tracks (double-buffered int16 to halve memory and swap safely without racing the callback)
  std::vector<int16_t> band_[2], guide_[2];
  long long backingPreroll_[2] = {0, 0};
  std::atomic<int> backingBank_{-1};
  std::atomic<bool> backingPlaying_{false};
  std::atomic<float> bandGain_{0.f}, guideGain_{0.f};
  float bandG_ = 0.f, guideG_ = 0.f;  // callback-owned smoothed gains
  // Input check: analysis writes only in Check mode. Playback reads only after it has stopped.
  std::vector<int16_t> checkSamples_;
  std::vector<float> checkLevels_;
  double checkPluckAt_ = 0;
  std::atomic<long long> replayStart_{-1};
  // instant reference tone (callback-owned phase/envelope, triggered by atomic seq)
  std::atomic<unsigned> toneSeq_{0};
  std::atomic<float> toneReqFreq_{440.f}, toneReqDur_{0.8f}, toneReqGain_{0.35f};
  unsigned toneSeenSeq_ = 0;
  double tonePhase_ = 0.0;
  int tonePos_ = 0, toneTotal_ = 0;
  float toneFreq_ = 440.f, toneGain_ = 0.f;
  // seqlock'd mapping data written by the analysis thread / callback
  std::atomic<unsigned> tsSeq_{0};
  std::atomic<long long> inTsPos_{0}, outTsPos_{0}, inTsNs_{0}, outTsNs_{0};
  std::atomic<unsigned> pairSeq_{0};
  std::atomic<long long> pairIn_{0}, pairOut_{0};
  int outBufferFrames_ = 0;
  // analysis
  std::thread thread_;
  std::atomic<int> requestedMode_{0}, activeMode_{0};
  std::unique_ptr<PlayAnalyzer> play_;
  std::unique_ptr<Tuner> tuner_;
  std::unique_ptr<OnsetCollector> collector_;
  std::unique_ptr<WaitDetector> waiter_;
  std::unique_ptr<VocalTracker> vocal_;
  std::atomic<float> tFreq_{0}, tConf_{0}, tDb_{-100}; std::atomic<bool> tVoiced_{false};
  // Wait mode status (seqlock-like seq counter)
  std::atomic<unsigned> waitSeq_{0};
  std::atomic<bool> wMatched_{false}, wHeard_{false};
  std::atomic<int> wMidi_{-1}, wMissing_{-1}, wExtra_{-1};
  std::atomic<float> wCents_{0.f};
  long long analysisCounter_ = 0;
  int inputPreset_ = 0, sessionId_ = 0;
};

}  // namespace mu
