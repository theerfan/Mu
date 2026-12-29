// Host tests for mucore: SPSC queue, calibration math, tuner, and an end-to-end play-along run on
// synthetic Karplus-Strong audio (hit / late / wrong note / miss / chord one note off / extra), plus a
// check that the streaming calls do not allocate.
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <new>
#include <random>
#include <thread>
#include <vector>
#include "mu/practice.h"
#include "mu/input.h"
#include "mu/metronome.h"
#include "mu/spark_audio.h"
#include "mu/spsc.h"
#include "mu/synth.h"
#include "mu/vocal.h"

static std::atomic<long> gAllocs{0};
void* operator new(size_t n) { gAllocs.fetch_add(1, std::memory_order_relaxed); if (void* p = std::malloc(n ? n : 1)) return p; throw std::bad_alloc(); }
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, size_t) noexcept { std::free(p); }

static int pass = 0, fail = 0;
#define CHECK(cond, ...) do { if (cond) { ++pass; std::printf("PASS  "); } else { ++fail; std::printf("FAIL  "); } std::printf(__VA_ARGS__); std::printf("\n"); } while (0)

static std::mt19937 rng(7);
static void pluck(std::vector<float>& out, int sr, double t0, int midi, float amp, double dur = 2.0) {
  double f = 440.0 * std::pow(2.0, (midi - 69) / 12.0), P = sr / f - 0.5;
  int N = (int)std::floor(P - 0.1); double fr = P - N, C = (1 - fr) / (1 + fr);
  std::vector<float> line(N); std::uniform_real_distribution<float> u(-1, 1); float lp = 0;
  for (auto& v : line) { lp = 0.5f * lp + 0.5f * u(rng); v = lp; }
  size_t start = (size_t)(t0 * sr), len = (size_t)(dur * sr);
  if (out.size() < start + len) out.resize(start + len, 0.f);
  int idx = 0; float prev = 0, apX = 0, apY = 0;
  for (size_t i = 0; i < len; ++i) {
    float cur = line[idx], avg = 0.996f * 0.5f * (cur + prev); prev = cur;
    float y = (float)(C * avg + apX - C * apY); apX = avg; apY = y; line[idx] = y; idx = (idx + 1) % N;
    out[start + i] += amp * cur;
  }
}
static void strum(std::vector<float>& x, int sr, double t, std::initializer_list<int> notes) {
  int i = 0; for (int m : notes) pluck(x, sr, t + 0.012 * i++, m, 0.5f);
}
static void damp(std::vector<float>& x, int sr, double t) {  // player mutes the strings at t (20 ms fade)
  size_t s = (size_t)(t * sr);
  for (size_t i = s; i < x.size(); ++i) x[i] *= i - s < (size_t)(0.02 * sr) ? 1.f - (float)(i - s) / (0.02f * sr) : 0.f;
}
static void noise(std::vector<float>& x, float db) {
  std::normal_distribution<float> n(0, std::pow(10.f, db / 20.f)); for (auto& v : x) v += n(rng);
}

static void testSpsc() {
  mu::SpscQueue<int> q(1024); const int N = 1000000; std::atomic<bool> ok{true};
  std::thread prod([&] { int i = 0; while (i < N) { if (q.push(i)) ++i; } });
  int next = 0, buf[64];
  while (next < N) { size_t k = q.pop(buf, 64); for (size_t j = 0; j < k; ++j) if (buf[j] != next++) ok = false; }
  prod.join();
  CHECK(ok && next == N, "SPSC queue: 1e6 items across threads in order (full-queue retries counted as drops: %llu)", (unsigned long long)q.dropped());
}

static void testCalib() {
  std::vector<double> refs, det; std::normal_distribution<double> n(0, 0.002);
  for (int i = 0; i < 16; ++i) { refs.push_back(1.0 + 0.5 * i); det.push_back(refs.back() + 0.023 + n(rng)); }
  det[3] += 0.09; det.erase(det.begin() + 7); det.push_back(5.31);  // outlier, a missed click, a stray onset
  mu::CalibResult r = mu::robustOffset(det.data(), (int)det.size(), refs.data(), (int)refs.size(), 0.2);
  CHECK(r.ok && std::fabs(r.offsetMs - 23.f) < 2.f && r.used >= 13, "calibration offset %.1f ms (truth 23), used %d/%d", r.offsetMs, r.used, r.total);
  mu::CalibResult r2 = mu::robustOffset(det.data(), 2, refs.data(), (int)refs.size(), 0.2);
  CHECK(!r2.ok, "calibration with too few detections is rejected (used %d)", r2.used);
}

