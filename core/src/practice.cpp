#include "mu/practice.h"
#include <algorithm>
#include <cmath>
namespace mu {
namespace {
int pow2Ceil(double v) { int n = 1; while (n < v) n <<= 1; return n; }
int onsetFrame(int sr) { return std::max(1024, pow2Ceil(sr * 0.023)); }

void extractChordFeedback(const gdsp::ChordVerifier& cv, const gdsp::ChordMatch& m, int32_t& missingPc, int32_t& extraPc) {
  if (!cv.strict) return;
  const float shift = cv.strictSnrAdapt * (std::min(m.snrDb, cv.strictSnrMaxDb) - cv.strictSnrRefDb);
  if (m.missSalDb < 98.f && m.missSalDb < cv.missCenterDb + shift) missingPc = m.weakestPc;
  const float exThr = cv.extraCenterDb + shift;
  if (m.extraSalDb > -98.f && m.extraSalDb > exThr) {
    // Feedback names the note, not one of its overtones: among the pitch classes that stand out, prefer
    // the one whose 3rd/5th/7th harmonics (+7/+4/+10 semitones) explain the others.
    int best = m.extraPc, bestCount = -1;
    for (int pc = 0; pc < 12; ++pc) {
      if (!(m.pcSalDb[pc] > exThr)) continue;
      int c = 0;
      for (int o : {7, 4, 10}) if (m.pcSalDb[(pc + o) % 12] > exThr) ++c;
      if (c > bestCount || (c == bestCount && m.pcSalDb[pc] > m.pcSalDb[best])) { bestCount = c; best = pc; }
    }
    extraPc = best;
  }
}
}  // namespace

const char* pitchClassName(int pc) {
  static const char* names[12] = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
  return pc >= 0 && pc < 12 ? names[pc] : "?";
}

// ---------------- PlayAnalyzer ----------------
PlayAnalyzer::PlayAnalyzer(int sr, int maxEvents)
    : sr_(sr), hop_(onsetFrame(sr) / 4), maxEvents_(maxEvents),
      od_(sr, onsetFrame(sr), onsetFrame(sr) / 4),
      yin_(sr, pow2Ceil(sr * 0.045)),
      cv_(sr, (int)(0.8 * sr)) {
  ev_.resize(maxEvents); matched_.assign(maxEvents, 0);
  const int histLen = pow2Ceil(sr * 2.5);
  hist_.assign(histLen, 0.f); histMask_ = histLen - 1;
  hopBuf_.assign(hop_, 0.f);
  seg_.assign((size_t)(0.8 * sr) + 16, 0.f);  // chord window: 60 ms .. 0.8 s after the onset (as in eval/)
  pre_.assign((size_t)(0.35 * sr) + 16, 0.f);
}

void PlayAnalyzer::setSong(const ExpectedEvent* ev, int n) {
  // setSong runs while stopped. Grow here so long charts don't silently lose their last events.
  nEv_ = std::max(0, n);
  if (nEv_ > maxEvents_) {
    maxEvents_ = nEv_;
    ev_.resize(nEv_);
    matched_.resize(nEv_);
  }
  if (nEv_) std::copy_n(ev, nEv_, ev_.begin());
  std::stable_sort(ev_.begin(), ev_.begin() + nEv_, [](const ExpectedEvent& a, const ExpectedEvent& b) { return a.t < b.t; });
  reset();
}

void PlayAnalyzer::reset() {
  od_ = gdsp::OnsetDetector(sr_, onsetFrame(sr_), hop_);  // not RT (allocates); reset() is called while stopped
  std::fill(matched_.begin(), matched_.end(), 0);
  std::fill(hist_.begin(), hist_.end(), 0.f);
  missCursor_ = 0; hopFill_ = 0; total_ = 0; anchorIdx_ = 0; anchorT_ = 0; nPend_ = 0;
}

void PlayAnalyzer::copyHistory(long long from, long long to, float* dst) const {
  for (long long i = from; i < to; ++i) *dst++ = hist_[(size_t)(i & histMask_)];
}

int PlayAnalyzer::process(const float* x, int n, double t0, Judgement* out, int maxOut) {
  anchorIdx_ = total_; anchorT_ = t0;
  int nOut = 0;
  const double first = nEv_ ? ev_[0].t - windows.ok - 0.3 : 0, last = nEv_ ? ev_[nEv_ - 1].t + windows.ok + 0.3 : 0;
  for (int i = 0; i < n; ++i) {
    hist_[(size_t)(total_ & histMask_)] = x[i];
    ++total_;
    hopBuf_[hopFill_++] = x[i];
    if (hopFill_ == hop_) {
      hopFill_ = 0;
      long long on;
      if (od_.processHop(hopBuf_.data(), on)) {
        double t = timeOf(on);
        if (t >= first && t <= last && nPend_ < 32) pend_[nPend_++] = Pending{on, t};
      }
    }
  }
  // Judge onsets whose analysis window is complete. Single notes (and extras) only need enough audio for
  // 3 overlapping YIN frames (~210 ms), keeping live feedback snappy; chords use up to 0.8 s (cut at next onset).
  const long long chordWin = (long long)(0.8 * sr_);
  const long long singleWin = std::min(chordWin, (long long)(0.04 * sr_) + 2LL * yin_.windowSize());
  const long long detLatency = 2LL * onsetFrame(sr_);
  auto candidateIsChord = [&](double t) {
    const double ok = windows.ok;
    int lo = (int)(std::lower_bound(ev_.begin(), ev_.begin() + nEv_, t - ok,
                                    [](const ExpectedEvent& e, double v) { return e.t < v; }) - ev_.begin());
    int best = -1; double bestD = 1e9;
    for (int k = lo; k < nEv_ && ev_[k].t <= t + ok; ++k)
      if (!matched_[k] && std::fabs(ev_[k].t - t) < bestD) { bestD = std::fabs(ev_[k].t - t); best = k; }
    return best >= 0 && ev_[best].n >= 2;
  };
  while (nPend_ > 0 && nOut < maxOut) {
    const Pending p = pend_[0];
    const long long maxWin = candidateIsChord(p.t) ? chordWin : singleWin;
    long long end = p.idx + maxWin;
    bool ready;
    if (nPend_ > 1) { end = std::min(end, pend_[1].idx); ready = total_ >= end; }
    else ready = total_ >= end + detLatency;
    if (!ready) break;
    nOut += judgeOnset(p, end, out + nOut, maxOut - nOut);
    std::move(pend_ + 1, pend_ + nPend_, pend_); --nPend_;
  }
  nOut += flushMisses(timeOf(total_), out + nOut, maxOut - nOut);
  return nOut;
}

int PlayAnalyzer::judgeOnset(const Pending& p, long long end, Judgement* out, int maxOut) {
  if (maxOut <= 0) return 0;
  end = std::min(end, total_);
  Judgement j; j.songTime = (float)p.t;
  // nearest unmatched expected event within the ok window
  const double ok = windows.ok;
  int lo = (int)(std::lower_bound(ev_.begin(), ev_.begin() + nEv_, p.t - ok,
                                  [](const ExpectedEvent& e, double v) { return e.t < v; }) - ev_.begin());
  int best = -1; double bestD = 1e9;
  for (int k = lo; k < nEv_ && ev_[k].t <= p.t + ok; ++k)
    if (!matched_[k] && std::fabs(ev_[k].t - p.t) < bestD) { bestD = std::fabs(ev_[k].t - p.t); best = k; }
  if (best < 0) { j.kind = Kind::Extra; out[0] = j; return 1; }
  matched_[best] = 1;
  const ExpectedEvent& e = ev_[best];
  j.index = best; j.dtMs = (float)((p.t - e.t) * 1000.0);
  const float ad = std::fabs((float)(p.t - e.t));
  j.grade = ad <= windows.perfect ? Grade::Perfect : ad <= windows.good ? Grade::Good : Grade::Ok;
  if (e.n <= 1) {
    const long long len = std::min<long long>(end - p.idx, (long long)seg_.size());
    copyHistory(p.idx, p.idx + len, seg_.data());
    float conf = 0;
    float f = gdsp::pitchAfterOnset(yin_, seg_.data(), len, 0, len, sr_, &conf, 3, 0.04f);
    if (f <= 0) { j.kind = Kind::Wrong; }
    else {
      float m = gdsp::freqToMidi(f); int dm = (int)std::lround(m);
      j.detMidi = dm; j.cents = (m - dm) * 100.f;
      const int d = std::abs(dm - e.midi[0]);
      j.kind = d == 0 ? Kind::Hit : (d == 12 || d == 24) ? Kind::Partial : Kind::Wrong;
    }
  } else {
    const long long s0 = p.idx + (long long)(0.06 * sr_);
    const long long len = std::min<long long>(end - s0, (long long)seg_.size());
    if (len < (long long)(0.03 * sr_)) { j.kind = Kind::Wrong; out[0] = j; return 1; }
    copyHistory(s0, s0 + len, seg_.data());
    const long long pe = p.idx - (long long)(0.02 * sr_), ps = std::max(0LL, pe - (long long)(0.3 * sr_));
    const long long histLen = (long long)hist_.size();
    const bool havePre = pe - ps > 0 && total_ - ps <= histLen;
    if (havePre) copyHistory(ps, pe, pre_.data());
    gdsp::ChordMatch m = cv_.verify(seg_.data(), (int)len, e.midi, e.n, havePre ? pre_.data() : nullptr, havePre ? (int)(pe - ps) : 0);
    j.chordScore = m.score;
    if (m.match) j.kind = Kind::Hit;
    else {
      j.kind = Kind::Wrong;
      extractChordFeedback(cv_, m, j.missingPc, j.extraPc);
    }
  }
  out[0] = j; return 1;
}

int PlayAnalyzer::flushMisses(double now, Judgement* out, int maxOut) {
  int k = 0;
  while (missCursor_ < nEv_ && ev_[missCursor_].t + windows.ok + lateGraceSec < now && k < maxOut) {
    if (!matched_[missCursor_]) {
      // A silent beat can be marked immediately after the detector catches up.
      // An attack inside its window may still be waiting for pitch/chord audio.
      const double target = ev_[missCursor_].t;
      for (int i = 0; i < nPend_; ++i)
        if (std::abs(pend_[i].t - target) <= windows.ok) return k;
      matched_[missCursor_] = 2;
      Judgement j; j.kind = Kind::Miss; j.index = missCursor_; j.songTime = (float)ev_[missCursor_].t; out[k++] = j;
    }
    ++missCursor_;
  }
  return k;
}

int PlayAnalyzer::finish(Judgement* out, int maxOut) {
  int k = 0;
  while (nPend_ > 0 && k < maxOut) {
    long long end = nPend_ > 1 ? pend_[1].idx : total_;
    k += judgeOnset(pend_[0], end, out + k, maxOut - k);
    std::move(pend_ + 1, pend_ + nPend_, pend_); --nPend_;
  }
  k += flushMisses(1e18, out + k, maxOut - k);
  return k;
}

// ---------------- Tuner ----------------
Tuner::Tuner(int sr)
    : sr_(sr), W_(pow2Ceil(sr * 0.06)), hop_(W_ / 4), width_(std::max(1, sr / 2400)),
      yin_(sr, W_ - width_ + 1, 60.f, 1400.f, .10f), win_(W_), filtered_(yin_.windowSize()) {
  // The general note detector can accept a weaker, higher octave. A tuner
  // needs a clear period even when the fundamental is fading.
  yin_.subharmonicThr = 0.f;
  yin_.voicedConfidence = .90f;
}

void Tuner::reset() {
  // feed() requires a complete new window before reading any samples.
  sinceLast_ = 0;
  fed_ = 0;
  peakDb_ = lowDb_ = -120.f;
  lastHz_ = 0.f;
}

gdsp::PitchResult Tuner::estimate(float db) {
  // Reset on silence or a new pluck, including a softer one after a loud note.
  if (db <= -60.f || db > lowDb_ + 4.f) {
    peakDb_ = lowDb_ = db;
    lastHz_ = 0.f;
  }
  if (db <= -60.f) return {};
  if (db >= peakDb_) peakDb_ = lowDb_ = db;
  lowDb_ = std::min(lowDb_, db);

  // YIN picks the first local minimum below its threshold. A short moving
  // average suppresses the little dips that broadband noise adds before the
  // true period. Keep the meter on the unfiltered samples.
  const int size = yin_.windowSize();
  double sum = 0;
  for (int i = 0; i < width_ - 1; ++i) sum += win_[i];
  for (int i = 0; i < size; ++i) {
    sum += win_[i + width_ - 1];
    filtered_[i] = (float)(sum / width_);
    sum -= win_[i];
  }
  const auto pitch = yin_.process(filtered_.data());
  if (!pitch.voiced || !(pitch.freqHz > 0.f) || !std::isfinite(pitch.freqHz)) return {};

  // Refine the period across nearly half the window. Normalized correlation
  // compares the shapes even when the second half has lost amplitude.
  const float period = sr_ / pitch.freqHz;
  const int cycles = std::max(1, (int)std::round(0.45f * size / period));
  const int center = (int)std::round(cycles * period);
  // Limit refinement to about 14 cents around the measured period.
  // There is no reference to the target string or its in-tune frequency.
  const int radius = std::max(3, (int)std::ceil(.008 * center));
  const int n = size - center - radius;
  if (n <= 0 || center <= radius) return {};
  double aa = 0;
  for (int i = 0; i < n; ++i) aa += filtered_[i] * filtered_[i];
  auto correlation = [&](int lag) {
    double ab = 0, bb = 0;
    for (int i = 0; i < n; ++i) {
      const float a = filtered_[i], b = filtered_[i + lag];
      bb += b * b; ab += a * b;
    }
    return ab / std::sqrt(aa * bb + 1e-24);
  };
  int best = center - radius;
  double peak = correlation(best);
  for (int lag = best + 1; lag <= center + radius; ++lag) {
    const double c = correlation(lag);
    if (c > peak) { peak = c; best = lag; }
  }
  // As the pluck recedes into the noise floor, require closer agreement
  // across cycles. Reject a boundary peak instead of extrapolating it.
  const bool fading = db < peakDb_ - 16.f;
  if (peak < (fading ? .996 : .955) || std::abs(best - center) == radius) return {};
  const double left = correlation(best - 1), right = correlation(best + 1);
  const double curvature = left + right - 2 * peak;
  if (curvature >= -1e-12) return {};
  const double lag = best + .5 * (left - right) / curvature;
  const float hz = (float)(sr_ * cycles / lag);
  // A ringing overtone or steady hum can become periodic again after the
  // string dies. Ignore large jumps on the tail until the next attack.
  if (fading && lastHz_ > 0 && (hz > lastHz_ * 1.08f || lastHz_ > hz * 1.08f)) return {};
  lastHz_ = hz;
  return {hz, std::min((float)peak, pitch.confidence), true};
}

bool Tuner::feed(const float* x, int n, gdsp::PitchResult& res, float& rmsDb) {
  bool got = false;
  while (n > 0) {
    int k = std::min(n, hop_ - sinceLast_);
    std::move(win_.begin() + k, win_.end(), win_.begin());
    std::copy(x, x + k, win_.end() - k);
    x += k; n -= k; sinceLast_ += k; fed_ += k;
    if (sinceLast_ == hop_ && fed_ >= W_) {
      sinceLast_ = 0;
      double e = 0; for (float v : win_) e += (double)v * v;
      rmsDb = (float)(10.0 * std::log10(e / W_ + 1e-12));
      res = estimate(rmsDb);
      got = true;
    } else if (sinceLast_ == hop_) sinceLast_ = 0;
  }
  return got;
}

// ---------------- WaitDetector ----------------
WaitDetector::WaitDetector(int sr)
    : sr_(sr),
      yinW_(pow2Ceil(sr * 0.045)),
      yinHop_(pow2Ceil(sr * 0.045) / 4),
      odHop_(onsetFrame(sr) / 4),
      yin_(sr, pow2Ceil(sr * 0.045), 70.f, 1400.f),
      od_(sr, onsetFrame(sr), onsetFrame(sr) / 4),
      cv_(sr, (int)(0.6 * sr)) {
  const int histLen = pow2Ceil(sr * 1.5);
  hist_.assign(histLen, 0.f);
  histMask_ = histLen - 1;
  seg_.assign((size_t)(0.6 * sr) + 16, 0.f);
  hopBuf_.assign(odHop_, 0.f);
}

void WaitDetector::setTarget(const int* midis, int n, bool requireAttack) {
  nTarget_ = std::min(std::max(0, n), kMaxNotesPerEvent);
  for (int i = 0; i < nTarget_; ++i) target_[i] = midis[i];
  requireAttack_ = requireAttack;
  sawAttack_ = !requireAttack;
  wasQuiet_ = false;
  hitStreak_ = 0;
  sinceEval_ = 0;
  lastOnset_ = -1000000;
  hopFill_ = 0;
}

bool WaitDetector::feed(const float* x, int n, WaitStatus& out) {
  if (nTarget_ <= 0 || n <= 0) return false;
  bool updated = false;
  const int chordEvalHop = std::max(1, (int)(0.16 * sr_));
  const int chordWin = std::min((int)(0.40 * sr_), (int)seg_.size());
  const int rmsWin = std::min(yinW_, (int)hist_.size());
  for (int i = 0; i < n; ++i) {
    hist_[(size_t)(total_ & histMask_)] = x[i];
    ++total_;
    ++sinceEval_;
    hopBuf_[hopFill_++] = x[i];
    if (hopFill_ == odHop_) {
      hopFill_ = 0;
      long long on;
      if (od_.processHop(hopBuf_.data(), on)) {
        lastOnset_ = total_;
        sawAttack_ = true;
      }
    }
    if (nTarget_ == 1) {
      if (sinceEval_ >= yinHop_ && total_ >= yinW_) {
        sinceEval_ = 0;
        double e = 0;
        for (int k = 0; k < yinW_; ++k) {
          float v = hist_[(size_t)((total_ - yinW_ + k) & histMask_)];
          seg_[k] = v;
          e += (double)v * v;
        }
        const float rmsDb = (float)(10.0 * std::log10(e / yinW_ + 1e-12));
        if (rmsDb < -50.f) {
          hitStreak_ = 0;
          wasQuiet_ = true;
          continue;
        }
        if (requireAttack_ && !sawAttack_) {
          if (wasQuiet_ && rmsDb > -42.f) sawAttack_ = true;
          else continue;
        }
        const gdsp::PitchResult p = yin_.process(seg_.data());
        if (!p.voiced || p.freqHz <= 0.f) { hitStreak_ = 0; continue; }
        const float m = gdsp::freqToMidi(p.freqHz);
        const int dm = (int)std::lround(m);
        WaitStatus st;
        st.heardAttempt = true;
        st.detMidi = dm;
        st.cents = (m - dm) * 100.f;
        if (dm == target_[0]) {
          ++hitStreak_;
          if (hitStreak_ >= 2) st.matched = true;
        } else {
          hitStreak_ = 0;
        }
        out = st;
        updated = true;
        if (st.matched) return true;
      }
    } else {
      // Chord wait: evaluate periodically once enough post-attack audio is buffered (or on sustained loud strum)
      const bool postOnsetReady = lastOnset_ > 0 && (total_ - lastOnset_) >= (long long)(0.22 * sr_);
      if (sinceEval_ >= chordEvalHop && total_ >= chordWin) {
        sinceEval_ = 0;
        double e = 0;
        for (int k = 0; k < rmsWin; ++k) {
          float v = hist_[(size_t)((total_ - rmsWin + k) & histMask_)];
          e += (double)v * v;
        }
        const float rmsDb = (float)(10.0 * std::log10(e / rmsWin + 1e-12));
        if (rmsDb < -46.f) { wasQuiet_ = true; continue; }
        if (requireAttack_ && !sawAttack_) {
          if (wasQuiet_ && rmsDb > -38.f) sawAttack_ = true;
          else continue;
        }
        if (lastOnset_ > 0 && !postOnsetReady) continue;  // wait 220 ms after fresh strum attack to skip pick transient
        for (int k = 0; k < chordWin; ++k) seg_[k] = hist_[(size_t)((total_ - chordWin + k) & histMask_)];
        gdsp::ChordMatch cm = cv_.verify(seg_.data(), chordWin, target_, nTarget_, nullptr, 0);
        WaitStatus st;
        st.heardAttempt = true;
        st.chordScore = cm.score;
        if (cm.match) st.matched = true;
        else extractChordFeedback(cv_, cm, st.missingPc, st.extraPc);
        out = st;
        updated = true;
        if (st.matched) return true;
      }
    }
  }
  return updated;
}

// ---------------- OnsetCollector ----------------
OnsetCollector::OnsetCollector(int sr, int maxOnsets) : sr_(sr), od_(sr, onsetFrame(sr), onsetFrame(sr) / 4) {
  hopBuf_.assign(onsetFrame(sr) / 4, 0.f); on_.assign(maxOnsets, 0.0);
}
void OnsetCollector::reset() {
  od_ = gdsp::OnsetDetector(sr_, onsetFrame(sr_), onsetFrame(sr_) / 4);
  hopFill_ = 0; total_ = 0; nOn_ = 0; anchorIdx_ = 0; anchorT_ = 0;
}
void OnsetCollector::process(const float* x, int n, double t0) {
  anchorIdx_ = total_; anchorT_ = t0;
  const int hop = (int)hopBuf_.size();
  for (int i = 0; i < n; ++i) {
    hopBuf_[hopFill_++] = x[i]; ++total_;
    if (hopFill_ == hop) {
      hopFill_ = 0; long long on;
      if (od_.processHop(hopBuf_.data(), on) && nOn_ < (int)on_.size())
        on_[nOn_++] = anchorT_ + (double)(on - anchorIdx_) / sr_;
    }
  }
}

// ---------------- calibration math ----------------
static double median(std::vector<double> v) {
  if (v.empty()) return 0;
  std::sort(v.begin(), v.end());
  size_t n = v.size(); return n % 2 ? v[n / 2] : 0.5 * (v[n / 2 - 1] + v[n / 2]);
}
CalibResult robustOffset(const double* det, int nDet, const double* refs, int nRef, double maxDist, int minUsed) {
  CalibResult r; r.total = nRef;
  std::vector<double> err;
  for (int i = 0; i < nRef; ++i) {
    double best = 1e9;
    for (int k = 0; k < nDet; ++k) if (std::fabs(det[k] - refs[i]) < std::fabs(best)) best = det[k] - refs[i];
    if (std::fabs(best) <= maxDist) err.push_back(best);
  }
  if ((int)err.size() < minUsed) { r.used = (int)err.size(); return r; }
  double m = median(err);
  std::vector<double> dev; for (double e : err) dev.push_back(std::fabs(e - m));
  double mad = median(dev), lim = std::max(3.0 * 1.4826 * mad, 0.008);
  std::vector<double> kept; for (double e : err) if (std::fabs(e - m) <= lim) kept.push_back(e);
  if ((int)kept.size() < minUsed) { r.used = (int)kept.size(); return r; }
  double m2 = median(kept);
  std::vector<double> d2; for (double e : kept) d2.push_back(std::fabs(e - m2));
  r.ok = true; r.used = (int)kept.size(); r.offsetMs = (float)(m2 * 1000); r.spreadMs = (float)(median(d2) * 1000);
  return r;
}

}  // namespace mu
