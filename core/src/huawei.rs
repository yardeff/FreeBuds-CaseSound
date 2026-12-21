use std::sync::atomic::{AtomicBool, Ordering};
use std::thread;
use std::time::{Duration, Instant};

use sha2::{Digest, Sha256};

use crate::SppTransport;

const CMD_BATTERY_READ: [u8; 2] = [0x01, 0x08];
const CMD_BATTERY_NOTIFY: [u8; 2] = [0x01, 0x27];
const CMD_BOX_TONE_INFO: [u8; 2] = [0x2b, 0x25];
const CMD_FEATURE_SWITCH: [u8; 2] = [0x2b, 0xb4];
const CMD_OTA_START: [u8; 2] = [0x09, 0x01];
const CMD_OTA_PREPARE: [u8; 2] = [0x09, 0x02];
const CMD_OTA_OFFSET: [u8; 2] = [0x09, 0x03];
const CMD_OTA_DATA: [u8; 2] = [0x09, 0x04];
const CMD_OTA_PROGRESS: [u8; 2] = [0x09, 0x05];
const CMD_OTA_ERROR: [u8; 2] = [0x09, 0x07];
const CMD_OTA_READY: [u8; 2] = [0x09, 0x09];
const BOX_TONE_FEATURE_ID: u8 = 16;

pub fn crc16_xmodem(data: &[u8]) -> [u8; 2] {
    let mut crc: u16 = 0;
    for &b in data {
        crc ^= (b as u16) << 8;
        for _ in 0..8 {
            if (crc & 0x8000) != 0 {
                crc = (crc << 1) ^ 0x1021;
            } else {
                crc <<= 1;
            }
        }
    }
    crc.to_be_bytes()
}

#[derive(Debug, Clone)]
pub struct SppPackage {
    pub command_id: [u8; 2],
    pub params: Vec<(u8, Vec<u8>)>,
}

impl SppPackage {
    pub fn new(command_id: [u8; 2], params: Vec<(u8, Vec<u8>)>) -> Self {
        Self { command_id, params }
    }

    pub fn find_param(&self, key: u8) -> Option<&[u8]> {
        self.params
            .iter()
            .find(|(k, _)| *k == key)
            .map(|(_, v)| v.as_slice())
    }

    pub fn to_bytes(&self) -> Vec<u8> {
        let mut payload = Vec::new();
        for (k, v) in &self.params {
            payload.push(*k);
            payload.push(v.len() as u8);
            payload.extend_from_slice(v);
        }
        Self::build_raw(self.command_id, &payload)
    }

    pub fn build_raw(command_id: [u8; 2], raw_payload: &[u8]) -> Vec<u8> {
        let body_len = 2 + raw_payload.len();
        let frame_len = (body_len + 1) as u16;
        let mut frame = Vec::with_capacity(6 + raw_payload.len());
        frame.push(0x5A);
        frame.extend_from_slice(&frame_len.to_be_bytes());
        frame.push(0x00);
        frame.extend_from_slice(&command_id);
        frame.extend_from_slice(raw_payload);
        let crc = crc16_xmodem(&frame);
        frame.extend_from_slice(&crc);
        frame
    }

    pub fn pop_from_buffer(buf: &mut Vec<u8>) -> Option<Self> {
        loop {
            let pos = buf.iter().position(|&b| b == 0x5A)?;
            if pos > 0 {
                buf.drain(..pos);
            }
            if buf.len() < 4 {
                return None;
            }
            let len_field = u16::from_be_bytes([buf[1], buf[2]]) as usize;
            let total_len = 3 + len_field + 2;
            if len_field < 3 {
                buf.drain(..1);
                continue;
            }
            if buf.len() < total_len {
                return None;
            }
            let frame_without_crc = &buf[..total_len - 2];
            let expected_crc = crc16_xmodem(frame_without_crc);
            let actual_crc = [buf[total_len - 2], buf[total_len - 1]];
            if expected_crc != actual_crc {
                buf.drain(..1);
                continue;
            }
            let cmd = [buf[4], buf[5]];
            let mut params = Vec::new();
            let mut i = 6;
            let body_end = total_len - 2;
            while i + 2 <= body_end {
                let k = buf[i];
                let vlen = buf[i + 1] as usize;
                i += 2;
                if i + vlen > body_end {
                    break;
                }
                params.push((k, buf[i..i + vlen].to_vec()));
                i += vlen;
            }
            buf.drain(..total_len);
            return Some(Self {
                command_id: cmd,
                params,
            });
        }
    }
}