static void testTuner() {
  const int sr = 48000; std::vector<float> x; pluck(x, sr, 0.0, 45, 0.6, 1.0); noise(x, -50);
  mu::Tuner t(sr); gdsp::PitchResult p, last; float db = 0; int n = 0;
  for (size_t i = 0; i + 480 <= x.size(); i += 480) if (t.feed(&x[i], 480, p, db) && i > 0.3 * sr && i < 0.6 * sr && p.voiced) { last = p; ++n; }
  CHECK(n > 5 && std::fabs(last.freqHz - 110.f) < 0.5f, "tuner A2: %.2f Hz (truth 110.00), %d estimates", last.freqHz, n);
}

// Judge the entire decay. A single good reading near the attack can hide
// a tuner that reports increasingly sharp notes as the signal gets weaker.
static void testTunerDecay() {
  for (int sr : {44100, 48000}) {
    const int block = sr / 100;
    std::vector<float> samples(block);
    for (int background = 0; background < 3; ++background) {
      mu::Tuner tuner(sr);
      std::mt19937 seed(23);
      std::normal_distribution<double> white(0, 1);
      int readings = 0, late = 0, lost = 0;
      double worst = 0;
      const long before = gAllocs.load();
      for (int b = 0; b < 450; ++b) {
        for (int j = 0; j < block; ++j) {
          const double t = (b * block + j) / (double)sr;
          const double phase = 2 * M_PI * 110 * t;
          double x = .4 * std::exp(-1.65 * t) * (std::sin(phase) + std::exp(-t) *
                      (.15 * std::sin(2 * phase) + .1 * std::sin(3 * phase)));
          if (background == 0) x += .001 * white(seed);
          if (background == 1) x += .002 * std::sin(2 * M_PI * 60 * t) + .001 * std::sin(2 * M_PI * 120 * t);
          if (background == 2) x += .25 * std::exp(-1.1 * t) * std::sin(2 * phase) + .0005 * white(seed);
          samples[j] = (float)x;
        }
        gdsp::PitchResult p; float db;
        if (!tuner.feed(samples.data(), block, p, db)) continue;
        if (!p.voiced) { if (b > 410) ++lost; continue; }
        ++readings;
        if (db < -27) ++late;
        worst = std::max(worst, std::abs(1200 * std::log2(p.freqHz / 110.0)));
      }
      CHECK(gAllocs.load() == before && readings >= 45 && late >= 6 && lost >= 5 && worst < 5,
            "A2 fade @%d background=%d: %d readings, %d quiet, %.2f cents worst", sr, background, readings, late, worst);
    }
    mu::Tuner tuner(sr);
    // Real adjustment while fading, then a different quiet string. Do not lock
    // the result to A2, the loudest note or a previous string.
    double phase = 0;
    for (int step = 0; step < 3; ++step) {
      const double hz = step == 2 ? 146.832 : 110 * std::exp2((step ? 17. : -13.) / 1200.);
      const double gain = step == 0 ? .32 : step == 1 ? .006 : .018;
      int good = 0;
      for (int b = 0; b < 55; ++b) {
        for (float& v : samples) {
          phase += 2 * M_PI * hz / sr;
          v = (float)(gain * std::sin(phase));
        }
        gdsp::PitchResult p; float db;
        if (tuner.feed(samples.data(), block, p, db) && b > 12 && p.voiced &&
            std::abs(1200 * std::log2(p.freqHz / hz)) < 1.) ++good;
      }
      CHECK(good >= 15, "tuner follows %.2f Hz at gain %.3f @%d (%d accurate readings)", hz, gain, sr, good);
    }
    tuner.reset();
    gdsp::PitchResult p; float db;
    CHECK(!tuner.feed(samples.data(), block, p, db), "tuner discards old samples after reset @%d", sr);
  }
}

static mu::ExpectedEvent ev(double t, std::initializer_list<int> m) {
  mu::ExpectedEvent e; e.t = t; e.dur = 0.5f; for (int v : m) e.midi[e.n++] = v; return e;
}

