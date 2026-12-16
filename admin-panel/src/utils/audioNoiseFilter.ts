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

export interface AgcPresetConfig {
  targetRms: number;
  maxGain: number;
  noiseCap: number;
}

export function presetAgcConfig(preset: VoiceBoostPreset): AgcPresetConfig {
  switch (preset) {
    case 'max':
      // Up to +29 dB boost for very faint receiver earpiece bleed
      return { targetRms: 0.165, maxGain: 28.0, noiseCap: 0.55 };
    case 'strong':
      // Up to +25 dB two-way auto-leveling (lifts -48..-55 dB receiver to ~-20 dBFS)
      return { targetRms: 0.145, maxGain: 18.0, noiseCap: 0.60 };
    case 'normal':
    default:
      // Gentle +20 dB two-way leveling
      return { targetRms: 0.125, maxGain: 10.0, noiseCap: 0.70 };
  }
}

function buildTelephonyFilterChain(ctx: BaseAudioContext): {
  input: AudioNode;
  output: AudioNode;
} {
  // 12 dB/oct high-pass @ 200 Hz removes handling thumps and low rumble while preserving voices
  const hp = ctx.createBiquadFilter();
  hp.type = 'highpass';
  hp.frequency.value = 200;
  hp.Q.value = 0.707;

  // 24 dB/oct low-pass @ 3600 Hz removes high-frequency static hiss outside telephony band
  const lp1 = ctx.createBiquadFilter();
  lp1.type = 'lowpass';
  lp1.frequency.value = 3600;
  lp1.Q.value = 0.707;

  const lp2 = ctx.createBiquadFilter();
  lp2.type = 'lowpass';
  lp2.frequency.value = 3600;
  lp2.Q.value = 0.707;

  // Trim room mud (~400 Hz) and boost speech intelligibility (~1700 Hz)
  const mudCut = ctx.createBiquadFilter();
  mudCut.type = 'peaking';
  mudCut.frequency.value = 400;
  mudCut.Q.value = 1.0;
  mudCut.gain.value = -2.5;

  const speechClarity = ctx.createBiquadFilter();
  speechClarity.type = 'peaking';
  speechClarity.frequency.value = 1700;
  speechClarity.Q.value = 0.95;
  speechClarity.gain.value = 4.0;

  hp.connect(lp1);
  lp1.connect(lp2);
  lp2.connect(mudCut);
  mudCut.connect(speechClarity);

  return { input: hp, output: speechClarity };
}

