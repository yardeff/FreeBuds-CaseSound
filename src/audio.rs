use std::f32::consts::PI;
use std::fs::File;
use std::path::Path;
use std::sync::{Arc, Mutex};
use std::thread;

use rodio::buffer::SamplesBuffer;
use rodio::{OutputStream, Sink};
use symphonia::core::audio::SampleBuffer;
use symphonia::core::codecs::DecoderOptions;
use symphonia::core::errors::Error as SymphoniaError;
use symphonia::core::formats::FormatOptions;
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;

pub const TARGET_SAMPLE_RATE: u32 = 16_000;
pub const MAX_CLIP_SECS: f32 = 6.0;

#[derive(Clone)]
pub struct LoadedAudio {
    pub sample_rate: u32,
    pub mono_samples: Vec<f32>,
}

impl LoadedAudio {
    pub fn duration_secs(&self) -> f32 {
        if self.sample_rate == 0 {
            0.0
        } else {
            self.mono_samples.len() as f32 / self.sample_rate as f32
        }
    }
}

pub fn decode_file(path: &Path) -> Result<LoadedAudio, String> {
    let file = File::open(path).map_err(|e| format!("Failed to open file: {e}"))?;
    let mss = MediaSourceStream::new(Box::new(file), Default::default());

    let mut hint = Hint::new();
    if let Some(ext) = path.extension().and_then(|e| e.to_str()) {
        hint.with_extension(ext);
    }

    let probed = symphonia::default::get_probe()
        .format(&hint, mss, &FormatOptions::default(), &MetadataOptions::default())
        .map_err(|e| format!("Unsupported or invalid audio format: {e}"))?;

    let mut format = probed.format;
    let track = format
        .default_track()
        .ok_or_else(|| "No audio track found in file".to_string())?;
    let track_id = track.id;
    let sample_rate = track
        .codec_params
        .sample_rate
        .ok_or_else(|| "Unknown sample rate in audio track".to_string())?;
    let channels = track.codec_params.channels.map(|c| c.count()).unwrap_or(1).max(1);

    let mut decoder = symphonia::default::get_codecs()
        .make(&track.codec_params, &DecoderOptions::default())
        .map_err(|e| format!("Failed to create audio decoder: {e}"))?;

    let mut mono_samples = Vec::new();
    let mut sample_buf: Option<SampleBuffer<f32>> = None;

    loop {
        let packet = match format.next_packet() {
            Ok(p) => p,
            Err(SymphoniaError::IoError(err))
                if err.kind() == std::io::ErrorKind::UnexpectedEof =>
            {
                break;
            }
            Err(SymphoniaError::ResetRequired) => continue,
            Err(e) => return Err(format!("Error reading audio packet: {e}")),
        };

        if packet.track_id() != track_id {
            continue;
        }

        match decoder.decode(&packet) {
            Ok(decoded) => {
                let spec = *decoded.spec();
                let ch = spec.channels.count().max(channels);
                let buf = sample_buf.get_or_insert_with(|| {
                    SampleBuffer::<f32>::new(decoded.capacity() as u64, spec)
                });
                if buf.capacity() < decoded.frames() * ch {
                    *buf = SampleBuffer::<f32>::new(decoded.capacity() as u64, spec);
                }
                buf.copy_interleaved_ref(decoded);
                let data = buf.samples();
                for frame in data.chunks_exact(ch) {
                    let sum: f32 = frame.iter().copied().sum();
                    mono_samples.push(sum / ch as f32);
                }
            }
            Err(SymphoniaError::DecodeError(_)) => continue,
            Err(e) => return Err(format!("Decode error: {e}")),
        }
    }

    if mono_samples.is_empty() {
        return Err("Decoded audio is empty".to_string());
    }

    Ok(LoadedAudio {
        sample_rate,
        mono_samples,
    })
}

struct Biquad {
    b0: f32,
    b1: f32,
    b2: f32,
    a1: f32,
    a2: f32,
    z1: f32,
    z2: f32,
}

impl Biquad {
    fn highpass(sample_rate: f32, freq: f32, q: f32) -> Self {
        let w0 = 2.0 * PI * freq / sample_rate;
        let cos_w0 = w0.cos();
        let alpha = w0.sin() / (2.0 * q);
        let a0 = 1.0 + alpha;
        Self {
            b0: ((1.0 + cos_w0) * 0.5) / a0,
            b1: (-(1.0 + cos_w0)) / a0,
            b2: ((1.0 + cos_w0) * 0.5) / a0,
            a1: (-2.0 * cos_w0) / a0,
            a2: (1.0 - alpha) / a0,
            z1: 0.0,
            z2: 0.0,
        }
    }

    fn peaking(sample_rate: f32, freq: f32, q: f32, gain_db: f32) -> Self {
        let a = 10.0_f32.powf(gain_db / 40.0);
        let w0 = 2.0 * PI * freq / sample_rate;
        let cos_w0 = w0.cos();
        let alpha = w0.sin() / (2.0 * q);
        let a0 = 1.0 + alpha / a;
        Self {
            b0: (1.0 + alpha * a) / a0,
            b1: (-2.0 * cos_w0) / a0,
            b2: (1.0 - alpha * a) / a0,
            a1: (-2.0 * cos_w0) / a0,
            a2: (1.0 - alpha / a) / a0,
            z1: 0.0,
            z2: 0.0,
        }
    }

