use std::time::Duration;

#[derive(Clone, Debug)]
pub struct BtDevice {
    pub name: String,
    pub mac: String,
    pub connected: bool,
}

pub fn parse_mac(mac: &str) -> Result<[u8; 6], String> {
    let parts: Vec<&str> = mac.trim().split(':').collect();
    if parts.len() != 6 {
        return Err(format!("Invalid MAC address: {mac}"));
    }
    let mut bytes = [0u8; 6];
    for (i, p) in parts.iter().enumerate() {
        bytes[i] = u8::from_str_radix(p, 16)
            .map_err(|_| format!("Invalid hex byte '{p}' in MAC {mac}"))?;
    }
    Ok(bytes)
}

#[cfg(windows)]
mod imp {
    use super::*;
    use std::mem::{size_of, zeroed};
    use windows_sys::Win32::Devices::Bluetooth::{
        BTHPROTO_RFCOMM, BluetoothFindDeviceClose, BluetoothFindFirstDevice,
        BluetoothFindNextDevice, BLUETOOTH_DEVICE_INFO, BLUETOOTH_DEVICE_SEARCH_PARAMS,
        SOCKADDR_BTH,
    };
    use windows_sys::Win32::Networking::WinSock::{
        INVALID_SOCKET, SOCKET, SOCKET_ERROR, SOCK_STREAM, SO_RCVTIMEO, SO_SNDTIMEO,
        SOL_SOCKET, WSADATA, WSAStartup, closesocket, connect, recv, send, setsockopt, socket,
    };

    const AF_BTH: u16 = 32;

    pub struct SppStream {
        sock: SOCKET,
    }

    impl SppStream {
        pub fn connect(mac: &str, channel: u32, timeout: Duration) -> Result<Self, String> {
            let mac_bytes = parse_mac(mac)?;
            // Windows SOCKADDR_BTH expects 48-bit address in little-endian u64
            let mut bt_addr: u64 = 0;
            for &b in &mac_bytes {
                bt_addr = (bt_addr << 8) | (b as u64);
            }

            unsafe {
                let mut wsa: WSADATA = zeroed();
                let res = WSAStartup(0x0202, &mut wsa);
                if res != 0 {
                    return Err(format!("WSAStartup failed: {res}"));
                }

                let sock = socket(AF_BTH as i32, SOCK_STREAM, BTHPROTO_RFCOMM as i32);
                if sock == INVALID_SOCKET {
                    return Err("Failed to create Bluetooth RFCOMM socket".to_string());
                }

                let ms = timeout.as_millis() as i32;
                setsockopt(
                    sock,
                    SOL_SOCKET,
                    SO_RCVTIMEO,
                    (&ms as *const i32).cast(),
                    size_of::<i32>() as i32,
                );
                setsockopt(
                    sock,
                    SOL_SOCKET,
                    SO_SNDTIMEO,
                    (&ms as *const i32).cast(),
                    size_of::<i32>() as i32,
                );

                let mut addr: SOCKADDR_BTH = zeroed();
                addr.addressFamily = AF_BTH;
                addr.btAddr = bt_addr;
                addr.port = channel;

                let rc = connect(
                    sock,
                    (&addr as *const SOCKADDR_BTH).cast(),
                    size_of::<SOCKADDR_BTH>() as i32,
                );
                if rc == SOCKET_ERROR {
                    closesocket(sock);
                    return Err(format!(
                        "Failed to connect to {mac} (ch {channel}). Is the case open & connected?"
                    ));
                }

                Ok(Self { sock })
            }
        }

        pub fn write_all(&mut self, data: &[u8]) -> Result<(), String> {
            let mut sent = 0;
            while sent < data.len() {
                let n = unsafe {
                    send(
                        self.sock,
                        data[sent..].as_ptr().cast(),
                        (data.len() - sent) as i32,
                        0,
                    )
                };
                if n <= 0 {
                    return Err("Bluetooth send failed or timed out".to_string());
                }
                sent += n as usize;
            }
            Ok(())
        }

        pub fn read(&mut self, buf: &mut [u8]) -> Result<usize, String> {
            let n = unsafe { recv(self.sock, buf.as_mut_ptr().cast(), buf.len() as i32, 0) };
            if n < 0 {
                return Err("Bluetooth read timed out or disconnected".to_string());
            }
            Ok(n as usize)
        }
    }

    impl Drop for SppStream {
        fn drop(&mut self) {
            unsafe {
                closesocket(self.sock);
            }
        }
    }

    pub fn list_devices() -> Vec<BtDevice> {
        let mut out = Vec::new();
        unsafe {
            let mut params: BLUETOOTH_DEVICE_SEARCH_PARAMS = zeroed();
            params.dwSize = size_of::<BLUETOOTH_DEVICE_SEARCH_PARAMS>() as u32;
            params.fReturnAuthenticated = 1;
            params.fReturnRemembered = 1;
            params.fReturnConnected = 1;
            params.fReturnUnknown = 0;
            params.fIssueInquiry = 0;

            let mut info: BLUETOOTH_DEVICE_INFO = zeroed();
            info.dwSize = size_of::<BLUETOOTH_DEVICE_INFO>() as u32;

            let handle = BluetoothFindFirstDevice(&params, &mut info);
            if handle.is_null() {
                return out;
            }

            loop {
                let end = info
                    .szName
                    .iter()
                    .position(|&c| c == 0)
                    .unwrap_or(info.szName.len());
                let name = String::from_utf16_lossy(&info.szName[..end]);
                let b = info.Address.Anonymous.rgBytes;
                let mac = format!(
                    "{:02x}:{:02x}:{:02x}:{:02x}:{:02x}:{:02x}",
                    b[5], b[4], b[3], b[2], b[1], b[0]
                );
                out.push(BtDevice {
                    name,
                    mac,
                    connected: info.fConnected != 0,
                });

                if BluetoothFindNextDevice(handle, &mut info) == 0 {
                    break;
                }
            }
            BluetoothFindDeviceClose(handle);
        }
        out.sort_by(|a, b| b.connected.cmp(&a.connected).then(a.name.cmp(&b.name)));
        out
    }
}

