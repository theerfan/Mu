// JNI surface for com.theerfan.mu.audio.NativeAudio. Called from UI/coroutine threads only (never from the
// audio callback). One engine per process.
#include <jni.h>
#include <algorithm>
#include <cmath>
#include <memory>
#include <mutex>
#include <vector>
#include "audio_engine.h"

using mu::AudioEngine;
namespace {
std::mutex gMutex;  // serialises UI commands (not used by the audio or analysis threads)
// Reserve a generation before decoding. An older worker must never replace a newer track.
jlong backingGeneration = 0;  // guarded by gMutex
AudioEngine& eng() { static AudioEngine instance; return instance; }
constexpr int kJudgementFloats = 10;
void packJudgements(JNIEnv* env, jfloatArray out, const mu::Judgement* j, int n) {
  if (n <= 0) return;
  std::vector<float> f((size_t)n * kJudgementFloats);
  for (int i = 0; i < n; ++i) {
    float* p = &f[(size_t)i * kJudgementFloats];
    p[0] = (float)j[i].kind; p[1] = (float)j[i].grade; p[2] = (float)j[i].index; p[3] = j[i].dtMs; p[4] = j[i].songTime;
    p[5] = (float)j[i].detMidi; p[6] = j[i].cents; p[7] = j[i].chordScore; p[8] = (float)j[i].missingPc; p[9] = (float)j[i].extraPc;
  }
  env->SetFloatArrayRegion(out, 0, (jsize)f.size(), f.data());
}
}  // namespace

#define FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_theerfan_mu_audio_NativeAudio_##name

FN(jint, open)(JNIEnv*, jobject, jboolean unprocessed, jint input, jint output, jint channels) {
  std::lock_guard<std::mutex> l(gMutex);
  return eng().open(unprocessed, input, output, channels);
}
FN(jint, openSpark)(JNIEnv*, jobject, jint fd, jint maxInput) {
  std::lock_guard<std::mutex> l(gMutex);
  return eng().openSpark(fd, maxInput);
}
FN(jstring, sparkFailure)(JNIEnv* env, jobject) {
  std::lock_guard<std::mutex> l(gMutex);
  const auto reason = eng().sparkFailure();
  return reason.empty() ? nullptr : env->NewStringUTF(reason.c_str());
}
FN(void, setCapture)(JNIEnv*, jobject, jint channel, jfloat gain) { eng().setCapture(channel, gain); }
FN(jboolean, captureInfo)(JNIEnv* env, jobject, jfloatArray out) {
  std::lock_guard<std::mutex> l(gMutex);
  float info[6 + mu::InputSelector::MaxChannels] = {};
  eng().captureInfo(info);
  env->SetFloatArrayRegion(out, 0, std::min<jsize>(env->GetArrayLength(out), 6 + mu::InputSelector::MaxChannels), info);
  return !eng().disconnected();
}
FN(jboolean, start)(JNIEnv*, jobject) { std::lock_guard<std::mutex> l(gMutex); return eng().start(); }
FN(void, stop)(JNIEnv*, jobject) { std::lock_guard<std::mutex> l(gMutex); eng().stop(); }
FN(void, close)(JNIEnv*, jobject) { std::lock_guard<std::mutex> l(gMutex); ++backingGeneration; eng().close(); }

FN(void, status)(JNIEnv* env, jobject, jdoubleArray out) {
  std::lock_guard<std::mutex> l(gMutex);
  mu::EngineStatus s = eng().status();
  double v[14] = {(double)s.sampleRate, (double)s.outBufferFrames, (double)s.outBurst, (double)s.inputPreset, (double)s.sessionId,
                  (double)s.xruns, (double)s.droppedSamples, (double)s.framesWritten, s.timestampsValid ? 1.0 : 0.0,
                  s.disconnected ? 1.0 : 0.0, s.exclusiveOut ? 1.0 : 0.0, s.exclusiveIn ? 1.0 : 0.0, s.outLatencyMs, s.inLatencyMs};
  const jsize len = std::min<jsize>(14, env->GetArrayLength(out));
  if (len > 0) env->SetDoubleArrayRegion(out, 0, len, v);
}