/**
 * Attaches real-time Web Audio Two-Way Speech AGC + Telephony Bandpass to an <audio> element.
 * Distinguishes true silence noise floor from quiet remote earpiece bleed (-45..-58 dBFS)
 * and dynamically lifts quiet receiver speech up toward caller loudness while limiting peaks.
 */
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

  // Raw bypass path (both noiseReduction and voiceBoost OFF)
  const rawGain = ctx.createGain();
  source.connect(rawGain);
  rawGain.connect(ctx.destination);

  const { input: filterIn, output: filterOut } = buildTelephonyFilterChain(ctx);

  const filterToPath = ctx.createGain();
  const rawToPath = ctx.createGain();
  const pathSum = ctx.createGain();

  source.connect(filterIn);
  filterOut.connect(filterToPath);
  filterToPath.connect(pathSum);

  source.connect(rawToPath);
  rawToPath.connect(pathSum);

  const analyser = ctx.createAnalyser();
  analyser.fftSize = 1024;
  const timeBuf = new Float32Array(analyser.fftSize);

  const agcGain = ctx.createGain();
  agcGain.gain.value = 1.0;

  // Fast peak safety limiter prevents loud caller onset transients from clipping
  const limiter = ctx.createDynamicsCompressor();
  limiter.threshold.value = -4;
  limiter.knee.value = 4;
  limiter.ratio.value = 20;
  limiter.attack.value = 0.001;
  limiter.release.value = 0.09;

  const processedOut = ctx.createGain();

  pathSum.connect(analyser);
  analyser.connect(agcGain);
  agcGain.connect(limiter);
  limiter.connect(processedOut);
  processedOut.connect(ctx.destination);

  let currentNoiseReduction = initialOpts.noiseReduction;
  let currentVoiceBoost = initialOpts.voiceBoost;
  let currentPreset: VoiceBoostPreset = initialOpts.preset;
  let rafId = 0;
  let disposed = false;
  // Conservative starting noise floor (~ -68 dBFS); adapts quickly downward to true silence
  let noiseFloor = 0.0004;

  const applySettings = (opts: {
    noiseReduction: boolean;
    voiceBoost: boolean;
    preset: VoiceBoostPreset;
  }) => {
    currentNoiseReduction = opts.noiseReduction;
    currentVoiceBoost = opts.voiceBoost;
    currentPreset = opts.preset;

    const now = ctx.currentTime;
    const anyProcessed = opts.noiseReduction || opts.voiceBoost;
    rawGain.gain.setTargetAtTime(anyProcessed ? 0 : 1, now, 0.02);
    processedOut.gain.setTargetAtTime(anyProcessed ? 1 : 0, now, 0.02);

    filterToPath.gain.setTargetAtTime(opts.noiseReduction ? 1 : 0, now, 0.02);
    rawToPath.gain.setTargetAtTime(opts.noiseReduction ? 0 : 1, now, 0.02);

    if (!opts.voiceBoost && !opts.noiseReduction) {
      agcGain.gain.setTargetAtTime(1.0, now, 0.02);
    }
  };

  const tickAgc = () => {
    if (disposed) return;
    if (!element.paused && (currentNoiseReduction || currentVoiceBoost)) {
      analyser.getFloatTimeDomainData(timeBuf);
      let sumSq = 0;
      for (let i = 0; i < timeBuf.length; i++) {
        const s = timeBuf[i];
        sumSq += s * s;
      }
      const rms = Math.sqrt(sumSq / timeBuf.length);

      // Track true silence floor conservatively so -50 dB receiver voice is never treated as noise
      if (rms > 0.00003) {
        if (rms < noiseFloor) {
          noiseFloor = noiseFloor * 0.85 + rms * 0.15;
        } else if (rms < noiseFloor * 1.25) {
          noiseFloor = noiseFloor * 0.996 + rms * 0.004;
        }
      }
      const clampedFloor = Math.min(Math.max(noiseFloor, 0.00018), 0.0025);
      const speechThresh = clampedFloor * 1.45;
      const cfg = presetAgcConfig(currentPreset);

      let targetGain = 1.0;
      if (currentVoiceBoost) {
        if (rms <= clampedFloor * 1.15) {
          // Pure room silence: cap gently so static hiss never pumps up
          targetGain = currentNoiseReduction ? cfg.noiseCap : 0.85;
        } else if (rms < speechThresh) {
          const t = (rms - clampedFloor * 1.15) / Math.max(1e-6, speechThresh - clampedFloor * 1.15);
          const speechGain = Math.min(cfg.maxGain, cfg.targetRms / Math.max(rms, 1e-5));
          const base = currentNoiseReduction ? cfg.noiseCap : 0.85;
          targetGain = base + t * (speechGain - base);
        } else {
          targetGain = Math.max(0.3, Math.min(cfg.maxGain, cfg.targetRms / Math.max(rms, 1e-5)));
        }
      } else if (currentNoiseReduction) {
        // Noise reduction only: leave speech untouched, attenuate only true silence
        targetGain = rms >= speechThresh ? 1.0 : Math.max(0.45, rms / Math.max(speechThresh, 1e-5));
      }

      const currentG = agcGain.gain.value;
      const timeConst = targetGain < currentG ? 0.015 : 0.085;
      agcGain.gain.setTargetAtTime(targetGain, ctx.currentTime, timeConst);
    }
    rafId = window.requestAnimationFrame(tickAgc);
  };

  applySettings(initialOpts);
  rafId = window.requestAnimationFrame(tickAgc);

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

/**
 * Offline Two-Way Speech AGC + soft-knee limiter on mono PCM Float32 samples.
 * Used by Clean WAV export so quiet remote earpiece bleed (-45..-58 dBFS) matches
 * caller loudness without boosting flat silence or clipping loud caller peaks.
 */