#[cfg(target_os = "linux")]
mod imp {
    use super::*;
    use std::mem::{size_of, zeroed};
    use std::process::Command;

    const AF_BLUETOOTH: i32 = 31;
    const BTPROTO_RFCOMM: i32 = 3;

    #[repr(C)]
    struct SockAddrRc {
        rc_family: u16,
        rc_bdaddr: [u8; 6],
        rc_channel: u8,
    }

    pub struct SppStream {
        fd: i32,
    }

    impl SppStream {
        pub fn connect(mac: &str, channel: u32, timeout: Duration) -> Result<Self, String> {
            let mut mac_bytes = parse_mac(mac)?;
            mac_bytes.reverse(); // BlueZ expects little-endian bdaddr

            unsafe {
                let fd = libc::socket(AF_BLUETOOTH, libc::SOCK_STREAM, BTPROTO_RFCOMM);
                if fd < 0 {
                    return Err("Failed to create BlueZ RFCOMM socket".to_string());
                }

                let tv = libc::timeval {
                    tv_sec: timeout.as_secs() as libc::time_t,
                    tv_usec: timeout.subsec_micros() as libc::suseconds_t,
                };
                libc::setsockopt(
                    fd,
                    libc::SOL_SOCKET,
                    libc::SO_RCVTIMEO,
                    (&tv as *const libc::timeval).cast(),
                    size_of::<libc::timeval>() as libc::socklen_t,
                );
                libc::setsockopt(
                    fd,
                    libc::SOL_SOCKET,
                    libc::SO_SNDTIMEO,
                    (&tv as *const libc::timeval).cast(),
                    size_of::<libc::timeval>() as libc::socklen_t,
                );

                let mut addr: SockAddrRc = zeroed();
                addr.rc_family = AF_BLUETOOTH as u16;
                addr.rc_bdaddr = mac_bytes;
                addr.rc_channel = channel as u8;

                if libc::connect(
                    fd,
                    (&addr as *const SockAddrRc).cast(),
                    size_of::<SockAddrRc>() as libc::socklen_t,
                ) < 0
                {
                    libc::close(fd);
                    return Err(format!(
                        "Failed to connect to {mac} (ch {channel}). Is the case open & connected?"
                    ));
                }

                Ok(Self { fd })
            }
        }

        pub fn write_all(&mut self, data: &[u8]) -> Result<(), String> {
            let mut sent = 0;
            while sent < data.len() {
                let n = unsafe {
                    libc::send(
                        self.fd,
                        data[sent..].as_ptr().cast(),
                        data.len() - sent,
                        0,
                    )
                };
                if n <= 0 {
                    return Err("Bluetooth send failed or timed out".to_string());
                }
                sent += n as usize;
            }
            Ok(())
        }

        pub fn read(&mut self, buf: &mut [u8]) -> Result<usize, String> {
            let n = unsafe { libc::recv(self.fd, buf.as_mut_ptr().cast(), buf.len(), 0) };
            if n < 0 {
                return Err("Bluetooth read timed out or disconnected".to_string());
            }
            Ok(n as usize)
        }
    }

    impl Drop for SppStream {
        fn drop(&mut self) {
            unsafe {
                libc::close(self.fd);
            }
        }
    }

    pub fn list_devices() -> Vec<BtDevice> {
        let mut out = Vec::new();
        let Ok(res) = Command::new("bluetoothctl").arg("devices").output() else {
            return out;
        };
        let text = String::from_utf8_lossy(&res.stdout);
        for line in text.lines() {
            // Device AA:BB:CC:DD:EE:FF Name
            let mut parts = line.splitn(3, ' ');
            if parts.next() == Some("Device") {
                if let (Some(mac), Some(name)) = (parts.next(), parts.next()) {
                    out.push(BtDevice {
                        name: name.to_string(),
                        mac: mac.to_lowercase(),
                        connected: false,
                    });
                }
            }
        }
        out
    }
}

#[cfg(not(any(windows, target_os = "linux")))]
mod imp {
    use super::*;
    pub struct SppStream;
    impl SppStream {
        pub fn connect(_mac: &str, _channel: u32, _timeout: Duration) -> Result<Self, String> {
            Err("Bluetooth RFCOMM is currently supported on Windows and Linux".to_string())
        }
        pub fn write_all(&mut self, _data: &[u8]) -> Result<(), String> {
            Ok(())
        }
        pub fn read(&mut self, _buf: &mut [u8]) -> Result<usize, String> {
            Ok(0)
        }
    }
    pub fn list_devices() -> Vec<BtDevice> {
        Vec::new()
    }
}

pub use imp::{SppStream, list_devices};

impl freebuds_casesound_core::SppTransport for SppStream {
    fn write_all(&mut self, data: &[u8]) -> Result<(), String> {
        SppStream::write_all(self, data)
    }

    fn read(&mut self, buf: &mut [u8]) -> Result<usize, String> {
        SppStream::read(self, buf)
    }
}
