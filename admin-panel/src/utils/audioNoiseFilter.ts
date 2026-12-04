export type VoiceBoostPreset = 'normal' | 'strong' | 'max';

export interface CallAudioProcessor {
  updateSettings: (opts: {
    noiseReduction: boolean;
    voiceBoost: boolean;
    preset: VoiceBoostPreset;
  }) => void;
  resumeIfNeeded: () => void;
  dispose: () => void;
}

function buildTelephonyFilterChain(ctx: BaseAudioContext): {
  input: AudioNode;
  output: AudioNode;
  analyser?: AnalyserNode;
} {
  // 24 dB/oct high-pass @ 240 Hz removes mic rumble, breath thumps, and fan/AC hum
  const hp1 = ctx.createBiquadFilter();
  hp1.type = 'highpass';
  hp1.frequency.value = 240;
  hp1.Q.value = 0.707;

  const hp2 = ctx.createBiquadFilter();
  hp2.type = 'highpass';
  hp2.frequency.value = 240;
  hp2.Q.value = 0.707;

  // 24 dB/oct low-pass @ 3600 Hz removes mic static hiss and high-frequency room chatter
  const lp1 = ctx.createBiquadFilter();
  lp1.type = 'lowpass';
  lp1.frequency.value = 3600;
  lp1.Q.value = 0.707;

  const lp2 = ctx.createBiquadFilter();
  lp2.type = 'lowpass';
  lp2.frequency.value = 3600;
  lp2.Q.value = 0.707;

  // Reduce boomy room mud (~420 Hz) and enhance speech intelligibility (~1800 Hz)
  const mudCut = ctx.createBiquadFilter();
  mudCut.type = 'peaking';
  mudCut.frequency.value = 420;
  mudCut.Q.value = 1.0;
  mudCut.gain.value = -3.0;

  const speechClarity = ctx.createBiquadFilter();
  speechClarity.type = 'peaking';
  speechClarity.frequency.value = 1800;
  speechClarity.Q.value = 1.0;
  speechClarity.gain.value = 4.0;

  hp1.connect(hp2);
  hp2.connect(lp1);
  lp1.connect(lp2);
  lp2.connect(mudCut);
  mudCut.connect(speechClarity);

  return { input: hp1, output: speechClarity };
}

function presetParams(preset: VoiceBoostPreset): {
  threshold: number;
  ratio: number;
  makeup: number;
} {
  switch (preset) {
    case 'max':
      return { threshold: -38, ratio: 8.5, makeup: 3.1 };
    case 'strong':
      return { threshold: -34, ratio: 6.5, makeup: 2.2 };
    case 'normal':
    default:
      return { threshold: -28, ratio: 4.2, makeup: 1.5 };
  }
}