FN(void, setUserOffsetMs)(JNIEnv*, jobject, jfloat ms) { eng().setUserOffsetMs(ms); }
FN(jboolean, beginCheck)(JNIEnv*, jobject, jdouble pluckAt, jdouble duration) {
  std::lock_guard<std::mutex> l(gMutex);
  return eng().beginCheck(pluckAt, duration);
}
FN(jfloatArray, finishCheck)(JNIEnv* env, jobject) {
  std::lock_guard<std::mutex> l(gMutex);
  const auto data = eng().finishCheck();
  auto out = env->NewFloatArray((jsize)data.size());
  if (out && !data.empty()) env->SetFloatArrayRegion(out, 0, (jsize)data.size(), data.data());
  return out;
}
FN(jboolean, replayCheck)(JNIEnv*, jobject) {
  std::lock_guard<std::mutex> l(gMutex);
  return eng().replayCheck();
}
FN(void, clearCheck)(JNIEnv*, jobject) {
  std::lock_guard<std::mutex> l(gMutex);
  eng().clearCheck();
}
FN(void, startTuner)(JNIEnv*, jobject) { std::lock_guard<std::mutex> l(gMutex); eng().startTuner(); }
FN(jboolean, tuner)(JNIEnv* env, jobject, jfloatArray out) {
  float v[4] = {}; bool ok = eng().tuner(v);
  if (env->GetArrayLength(out) >= 4) env->SetFloatArrayRegion(out, 0, 4, v);
  return ok;
}

FN(void, startWait)(JNIEnv* env, jobject, jintArray midis, jboolean requireAttack) {
  std::lock_guard<std::mutex> l(gMutex);
  const jsize n = env->GetArrayLength(midis);
  std::vector<jint> m(n);
  if (n > 0) env->GetIntArrayRegion(midis, 0, n, m.data());
  int buf[mu::kMaxNotesPerEvent] = {};
  const int cnt = std::min<int>((int)n, mu::kMaxNotesPerEvent);
  for (int i = 0; i < cnt; ++i) buf[i] = (int)m[i];
  eng().startWait(buf, cnt, requireAttack);
}

FN(jboolean, pollWait)(JNIEnv* env, jobject, jfloatArray out) {
  float v[7] = {}; bool ok = eng().pollWait(v);
  if (env->GetArrayLength(out) >= 7) env->SetFloatArrayRegion(out, 0, 7, v);
  return ok;
}

FN(void, startClicks)(JNIEnv* env, jobject, jdoubleArray times, jbooleanArray accents, jdouble leadIn, jfloat gain, jboolean collect) {
  std::lock_guard<std::mutex> l(gMutex);
  const jsize n = std::min(env->GetArrayLength(times), env->GetArrayLength(accents));
  std::vector<double> t(n); std::vector<jboolean> a(n); std::unique_ptr<bool[]> ab(new bool[n > 0 ? n : 1]);
  if (n > 0) {
    env->GetDoubleArrayRegion(times, 0, n, t.data());
    env->GetBooleanArrayRegion(accents, 0, n, a.data());
    for (jsize i = 0; i < n; ++i) ab[i] = a[i];
  }
  eng().startClicks(t.data(), ab.get(), n, leadIn, gain, collect);
}

FN(jint, onsets)(JNIEnv* env, jobject, jdoubleArray out) {
  std::lock_guard<std::mutex> l(gMutex);
  const jsize max = env->GetArrayLength(out);
  if (max <= 0) return 0;
  std::vector<double> v(max);
  int n = eng().onsets(v.data(), max);
  if (n > 0) env->SetDoubleArrayRegion(out, 0, n, v.data());
  return n;
}

FN(jfloatArray, robustOffset)(JNIEnv* env, jobject, jdoubleArray det, jdoubleArray refs, jdouble maxDist) {
  const jsize nd = env->GetArrayLength(det), nr = env->GetArrayLength(refs);
  std::vector<double> d(nd), r(nr);
  if (nd > 0) env->GetDoubleArrayRegion(det, 0, nd, d.data());
  if (nr > 0) env->GetDoubleArrayRegion(refs, 0, nr, r.data());
  mu::CalibResult c = mu::robustOffset(d.data(), nd, r.data(), nr, maxDist);
  float v[5] = {c.ok ? 1.f : 0.f, c.offsetMs, c.spreadMs, (float)c.used, (float)c.total};
  jfloatArray out = env->NewFloatArray(5); env->SetFloatArrayRegion(out, 0, 5, v); return out;
}

FN(void, loadSong)(JNIEnv* env, jobject, jdoubleArray times, jintArray counts, jintArray midis) {
  std::lock_guard<std::mutex> l(gMutex);
  const jsize n = std::min(env->GetArrayLength(times), env->GetArrayLength(counts));
  const jsize nm = env->GetArrayLength(midis);
  std::vector<double> t(n); std::vector<jint> c(n), m(nm);
  if (n > 0) {
    env->GetDoubleArrayRegion(times, 0, n, t.data());
    env->GetIntArrayRegion(counts, 0, n, c.data());
  }
  if (nm > 0) env->GetIntArrayRegion(midis, 0, nm, m.data());
  std::vector<mu::ExpectedEvent> ev(n); size_t k = 0;
  for (jsize i = 0; i < n; ++i) {
    ev[i].t = t[i];
    const int cnt = std::max<int>(0, c[i]);
    for (int j = 0; j < cnt; ++j, ++k) if (ev[i].n < mu::kMaxNotesPerEvent && k < (size_t)nm) ev[i].midi[ev[i].n++] = m[k];
  }
  eng().loadSong(ev.data(), n);
}

