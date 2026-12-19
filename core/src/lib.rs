pub mod audio;
pub mod huawei;

#[cfg(feature = "android")]
pub mod jni_bridge;

pub trait SppTransport {
    fn write_all(&mut self, data: &[u8]) -> Result<(), String>;
    fn read(&mut self, buf: &mut [u8]) -> Result<usize, String>;
}