export function attachCallAudioProcessor(
  element: HTMLAudioElement,
  initialOpts: { noiseReduction: boolean; voiceBoost: boolean; preset: VoiceBoostPreset }
): CallAudioProcessor | null {
  const AudioCtx =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
  if (!AudioCtx) return null;

  const ctx = new AudioCtx();
  const source = ctx.createMediaElementSource(element);

  // Raw bypass path
  const rawGain = ctx.createGain();
  source.connect(rawGain);
  rawGain.connect(ctx.destination);

  // Processed path: Bandpass -> Adaptive Gate -> Dynamic Leveler -> Peak Limiter -> processedGain
  const { input: filterIn, output: filterOut } = buildTelephonyFilterChain(ctx);

  const analyser = ctx.createAnalyser();
  analyser.fftSize = 1024;
  const timeBuf = new Float32Array(analyser.fftSize);

  const gateGain = ctx.createGain();
  gateGain.gain.value = 1.0;

  const compressor = ctx.createDynamicsCompressor();
  compressor.knee.value = 18;
  compressor.attack.value = 0.005;
  compressor.release.value = 0.18;

  const makeupGain = ctx.createGain();

  const limiter = ctx.createDynamicsCompressor();
  limiter.threshold.value = -2;
  limiter.knee.value = 0;
  limiter.ratio.value = 20;
  limiter.attack.value = 0.001;
  limiter.release.value = 0.08;

  const processedGain = ctx.createGain();

  // Bypass of filter/gate if user turns Noise Reduction OFF but keeps Voice Boost ON
  const directToCompGain = ctx.createGain();
  const cleanToCompGain = ctx.createGain();

  source.connect(filterIn);
  filterOut.connect(analyser);
  analyser.connect(gateGain);
  gateGain.connect(cleanToCompGain);

  source.connect(directToCompGain);

  cleanToCompGain.connect(compressor);
  directToCompGain.connect(compressor);

  compressor.connect(makeupGain);
  makeupGain.connect(limiter);
  limiter.connect(processedGain);
  processedGain.connect(ctx.destination);

  // Bypass of compressor if user turns Voice Boost OFF but keeps Noise Reduction ON
  const cleanOnlyGain = ctx.createGain();
  gateGain.connect(cleanOnlyGain);
  cleanOnlyGain.connect(ctx.destination);

  let currentNoiseReduction = initialOpts.noiseReduction;
  let rafId = 0;
  let disposed = false;
  let noiseFloor = 0.006;

  const applySettings = (opts: {
    noiseReduction: boolean;
    voiceBoost: boolean;
    preset: VoiceBoostPreset;
  }) => {
    currentNoiseReduction = opts.noiseReduction;

    const now = ctx.currentTime;
    const p = presetParams(opts.preset);
    compressor.threshold.setTargetAtTime(p.threshold, now, 0.02);
    compressor.ratio.setTargetAtTime(p.ratio, now, 0.02);
    makeupGain.gain.setTargetAtTime(p.makeup, now, 0.02);

    const anyProcessed = opts.noiseReduction || opts.voiceBoost;
    rawGain.gain.setTargetAtTime(anyProcessed ? 0 : 1, now, 0.02);

    // Route selection
    cleanToCompGain.gain.setTargetAtTime(opts.noiseReduction && opts.voiceBoost ? 1 : 0, now, 0.02);
    directToCompGain.gain.setTargetAtTime(!opts.noiseReduction && opts.voiceBoost ? 1 : 0, now, 0.02);
    processedGain.gain.setTargetAtTime(opts.voiceBoost ? 1 : 0, now, 0.02);
    cleanOnlyGain.gain.setTargetAtTime(opts.noiseReduction && !opts.voiceBoost ? 1 : 0, now, 0.02);

    if (!opts.noiseReduction) {
      gateGain.gain.setTargetAtTime(1.0, now, 0.02);
    }
  };

  const tickNoiseGate = () => {
    if (disposed) return;
    if (currentNoiseReduction && !element.paused) {
      analyser.getFloatTimeDomainData(timeBuf);
      let sumSq = 0;
      for (let i = 0; i < timeBuf.length; i++) {
        const s = timeBuf[i];
        sumSq += s * s;
      }
      const rms = Math.sqrt(sumSq / timeBuf.length);

      // Slowly adapt noise floor downward or modestly upward during quiet intervals
      if (rms < noiseFloor) {
        noiseFloor = noiseFloor * 0.92 + rms * 0.08;
      } else if (rms < noiseFloor * 1.8) {
        noiseFloor = noiseFloor * 0.992 + rms * 0.008;
      }
      const clampedFloor = Math.min(Math.max(noiseFloor, 0.0025), 0.022);
      const speechThreshold = clampedFloor * 1.9;

      // Soft downward expander: attenuate background room noise & pauses without harsh dropouts
      const targetGate =
        rms >= speechThreshold
          ? 1.0
          : Math.max(0.16, 0.16 + 0.84 * Math.pow(rms / Math.max(speechThreshold, 1e-5), 2));
      const timeConst = targetGate > gateGain.gain.value ? 0.012 : 0.075;
      gateGain.gain.setTargetAtTime(targetGate, ctx.currentTime, timeConst);
    } else if (!currentNoiseReduction) {
      gateGain.gain.setTargetAtTime(1.0, ctx.currentTime, 0.02);
    }
    rafId = window.requestAnimationFrame(tickNoiseGate);
  };

  applySettings(initialOpts);
  rafId = window.requestAnimationFrame(tickNoiseGate);

  if (ctx.state === 'suspended') {
    void ctx.resume().catch(() => {});
  }

  return {
    updateSettings: applySettings,
    resumeIfNeeded: () => {
      if (ctx.state === 'suspended') {
        void ctx.resume().catch(() => {});
      }
    },
    dispose: () => {
      disposed = true;
      if (rafId) {
        window.cancelAnimationFrame(rafId);
      }
      void ctx.close().catch(() => {});
    },
  };
}

export async function detectSilentAudioTrack(
  audioBlobUrl: string
): Promise<{ isSilent: boolean; peak: number }> {
  const res = await fetch(audioBlobUrl);
  const arr = await res.arrayBuffer();
  const AudioCtx =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
  if (!AudioCtx) return { isSilent: false, peak: 1 };

  const decodeCtx = new AudioCtx();
  try {
    const decoded = await decodeCtx.decodeAudioData(arr.slice(0));
    let peak = 0;
    for (let c = 0; c < decoded.numberOfChannels; c++) {
      const data = decoded.getChannelData(c);
      // Sample every 4th frame for speed across multi-minute recordings
      for (let i = 0; i < data.length; i += 4) {
        const abs = Math.abs(data[i]);
        if (abs > peak) peak = abs;
        if (peak >= 0.001) {
          return { isSilent: false, peak };
        }
      }
    }
    return { isSilent: peak < 0.0002, peak };
  } finally {
    await decodeCtx.close().catch(() => {});
  }
}