FN(jboolean, startPlay)(JNIEnv* env, jobject, jdoubleArray times, jbooleanArray accents, jdouble leadIn, jfloat gain, jdouble muteBackingBeforeSec, jdouble muteAfterSec) {
  std::lock_guard<std::mutex> l(gMutex);
  const jsize n = std::min(env->GetArrayLength(times), env->GetArrayLength(accents));
  std::vector<double> t(n); std::vector<jboolean> a(n); std::unique_ptr<bool[]> ab(new bool[n > 0 ? n : 1]);
  if (n > 0) {
    env->GetDoubleArrayRegion(times, 0, n, t.data());
    env->GetBooleanArrayRegion(accents, 0, n, a.data());
    for (jsize i = 0; i < n; ++i) ab[i] = a[i];
  }
  return eng().startPlay(t.data(), ab.get(), n, leadIn, gain, muteBackingBeforeSec, muteAfterSec);
}

FN(jboolean, startVocal)(JNIEnv* env, jobject, jdoubleArray times, jbooleanArray accents, jdouble leadIn, jfloat gain,
                         jdouble muteBackingBeforeSec, jboolean withBacking) {
  std::lock_guard<std::mutex> l(gMutex);
  const jsize n = std::min(env->GetArrayLength(times), env->GetArrayLength(accents));
  std::vector<double> t(n); std::vector<jboolean> a(n); std::unique_ptr<bool[]> ab(new bool[n > 0 ? n : 1]);
  if (n > 0) {
    env->GetDoubleArrayRegion(times, 0, n, t.data());
    env->GetBooleanArrayRegion(accents, 0, n, a.data());
    for (jsize i = 0; i < n; ++i) ab[i] = a[i];
  }
  return eng().startVocal(t.data(), ab.get(), n, leadIn, gain, muteBackingBeforeSec, withBacking);
}

FN(jint, pollVocal)(JNIEnv* env, jobject, jfloatArray out) {
  constexpr int kVocalFloats = 6;
  const int max = env->GetArrayLength(out) / kVocalFloats;
  if (max <= 0) return 0;
  mu::VocalFrame vf[64];
  const int n = eng().pollVocal(vf, std::min(max, 64));
  if (n <= 0) return 0;
  std::vector<float> f((size_t)n * kVocalFloats);
  for (int i = 0; i < n; ++i) {
    float* p = &f[(size_t)i * kVocalFloats];
    p[0] = vf[i].songTime; p[1] = vf[i].freqHz; p[2] = vf[i].midi;
    p[3] = vf[i].confidence; p[4] = vf[i].rmsDb; p[5] = vf[i].voiced ? 1.f : 0.f;
  }
  env->SetFloatArrayRegion(out, 0, (jsize)f.size(), f.data());
  return n;
}

FN(void, playTone)(JNIEnv*, jobject, jfloat freqHz, jfloat durSec, jfloat gain) {
  eng().playTone(freqHz, durSec, gain);
}

FN(jint, poll)(JNIEnv* env, jobject, jfloatArray out) {
  const int max = env->GetArrayLength(out) / kJudgementFloats;
  if (max <= 0) return 0;
  mu::Judgement j[64];
  int n = eng().poll(j, std::min(max, 64));
  packJudgements(env, out, j, n);
  return n;
}

FN(jint, finishPlay)(JNIEnv* env, jobject, jfloatArray out) {
  std::lock_guard<std::mutex> l(gMutex);
  const int max = env->GetArrayLength(out) / kJudgementFloats;
  if (max <= 0) return 0;
  std::vector<mu::Judgement> j(max);
  int n = eng().finishPlay(j.data(), max);
  packJudgements(env, out, j.data(), n);
  return n;
}