// A missed beat must be visible while the target is still near the playhead.
// A late note or chord needs its full analysis window even after that deadline.
static void testLiveFeedback(int sr) {
  const auto expected = ev(.4, {45});
  for (int scenario = 0; scenario < 3; ++scenario) {
    auto event = scenario == 2 ? ev(.4, {48, 52, 55, 60, 64}) : expected;
    mu::PlayAnalyzer play(sr);
    play.setSong(&event, 1);
    std::vector<float> x(2 * sr);
    if (scenario == 1) pluck(x, sr, .49, 45, .55, 1.);
    if (scenario == 2) strum(x, sr, .45, {48, 52, 55, 60, 64});
    int count = 0;
    double delay = 0;
    mu::Judgement result, batch[16];
    for (int i = 0; i + sr / 100 <= (int)x.size(); i += sr / 100) {
      const int n = play.process(&x[i], sr / 100, (double)i / sr, batch, 16);
      for (int j = 0; j < n; ++j) if (batch[j].index == 0) {
        delay = (double)(i + sr / 100) / sr - event.t;
        result = batch[j];
        ++count;
      }
    }
    if (!scenario)
      CHECK(count == 1 && result.kind == mu::Kind::Miss && delay > .13 && delay < .28,
            "live miss after %.0f ms @%d", delay * 1000, sr);
    else
      CHECK(count == 1 && result.kind == mu::Kind::Hit && delay > .23,
            "pending %s kept through analysis (%.0f ms) @%d", scenario == 1 ? "note" : "chord", delay * 1000, sr);
  }
}