pub struct HuaweiSession<'a> {
    transport: &'a mut dyn SppTransport,
    rx_buf: Vec<u8>,
}

impl<'a> HuaweiSession<'a> {
    pub fn new(transport: &'a mut dyn SppTransport) -> Self {
        Self {
            transport,
            rx_buf: Vec::with_capacity(4096),
        }
    }

    fn send_raw(&mut self, bytes: &[u8]) -> Result<(), String> {
        self.transport.write_all(bytes)
    }

    fn recv_until<F>(&mut self, timeout: Duration, mut pred: F) -> Result<SppPackage, String>
    where
        F: FnMut(&SppPackage) -> bool,
    {
        let start = Instant::now();
        let mut tmp = [0u8; 2048];
        loop {
            while let Some(pkg) = SppPackage::pop_from_buffer(&mut self.rx_buf) {
                if pred(&pkg) {
                    return Ok(pkg);
                }
            }
            if start.elapsed() >= timeout {
                return Err("Timed out waiting for response from earbuds".to_string());
            }
            let n = self.transport.read(&mut tmp)?;
            if n == 0 {
                return Err("Bluetooth connection closed by device".to_string());
            }
            self.rx_buf.extend_from_slice(&tmp[..n]);
        }
    }

    fn request(
        &mut self,
        pkg: &SppPackage,
        expect_cmd: [u8; 2],
        timeout: Duration,
    ) -> Result<SppPackage, String> {
        self.send_raw(&pkg.to_bytes())?;
        self.recv_until(timeout, |p| p.command_id == expect_cmd)
    }
}

