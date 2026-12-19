use std::sync::{Arc, Mutex};
use std::thread;

use rodio::buffer::SamplesBuffer;
use rodio::{OutputStream, Sink};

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