static void testPlay(int sr) {
  // expected song
  std::vector<mu::ExpectedEvent> song = {
      ev(1.0, {40}),                    // 0: played 20 ms late          -> Hit, Perfect
      ev(2.0, {45}),                    // 1: D3 played instead          -> Wrong
      ev(3.0, {55}),                    // 2: nothing played             -> Miss
      ev(4.0, {48, 52, 55, 60, 64}),    // 3: C, 60 ms late              -> Hit, Good
      ev(5.5, {48, 52, 55, 59, 64}),    // 4: Cmaj7 expected, C played   -> Wrong, missing B
      ev(7.0, {48, 52, 55, 60, 64}),    // 5: C expected, Cmaj7 played   -> Wrong, extra B
      ev(8.5, {57}),                    // 6: A3 played 100 ms early     -> Hit, Ok
      ev(9.5, {57}),                    // 7: A2 played (octave down)    -> Partial
  };
  const double lead = 0.5;  // audio starts 0.5 s before song time 0
  std::vector<float> x((size_t)(12.5 * sr), 0.f);
  auto at = [&](double t) { return t + lead; };
  pluck(x, sr, at(1.02), 40, 0.6); damp(x, sr, at(1.9));
  pluck(x, sr, at(2.0), 50, 0.6); damp(x, sr, at(3.6));
  strum(x, sr, at(4.06), {48, 52, 55, 60, 64}); damp(x, sr, at(5.4));
  strum(x, sr, at(5.5), {48, 52, 55, 60, 64}); damp(x, sr, at(6.9));
  strum(x, sr, at(7.0), {48, 52, 55, 59, 64}); damp(x, sr, at(8.0));
  pluck(x, sr, at(8.4), 57, 0.6); damp(x, sr, at(9.3));
  pluck(x, sr, at(9.5), 45, 0.6); damp(x, sr, at(10.3));
  pluck(x, sr, at(11.0), 64, 0.6);  // extra note, nothing expected
  noise(x, -55);

  mu::PlayAnalyzer pa(sr); pa.setSong(song.data(), (int)song.size());
  pa.windows.ok = 0.13f;
  std::vector<mu::Judgement> got(64); int n = 0;
  const int block = sr / 100;
  long allocs = 0;
  double firstJudgedAt = -1.0;
  for (size_t i = 0; i + block <= x.size(); i += block) {
    long a0 = gAllocs.load();
    int before = n;
    n += pa.process(&x[i], block, (double)i / sr - lead, got.data() + n, 64 - n);
    allocs += gAllocs.load() - a0;
    if (firstJudgedAt < 0 && n > before && got[before].index == 0) firstJudgedAt = (double)(i + block) / sr - lead;
  }
  n += pa.finish(got.data() + n, 64 - n);
  CHECK(allocs == 0, "@%d Hz: PlayAnalyzer::process made %ld allocations over %zu blocks", sr, allocs, x.size() / block);
  CHECK(firstJudgedAt > 1.0 && firstJudgedAt < 1.40, "@%d Hz: single note judged quickly at %.3fs (onset ~1.02s, <380ms lag)", sr, firstJudgedAt);
  const char* kinds[] = {"Hit", "Partial", "Wrong", "Miss", "Extra"};
  const char* grades[] = {"Perfect", "Good", "Ok", "-"};
  mu::Judgement byIdx[8]; bool seen[8] = {}; int extras = 0;
  for (int i = 0; i < n; ++i) {
    const auto& j = got[i];
    std::printf("      t=%6.3f idx=%d %-7s %-7s dt=%+6.1fms midi=%d cents=%+5.1f chord=%.2f missing=%s extra=%s\n", j.songTime, j.index,
                kinds[(int)j.kind], grades[(int)j.grade], j.dtMs, j.detMidi, j.cents, j.chordScore,
                j.missingPc >= 0 ? mu::pitchClassName(j.missingPc) : "-", j.extraPc >= 0 ? mu::pitchClassName(j.extraPc) : "-");
    if (j.kind == mu::Kind::Extra) ++extras;
    else if (j.index >= 0 && j.index < 8) { byIdx[j.index] = j; seen[j.index] = true; }
  }
  auto is = [&](int i, mu::Kind k) { return seen[i] && byIdx[i].kind == k; };
  CHECK(is(0, mu::Kind::Hit) && byIdx[0].grade == mu::Grade::Perfect && std::fabs(byIdx[0].dtMs - 20) < 25, "@%d: E2 20 ms late -> Hit/Perfect (dt %.1f; detector bias + hop quantisation, removed by calibration)", sr, byIdx[0].dtMs);
  CHECK(is(1, mu::Kind::Wrong) && byIdx[1].detMidi == 50, "@%d: D3 instead of A2 -> Wrong, detected %d", sr, byIdx[1].detMidi);
  CHECK(is(2, mu::Kind::Miss), "@%d: nothing played -> Miss", sr);
  CHECK(is(3, mu::Kind::Hit) && byIdx[3].grade == mu::Grade::Good, "@%d: C chord 60 ms late -> Hit/Good (dt %.1f, score %.2f)", sr, byIdx[3].dtMs, byIdx[3].chordScore);
  CHECK(is(4, mu::Kind::Wrong) && byIdx[4].missingPc == 11, "@%d: C played for Cmaj7 -> Wrong, missing %s", sr, mu::pitchClassName(byIdx[4].missingPc));
  CHECK(is(5, mu::Kind::Wrong) && byIdx[5].extraPc == 11, "@%d: Cmaj7 played for C -> Wrong, extra %s", sr, mu::pitchClassName(byIdx[5].extraPc));
  CHECK(is(6, mu::Kind::Hit) && byIdx[6].grade == mu::Grade::Ok && byIdx[6].dtMs < -80, "@%d: A3 100 ms early -> Hit/Ok (dt %.1f)", sr, byIdx[6].dtMs);
  CHECK(is(7, mu::Kind::Partial), "@%d: A2 for A3 -> Partial (octave)", sr);
  CHECK(extras == 0, "@%d: no Extra inside the song (the E4 after the last event is outside the song range); extras=%d", sr, extras);
}

static float tunerHz(const std::vector<float>& x, int sr, size_t from, size_t to) {
  mu::Tuner t(sr); gdsp::PitchResult p, last; float db; int n = 0;
  for (size_t i = from; i + 256 <= to; i += 256) if (t.feed(&x[i], 256, p, db) && p.voiced) { last = p; ++n; }
  return n ? last.freqHz : 0.f;
}