pub fn build_prompt_tone_package(pcm: &[u8], mcu_type: &[u8], name: &str) -> Vec<u8> {
    let mut name_bytes = [0u8; 32];
    let raw = name.as_bytes();
    let copy_len = raw.len().min(32);
    name_bytes[..copy_len].copy_from_slice(&raw[..copy_len]);

    let mut metadata = Vec::with_capacity(42);
    metadata.extend_from_slice(&15470u16.to_le_bytes());
    metadata.extend_from_slice(&[0x00, 0x10, 0x00, 0x01]);
    metadata.extend_from_slice(&((pcm.len() / 16) as u32).to_le_bytes());
    metadata.extend_from_slice(&name_bytes);

    let mut checksum = crc16_xmodem(&metadata);
    checksum.reverse();

    let mut content = Vec::with_capacity(2 + metadata.len() + 4 + 32 + pcm.len());
    content.extend_from_slice(&checksum);
    content.extend_from_slice(&metadata);
    content.extend_from_slice(&64000u32.to_le_bytes());
    content.extend_from_slice(&name_bytes);
    content.extend_from_slice(pcm);

    let hash = Sha256::digest(&content);
    let mut pkg = Vec::with_capacity(4 + 32 + content.len() + mcu_type.len());
    pkg.extend_from_slice(&(content.len() as u32).to_be_bytes());
    pkg.extend_from_slice(&hash);
    pkg.extend_from_slice(&content);
    pkg.extend_from_slice(mcu_type);
    pkg
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct BoxToneState {
    pub master_enabled: bool,
    pub lid_enabled: bool,
    pub volume: u8,
    pub dev_id: [u8; 6],
    pub tone_id: u16,
    pub is_custom: bool,
}

pub fn parse_box_tone_state(pkg: &SppPackage) -> Option<BoxToneState> {
    let p = pkg.find_param(2)?;
    if p.len() < 12 {
        return None;
    }
    let mut dev_id = [0u8; 6];
    dev_id.copy_from_slice(&p[3..9]);
    Some(BoxToneState {
        master_enabled: p[0] != 0,
        lid_enabled: p[1] != 0,
        volume: p[2].min(15),
        dev_id,
        tone_id: u16::from_be_bytes([p[9], p[10]]),
        is_custom: p[11] != 0,
    })
}

fn build_box_state_pkg_full(state: &BoxToneState) -> SppPackage {
    let mut payload = Vec::with_capacity(12);
    payload.push(if state.master_enabled { 1 } else { 0 });
    payload.push(if state.lid_enabled { 1 } else { 0 });
    payload.push(state.volume.min(15));
    payload.extend_from_slice(&state.dev_id);
    payload.extend_from_slice(&state.tone_id.to_be_bytes());
    payload.push(if state.is_custom { 1 } else { 0 });
    SppPackage::new(
        CMD_FEATURE_SWITCH,
        vec![(1, vec![BOX_TONE_FEATURE_ID]), (2, payload)],
    )
}

fn build_box_state_pkg(enabled: bool, volume: u8, tone_id: u16, dev_id: [u8; 6], select: u8) -> SppPackage {
    build_box_state_pkg_full(&BoxToneState {
        master_enabled: true,
        lid_enabled: enabled,
        volume,
        dev_id,
        tone_id,
        is_custom: select != 0,
    })
}

pub fn read_box_tone_state(transport: &mut dyn SppTransport) -> Result<BoxToneState, String> {
    let mut sess = HuaweiSession::new(transport);
    let req = SppPackage::new(CMD_FEATURE_SWITCH, vec![(1, vec![BOX_TONE_FEATURE_ID])]);
    let resp = sess.request(&req, CMD_FEATURE_SWITCH, Duration::from_secs(4))?;
    parse_box_tone_state(&resp)
        .ok_or_else(|| "Charging case sound is not supported on this device".to_string())
}

pub fn write_box_tone_state(
    transport: &mut dyn SppTransport,
    state: &BoxToneState,
) -> Result<(), String> {
    let mut sess = HuaweiSession::new(transport);
    let req = build_box_state_pkg_full(state);
    sess.request(&req, CMD_FEATURE_SWITCH, Duration::from_secs(4))?;
    Ok(())
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct EarbudsCaseStatus {
    pub left_in_case: bool,
    pub right_in_case: bool,
    pub left_pct: u8,
    pub right_pct: u8,
}

pub fn parse_battery_pkg(pkg: &SppPackage) -> Option<EarbudsCaseStatus> {
    let levels = pkg.find_param(2)?;
    if levels.len() < 2 {
        return None;
    }
    let (left_in, right_in) = if let Some(in_box) = pkg.find_param(5) {
        if in_box.len() >= 2 {
            (in_box[0] == 1, in_box[1] == 1)
        } else {
            (false, false)
        }
    } else if let Some(charging) = pkg.find_param(3) {
        if charging.len() >= 2 {
            (charging[0] == 1 && levels[0] > 0, charging[1] == 1 && levels[1] > 0)
        } else {
            (false, false)
        }
    } else {
        (false, false)
    };

    Some(EarbudsCaseStatus {
        left_in_case: left_in,
        right_in_case: right_in,
        left_pct: levels[0],
        right_pct: levels[1],
    })
}

fn parse_box_tone_info_pkg(pkg: &SppPackage) -> Option<(bool, bool)> {
    let left = pkg.find_param(3).and_then(|b| b.first()).copied()?;
    let right = pkg.find_param(4).and_then(|b| b.first()).copied()?;
    Some((left == 1, right == 1))
}

fn read_box_tone_info_fallback(sess: &mut HuaweiSession<'_>) -> Option<(bool, bool)> {
    let req = SppPackage::new(
        CMD_BOX_TONE_INFO,
        vec![(1, vec![]), (2, vec![]), (3, vec![]), (4, vec![])],
    );
    let resp = sess
        .request(&req, CMD_BOX_TONE_INFO, Duration::from_secs(2))
        .ok()?;
    parse_box_tone_info_pkg(&resp)
}

pub fn read_earbuds_in_case(transport: &mut dyn SppTransport) -> Result<EarbudsCaseStatus, String> {
    let mut sess = HuaweiSession::new(transport);
    let req = SppPackage::new(
        CMD_BATTERY_READ,
        vec![(1, vec![]), (2, vec![]), (3, vec![]), (5, vec![])],
    );
    let mut status = match sess.request(&req, CMD_BATTERY_READ, Duration::from_secs(2)) {
        Ok(resp) => parse_battery_pkg(&resp),
        Err(_) => None,
    };
    let has_in_box = status
        .map(|s| s.left_in_case || s.right_in_case)
        .unwrap_or(false);
    if !has_in_box {
        if let Some((l, r)) = read_box_tone_info_fallback(&mut sess) {
            let mut st = status.unwrap_or(EarbudsCaseStatus {
                left_in_case: l,
                right_in_case: r,
                left_pct: 0,
                right_pct: 0,
            });
            st.left_in_case = l;
            st.right_in_case = r;
            status = Some(st);
        }
    }
    status.ok_or_else(|| "Unexpected battery response".to_string())
}

pub fn monitor_earbuds_in_case<F>(
    transport: &mut dyn SppTransport,
    stop: &AtomicBool,
    mut on_status: F,
) where
    F: FnMut(Result<EarbudsCaseStatus, String>),
{
    let mut sess = HuaweiSession::new(transport);
    let req = SppPackage::new(
        CMD_BATTERY_READ,
        vec![(1, vec![]), (2, vec![]), (3, vec![]), (5, vec![])],
    );

    while !stop.load(Ordering::Relaxed) {
        match sess.request(&req, CMD_BATTERY_READ, Duration::from_secs(2)) {
            Ok(resp) => {
                if let Some(mut st) = parse_battery_pkg(&resp) {
                    if !st.left_in_case && !st.right_in_case {
                        if let Some((l, r)) = read_box_tone_info_fallback(&mut sess) {
                            st.left_in_case = l;
                            st.right_in_case = r;
                        }
                    }
                    on_status(Ok(st));
                }
            }
            Err(e) => {
                if let Some((l, r)) = read_box_tone_info_fallback(&mut sess) {
                    on_status(Ok(EarbudsCaseStatus {
                        left_in_case: l,
                        right_in_case: r,
                        left_pct: 0,
                        right_pct: 0,
                    }));
                } else {
                    on_status(Err(e));
                    return;
                }
            }
        }
        for _ in 0..6 {
            if stop.load(Ordering::Relaxed) {
                break;
            }
            while let Some(pkg) = SppPackage::pop_from_buffer(&mut sess.rx_buf) {
                if pkg.command_id == CMD_BATTERY_NOTIFY || pkg.command_id == CMD_BATTERY_READ {
                    if let Some(st) = parse_battery_pkg(&pkg) {
                        on_status(Ok(st));
                    }
                }
            }
            thread::sleep(Duration::from_millis(100));
        }
    }
}

pub fn flash_case_sound<F>(
    transport: &mut dyn SppTransport,
    pcm: &[u8],
    tone_name: &str,
    volume: u8,
    mut on_progress: F,
) -> Result<(), String>
where
    F: FnMut(u8, &str),
{
    let mut sess = HuaweiSession::new(transport);

    let state_req = SppPackage::new(CMD_FEATURE_SWITCH, vec![(1, vec![BOX_TONE_FEATURE_ID])]);
    let state_resp = sess.request(&state_req, CMD_FEATURE_SWITCH, Duration::from_secs(4))?;
    let current_state = parse_box_tone_state(&state_resp)
        .ok_or_else(|| "Charging case sound is not supported on this device".to_string())?;
    let dev_id = current_state.dev_id;

    // FreeClip 2 (and some other models) ignore 0901 if sent immediately after reading 2BB4(16).
    on_progress(1, "Preparing device...");
    thread::sleep(Duration::from_secs(1));

    let init_pkg = build_prompt_tone_package(pcm, &[0, 0, 0, 0], tone_name);

    on_progress(2, "Starting OTA tone transfer...");
    let start_req = SppPackage::new(
        CMD_OTA_START,
        vec![
            (1, vec![0x01]),
            (2, vec![0x00, 0x00]),
            (3, vec![0x00]),
            (6, vec![0x04]),
            (9, (init_pkg.len() as u32).to_be_bytes().to_vec()),
            (10, vec![0x00]),
        ],
    );
    let start_resp = sess.request(&start_req, CMD_OTA_START, Duration::from_secs(15))?;
    let res_code = start_resp
        .find_param(127)
        .map(|b| {
            let mut arr = [0u8; 4];
            let s = 4usize.saturating_sub(b.len());
            arr[s..].copy_from_slice(&b[..b.len().min(4)]);
            u32::from_be_bytes(arr)
        })
        .unwrap_or(0);
    if res_code != 100_000 {
        return Err(format!("Device rejected tone upload (code {res_code})"));
    }

    let mcu_type = start_resp
        .find_param(11)
        .map(|b| b.to_vec())
        .unwrap_or_else(|| vec![0, 0, 0, 0]);

    let pre_state = build_box_state_pkg(true, volume, 0, dev_id, 0);
    sess.request(&pre_state, CMD_FEATURE_SWITCH, Duration::from_secs(4))?;

    let package = build_prompt_tone_package(pcm, &mcu_type, tone_name);
    let prep_resp = sess.request(
        &SppPackage::new(CMD_OTA_PREPARE, vec![]),
        CMD_OTA_PREPARE,
        Duration::from_secs(10),
    )?;
    let raw_pkt_size = prep_resp
        .find_param(3)
        .map(|b| {
            let mut arr = [0u8; 4];
            let s = 4usize.saturating_sub(b.len());
            arr[s..].copy_from_slice(&b[..b.len().min(4)]);
            u32::from_be_bytes(arr) as usize
        })
        .unwrap_or(969);
    let pkt_size = raw_pkt_size.saturating_sub(9).max(64);

    let first_offset = sess.request(
        &SppPackage::new(CMD_OTA_READY, vec![(1, vec![1])]),
        CMD_OTA_OFFSET,
        Duration::from_secs(10),
    )?;

    let send_blocks = |sess: &mut HuaweiSession<'_>, off_pkg: &SppPackage| -> Result<(), String> {
        let off_loc = off_pkg
            .find_param(1)
            .ok_or_else(|| "Missing OTA offset".to_string())?;
        let bitmap = off_pkg
            .find_param(3)
            .and_then(|b| b.first().copied())
            .unwrap_or(0);
        let mut arr = [0u8; 4];
        let s = 4usize.saturating_sub(off_loc.len());
        arr[s..].copy_from_slice(&off_loc[..off_loc.len().min(4)]);
        let base_off = u32::from_be_bytes(arr) as usize;

        for idx in 0..8usize {
            if (bitmap & (1 << idx)) != 0 {
                continue;
            }
            let off = base_off + pkt_size * idx;
            if off >= package.len() {
                break;
            }
            let end = (off + pkt_size).min(package.len());
            let mut raw_payload = Vec::with_capacity(1 + off_loc.len() + 1 + (end - off));
            raw_payload.push(0xFF);
            raw_payload.extend_from_slice(off_loc);
            raw_payload.push(idx as u8);
            raw_payload.extend_from_slice(&package[off..end]);
            sess.send_raw(&SppPackage::build_raw(CMD_OTA_DATA, &raw_payload))?;
            thread::sleep(Duration::from_millis(15));
        }
        Ok(())
    };

    send_blocks(&mut sess, &first_offset)?;

    loop {
        let ev = sess.recv_until(Duration::from_secs(20), |p| {
            p.command_id == CMD_OTA_OFFSET
                || p.command_id == CMD_OTA_PROGRESS
                || p.command_id == CMD_OTA_ERROR
        })?;

        if ev.command_id == CMD_OTA_OFFSET {
            send_blocks(&mut sess, &ev)?;
        } else if ev.command_id == CMD_OTA_PROGRESS {
            let valid = ev
                .find_param(1)
                .map(|b| {
                    let mut arr = [0u8; 4];
                    let s = 4usize.saturating_sub(b.len());
                    arr[s..].copy_from_slice(&b[..b.len().min(4)]);
                    u32::from_be_bytes(arr)
                })
                .unwrap_or(0);
            let recvd = ev
                .find_param(2)
                .map(|b| {
                    let mut arr = [0u8; 4];
                    let s = 4usize.saturating_sub(b.len());
                    arr[s..].copy_from_slice(&b[..b.len().min(4)]);
                    u32::from_be_bytes(arr)
                })
                .unwrap_or(0);
            let pct = if valid == 0 {
                100
            } else {
                ((recvd as u64 * 100) / valid as u64).min(100) as u8
            };
            on_progress(pct, &format!("Uploading... {pct}%"));
            if pct >= 100 {
                break;
            }
        } else if ev.command_id == CMD_OTA_ERROR {
            let err = ev
                .find_param(127)
                .map(|b| {
                    let mut arr = [0u8; 4];
                    let s = 4usize.saturating_sub(b.len());
                    arr[s..].copy_from_slice(&b[..b.len().min(4)]);
                    u32::from_be_bytes(arr)
                })
                .unwrap_or(0);
            return Err(format!("Device OTA error: {err}"));
        }
    }

    thread::sleep(Duration::from_millis(500));
    let final_state = build_box_state_pkg(true, volume, 99, dev_id, 1);
    sess.request(&final_state, CMD_FEATURE_SWITCH, Duration::from_secs(4))?;
    on_progress(100, "Done! Close and open the case to test.");
    Ok(())
}