export async function renderCleanedWavBlob(
  audioBlobUrl: string,
  opts: { noiseReduction: boolean; voiceBoost: boolean; preset: VoiceBoostPreset }
): Promise<Blob> {
  const res = await fetch(audioBlobUrl);
  const arr = await res.arrayBuffer();
  const AudioCtx =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
  if (!AudioCtx) {
    throw new Error('Web Audio API unavailable in this browser');
  }

  const decodeCtx = new AudioCtx();
  let decoded: AudioBuffer;
  try {
    decoded = await decodeCtx.decodeAudioData(arr.slice(0));
  } finally {
    await decodeCtx.close().catch(() => {});
  }

  // Offline envelope noise reduction on PCM samples if enabled
  const sampleRate = decoded.sampleRate;
  const offline = new OfflineAudioContext(1, decoded.length, sampleRate);
  const src = offline.createBufferSource();

  // Downmix to mono into clean buffer
  const mono = offline.createBuffer(1, decoded.length, sampleRate);
  const outCh = mono.getChannelData(0);
  const chCount = decoded.numberOfChannels;
  for (let c = 0; c < chCount; c++) {
    const chData = decoded.getChannelData(c);
    for (let i = 0; i < decoded.length; i++) {
      outCh[i] += chData[i] / chCount;
    }
  }

  // Stage 1: Offline render through bandpass first so noise gate measures speech-band energy cleanly
  let workingBuffer = mono;
  if (opts.noiseReduction) {
    const bandOffline = new OfflineAudioContext(1, decoded.length, sampleRate);
    const bandSrc = bandOffline.createBufferSource();
    bandSrc.buffer = mono;
    const { input, output } = buildTelephonyFilterChain(bandOffline);
    bandSrc.connect(input);
    output.connect(bandOffline.destination);
    bandSrc.start();
    const filtered = await bandOffline.startRendering();

    // Frame-level RMS expander (20ms frames with smooth envelope)
    const samples = filtered.getChannelData(0);
    const hop = Math.max(1, Math.round(sampleRate * 0.02));
    const frameRms: number[] = [];
    for (let start = 0; start < samples.length; start += hop) {
      const end = Math.min(samples.length, start + hop);
      let sq = 0;
      for (let i = start; i < end; i++) {
        sq += samples[i] * samples[i];
      }
      frameRms.push(Math.sqrt(sq / Math.max(1, end - start)));
    }
    const sorted = [...frameRms].sort((a, b) => a - b);
    const p20 = sorted[Math.floor(sorted.length * 0.2)] ?? 0.005;
    const floor = Math.min(Math.max(p20, 0.0025), 0.022);
    const thresh = floor * 1.9;

    let envGain = 1.0;
    for (let f = 0; f < frameRms.length; f++) {
      const r = frameRms[f];
      const target =
        r >= thresh ? 1.0 : Math.max(0.16, 0.16 + 0.84 * Math.pow(r / Math.max(thresh, 1e-5), 2));
      const start = f * hop;
      const end = Math.min(samples.length, start + hop);
      const step = (target - envGain) / Math.max(1, end - start);
      for (let i = start; i < end; i++) {
        envGain += step;
        samples[i] *= envGain;
      }
    }
    workingBuffer = filtered;
  }

  src.buffer = workingBuffer;
  if (opts.voiceBoost) {
    const p = presetParams(opts.preset);
    const comp = offline.createDynamicsCompressor();
    comp.threshold.value = p.threshold;
    comp.knee.value = 18;
    comp.ratio.value = p.ratio;
    comp.attack.value = 0.005;
    comp.release.value = 0.18;

    const makeup = offline.createGain();
    makeup.gain.value = p.makeup;

    const limiter = offline.createDynamicsCompressor();
    limiter.threshold.value = -2;
    limiter.knee.value = 0;
    limiter.ratio.value = 20;
    limiter.attack.value = 0.001;
    limiter.release.value = 0.08;

    src.connect(comp);
    comp.connect(makeup);
    makeup.connect(limiter);
    limiter.connect(offline.destination);
  } else {
    src.connect(offline.destination);
  }
  src.start();
  const rendered = await offline.startRendering();
  return encodeMonoWav(rendered.getChannelData(0), rendered.sampleRate);
}

function encodeMonoWav(samples: Float32Array, sampleRate: number): Blob {
  const buffer = new ArrayBuffer(44 + samples.length * 2);
  const view = new DataView(buffer);
  const writeStr = (offset: number, s: string) => {
    for (let i = 0; i < s.length; i++) {
      view.setUint8(offset + i, s.charCodeAt(i));
    }
  };
  writeStr(0, 'RIFF');
  view.setUint32(4, 36 + samples.length * 2, true);
  writeStr(8, 'WAVE');
  writeStr(12, 'fmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true); // PCM
  view.setUint16(22, 1, true); // Mono
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  writeStr(36, 'data');
  view.setUint32(40, samples.length * 2, true);

  let offset = 44;
  for (let i = 0; i < samples.length; i++) {
    const clamped = Math.max(-1, Math.min(1, samples[i]));
    view.setInt16(offset, clamped < 0 ? clamped * 0x8000 : clamped * 0x7fff, true);
    offset += 2;
  }
  return new Blob([buffer], { type: 'audio/wav' });
}