static void testSynth() {
  const int sr = 48000;
  std::vector<mu::SynthNote> notes(3);
  notes[0].t = 0.1; notes[0].dur = 1.0; notes[0].midi = 45; notes[0].voice = mu::Voice::Pluck;   // A2
  notes[1].t = 1.5; notes[1].dur = 1.0; notes[1].midi = 33; notes[1].voice = mu::Voice::Bass;    // A1 (55 Hz, below the tuner range)
  notes[2].t = 1.5; notes[2].midi = 36; notes[2].voice = mu::Voice::Drums;
  std::vector<float> x(3 * sr, 0.f);
  mu::renderNotes(notes.data(), (int)notes.size(), sr, x.data(), (long long)x.size());
  float pk = 0; for (float v : x) pk = std::max(pk, std::fabs(v));
  const float hz = tunerHz(x, sr, (size_t)(0.15 * sr), (size_t)(0.9 * sr));
  CHECK(pk > 0.1f && pk < 4.f && std::fabs(hz - 110.f) < 1.5f, "synth: plucked A2 reads %.2f Hz on the tuner (peak %.2f)", hz, pk);
  float pre = 0; for (int i = 0; i < (int)(0.09 * sr); ++i) pre = std::max(pre, std::fabs(x[i]));
  CHECK(pre == 0.f, "synth: silent before the first note");
  auto q = mu::toInt16(x, 0.9f); int16_t qm = 0; for (auto v : q) qm = std::max<int16_t>(qm, (int16_t)std::abs(v));
  CHECK(std::abs(qm - 29490) < 40, "synth: int16 peak-normalised to 0.9 (%d)", qm);
  // High-fret tuning check: E5 (MIDI 76 = 659.25 Hz) must be in tune (fractional allpass delay)
  mu::SynthNote hi; hi.t = 0.05; hi.dur = 0.8; hi.midi = 76; hi.voice = mu::Voice::Pluck;
  std::vector<float> hx(sr, 0.f);
  mu::renderNotes(&hi, 1, sr, hx.data(), (long long)hx.size());
  const float hiHz = tunerHz(hx, sr, (size_t)(0.15 * sr), (size_t)(0.75 * sr));
  CHECK(std::fabs(hiHz - 659.255f) < 1.5f, "synth: high fret E5 reads %.2f Hz (truth 659.26)", hiHz);
}

static void testWaitDetector() {
  const int sr = 48000;
  mu::WaitDetector wd(sr);
  const int block = 480;
  // 1) Single note: wrong note D3 (50) first, then target A2 (45)
  std::vector<float> x((size_t)(2.2 * sr), 0.f);
  pluck(x, sr, 0.1, 50, 0.6, 0.7); damp(x, sr, 0.75);
  pluck(x, sr, 1.0, 45, 0.6, 0.9);
  noise(x, -55);
  int target1[1] = {45};
  wd.setTarget(target1, 1, false);
  bool sawWrong = false, matched = false; int wrongMidi = -1;
  long allocs = 0;
  for (size_t i = 0; i + block <= x.size() && !matched; i += block) {
    mu::WaitStatus st;
    long a0 = gAllocs.load();
    bool u = wd.feed(&x[i], block, st);
    allocs += gAllocs.load() - a0;
    if (u) {
      if (st.matched) matched = true;
      else if (st.heardAttempt && st.detMidi == 50) { sawWrong = true; wrongMidi = st.detMidi; }
    }
  }
  CHECK(allocs == 0, "WaitDetector::feed made %ld allocations", allocs);
  CHECK(sawWrong && matched, "WaitDetector single note: saw wrong %d then matched A2", wrongMidi);

  // 2) Repeated note with requireAttack = true: ringing tail must not match until new attack
  std::vector<float> x2((size_t)(1.8 * sr), 0.f);
  pluck(x2, sr, 0.0, 45, 0.6, 0.9);  // already ringing
  pluck(x2, sr, 0.9, 45, 0.7, 0.8);  // fresh attack at 0.9s
  noise(x2, -55);
  // Warm up with ringing tail first, then call setTarget(..., requireAttack = true)
  for (size_t i = 0; i < (size_t)(0.3 * sr); i += block) { mu::WaitStatus st; wd.feed(&x2[i], block, st); }
  wd.setTarget(target1, 1, true);
  double matchT = -1.0;
  for (size_t i = (size_t)(0.3 * sr); i + block <= x2.size(); i += block) {
    mu::WaitStatus st;
    if (wd.feed(&x2[i], block, st) && st.matched) { matchT = (double)i / sr; break; }
  }
  CHECK(matchT >= 0.88, "WaitDetector requireAttack waited for fresh pluck (matched at %.2fs)", matchT);

  // 3) Chord wait: Cmaj played when Cmaj7 expected -> reports missing B, then Cmaj7 -> matches
  std::vector<float> xc((size_t)(2.5 * sr), 0.f);
  strum(xc, sr, 0.1, {48, 52, 55, 60, 64}); damp(xc, sr, 1.0);
  strum(xc, sr, 1.2, {48, 52, 55, 59, 64});
  noise(xc, -55);
  int cmaj7[5] = {48, 52, 55, 59, 64};
  wd.setTarget(cmaj7, 5, false);
  bool sawMissingB = false, chordMatched = false;
  for (size_t i = 0; i + block <= xc.size() && !chordMatched; i += block) {
    mu::WaitStatus st;
    if (wd.feed(&xc[i], block, st)) {
      if (st.matched) chordMatched = true;
      else if (st.missingPc == 11) sawMissingB = true;
    }
  }
  CHECK(sawMissingB && chordMatched, "WaitDetector chord: saw missing B on C, then matched Cmaj7");
}

