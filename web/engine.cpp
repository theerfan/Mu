// WASI reactor. JS writes one mono block at a time, and reads compact float results.
// Sample times use the AudioContext clock, not message arrival times.
#include "mu/practice.h"
#include "mu/synth.h"
#include "mu/vocal.h"
#include <algorithm>
#include <memory>
#include <vector>

namespace {
std::unique_ptr<mu::Tuner> tuner;
std::unique_ptr<mu::WaitDetector> waiter;
std::unique_ptr<mu::PlayAnalyzer> player;
std::unique_ptr<mu::VocalTracker> singer;
std::vector<mu::ExpectedEvent> events;
float input[2048], result[64][8];
mu::Judgement judgements[64];
std::vector<float> samples;

int pack(int count) {
  for (int i = 0; i < count; ++i) {
    const auto& j = judgements[i];
    auto r = result[i];
    r[0] = j.index; r[1] = (int)j.kind; r[2] = (int)j.grade; r[3] = j.dtMs;
    r[4] = j.detMidi; r[5] = j.missingPc; r[6] = j.extraPc;
  }
  return count;
}
}
#define EXPORT(name) extern "C" __attribute__((export_name(#name)))
EXPORT(init) void init(int sr) {
  tuner = std::make_unique<mu::Tuner>(sr);
  waiter = std::make_unique<mu::WaitDetector>(sr);
  player = std::make_unique<mu::PlayAnalyzer>(sr);
  singer = std::make_unique<mu::VocalTracker>(sr);
}
EXPORT(buffer) float* buffer() { return input; }
EXPORT(results) float* results() { return result[0]; }
EXPORT(beginChart) void beginChart() { events.clear(); singer->reset(); }
EXPORT(attack) void attack(double t, int count) {
  mu::ExpectedEvent e;
  e.t = t;
  e.n = std::clamp(count, 1, mu::kMaxNotesPerEvent);
  for (int k = 0; k < e.n; ++k) e.midi[k] = (int)input[k];
  events.push_back(e);
}
EXPORT(startChart) void startChart() { player->setSong(events.data(), (int)events.size()); }
EXPORT(score) int score(int n, double t) { return pack(player->process(input, n, t, judgements, 64)); }
EXPORT(finish) int finish() { return pack(player->finish(judgements, 64)); }
EXPORT(target) void target(int count, int repeat) {
  int notes[mu::kMaxNotesPerEvent];
  count = std::clamp(count, 1, mu::kMaxNotesPerEvent);
  for (int k = 0; k < count; ++k) notes[k] = (int)input[k];
  waiter->setTarget(notes, count, repeat);
}
EXPORT(listen) int listen(int n) {
  mu::WaitStatus s;
  if (!waiter->feed(input, n, s)) return 0;
  result[0][0] = s.matched; result[0][1] = s.detMidi;
  result[0][2] = s.missingPc; result[0][3] = s.extraPc;
  return 1;
}
EXPORT(resetTuner) void resetTuner() { if (tuner) tuner->reset(); }
EXPORT(tune) float tune(int n) {
  gdsp::PitchResult pitch;
  float rms;
  if (!tuner->feed(input, n, pitch, rms)) return -1;
  return pitch.voiced ? pitch.freqHz : 0;
}
EXPORT(sing) int sing(int n, double t) {
  mu::VocalFrame frames[16];
  int count = singer->process(input, n, t, frames, 16);
  for (int i = 0; i < count; ++i) {
    result[i][0] = frames[i].songTime;
    result[i][1] = frames[i].midi;
  }
  return count;
}
// Render one note at a fixed rate. Web Audio resamples to the output device.
EXPORT(render) float* render(int midi, double duration, int voice) {
  mu::SynthNote note{0, duration, midi, 0.85f, (mu::Voice)voice};
  samples.assign((int)(44100 * (duration + 0.4)), 0.f);
  mu::renderNotes(&note, 1, 44100, samples.data(), samples.size());
  return samples.data();
}
EXPORT(length) int length() { return (int)samples.size(); }