export function applyTwoWaySpeechAgc(
  samples: Float32Array,
  sampleRate: number,
  opts: { noiseReduction: boolean; voiceBoost: boolean; preset: VoiceBoostPreset }
): Float32Array {
  const out = new Float32Array(samples.length);
  if (!opts.noiseReduction && !opts.voiceBoost) {
    out.set(samples);
    return out;
  }

  const hop = Math.max(1, Math.round(sampleRate * 0.02)); // 20 ms frames
  const frameRms: number[] = [];
  for (let start = 0; start < samples.length; start += hop) {
    const end = Math.min(samples.length, start + hop);
    let sq = 0;
    for (let i = start; i < end; i++) {
      const s = samples[i];
      sq += s * s;
    }
    frameRms.push(Math.sqrt(sq / Math.max(1, end - start)));
  }

  if (frameRms.length === 0) {
    return out;
  }

  // Use 8th percentile (p08) so quiet remote speech spanning 20-40% of call is never mistaken for noise
  const sorted = [...frameRms].sort((a, b) => a - b);
  const p08 = sorted[Math.floor(sorted.length * 0.08)] ?? 0.0004;
  const noiseFloor = Math.min(Math.max(p08, 0.00018), 0.0025);
  const speechThresh = noiseFloor * 1.45;
  const cfg = presetAgcConfig(opts.preset);

  const desired = new Float32Array(frameRms.length);
  for (let f = 0; f < frameRms.length; f++) {
    const r = frameRms[f];
    if (opts.voiceBoost) {
      if (r <= noiseFloor * 1.15) {
        desired[f] = opts.noiseReduction ? cfg.noiseCap : 0.85;
      } else if (r < speechThresh) {
        const t = (r - noiseFloor * 1.15) / Math.max(1e-6, speechThresh - noiseFloor * 1.15);
        const speechGain = Math.min(cfg.maxGain, cfg.targetRms / Math.max(r, 1e-5));
        const base = opts.noiseReduction ? cfg.noiseCap : 0.85;
        desired[f] = base + t * (speechGain - base);
      } else {
        desired[f] = Math.max(0.25, Math.min(cfg.maxGain, cfg.targetRms / Math.max(r, 1e-5)));
      }
    } else {
      // noiseReduction only (voiceBoost OFF)
      desired[f] = r >= speechThresh ? 1.0 : Math.max(0.45, 0.45 + 0.55 * (r / Math.max(speechThresh, 1e-5)));
    }
  }

  // Lookahead + asymmetric attack/release smoothing
  const smoothed = new Float32Array(desired.length);
  let curGain = 1.0;
  for (let f = 0; f < desired.length; f++) {
    const tg = desired[f];
    const nextTg = f + 1 < desired.length ? desired[f + 1] : tg;
    const effTg = nextTg < tg ? Math.min(tg, nextTg) : tg;
    if (effTg < curGain) {
      // Fast attack when loud caller arrives to avoid clipping
      curGain = curGain * 0.35 + effTg * 0.65;
    } else {
      // Smooth upward recovery (~100 ms) so quiet receiver comes up cleanly
      curGain = curGain * 0.78 + effTg * 0.22;
    }
    smoothed[f] = curGain;
  }

  let prevGain = smoothed[0];
  for (let f = 0; f < smoothed.length; f++) {
    const targetG = smoothed[f];
    const start = f * hop;
    const end = Math.min(samples.length, start + hop);
    const len = Math.max(1, end - start);
    for (let i = start; i < end; i++) {
      const alpha = (i - start) / len;
      const g = prevGain + (targetG - prevGain) * alpha;
      let v = samples[i] * g;
      // Soft-knee saturation limiter above 0.78 (-2.1 dBFS)
      const av = Math.abs(v);
      if (av > 0.78) {
        const limited = 0.78 + 0.20 * Math.tanh((av - 0.78) / 0.22);
        v = v > 0 ? limited : -limited;
      }
      out[i] = Math.max(-0.98, Math.min(0.98, v));
    }
    prevGain = targetG;
  }

  return out;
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
      const stride = data.length > 2_000_000 ? 2 : 1;
      for (let i = 0; i < data.length; i += stride) {
        const abs = Math.abs(data[i]);
        if (abs > peak) peak = abs;
        if (peak >= 0.00025) {
          return { isSilent: false, peak };
        }
      }
    }
    return { isSilent: peak < 0.00008, peak };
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

  const sampleRate = decoded.sampleRate;
  const monoCtx = new OfflineAudioContext(1, decoded.length, sampleRate);
  const mono = monoCtx.createBuffer(1, decoded.length, sampleRate);
  const outCh = mono.getChannelData(0);
  const chCount = decoded.numberOfChannels;
  for (let c = 0; c < chCount; c++) {
    const chData = decoded.getChannelData(c);
    for (let i = 0; i < decoded.length; i++) {
      outCh[i] += chData[i] / chCount;
    }
  }

  let pcm = outCh;
  if (opts.noiseReduction) {
    const bandOffline = new OfflineAudioContext(1, decoded.length, sampleRate);
    const bandSrc = bandOffline.createBufferSource();
    bandSrc.buffer = mono;
    const { input, output } = buildTelephonyFilterChain(bandOffline);
    bandSrc.connect(input);
    output.connect(bandOffline.destination);
    bandSrc.start();
    const filtered = await bandOffline.startRendering();
    pcm = filtered.getChannelData(0);
  }

  const leveled = applyTwoWaySpeechAgc(pcm, sampleRate, opts);
  return encodeMonoWav(leveled, sampleRate);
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