static void testStretch() {
  const int sr = 44100;
  std::vector<float> s(sr);
  for (int i = 0; i < sr; ++i) s[i] = 0.5f * (float)std::sin(2 * M_PI * 220.0 * i / sr);
  auto slow = mu::timeStretch(s.data(), (long long)s.size(), sr, 0.5);
  CHECK(std::abs((long)slow.size() - 2 * sr) <= 1, "stretch x0.5: %zu samples (want %d)", slow.size(), 2 * sr);
  const float hz = tunerHz(slow, sr, sr / 2, (size_t)(1.5 * sr));
  CHECK(std::fabs(hz - 220.f) < 1.5f, "stretch x0.5 keeps pitch: %.2f Hz (want 220)", hz);
  auto up = mu::resampleLinear(s.data(), (long long)s.size(), 44100, 48000);
  CHECK(std::abs((long)up.size() - 48000) <= 2 && std::fabs(tunerHz(up, 48000, 4800, 43200) - 220.f) < 1.5f, "resample 44.1k -> 48k: %zu samples, pitch kept", up.size());
}

static void testVocalTracker() {
  const int sr = 48000;
  mu::VocalTracker vt(sr);
  // Synthesize a vocal-like signal: 0.2s silence, 0.5s G2 (98 Hz, bass voice), 0.5s A4 (440 Hz with vibrato)
  std::vector<float> x((size_t)(1.4 * sr), 0.f);
  double ph = 0.0;
  for (size_t i = (size_t)(0.2 * sr); i < (size_t)(0.7 * sr); ++i) {
    ph += 2.0 * M_PI * 98.0 / sr;
    x[i] = 0.35f * (float)(std::sin(ph) + 0.4 * std::sin(2 * ph) + 0.2 * std::sin(3 * ph));
  }
  ph = 0.0;
  for (size_t i = (size_t)(0.75 * sr); i < (size_t)(1.25 * sr); ++i) {
    double t = (double)i / sr;
    double f = 440.0 * std::pow(2.0, (0.25 * std::sin(2.0 * M_PI * 5.5 * t)) / 12.0);  // +-25c vibrato
    ph += 2.0 * M_PI * f / sr;
    x[i] = 0.35f * (float)(std::sin(ph) + 0.35 * std::sin(2 * ph));
  }
  noise(x, -55);

  const int block = 480;
  mu::VocalFrame buf[16];
  int g2Hits = 0, a4Hits = 0, silentVoiced = 0;
  long allocs = 0;
  for (size_t i = 0; i + block <= x.size(); i += block) {
    long a0 = gAllocs.load();
    int k = vt.process(&x[i], block, (double)i / sr, buf, 16);
    allocs += gAllocs.load() - a0;
    for (int j = 0; j < k; ++j) {
      if (buf[j].songTime < 0.14f && buf[j].voiced) ++silentVoiced;
      if (buf[j].songTime > 0.30f && buf[j].songTime < 0.62f && buf[j].voiced && std::fabs(buf[j].midi - 43.f) < 0.2f) ++g2Hits;
      if (buf[j].songTime > 0.85f && buf[j].songTime < 1.18f && buf[j].voiced && std::fabs(buf[j].midi - 69.f) < 0.4f) ++a4Hits;
    }
  }
  CHECK(allocs == 0, "VocalTracker::process made %ld allocations", allocs);
  CHECK(silentVoiced == 0 && g2Hits >= 12 && a4Hits >= 12,
        "VocalTracker: silence=%d, G2(98Hz) frames=%d, A4(vibrato) frames=%d", silentVoiced, g2Hits, a4Hits);
}