// Renders the band (synth notes, or a decoded recording brought to the engine rate and practice tempo) and the
// guide (your part on a plucked string) and hands both to the engine. Does all heavy work WITHOUT holding gMutex
// so UI commands (pause/stop/close) never block.
FN(jlong, beginBacking)(JNIEnv*, jobject) {
  std::lock_guard<std::mutex> l(gMutex);
  return ++backingGeneration;
}
FN(jboolean, renderBacking)(JNIEnv* env, jobject, jlong generation, jdoubleArray bT, jdoubleArray bDur, jintArray bMidi, jfloatArray bVel, jintArray bVoice,
                        jdoubleArray gT, jdoubleArray gDur, jintArray gMidi, jfloatArray gVel, jintArray gVoice, jdouble lengthSec, jdouble prerollSec,
                        jshortArray pcm, jint pcmRate, jdouble speed, jdouble recStartSec) {
  int sr;
  {
    std::lock_guard<std::mutex> l(gMutex);
    if (generation != backingGeneration) return JNI_FALSE;
    sr = eng().sampleRate();
  }
  if (sr <= 0) return JNI_FALSE;
  // The renderer allocates full-length PCM tracks. Avoid an unbounded allocation on corrupt input.
  if (!std::isfinite(lengthSec) || lengthSec < 0 || (lengthSec + prerollSec + 2.0) * sr > 96000000.0) {
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Track too long to render at this speed");
    return JNI_FALSE;
  }
  const long long len = std::max<long long>(sr, (long long)((lengthSec + prerollSec + 2.0) * sr));
  auto notes = [&](jdoubleArray t, jdoubleArray d, jintArray m, jfloatArray v, jintArray voice, mu::Voice def) {
    const jsize n = t ? env->GetArrayLength(t) : 0;
    std::vector<mu::SynthNote> out(n);
    if (n <= 0) return out;
    std::vector<double> tt(n), dd(n); std::vector<jint> mm(n), vv(n, (jint)def); std::vector<float> ve(n);
    env->GetDoubleArrayRegion(t, 0, n, tt.data()); env->GetDoubleArrayRegion(d, 0, n, dd.data());
    env->GetIntArrayRegion(m, 0, n, mm.data()); env->GetFloatArrayRegion(v, 0, n, ve.data());
    if (voice) env->GetIntArrayRegion(voice, 0, n, vv.data());
    for (jsize i = 0; i < n; ++i) out[i] = {tt[i] + prerollSec, dd[i], (int)mm[i], ve[i], (mu::Voice)vv[i]};
    return out;
  };
  // Copy all JNI arrays up front, then synthesize/stretch completely lock-free.
  std::vector<jshort> pcmCopy;
  if (pcm) {
    const jsize n = env->GetArrayLength(pcm);
    if (n > 0) { pcmCopy.resize(n); env->GetShortArrayRegion(pcm, 0, n, pcmCopy.data()); }
  }
  auto bn = pcm ? std::vector<mu::SynthNote>{} : notes(bT, bDur, bMidi, bVel, bVoice, mu::Voice::Pluck);
  auto gn = notes(gT, gDur, gMidi, gVel, gVoice, mu::Voice::Pluck);

  std::vector<int16_t> band, guide;
  if (!pcmCopy.empty() && pcmRate > 0 && speed > 0.05) {
    std::vector<float> f(pcmCopy.size());
    for (size_t i = 0; i < pcmCopy.size(); ++i) f[i] = pcmCopy[i] / 32768.f;
    auto rs = mu::resampleLinear(f.data(), (long long)f.size(), pcmRate, sr);
    auto st = mu::timeStretch(rs.data(), (long long)rs.size(), sr, speed);
    // band sample j is song time j/sr - preroll; the recording reaches song time 0 at recStartSec (100 % tempo)
    const long long shift = (long long)std::llround((recStartSec / speed - prerollSec) * sr);
    std::vector<float> b((size_t)len, 0.f);
    for (long long j = 0; j < len; ++j) { const long long k = j + shift; if (k >= 0 && k < (long long)st.size()) b[(size_t)j] = st[(size_t)k]; }
    band = mu::toInt16(b, 0.9f);
  } else if (!bn.empty()) {
    std::vector<float> b((size_t)len, 0.f);
    mu::renderNotes(bn.data(), (int)bn.size(), sr, b.data(), len);
    band = mu::toInt16(b, 0.8f);
  }
  if (!gn.empty()) {
    std::vector<float> g((size_t)len, 0.f);
    mu::renderNotes(gn.data(), (int)gn.size(), sr, g.data(), len);
    guide = mu::toInt16(g, 0.8f);
  }
  std::lock_guard<std::mutex> l(gMutex);
  if (generation != backingGeneration) return JNI_FALSE;
  eng().setBacking(std::move(band), std::move(guide), prerollSec);
  return JNI_TRUE;
}

FN(void, setMonitorGain)(JNIEnv*, jobject, jfloat gain) { eng().setMonitorGain(gain); }
FN(void, setBackingGains)(JNIEnv*, jobject, jfloat band, jfloat guide) { eng().setBackingGains(band, guide); }
FN(void, stopAll)(JNIEnv*, jobject) { std::lock_guard<std::mutex> l(gMutex); eng().stopAll(); }
FN(jdouble, songTime)(JNIEnv*, jobject) { return eng().songTime(); }
