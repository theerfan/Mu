import wasm from '../dist/engine.wasm';
import worklet from './capture.worklet';
import { clamp } from './song.mjs';

export class Audio {
  inputId = '';
  outputId = '';
  channel = 0;
  boost = 0;
  sources = new Map();
  cache = new Map();
  constructor() {
    const module = new WebAssembly.Module(Uint8Array.from(atob(wasm), (c) => c.charCodeAt(0)));
    this.core = new WebAssembly.Instance(module, {
      wasi_snapshot_preview1: {
        fd_write: () => 8,
        fd_close: () => 8,
        fd_seek: () => 8,
        random_get: (p, n) => {
          crypto.getRandomValues(new Uint8Array(this.core.memory.buffer, p, n));
          return 0;
        },
      },
    }).exports;
    this.core._initialize();
  }
  get now() {
    return this.ctx?.currentTime ?? 0;
  }
  get mic() {
    return !!this.stream;
  }
  get outputDelay() {
    return this.ctx?.outputLatency || this.ctx?.baseLatency || 0;
  }
  async enable(requireOutput = true) {
    if (!this.ctx) {
      const ctx = (this.ctx = new AudioContext({ latencyHint: 'interactive', sampleRate: 48000 }));
      this.core.init(ctx.sampleRate);
      this.master = ctx.createGain();
      this.master.gain.value = 0.75;
      this.band = ctx.createGain();
      this.band.connect(this.master);
      this.output = ctx.createGain();
      this.master.connect(this.output).connect(ctx.destination);
      ctx.addEventListener('sinkchange', () => {
        if (!this.routing && this.outputId && ctx.sinkId !== this.outputId) this.loseOutput();
      });
    }
    if (requireOutput && (this.routing || this.output.gain.value === 0)) {
      throw Error('Choose a connected output in Audio before playing.');
    }
    if (this.ctx.state !== 'running') await this.ctx.resume();
  }
  loseOutput() {
    if (!this.output || this.output.gain.value === 0) return;
    this.setMonitor(0);
    this.output.gain.value = 0;
    this.onOutputLost?.();
  }
  async route(id) {
    await this.enable(false);
    this.routing = true;
    this.setMonitor(0);
    this.output.gain.value = 0;
    this.outputId = id;
    try {
      await this.ctx.setSinkId(id);
      if (this.ctx.sinkId !== id) throw Error('Unconfirmed audio output');
      this.output.gain.value = 1;
    } finally {
      this.routing = false;
    }
  }
  // Route attached audio, practice tracks, clicks and reference tones through the same sink.
  useRecording(element) {
    if (element === this.media?.mediaElement) return;
    this.media?.disconnect();
    this.media = element ? this.ctx.createMediaElementSource(element) : null;
    this.media?.connect(this.band);
  }
  setMonitor(level) {
    if (!this.monitor) return;
    const gain = this.monitor.gain;
    gain.cancelScheduledValues(this.now);
    if (level > 0 && this.outputId && this.ctx.sinkId === this.outputId && !this.routing && this.output.gain.value)
      gain.setTargetAtTime(clamp(level, 0, 1), this.now, .006);
    else gain.setValueAtTime(0, this.now);
  }
  configureInput() {
    this.capture?.port.postMessage({ channel: this.channel, gain: 10 ** (this.boost / 20) });
  }
  write(samples) {
    new Float32Array(this.core.memory.buffer, this.core.buffer(), samples.length).set(samples);
  }
  rows(n) {
    return new Float32Array(this.core.memory.buffer, this.core.results(), n * 8);
  }
  async connect(onBlock, onEnd) {
    if (!navigator.mediaDevices?.getUserMedia)
      throw Error('Microphone unavailable here. Open Mu in Chrome or on localhost.');
    await this.enable(false);
    const stream = await navigator.mediaDevices.getUserMedia({
      audio: {
        echoCancellation: false,
        noiseSuppression: false,
        autoGainControl: false,
        channelCount: { ideal: 2 },
        ...(this.inputId && { deviceId: { exact: this.inputId } }),
      },
    });
    try {
      const ctx = this.ctx;
      if (!this.moduleLoaded) {
        await ctx.audioWorklet.addModule('data:text/javascript;charset=utf-8,' + encodeURIComponent(worklet));
        this.moduleLoaded = true;
      }
      const track = stream.getAudioTracks()[0];
      const activeId = track.getSettings().deviceId;
      if (this.inputId && activeId && activeId !== this.inputId) throw Error('The selected input is unavailable.');
      this.source = ctx.createMediaStreamSource(stream);
      this.capture = new AudioWorkletNode(ctx, 'mu-capture', {
        channelCountMode: 'max',
        outputChannelCount: [1], // The selected guitar channel should reach both ears.
        channelInterpretation: 'discrete',
      });
      this.configureInput();
      this.capture.port.onmessage = (e) => {
        if (stream === this.stream) onBlock(e.data);
      };
      this.source.connect(this.capture);
      // Monitor the selected channel without detection gain. Stay muted
      // until explicitly enabled for an external input and headphone route.
      this.monitor = ctx.createGain();
      this.monitor.gain.value = 0;
      this.capture.connect(this.monitor).connect(this.output);
      this.stream = stream;
      track.onended = () => { if (stream === this.stream) onEnd(); };
    } catch (e) {
      stream.getTracks().forEach((t) => t.stop());
      throw e;
    }
  }
  disconnect() {
    this.setMonitor(0);
    this.monitor?.disconnect();
    this.monitor = null;
    this.stream?.getTracks().forEach((t) => t.stop());
    this.source?.disconnect();
    this.capture?.disconnect();
    this.capture?.port.close();
    this.stream = this.capture = this.source = null;
  }
  playBuffer(buffer, time, gain, group) {
    const node = this.ctx.createBufferSource();
    node.buffer = buffer;
    const level = this.ctx.createGain();
    level.gain.value = gain;
    node.connect(level).connect(group === 'band' ? this.band : this.master);
    this.sources.set(node, group);
    node.onended = () => this.sources.delete(node);
    node.start(Math.max(time, this.now));
  }
  stop(group) {
    for (const [node, kind] of this.sources)
      if (!group || group === kind) {
        node.stop();
        this.sources.delete(node);
      }
  }
  click(time, downbeat, group = 'click', gain = 0.15) {
    const check = group === 'check';
    const key = check ? 'check' : downbeat ? 'accent' : 'tick';
    if (!this.cache.has(key)) {
      const buf = this.ctx.createBuffer(1, check ? 2048 : Math.floor(.065 * 44100), 44100);
      const x = buf.getChannelData(0);
      if (check) {
        for (let i = 0; i < x.length; i++) x[i] = Math.sin(i * 2 * Math.PI * 1640 / 44100) * Math.exp(-i / 290);
      } else {
        // Same damped wooden beat as mu/metronome.h.
        let peak = 0;
        for (let i = 0; i < x.length; i++) {
          const t = i / 44100, p = 2 * Math.PI * (downbeat ? 880 : 710) * t;
          const envelope = (1 - Math.exp(-t / .00055)) * Math.min(1, (x.length - 1 - i) / (.006 * 44100));
          x[i] = envelope * (Math.sin(p) * Math.exp(-t / .013) + .42 * Math.sin(1.56 * p) * Math.exp(-t / .007) +
            .20 * Math.sin(2.48 * p) * Math.exp(-t / .003));
          peak = Math.max(peak, Math.abs(x[i]));
        }
        for (let i = 0; i < x.length; i++) x[i] /= peak;
      }
      this.cache.set(key, buf);
    }
    if (!downbeat) gain *= .82;
    this.playBuffer(this.cache.get(key), time, gain, group);
  }
  note(midi, duration, voice, time, gain, group = 'guide') {
    const dur = clamp(Math.round(duration * 20) / 20, 0.08, 4);
    const key = [midi, dur, voice].join('-');
    if (!this.cache.has(key)) {
      const ptr = this.core.render(midi, dur, voice);
      const buf = this.ctx.createBuffer(1, this.core.length(), 44100);
      buf.copyToChannel(new Float32Array(this.core.memory.buffer, ptr, buf.length), 0);
      if (this.cache.size >= 96) this.cache.delete(this.cache.keys().next().value);
      this.cache.set(key, buf);
    }
    this.playBuffer(this.cache.get(key), time, gain, group);
  }
}