static void testInterface() {
  mu::InputSelector sel;
  float opposite[] = {.2f, -.2f, .1f, -.1f};
  sel.process(opposite, 2, 2, 0, 1, 48000);
  CHECK(opposite[0] == .2f && opposite[1] == .1f, "USB opposite-phase channels survive capture");
  float stereo[] = {.7f, .01f, -.8f, -.02f};
  sel.process(stereo, 2, 2, 2, 10, 48000);
  CHECK(std::abs(stereo[0] - .1f) < 1e-5 && std::abs(stereo[1] + .2f) < 1e-5, "USB manual channel bypasses louder bleed");
  float loud[] = {.8f, -.9f};
  sel.process(loud, 2, 1, 1, 4, 48000);
  CHECK(sel.level > 1 && loud[0] == 1 && loud[1] == -1, "USB clipping flagged and bounded");

  for (int sr : {44100, 48000}) {
    for (int midi : {40, 45, 50, 55, 59, 64}) {
      mu::InputSelector channel;
      mu::Tuner tuner(sr);
      mu::WaitDetector wait(sr);
      wait.setTarget(&midi, 1, false);
      mu::PlayAnalyzer scorer(sr);
      auto note = ev(.4, {midi});
      scorer.setSong(&note, 1);
      std::vector<float> guitar(sr * 2);
      pluck(guitar, sr, .4, midi, .015f, .9);
      int block = sr / 100;
      std::vector<float> buf(2 * block);
      bool tuned = false, matched = false, hit = false;
      mu::Judgement j[16]; int count = 0;
      long before = gAllocs.load();
      for (int i = 0; i + block <= (int)guitar.size(); i += block) {
        for (int k = 0; k < block; ++k) { buf[2*k] = 0; buf[2*k+1] = guitar[i+k]; }
        channel.process(buf.data(), block, 2, 0, 16, sr);
        gdsp::PitchResult pitch; float db;
        if (tuner.feed(buf.data(), block, pitch, db) && pitch.voiced)
          tuned |= std::abs(gdsp::freqToMidi(pitch.freqHz) - midi) < .1;
        mu::WaitStatus st;
        if (wait.feed(buf.data(), block, st)) matched |= st.matched;
        count += scorer.process(buf.data(), block, (double)i/sr, j + count, 16 - count);
      }
      const bool noAlloc = gAllocs.load() == before;
      count += scorer.finish(j + count, 16 - count);
      for (int k = 0; k < count; ++k) hit |= j[k].kind == mu::Kind::Hit;
      CHECK(channel.selected == 1 && noAlloc && tuned && matched && hit,
            "USB quiet right-only string %d @%d tuner=%d wait=%d score=%d", midi, sr, tuned, matched, hit);
    }
  }
}

static void testPracticeMix() {
  for (int rate : {44100, 48000}) {
    const auto downbeat = mu::metronome(rate, true), beat = mu::metronome(rate, false);
    for (const auto& wave : {downbeat, beat}) {
      float peak = 0.f, tail = 0.f;
      for (size_t i = 0; i < wave.size(); ++i) {
        peak = std::max(peak, std::abs(wave[i]));
        if (i >= wave.size() * 3 / 4) tail = std::max(tail, std::abs(wave[i]));
      }
      CHECK(wave.front() == 0 && wave.back() == 0 && peak == 1.f && tail < .05f && beat != downbeat,
            "metronome @%d: smooth edges, distinct accent, damped tail", rate);
    }
    const int n = rate / 100;
    std::vector<float> block(n * 2), dry(n * 2);
    for (int i = 0; i < n; ++i) block[2*i+1] = .25f;
    dry = block;
    mu::GuitarMonitor mon;
    mu::InputSelector selector, baseline;
    const auto before = gAllocs.load();
    for (int k = 0; k < 3; k++) {
      // Refill after the in-place mono conversion.
      for (int i = 0; i < n; ++i) { block[i*2] = 0; block[i*2+1] = .25f; }
      selector.process(block.data(), n, 2, 0, 16.f, rate, &mon);
      for (int i = 0; i < n-1; ++i) mon.next(.5f);
      const float last = mon.next(.5f);
      CHECK(std::abs(last - .125f) < .005f && mon.next(.5f) == 0.f,
            "monitor plays selected raw channel at half level without repeating @%d", rate);
    }
    baseline.process(dry.data(), n, 2, 0, 16.f, rate);
    CHECK(block == dry && block[0] == 1.f && gAllocs.load() == before,
          "monitor leaves boosted detector data unchanged without allocation @%d", rate);
    mon.push(block.data(), n, 1, 0, rate);
    std::fill(block.begin(), block.end(), 0.f);
    mon.push(block.data(), 2*n, 1, 0, rate);
    CHECK(mon.next(1.f) == 0.f, "monitor drops stale buffers @%d", rate);
    block[0] = .8f;
    mon.push(block.data(), n, 1, 0, rate);
    mon.reset();
    CHECK(mon.next(1.f) == 0.f, "monitor reset removes pending sound @%d", rate);
  }
}