    #[inline]
    fn process(&mut self, x: f32) -> f32 {
        let y = self.b0 * x + self.z1;
        self.z1 = self.b1 * x - self.a1 * y + self.z2;
        self.z2 = self.b2 * x - self.a2 * y;
        y
    }
}

fn resample_linear(input: &[f32], src_rate: u32, dst_rate: u32) -> Vec<f32> {
    if src_rate == dst_rate || input.is_empty() {
        return input.to_vec();
    }
    let out_len = ((input.len() as f64) * (dst_rate as f64) / (src_rate as f64)).round() as usize;
    let out_len = out_len.max(1);
    let ratio = src_rate as f64 / dst_rate as f64;
    let mut out = Vec::with_capacity(out_len);
    for i in 0..out_len {
        let pos = i as f64 * ratio;
        let idx = pos.floor() as usize;
        let frac = (pos - idx as f64) as f32;
        let s0 = input[idx.min(input.len() - 1)];
        let s1 = input[(idx + 1).min(input.len() - 1)];
        out.push(s0 + (s1 - s0) * frac);
    }
    out
}

pub fn process_clip(
    audio: &LoadedAudio,
    start_sec: f32,
    duration_sec: f32,
    optimize_for_case: bool,
    extra_gain_db: f32,
) -> (Vec<i16>, Vec<u8>) {
    let total = audio.mono_samples.len();
    let start_idx = ((start_sec.max(0.0) * audio.sample_rate as f32) as usize).min(total);
    let clip_secs = duration_sec.clamp(0.1, MAX_CLIP_SECS);
    let count = (clip_secs * audio.sample_rate as f32) as usize;
    let end_idx = (start_idx + count).min(total);

    let slice = &audio.mono_samples[start_idx..end_idx];
    let mut resampled = resample_linear(slice, audio.sample_rate, TARGET_SAMPLE_RATE);

    if optimize_for_case {
        let mut hp = Biquad::highpass(TARGET_SAMPLE_RATE as f32, 280.0, 0.707);
        let mut eq = Biquad::peaking(TARGET_SAMPLE_RATE as f32, 2200.0, 1.2, 4.0);
        for s in &mut resampled {
            *s = eq.process(hp.process(*s));
        }

        // Compressor + limiter tuned for tiny case speaker
        let threshold = 10.0_f32.powf(-14.0 / 20.0);
        let ratio = 3.0_f32;
        let attack = (-1.0 / (0.005 * TARGET_SAMPLE_RATE as f32)).exp();
        let release = (-1.0 / (0.050 * TARGET_SAMPLE_RATE as f32)).exp();
        let makeup = 10.0_f32.powf((4.0 + extra_gain_db) / 20.0);

        let mut env = 0.0_f32;
        for s in &mut resampled {
            let abs = s.abs();
            env = if abs > env {
                attack * env + (1.0 - attack) * abs
            } else {
                release * env + (1.0 - release) * abs
            };
            let gain = if env > threshold {
                let over = env / threshold;
                over.powf(1.0 / ratio - 1.0)
            } else {
                1.0
            };
            let out = (*s * gain * makeup).clamp(-0.95, 0.95);
            *s = out;
        }
    } else if extra_gain_db.abs() > 0.01 {
        let g = 10.0_f32.powf(extra_gain_db / 20.0);
        for s in &mut resampled {
            *s = (*s * g).clamp(-0.98, 0.98);
        }
    }

    // Max 6.0 sec = 96_000 samples = 192_000 bytes
    let max_samples = (TARGET_SAMPLE_RATE as f32 * MAX_CLIP_SECS) as usize;
    if resampled.len() > max_samples {
        resampled.truncate(max_samples);
    }

    let mut pcm_i16 = Vec::with_capacity(resampled.len());
    let mut pcm_bytes = Vec::with_capacity(resampled.len() * 2);
    for &s in &resampled {
        let v = (s * 32767.0).round().clamp(-32768.0, 32767.0) as i16;
        pcm_i16.push(v);
        pcm_bytes.extend_from_slice(&v.to_le_bytes());
    }

    (pcm_i16, pcm_bytes)
}

#[derive(Clone, Default)]
pub struct AudioPreview {
    active_sink: Arc<Mutex<Option<Arc<Sink>>>>,
}

impl AudioPreview {
    pub fn play(&self, samples: Vec<i16>, sample_rate: u32) {
        self.stop();
        let active_sink = Arc::clone(&self.active_sink);
        thread::spawn(move || {
            let Ok((_stream, handle)) = OutputStream::try_default() else {
                return;
            };
            let Ok(sink) = Sink::try_new(&handle) else {
                return;
            };
            let sink = Arc::new(sink);
            {
                let mut guard = active_sink.lock().unwrap();
                *guard = Some(Arc::clone(&sink));
            }
            let buf = SamplesBuffer::new(1, sample_rate, samples);
            sink.append(buf);
            sink.sleep_until_end();
        });
    }

    pub fn stop(&self) {
        if let Some(sink) = self.active_sink.lock().unwrap().take() {
            sink.stop();
        }
    }
}