static void testSparkPackets() {
  using namespace mu::spark;
  float mono[Frames], stereo[Frames*2]{};
  uint8_t bytes[Packets * MaxPacket]{};
  int out = 0, lengths[Packets]{};
  for (int j = 0; j < Packets; ++j) out += outputBytes(j);
  stereo[0] = -1.5f; stereo[1] = 1.5f;
  encode(stereo, bytes);
  CHECK(out == Frames * 4 && bytes[0] == 1 && bytes[1] == 128 && bytes[2] == 255 && bytes[3] == 127,
        "Spark GO 44.1 kHz playback fits 10 USB packets, stereo signed LE");
  for (int stride : {88, 90}) {
    mu::Tuner tuner(Rate);
    int samples = 0, hits = 0, quiet = 0;
    double worst = 0;
    std::mt19937 seed(71);
    bool ok = true;
    const long before = gAllocs.load();
    for (int b = 0; b < 300; ++b) {
      for (int j = 0; j < Packets; ++j) {
        lengths[j] = j == 9 ? stride : 88;
        for (int k = 0; k < lengths[j]; k += 2) {
          const double t = samples++ / (stride == 88 ? 44000. : (double)Rate);
          const int hiss = (int)(seed() % 101) - 50;
          int sample = (int)std::round(11000 * std::exp(-1.65 * t) * std::sin(2 * M_PI * 110 * t)) + hiss;
          bytes[j * stride + k] = (uint8_t)sample;
          bytes[j * stride + k + 1] = (uint8_t)((uint16_t)sample >> 8);
        }
      }
      ok &= decode(bytes, stride, lengths, mono);
      gdsp::PitchResult p; float db;
      if (tuner.feed(mono, Frames, p, db) && p.voiced) {
        ++hits;
        if (db < -40) ++quiet;
        worst = std::max(worst, std::abs(1200 * std::log2(p.freqHz / 110.0)));
      }
    }
    CHECK(ok && gAllocs.load() == before && hits > 75 && quiet > 10 && worst < 5,
          "Spark GO %d-byte A2 fade (%d readings, %d below -40 dBFS, %.2f cents worst)", stride, hits, quiet, worst);
  }
  lengths[2] = 93;
  CHECK(!decode(bytes, 90, lengths, mono), "Spark GO invalid packet length rejected");
  lengths[2] = 0;
  CHECK(!decode(bytes, 90, lengths, mono), "Spark GO missing packet rejected");
}

int main() {
  {
    mu::PlayAnalyzer scorer(44100, 1);
    mu::ExpectedEvent notes[] = {ev(0.0, {40}), ev(1.0, {45})};
    mu::Judgement out[2];
    scorer.setSong(notes, 2);
    CHECK(scorer.finish(out, 2) == 2 && out[1].index == 1, "charts larger than initial capacity score through the end");
  }
  testSpsc(); testCalib(); testTuner(); testSynth(); testStretch(); testWaitDetector(); testPlay(48000); testPlay(44100); testVocalTracker();
  {
    // Re-plucking even the same pitch softly should trigger a new onset.
    for (int sr : {22050, 44100, 48000}) {
      std::vector<float> x;
      pluck(x, sr, .25, 45, .55, 1.4);
      pluck(x, sr, 1.0, 45, .18, 1.0);
      noise(x, -55);
      mu::OnsetCollector collector(sr);
      collector.process(x.data(), (int)x.size(), 0);
      bool first = false, second = false;
      for (int i = 0; i < collector.count(); ++i) {
        first |= std::fabs(collector.onsets()[i] - .25) < .04;
        second |= std::fabs(collector.onsets()[i] - 1.) < .04;
      }
      CHECK(first && second, "quiet repeat after a louder pluck @%d", sr);
    }
  }
  testTunerDecay();
  testInterface();
  testPracticeMix();
  testSparkPackets();
  testLiveFeedback(44100); testLiveFeedback(48000);
  std::printf("== %d passed, %d failed\n", pass, fail);
  return fail ? 1 : 0;
}
