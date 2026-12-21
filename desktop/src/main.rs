#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod bt;
mod preview;
mod strings;

use std::collections::HashSet;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver};
use std::sync::Arc;
use std::thread::{self, JoinHandle};
use std::time::Duration;

use eframe::egui::{self, Color32, CornerRadius, FontId, RichText, Sense, Stroke, Vec2};

use bt::{BtDevice, SppStream, list_devices};
use freebuds_casesound_core::audio::{
    LoadedAudio, MAX_CLIP_SECS, TARGET_SAMPLE_RATE, decode_file, process_clip,
};
use freebuds_casesound_core::huawei::{
    BoxToneState, EarbudsCaseStatus, flash_case_sound, monitor_earbuds_in_case,
    read_box_tone_state, write_box_tone_state,
};
use preview::AudioPreview;
use strings::{AppLang, strings_for};

// Material You (M3) Dark Palette
const M3_SURFACE: Color32 = Color32::from_rgb(20, 18, 24);
const M3_SURFACE_CONTAINER: Color32 = Color32::from_rgb(33, 31, 38);
const M3_SURFACE_HIGH: Color32 = Color32::from_rgb(43, 41, 48);
const M3_SECONDARY_CONTAINER: Color32 = Color32::from_rgb(74, 68, 88);
const M3_ON_SECONDARY_CONTAINER: Color32 = Color32::from_rgb(232, 222, 248);
const M3_PRIMARY: Color32 = Color32::from_rgb(208, 188, 255);
const M3_ON_PRIMARY: Color32 = Color32::from_rgb(56, 30, 114);
const M3_TERTIARY: Color32 = Color32::from_rgb(239, 184, 200);
const M3_ON_SURFACE: Color32 = Color32::from_rgb(230, 224, 233);
const M3_ON_SURFACE_VARIANT: Color32 = Color32::from_rgb(202, 196, 208);
const M3_OUTLINE: Color32 = Color32::from_rgb(73, 69, 79);
const M3_GREEN: Color32 = Color32::from_rgb(129, 212, 168);
const M3_AMBER: Color32 = Color32::from_rgb(245, 197, 108);
const M3_RED: Color32 = Color32::from_rgb(242, 184, 181);

const APP_VERSION: &str = env!("CARGO_PKG_VERSION");
const TG_URL: &str = "https://t.me/yardev_code";

#[derive(Clone, Copy, PartialEq, Eq)]
enum Step {
    ConnectEarbuds = 0,
    CaseHub = 1,
    SelectAudio = 2,
    CheckInCase = 3,
    Flash = 4,
}

#[derive(Clone, Copy, PartialEq)]
enum DragMode {
    Left,
    Right,
    Move { anchor_offset_sec: f32 },
}

enum WorkerEvent {
    Progress(u8, String),
    Done(Result<(), String>),
}

enum MonitorEvent {
    Status(EarbudsCaseStatus),
    Error(String),
}

enum HubEvent {
    Loaded(Result<BoxToneState, String>),
    Saved(Result<BoxToneState, String>),
}

enum UpdateState {
    Idle,
    Checking,
    UpToDate,
    Available { version: String, url: String },
    Failed,
}

const RELEASES_API_URL: &str = "https://api.github.com/repos/yardeff/FreeBuds-CaseSound/releases/latest";
const RELEASES_PAGE_URL: &str = "https://github.com/yardeff/FreeBuds-CaseSound/releases/latest";

fn parse_version_tuple(v: &str) -> (u32, u32, u32) {
    let clean = v.trim().trim_start_matches(['v', 'V']).split('-').next().unwrap_or("");
    let mut parts = clean.split('.').map(|p| p.parse::<u32>().unwrap_or(0));
    (
        parts.next().unwrap_or(0),
        parts.next().unwrap_or(0),
        parts.next().unwrap_or(0),
    )
}

fn is_newer_version(remote: &str, local: &str) -> bool {
    parse_version_tuple(remote) > parse_version_tuple(local)
}

fn extract_json_str(json: &str, key: &str) -> Option<String> {
    let pat = format!("\"{key}\"");
    let idx = json.find(&pat)?;
    let rest = &json[idx + pat.len()..];
    let colon = rest.find(':')?;
    let after_colon = rest[colon + 1..].trim_start();
    if !after_colon.starts_with('"') {
        return None;
    }
    let content = &after_colon[1..];
    let end = content.find('"')?;
    Some(content[..end].to_string())
}

fn fetch_latest_release() -> UpdateState {
    let agent = ureq::AgentBuilder::new()
        .timeout(Duration::from_secs(5))
        .build();
    let resp = agent
        .get(RELEASES_API_URL)
        .set("Accept", "application/vnd.github+json")
        .set("User-Agent", &format!("FreeBuds-CaseSound/{APP_VERSION}"))
        .call();
    let Ok(resp) = resp else {
        return UpdateState::Failed;
    };
    let Ok(body) = resp.into_string() else {
        return UpdateState::Failed;
    };
    let Some(tag_raw) = extract_json_str(&body, "tag_name") else {
        return UpdateState::Failed;
    };
    let tag = tag_raw.trim_start_matches(['v', 'V']).to_string();
    if tag.is_empty() {
        return UpdateState::Failed;
    }
    let url = extract_json_str(&body, "html_url")
        .filter(|u| !u.is_empty())
        .unwrap_or_else(|| RELEASES_PAGE_URL.to_string());
    if is_newer_version(&tag, APP_VERSION) {
        UpdateState::Available { version: tag, url }
    } else {
        UpdateState::UpToDate
    }
}

struct App {
    step: Step,
    demo_mode: bool,
    show_settings: bool,
    show_info: bool,
    show_device_picker: bool,
    lang: AppLang,

    devices: Vec<BtDevice>,
    selected_idx: usize,

    file_path: Option<PathBuf>,
    loaded_audio: Option<LoadedAudio>,
    tone_name: String,
    start_sec: f32,
    duration_sec: f32,
    drag_mode: Option<DragMode>,

    preview: AudioPreview,

    busy: bool,
    progress: u8,
    done: bool,
    status: String,
    status_error: bool,
    rx: Option<Receiver<WorkerEvent>>,

    case_status: Option<EarbudsCaseStatus>,
    monitor_error: Option<String>,
    monitor_stop: Option<Arc<AtomicBool>>,
    monitor_rx: Option<Receiver<MonitorEvent>>,
    monitor_handle: Option<JoinHandle<()>>,
    last_device_refresh: std::time::Instant,
    update_state: UpdateState,
    update_rx: Option<Receiver<UpdateState>>,
    update_dismissed: bool,
    box_tone: Option<BoxToneState>,
    hub_loading: bool,
    hub_saving: bool,
    hub_error: Option<String>,
    hub_saved_at: Option<std::time::Instant>,
    hub_rx: Option<Receiver<HubEvent>>,
    hub_volume_draft: u8,
}

fn setup_fonts(ctx: &egui::Context) {
    let candidates = [
        "C:\\Windows\\Fonts\\segoeui.ttf",
        "C:\\Windows\\Fonts\\arial.ttf",
        "/usr/share/fonts/TTF/DejaVuSans.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    ];
    for path in candidates {
        if let Ok(bytes) = std::fs::read(path) {
            let mut fonts = egui::FontDefinitions::default();
            fonts.font_data.insert(
                "sys_sans".to_owned(),
                Arc::new(egui::FontData::from_owned(bytes)),
            );
            if let Some(vec) = fonts.families.get_mut(&egui::FontFamily::Proportional) {
                vec.insert(0, "sys_sans".to_owned());
            }
            ctx.set_fonts(fonts);
            break;
        }
    }
}

fn apply_m3_theme(ctx: &egui::Context) {
    setup_fonts(ctx);
    let mut visuals = egui::Visuals::dark();
    visuals.window_fill = M3_SURFACE;
    visuals.panel_fill = M3_SURFACE;
    visuals.faint_bg_color = M3_SURFACE_CONTAINER;
    visuals.extreme_bg_color = M3_SURFACE_HIGH;

    visuals.widgets.noninteractive.bg_fill = M3_SURFACE_CONTAINER;
    visuals.widgets.noninteractive.weak_bg_fill = M3_SURFACE_CONTAINER;
    visuals.widgets.noninteractive.bg_stroke = Stroke::NONE;
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0_f32, M3_ON_SURFACE);
    visuals.widgets.noninteractive.corner_radius = CornerRadius::same(16);

    visuals.widgets.inactive.bg_fill = M3_SECONDARY_CONTAINER;
    visuals.widgets.inactive.weak_bg_fill = M3_SECONDARY_CONTAINER;
    visuals.widgets.inactive.bg_stroke = Stroke::NONE;
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.0_f32, M3_ON_SECONDARY_CONTAINER);
    visuals.widgets.inactive.corner_radius = CornerRadius::same(20);

    visuals.widgets.hovered.bg_fill = Color32::from_rgb(90, 82, 108);
    visuals.widgets.hovered.weak_bg_fill = Color32::from_rgb(90, 82, 108);
    visuals.widgets.hovered.bg_stroke = Stroke::NONE;
    visuals.widgets.hovered.fg_stroke = Stroke::new(1.0_f32, Color32::WHITE);
    visuals.widgets.hovered.corner_radius = CornerRadius::same(20);

    visuals.widgets.active.bg_fill = M3_PRIMARY;
    visuals.widgets.active.weak_bg_fill = M3_PRIMARY;
    visuals.widgets.active.fg_stroke = Stroke::new(1.0_f32, M3_ON_PRIMARY);
    visuals.widgets.active.corner_radius = CornerRadius::same(20);

    visuals.selection.bg_fill = M3_PRIMARY;
    visuals.selection.stroke = Stroke::new(1.0_f32, M3_ON_PRIMARY);
    ctx.set_visuals(visuals);

    let mut style = (*ctx.style()).clone();
    style.spacing.item_spacing = Vec2::new(10.0, 10.0);
    style.spacing.button_padding = Vec2::new(16.0, 8.0);
    ctx.set_style(style);
}

fn is_verified_model(name: &str) -> bool {
    let nl = name.to_lowercase();
    nl.contains("pro 5") || nl.contains("freeclip 2")
}

fn filter_freebuds(all: Vec<BtDevice>) -> Vec<BtDevice> {
    let mut seen_macs = HashSet::new();
    let mut filtered: Vec<BtDevice> = all
        .into_iter()
        .filter(|d| {
            let nl = d.name.to_lowercase();
            nl.contains("freebuds") || nl.contains("freeclip")
        })
        .filter(|d| seen_macs.insert(d.mac.to_lowercase()))
        .collect();

    filtered.sort_by(|a, b| {
        let rank = |d: &BtDevice| -> (u8, bool) {
            let nl = d.name.to_lowercase();
            let model_rank = if nl.contains("pro 5") {
                0
            } else if nl.contains("freeclip") {
                1
            } else if nl.contains("pro") {
                2
            } else {
                3
            };
            (model_rank, !d.connected)
        };
        rank(a).cmp(&rank(b)).then_with(|| a.name.cmp(&b.name))
    });
    filtered
}

impl App {
    fn new(cc: &eframe::CreationContext<'_>, demo_mode: bool) -> Self {
        apply_m3_theme(&cc.egui_ctx);
        let mut app = Self {
            step: Step::ConnectEarbuds,
            demo_mode,
            show_settings: false,
            show_info: false,
            show_device_picker: false,
            lang: AppLang::System,
            devices: Vec::new(),
            selected_idx: 0,
            file_path: None,
            loaded_audio: None,
            tone_name: "CustomTone".to_string(),
            start_sec: 0.0,
            duration_sec: MAX_CLIP_SECS,
            drag_mode: None,
            preview: AudioPreview::default(),
            busy: false,
            progress: 0,
            done: false,
            status: String::new(),
            status_error: false,
            rx: None,
            case_status: None,
            monitor_error: None,
            monitor_stop: None,
            monitor_rx: None,
            monitor_handle: None,
            last_device_refresh: std::time::Instant::now(),
            update_state: UpdateState::Idle,
            update_rx: None,
            update_dismissed: false,
            box_tone: None,
            hub_loading: false,
            hub_saving: false,
            hub_error: None,
            hub_saved_at: None,
            hub_rx: None,
            hub_volume_draft: 12,
        };
        app.refresh_devices();
        app.start_update_check();
        app
    }

    fn start_load_hub(&mut self) {
        self.hub_loading = true;
        self.hub_saving = false;
        self.hub_error = None;
        self.hub_saved_at = None;
        if self.demo_mode {
            let mock = BoxToneState {
                master_enabled: true,
                lid_enabled: true,
                volume: self.hub_volume_draft.min(15),
                dev_id: [0xC0, 0xE5, 0x79, 0x5B, 0x41, 0xA4],
                tone_id: 99,
                is_custom: true,
            };
            self.box_tone = Some(mock);
            self.hub_volume_draft = mock.volume;
            self.hub_loading = false;
            return;
        }
        let Some(mac) = self.devices.get(self.selected_idx).map(|d| d.mac.clone()) else {
            self.hub_loading = false;
            self.hub_error = Some("No device selected".to_string());
            return;
        };
        let (tx, rx) = mpsc::channel();
        self.hub_rx = Some(rx);
        thread::spawn(move || {
            let res = match SppStream::connect(&mac, 1, Duration::from_secs(5)) {
                Ok(mut stream) => read_box_tone_state(&mut stream),
                Err(e) => Err(e),
            };
            let _ = tx.send(HubEvent::Loaded(res));
        });
    }

    fn save_hub_state(&mut self, next: BoxToneState) {
        self.box_tone = Some(next);
        self.hub_volume_draft = next.volume.min(15);
        self.hub_error = None;
        self.hub_saved_at = None;
        if self.demo_mode {
            self.hub_saved_at = Some(std::time::Instant::now());
            return;
        }
        let Some(mac) = self.devices.get(self.selected_idx).map(|d| d.mac.clone()) else {
            self.hub_error = Some("No device selected".to_string());
            return;
        };
        self.hub_saving = true;
        let (tx, rx) = mpsc::channel();
        self.hub_rx = Some(rx);
        thread::spawn(move || {
            let res = match SppStream::connect(&mac, 1, Duration::from_secs(5)) {
                Ok(mut stream) => write_box_tone_state(&mut stream, &next).map(|()| next),
                Err(e) => Err(e),
            };
            let _ = tx.send(HubEvent::Saved(res));
        });
    }

    fn start_update_check(&mut self) {
        self.update_state = UpdateState::Checking;
        self.update_dismissed = false;
        let (tx, rx) = mpsc::channel();
        self.update_rx = Some(rx);
        thread::spawn(move || {
            let _ = tx.send(fetch_latest_release());
        });
    }

    fn refresh_devices(&mut self) {
        if self.demo_mode {
            self.devices = vec![BtDevice {
                name: "HUAWEI FreeBuds Pro 5 (Demo)".to_string(),
                mac: "c0:e5:79:5b:41:a4".to_string(),
                connected: true,
            }];
            self.selected_idx = 0;
            return;
        }
        let prev_mac = self.devices.get(self.selected_idx).map(|d| d.mac.clone());
        self.devices = filter_freebuds(list_devices());
        self.selected_idx = prev_mac
            .and_then(|mac| self.devices.iter().position(|d| d.mac == mac))
            .unwrap_or(0);
    }

    fn load_audio(&mut self, path: PathBuf) {
        match decode_file(&path) {
            Ok(loaded) => {
                let total = loaded.duration_secs();
                self.start_sec = 0.0;
                self.duration_sec = total.min(MAX_CLIP_SECS).max(0.1);
                if let Some(stem) = path.file_stem().and_then(|s| s.to_str()) {
                    let clean: String = stem
                        .chars()
                        .filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-' || *c == ' ')
                        .take(32)
                        .collect();
                    if !clean.is_empty() {
                        self.tone_name = clean;
                    }
                }
                self.status.clear();
                self.status_error = false;
                self.done = false;
                self.progress = 0;
                self.file_path = Some(path);
                self.loaded_audio = Some(loaded);
            }
            Err(e) => {
                self.status = e;
                self.status_error = true;
            }
        }
    }

    fn pick_file(&mut self) {
        if let Some(path) = rfd::FileDialog::new()
            .add_filter("Audio", &["mp3", "wav", "ogg", "flac", "m4a", "aac"])
            .pick_file()
        {
            self.load_audio(path);
        }
    }

    fn start_monitor(&mut self) {
        self.stop_monitor();
        if self.demo_mode {
            self.case_status = Some(EarbudsCaseStatus {
                left_in_case: true,
                right_in_case: true,
                left_pct: 100,
                right_pct: 100,
            });
            self.monitor_error = None;
            return;
        }
        let Some(dev) = self.devices.get(self.selected_idx) else {
            return;
        };
        let mac = dev.mac.clone();
        let stop = Arc::new(AtomicBool::new(false));
        let stop_clone = Arc::clone(&stop);
        let (tx, rx) = mpsc::channel();
        let handle = thread::spawn(move || {
            match SppStream::connect(&mac, 1, Duration::from_secs(5)) {
                Ok(mut stream) => {
                    monitor_earbuds_in_case(&mut stream, &stop_clone, |res| match res {
                        Ok(st) => {
                            let _ = tx.send(MonitorEvent::Status(st));
                        }
                        Err(e) => {
                            let _ = tx.send(MonitorEvent::Error(e));
                        }
                    });
                }
                Err(e) => {
                    let _ = tx.send(MonitorEvent::Error(e));
                }
            }
        });
        self.monitor_stop = Some(stop);
        self.monitor_rx = Some(rx);
        self.monitor_handle = Some(handle);
        self.monitor_error = None;
    }

    fn stop_monitor(&mut self) {
        if let Some(stop) = self.monitor_stop.take() {
            stop.store(true, Ordering::Relaxed);
        }
        if let Some(h) = self.monitor_handle.take() {
            let _ = h.join();
        }
        self.monitor_rx = None;
    }

    fn poll_worker(&mut self) {
        if let Some(mrx) = &self.monitor_rx {
            while let Ok(ev) = mrx.try_recv() {
                match ev {
                    MonitorEvent::Status(st) => {
                        self.case_status = Some(st);
                        self.monitor_error = None;
                    }
                    MonitorEvent::Error(e) => {
                        self.monitor_error = Some(e);
                    }
                }
            }
        }

        let Some(rx) = &self.rx else {
            return;
        };
        let mut clear = false;
        while let Ok(ev) = rx.try_recv() {
            match ev {
                WorkerEvent::Progress(pct, msg) => {
                    self.progress = pct;
                    self.status = msg;
                    self.status_error = false;
                }
                WorkerEvent::Done(res) => {
                    self.busy = false;
                    clear = true;
                    match res {
                        Ok(()) => {
                            self.progress = 100;
                            self.done = true;
                            self.status_error = false;
                        }
                        Err(e) => {
                            self.progress = 0;
                            self.done = false;
                            self.status = e;
                            self.status_error = true;
                        }
                    }
                }
            }
        }
        if clear {
            self.rx = None;
        }
    }
}

fn m3_badge(ui: &mut egui::Ui, text: &str, bg: Color32, fg: Color32) {
    egui::Frame::new()
        .fill(bg)
        .corner_radius(CornerRadius::same(12))
        .inner_margin(egui::Margin::symmetric(10, 4))
        .show(ui, |ui| {
            ui.label(RichText::new(text).font(FontId::proportional(12.0)).strong().color(fg));
        });
}

fn m3_pill_button(ui: &mut egui::Ui, label: &str, size: Vec2, primary: bool, enabled: bool) -> egui::Response {
    let (bg, fg) = if !enabled {
        (M3_SURFACE_HIGH, M3_OUTLINE)
    } else if primary {
        (M3_PRIMARY, M3_ON_PRIMARY)
    } else {
        (M3_SECONDARY_CONTAINER, M3_ON_SECONDARY_CONTAINER)
    };

    let (rect, resp) = ui.allocate_exact_size(size, if enabled { Sense::click() } else { Sense::hover() });
    let fill = if enabled && resp.hovered() {
        if primary {
            Color32::from_rgb(224, 209, 255)
        } else {
            Color32::from_rgb(90, 82, 108)
        }
    } else {
        bg
    };

    let p = ui.painter();
    p.rect_filled(rect, CornerRadius::same((size.y * 0.5) as u8), fill);
    p.text(
        rect.center(),
        egui::Align2::CENTER_CENTER,
        label,
        FontId::proportional(if primary { 15.0 } else { 13.5 }),
        fg,
    );
    resp
}

impl eframe::App for App {
    fn clear_color(&self, _visuals: &egui::Visuals) -> [f32; 4] {
        [0.0, 0.0, 0.0, 0.0]
    }

    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.poll_worker();
        if let Some(rx) = &self.hub_rx {
            if let Ok(ev) = rx.try_recv() {
                match ev {
                    HubEvent::Loaded(Ok(st)) => {
                        self.box_tone = Some(st);
                        self.hub_volume_draft = st.volume.min(15);
                        self.hub_loading = false;
                        self.hub_error = None;
                    }
                    HubEvent::Loaded(Err(e)) => {
                        self.hub_loading = false;
                        self.hub_error = Some(e);
                    }
                    HubEvent::Saved(Ok(st)) => {
                        self.box_tone = Some(st);
                        self.hub_volume_draft = st.volume.min(15);
                        self.hub_saving = false;
                        self.hub_saved_at = Some(std::time::Instant::now());
                    }
                    HubEvent::Saved(Err(e)) => {
                        self.hub_saving = false;
                        self.hub_error = Some(e);
                    }
                }
                self.hub_rx = None;
            }
        }
        if self.hub_loading || self.hub_saving {
            ctx.request_repaint_after(Duration::from_millis(80));
        }
        if let Some(rx) = &self.update_rx {
            if let Ok(state) = rx.try_recv() {
                self.update_state = state;
                self.update_rx = None;
            }
        }
        if self.busy {
            ctx.request_repaint();
        }

        if !self.show_settings && !self.show_info && !self.show_device_picker && !self.demo_mode && !self.busy {
            if self.last_device_refresh.elapsed() >= std::time::Duration::from_millis(1500) {
                self.refresh_devices();
                self.last_device_refresh = std::time::Instant::now();
            }
            ctx.request_repaint_after(std::time::Duration::from_millis(500));
        }

        let link_lost = !self.demo_mode
            && !self.busy
            && !self.show_settings
            && !self.show_info
            && !self.show_device_picker
            && self.step != Step::ConnectEarbuds
            && !self
                .devices
                .get(self.selected_idx)
                .map(|d| d.connected)
                .unwrap_or(false);

        let str = strings_for(self.lang);

        if self.step == Step::SelectAudio && !self.show_settings && !self.show_info {
            let dropped = ctx.input(|i| i.raw.dropped_files.clone());
            if let Some(f) = dropped.first() {
                if let Some(path) = &f.path {
                    self.load_audio(path.clone());
                }
            }
        }

        egui::CentralPanel::default()
            .frame(
                egui::Frame::new()
                    .fill(M3_SURFACE)
                    .stroke(Stroke::new(1.0_f32, M3_OUTLINE))
                    .corner_radius(CornerRadius::same(14))
                    .inner_margin(egui::Margin::same(20)),
            )
            .show(ctx, |ui| {
                // Custom dark titlebar (draggable) + Settings gear + window controls
                let title_h = 30.0_f32;
                let (title_rect, title_resp) = ui.allocate_exact_size(
                    Vec2::new(ui.available_width(), title_h),
                    Sense::click_and_drag(),
                );
                if title_resp.drag_started() {
                    ctx.send_viewport_cmd(egui::ViewportCommand::StartDrag);
                }

                let p = ui.painter();
                p.text(
                    egui::pos2(title_rect.left(), title_rect.center().y),
                    egui::Align2::LEFT_CENTER,
                    "FreeBuds CaseSound",
                    FontId::proportional(17.5),
                    M3_ON_SURFACE,
                );

                // Close button (vector X)
                let close_rect = egui::Rect::from_center_size(
                    egui::pos2(title_rect.right() - 14.0, title_rect.center().y),
                    Vec2::new(26.0, 26.0),
                );
                let close_resp = ui.interact(close_rect, ui.id().with("win_close"), Sense::click());
                if close_resp.hovered() {
                    ui.painter().circle_filled(close_rect.center(), 13.0, Color32::from_rgb(180, 50, 60));
                }
                let x_color = if close_resp.hovered() { Color32::WHITE } else { M3_ON_SURFACE_VARIANT };
                let d = 4.5_f32;
                let c = close_rect.center();
                ui.painter().line_segment([c + Vec2::new(-d, -d), c + Vec2::new(d, d)], Stroke::new(1.6_f32, x_color));
                ui.painter().line_segment([c + Vec2::new(-d, d), c + Vec2::new(d, -d)], Stroke::new(1.6_f32, x_color));
                if close_resp.clicked() {
                    ctx.send_viewport_cmd(egui::ViewportCommand::Close);
                }

                // Minimize button (vector _)
                let min_rect = egui::Rect::from_center_size(
                    egui::pos2(title_rect.right() - 44.0, title_rect.center().y),
                    Vec2::new(26.0, 26.0),
                );
                let min_resp = ui.interact(min_rect, ui.id().with("win_min"), Sense::click());
                if min_resp.hovered() {
                    ui.painter().circle_filled(min_rect.center(), 13.0, M3_SURFACE_HIGH);
                }
                let mc = min_rect.center();
                ui.painter().line_segment(
                    [mc + Vec2::new(-5.0, 3.0), mc + Vec2::new(5.0, 3.0)],
                    Stroke::new(1.6_f32, M3_ON_SURFACE_VARIANT),
                );
                if min_resp.clicked() {
                    ctx.send_viewport_cmd(egui::ViewportCommand::Minimized(true));
                }

                // Settings gear button
                let gear_rect = egui::Rect::from_center_size(
                    egui::pos2(title_rect.right() - 74.0, title_rect.center().y),
                    Vec2::new(26.0, 26.0),
                );
                let gear_resp = ui.interact(gear_rect, ui.id().with("win_settings"), Sense::click());
                if gear_resp.hovered() || self.show_settings {
                    ui.painter().circle_filled(gear_rect.center(), 13.0, M3_SURFACE_HIGH);
                }
                let gc = gear_rect.center();
                let gear_col = if self.show_settings { M3_PRIMARY } else { M3_ON_SURFACE_VARIANT };
                ui.painter().circle_stroke(gc, 5.2, Stroke::new(1.6_f32, gear_col));
                ui.painter().circle_stroke(gc, 2.0, Stroke::new(1.4_f32, gear_col));
                for i in 0..8 {
                    let ang = (i as f32) * std::f32::consts::FRAC_PI_4;
                    let p1 = gc + Vec2::new(ang.cos() * 4.8, ang.sin() * 4.8);
                    let p2 = gc + Vec2::new(ang.cos() * 7.6, ang.sin() * 7.6);
                    ui.painter().line_segment([p1, p2], Stroke::new(1.8_f32, gear_col));
                }
                if matches!(self.update_state, UpdateState::Available { .. }) {
                    ui.painter().circle_filled(gc + Vec2::new(8.0, -8.0), 3.5, M3_PRIMARY);
                }
                if gear_resp.clicked() && !self.busy {
                    self.show_settings = !self.show_settings;
                    if self.show_settings {
                        self.show_info = false;
                        self.show_device_picker = false;
                    }
                }

                // Step dots
                let cur = self.step as usize;
                let mut dot_right = title_rect.right() - 98.0;
                for idx in (0..5).rev() {
                    let active = idx == cur;
                    let passed = idx < cur;
                    let color = if active {
                        M3_PRIMARY
                    } else if passed {
                        M3_GREEN
                    } else {
                        M3_SURFACE_HIGH
                    };
                    let w = if active { 22.0 } else { 8.0 };
                    let dot_rect = egui::Rect::from_min_size(
                        egui::pos2(dot_right - w, title_rect.center().y - 4.0),
                        Vec2::new(w, 8.0),
                    );
                    ui.painter().rect_filled(dot_rect, CornerRadius::same(4), color);
                    dot_right -= w + 6.0;
                }

                if self.demo_mode {
                    let demo_rect = egui::Rect::from_min_size(
                        egui::pos2(dot_right - 48.0, title_rect.center().y - 10.0),
                        Vec2::new(44.0, 20.0),
                    );
                    ui.painter().rect_filled(demo_rect, CornerRadius::same(10), M3_SECONDARY_CONTAINER);
                    ui.painter().text(
                        demo_rect.center(),
                        egui::Align2::CENTER_CENTER,
                        "DEMO",
                        FontId::proportional(10.0),
                        M3_PRIMARY,
                    );
                }

                ui.add_space(14.0);

                // Smooth slide animation between steps
                let anim_step = ctx.animate_value_with_time(
                    egui::Id::new("wizard_step_anim"),
                    self.step as usize as f32,
                    0.22,
                );
                let slide_dx = (self.step as usize as f32 - anim_step) * 32.0;

                let card_h = ui.available_height() - 56.0;
                let card_w = ui.available_width();
                let card_rect = egui::Rect::from_min_size(
                    ui.cursor().min + Vec2::new(slide_dx, 0.0),
                    Vec2::new(card_w, card_h.max(200.0)),
                );
                ui.allocate_exact_size(Vec2::new(card_w, card_h.max(200.0)), Sense::hover());
                let mut child_ui = ui.new_child(
                    egui::UiBuilder::new()
                        .max_rect(card_rect)
                        .layout(egui::Layout::top_down(egui::Align::Min)),
                );
                let mut inner_scroll_h = 0.0_f32;
                let visible_inner_h = (card_h - 44.0).max(160.0);
                egui::Frame::new()
                    .fill(M3_SURFACE_CONTAINER)
                    .stroke(Stroke::NONE)
                    .corner_radius(CornerRadius::same(24))
                    .inner_margin(egui::Margin::same(22))
                    .show(&mut child_ui, |ui| {
                        ui.set_width((card_w - 44.0).max(200.0));
                        ui.set_min_height(visible_inner_h);
                        egui::ScrollArea::vertical()
                            .id_salt("main_card_scroll")
                            .max_height(visible_inner_h)
                            .auto_shrink([false, true])
                            .show(ui, |ui| {
                                ui.set_width((card_w - 48.0).max(196.0));

                        if self.show_settings {
                            ui.label(
                                RichText::new(str.settings)
                                    .font(FontId::proportional(18.0))
                                    .strong()
                                    .color(M3_ON_SURFACE),
                            );
                            ui.add_space(6.0);

                            ui.label(RichText::new(str.language).font(FontId::proportional(12.5)).color(M3_ON_SURFACE_VARIANT));
                            ui.horizontal(|ui| {
                                for (lang_opt, lbl) in [
                                    (AppLang::System, str.lang_auto),
                                    (AppLang::En, str.lang_en),
                                    (AppLang::Ru, str.lang_ru),
                                ] {
                                    if m3_pill_button(ui, lbl, Vec2::new(118.0, 30.0), self.lang == lang_opt, true).clicked() {
                                        self.lang = lang_opt;
                                    }
                                }
                            });

                            ui.add_space(6.0);
                            egui::Frame::new()
                                .fill(M3_SURFACE)
                                .corner_radius(CornerRadius::same(16))
                                .inner_margin(egui::Margin::symmetric(14, 9))
                                .show(ui, |ui| {
                                    ui.horizontal(|ui| {
                                        ui.vertical(|ui| {
                                            ui.label(RichText::new(str.demo_mode).font(FontId::proportional(13.5)).strong().color(M3_ON_SURFACE));
                                            ui.label(RichText::new(str.demo_desc).font(FontId::proportional(11.5)).color(M3_ON_SURFACE_VARIANT));
                                        });
                                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                            let lbl = if self.demo_mode { "ON" } else { "OFF" };
                                            if m3_pill_button(ui, lbl, Vec2::new(66.0, 28.0), self.demo_mode, true).clicked() {
                                                self.demo_mode = !self.demo_mode;
                                                self.refresh_devices();
                                                if self.step == Step::CheckInCase {
                                                    self.start_monitor();
                                                }
                                            }
                                        });
                                    });
                                });

                            ui.add_space(6.0);
                            egui::Frame::new()
                                .fill(M3_SURFACE)
                                .corner_radius(CornerRadius::same(16))
                                .inner_margin(egui::Margin::symmetric(14, 9))
                                .show(ui, |ui| {
                                    ui.label(RichText::new(str.supported_devices).font(FontId::proportional(12.0)).color(M3_ON_SURFACE_VARIANT));
                                    ui.label(RichText::new("• HUAWEI FreeBuds Pro 5").font(FontId::proportional(12.5)).color(M3_ON_SURFACE));
                                    ui.label(RichText::new("• HUAWEI FreeClip 2").font(FontId::proportional(12.5)).color(M3_ON_SURFACE));
                                    ui.add_space(4.0);
                                    ui.horizontal(|ui| {
                                        ui.label(RichText::new(str.version).font(FontId::proportional(12.0)).color(M3_ON_SURFACE_VARIANT));
                                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                            match &self.update_state {
                                                UpdateState::Checking => {
                                                    ui.label(RichText::new(str.checking_updates).font(FontId::proportional(11.5)).color(M3_ON_SURFACE_VARIANT));
                                                }
                                                UpdateState::Available { version, url } => {
                                                    let url_owned = url.clone();
                                                    if ui.add(egui::Label::new(RichText::new((str.update_available)(version)).font(FontId::proportional(11.5)).strong().color(M3_PRIMARY)).sense(Sense::click())).clicked() {
                                                        ctx.open_url(egui::OpenUrl::new_tab(url_owned));
                                                    }
                                                }
                                                UpdateState::UpToDate => {
                                                    if ui.add(egui::Label::new(RichText::new(str.up_to_date).font(FontId::proportional(11.5)).color(M3_GREEN)).sense(Sense::click())).clicked() {
                                                        self.start_update_check();
                                                    }
                                                }
                                                UpdateState::Idle | UpdateState::Failed => {
                                                    let (lbl, col) = if matches!(self.update_state, UpdateState::Failed) {
                                                        (str.update_check_failed, M3_AMBER)
                                                    } else {
                                                        (str.check_updates, M3_PRIMARY)
                                                    };
                                                    if ui.add(egui::Label::new(RichText::new(lbl).font(FontId::proportional(11.5)).strong().color(col)).sense(Sense::click())).clicked() {
                                                        self.start_update_check();
                                                    }
                                                }
                                            }
                                            ui.add_space(6.0);
                                            ui.label(RichText::new(format!("v{APP_VERSION}")).font(FontId::proportional(12.0)).color(M3_ON_SURFACE));
                                        });
                                    });
                                    ui.horizontal(|ui| {
                                        ui.label(RichText::new(str.telegram).font(FontId::proportional(12.0)).color(M3_ON_SURFACE_VARIANT));
                                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                            if ui.add(egui::Label::new(RichText::new("@yardev_code").font(FontId::proportional(12.5)).strong().color(M3_PRIMARY)).sense(Sense::click())).clicked() {
                                                ctx.open_url(egui::OpenUrl::new_tab(TG_URL));
                                            }
                                        });
                                    });
                                });
                        } else if self.show_device_picker {
                            ui.label(
                                RichText::new(str.select_device_title)
                                    .font(FontId::proportional(18.0))
                                    .strong()
                                    .color(M3_ON_SURFACE),
                            );
                            ui.add_space(10.0);
                            let mut picked: Option<usize> = None;
                            egui::ScrollArea::vertical()
                                .max_height((card_h - 90.0).max(160.0))
                                .show(ui, |ui| {
                                    for (idx, dev) in self.devices.iter().enumerate() {
                                        if idx > 0 {
                                            ui.add_space(6.0);
                                        }
                                        let selected = idx == self.selected_idx;
                                        let verified = is_verified_model(&dev.name);
                                        let border = if selected {
                                            Stroke::new(1.5_f32, M3_PRIMARY)
                                        } else {
                                            Stroke::new(1.0_f32, M3_OUTLINE)
                                        };
                                        let frame_resp = egui::Frame::new()
                                            .fill(if selected { M3_SURFACE_HIGH } else { M3_SURFACE })
                                            .stroke(border)
                                            .corner_radius(CornerRadius::same(14))
                                            .inner_margin(egui::Margin::symmetric(14, 10))
                                            .show(ui, |ui| {
                                                ui.set_width((card_w - 72.0).max(180.0));
                                                ui.horizontal(|ui| {
                                                    ui.vertical(|ui| {
                                                        ui.label(
                                                            RichText::new(&dev.name)
                                                                .font(FontId::proportional(14.0))
                                                                .strong()
                                                                .color(M3_ON_SURFACE),
                                                        );
                                                        ui.label(
                                                            RichText::new(&dev.mac)
                                                                .font(FontId::proportional(11.5))
                                                                .color(M3_ON_SURFACE_VARIANT),
                                                        );
                                                    });
                                                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                                        if dev.connected {
                                                            m3_badge(ui, "Connected", Color32::from_rgb(28, 62, 46), M3_GREEN);
                                                        } else {
                                                            m3_badge(ui, "Standby", Color32::from_rgb(66, 52, 26), M3_AMBER);
                                                        }
                                                        if !verified {
                                                            ui.add_space(6.0);
                                                            ui.label(RichText::new("⚠").color(M3_AMBER));
                                                        }
                                                    });
                                                });
                                            })
                                            .response;
                                        let click_resp = ui.interact(
                                            frame_resp.rect,
                                            ui.id().with(("dev_pick", idx)),
                                            Sense::click(),
                                        );
                                        if click_resp.clicked() {
                                            picked = Some(idx);
                                        }
                                    }
                                });
                            if let Some(i) = picked {
                                self.selected_idx = i;
                                self.show_device_picker = false;
                            }
                        } else if self.show_info {
                            ui.label(
                                RichText::new(str.info_title)
                                    .font(FontId::proportional(18.0))
                                    .strong()
                                    .color(M3_ON_SURFACE),
                            );
                            ui.add_space(8.0);
                            egui::ScrollArea::vertical()
                                .max_height((card_h - 90.0).max(160.0))
                                .show(ui, |ui| {
                                    for (idx, (title, body)) in str.info_items.iter().enumerate() {
                                        if idx > 0 {
                                            ui.add_space(6.0);
                                        }
                                        egui::Frame::new()
                                            .fill(M3_SURFACE)
                                            .corner_radius(CornerRadius::same(14))
                                            .inner_margin(egui::Margin::symmetric(14, 10))
                                            .show(ui, |ui| {
                                                ui.set_width((card_w - 72.0).max(180.0));
                                                ui.label(
                                                    RichText::new(*title)
                                                        .font(FontId::proportional(13.5))
                                                        .strong()
                                                        .color(M3_PRIMARY),
                                                );
                                                ui.add_space(2.0);
                                                ui.label(
                                                    RichText::new(*body)
                                                        .font(FontId::proportional(12.0))
                                                        .color(M3_ON_SURFACE_VARIANT),
                                                );
                                            });
                                    }
                                });
                        } else if link_lost {
                            ui.add_space(48.0);
                            ui.vertical_centered(|ui| {
                                ui.add(egui::Spinner::new().size(36.0).color(M3_PRIMARY));
                                ui.add_space(16.0);
                                ui.label(
                                    RichText::new(str.reconnecting_title)
                                        .font(FontId::proportional(19.0))
                                        .strong()
                                        .color(M3_ON_SURFACE),
                                );
                                ui.add_space(6.0);
                                ui.label(
                                    RichText::new(str.reconnecting_desc)
                                        .font(FontId::proportional(13.0))
                                        .color(M3_ON_SURFACE_VARIANT),
                                );
                                ui.add_space(22.0);
                                if m3_pill_button(ui, str.cancel, Vec2::new(140.0, 40.0), false, true).clicked() {
                                    self.stop_monitor();
                                    self.preview.stop();
                                    self.case_status = None;
                                    self.monitor_error = None;
                                    self.box_tone = None;
                                    self.hub_error = None;
                                    self.hub_loading = false;
                                    self.hub_saving = false;
                                    self.step = Step::ConnectEarbuds;
                                }
                            });
                        } else {
                        match self.step {
                            Step::CaseHub => {
                                ui.label(
                                    RichText::new(str.hub_title)
                                        .font(FontId::proportional(18.0))
                                        .strong()
                                        .color(M3_ON_SURFACE),
                                );
                                ui.add_space(10.0);
                                if self.hub_loading {
                                    ui.add_space(24.0);
                                    ui.vertical_centered(|ui| {
                                        ui.spinner();
                                        ui.add_space(8.0);
                                        ui.label(RichText::new(str.hub_loading).font(FontId::proportional(13.5)).color(M3_ON_SURFACE_VARIANT));
                                    });
                                } else if let Some(mut st) = self.box_tone {
                                    // Master/Lid open toggle card
                                    let is_on = st.master_enabled && st.lid_enabled;
                                    egui::Frame::new()
                                        .fill(M3_SURFACE)
                                        .corner_radius(CornerRadius::same(16))
                                        .inner_margin(egui::Margin::symmetric(14, 10))
                                        .show(ui, |ui| {
                                            ui.horizontal(|ui| {
                                                ui.vertical(|ui| {
                                                    ui.label(RichText::new(str.hub_sound_switch).font(FontId::proportional(14.0)).strong().color(M3_ON_SURFACE));
                                                    ui.label(RichText::new(str.hub_sound_desc).font(FontId::proportional(11.5)).color(M3_ON_SURFACE_VARIANT));
                                                });
                                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                                    let lbl = if is_on { "ON" } else { "OFF" };
                                                    if m3_pill_button(ui, lbl, Vec2::new(66.0, 28.0), is_on, !self.hub_saving).clicked() {
                                                        let next_on = !is_on;
                                                        st.master_enabled = next_on;
                                                        st.lid_enabled = next_on;
                                                        self.save_hub_state(st);
                                                    }
                                                });
                                            });
                                        });
                                    ui.add_space(8.0);
                                    // Volume slider card
                                    egui::Frame::new()
                                        .fill(M3_SURFACE)
                                        .corner_radius(CornerRadius::same(16))
                                        .inner_margin(egui::Margin::symmetric(14, 10))
                                        .show(ui, |ui| {
                                            ui.horizontal(|ui| {
                                                ui.label(RichText::new(str.hub_volume).font(FontId::proportional(13.5)).strong().color(M3_ON_SURFACE));
                                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                                    ui.label(RichText::new(format!("{}/15", self.hub_volume_draft)).font(FontId::proportional(12.5)).color(M3_PRIMARY));
                                                });
                                            });
                                            let mut vol = self.hub_volume_draft;
                                            let s_resp = ui.add_enabled(
                                                !self.hub_saving && is_on,
                                                egui::Slider::new(&mut vol, 0..=15).show_value(false),
                                            );
                                            self.hub_volume_draft = vol;
                                            if (s_resp.drag_stopped() || (s_resp.changed() && !ui.input(|i| i.pointer.any_down())))
                                                && vol != st.volume
                                            {
                                                st.volume = vol;
                                                self.save_hub_state(st);
                                            }
                                        });
                                    ui.add_space(12.0);
                                    ui.horizontal(|ui| {
                                        if m3_pill_button(ui, str.hub_upload_custom, Vec2::new(220.0, 38.0), true, !self.hub_saving).clicked() {
                                            self.step = Step::SelectAudio;
                                        }
                                        if let Some(t) = self.hub_saved_at {
                                            if t.elapsed() < Duration::from_secs(2) {
                                                ui.label(RichText::new(str.hub_saved).font(FontId::proportional(12.5)).color(M3_GREEN));
                                            }
                                        }
                                    });
                                    if let Some(err) = &self.hub_error {
                                        ui.add_space(4.0);
                                        ui.label(RichText::new(err).font(FontId::proportional(12.0)).color(M3_RED));
                                    }
                                } else {
                                    egui::Frame::new()
                                        .fill(M3_SURFACE)
                                        .corner_radius(CornerRadius::same(16))
                                        .inner_margin(egui::Margin::same(16))
                                        .show(ui, |ui| {
                                            ui.label(RichText::new(str.hub_error).font(FontId::proportional(14.0)).strong().color(M3_AMBER));
                                            if let Some(err) = &self.hub_error {
                                                ui.add_space(4.0);
                                                ui.label(RichText::new(err).font(FontId::proportional(12.0)).color(M3_ON_SURFACE_VARIANT));
                                            }
                                        });
                                    ui.add_space(10.0);
                                    if m3_pill_button(ui, str.hub_retry, Vec2::new(120.0, 36.0), true, true).clicked() {
                                        self.start_load_hub();
                                    }
                                }
                            }
                            Step::SelectAudio => {
                                ui.label(
                                    RichText::new(str.choose_sound)
                                        .font(FontId::proportional(18.0))
                                        .strong()
                                        .color(M3_ON_SURFACE),
                                );
                                ui.add_space(14.0);

                                let mut want_pick = false;
                                if let Some(audio) = &self.loaded_audio {
                                    let total = audio.duration_secs();
                                    let max_dur = (total - self.start_sec).min(MAX_CLIP_SECS).max(0.1);
                                    if self.duration_sec > max_dur {
                                        self.duration_sec = max_dur;
                                    }

                                    let (pcm_i16, pcm_bytes) = process_clip(
                                        audio,
                                        self.start_sec,
                                        self.duration_sec,
                                        true,
                                        0.0,
                                    );

                                    let name = self
                                        .file_path
                                        .as_ref()
                                        .and_then(|p| p.file_name())
                                        .and_then(|n| n.to_str())
                                        .unwrap_or("audio");

                                    ui.horizontal(|ui| {
                                        ui.label(
                                            RichText::new(name)
                                                .font(FontId::proportional(15.0))
                                                .strong()
                                                .color(M3_PRIMARY),
                                        );
                                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                            ui.label(
                                                RichText::new(format!(
                                                    "{:.1} / 187.5 KB  |  {:.2}s",
                                                    pcm_bytes.len() as f32 / 1024.0,
                                                    pcm_i16.len() as f32 / TARGET_SAMPLE_RATE as f32
                                                ))
                                                .font(FontId::proportional(12.5))
                                                .color(M3_ON_SURFACE_VARIANT),
                                            );
                                        });
                                    });

                                    ui.add_space(8.0);

                                    let wave_w = ui.available_width();
                                    let (rect, resp) = ui.allocate_exact_size(Vec2::new(wave_w, 108.0), Sense::click_and_drag());
                                    let inner = rect.shrink2(Vec2::new(10.0, 12.0));
                                    let end_sec = (self.start_sec + self.duration_sec).min(total);
                                    let sec_to_x = |s: f32| -> f32 {
                                        if total <= 0.0 {
                                            inner.left()
                                        } else {
                                            inner.left() + (s / total).clamp(0.0, 1.0) * inner.width()
                                        }
                                    };
                                    let x_to_sec = |x: f32| -> f32 {
                                        if inner.width() <= 0.0 {
                                            0.0
                                        } else {
                                            ((x - inner.left()) / inner.width()).clamp(0.0, 1.0) * total
                                        }
                                    };

                                    let sel_left = sec_to_x(self.start_sec);
                                    let sel_right = sec_to_x(end_sec).max(sel_left + 8.0);
                                    let handle_hit = 10.0_f32;

                                    if !self.show_settings && !self.show_info {
                                        if let Some(pos) = ctx.pointer_hover_pos() {
                                            if rect.contains(pos) {
                                                if (pos.x - sel_left).abs() <= handle_hit
                                                    || (pos.x - sel_right).abs() <= handle_hit
                                                {
                                                    ctx.set_cursor_icon(egui::CursorIcon::ResizeHorizontal);
                                                } else if pos.x > sel_left && pos.x < sel_right {
                                                    ctx.set_cursor_icon(egui::CursorIcon::Grab);
                                                }
                                            }
                                        }

                                        if resp.drag_started() {
                                            if let Some(pos) = resp.interact_pointer_pos() {
                                                if (pos.x - sel_left).abs() <= handle_hit {
                                                    self.drag_mode = Some(DragMode::Left);
                                                } else if (pos.x - sel_right).abs() <= handle_hit {
                                                    self.drag_mode = Some(DragMode::Right);
                                                } else if pos.x > sel_left && pos.x < sel_right {
                                                    let click_sec = x_to_sec(pos.x);
                                                    self.drag_mode = Some(DragMode::Move {
                                                        anchor_offset_sec: click_sec - self.start_sec,
                                                    });
                                                } else {
                                                    let click_sec = x_to_sec(pos.x);
                                                    let max_s = (total - self.duration_sec).max(0.0);
                                                    self.start_sec = (click_sec - self.duration_sec * 0.5).clamp(0.0, max_s);
                                                    self.drag_mode = Some(DragMode::Move {
                                                        anchor_offset_sec: click_sec - self.start_sec,
                                                    });
                                                }
                                            }
                                        }

                                        if resp.dragged() {
                                            if let (Some(mode), Some(pos)) = (self.drag_mode, resp.interact_pointer_pos()) {
                                                let t = x_to_sec(pos.x);
                                                match mode {
                                                    DragMode::Left => {
                                                        let cur_end = (self.start_sec + self.duration_sec).min(total);
                                                        let min_s = (cur_end - MAX_CLIP_SECS).max(0.0);
                                                        let max_s = (cur_end - 0.1).max(0.0);
                                                        let new_s = t.clamp(min_s, max_s);
                                                        self.start_sec = new_s;
                                                        self.duration_sec = (cur_end - new_s).clamp(0.1, MAX_CLIP_SECS);
                                                    }
                                                    DragMode::Right => {
                                                        let min_e = (self.start_sec + 0.1).min(total);
                                                        let max_e = (self.start_sec + MAX_CLIP_SECS).min(total);
                                                        let new_e = t.clamp(min_e, max_e);
                                                        self.duration_sec = (new_e - self.start_sec).clamp(0.1, MAX_CLIP_SECS);
                                                    }
                                                    DragMode::Move { anchor_offset_sec } => {
                                                        let max_s = (total - self.duration_sec).max(0.0);
                                                        self.start_sec = (t - anchor_offset_sec).clamp(0.0, max_s);
                                                    }
                                                }
                                            }
                                        }

                                        if resp.drag_stopped() {
                                            self.drag_mode = None;
                                        }
                                    }

                                    let wp = ui.painter_at(rect);
                                    wp.rect_filled(rect, CornerRadius::same(16), M3_SURFACE);

                                    let samples = &audio.mono_samples;
                                    if !samples.is_empty() {
                                        let bar_w = 3.0_f32;
                                        let gap = 2.0_f32;
                                        let stride = bar_w + gap;
                                        let bars = ((inner.width() / stride).floor() as usize).max(1);
                                        let step = (samples.len() / bars).max(1);
                                        let mid_y = inner.center().y;
                                        let half_h = inner.height() * 0.44;
                                        let norm_peak = samples
                                            .iter()
                                            .step_by((samples.len() / 2000).max(1))
                                            .map(|s| s.abs())
                                            .fold(0.0_f32, f32::max)
                                            .max(0.05);

                                        for b in 0..bars {
                                            let i0 = b * step;
                                            let i1 = (i0 + step).min(samples.len());
                                            if i0 >= i1 {
                                                break;
                                            }
                                            let peak = samples[i0..i1]
                                                .iter()
                                                .map(|s| s.abs())
                                                .fold(0.0_f32, f32::max)
                                                / norm_peak;
                                            let h = (peak.clamp(0.0, 1.0) * half_h).max(2.0);
                                            let x = inner.left() + b as f32 * stride;
                                            let bar_rect = egui::Rect::from_min_max(
                                                egui::pos2(x, mid_y - h),
                                                egui::pos2(x + bar_w, mid_y + h),
                                            );
                                            let in_sel = x + bar_w * 0.5 >= sel_left && x + bar_w * 0.5 <= sel_right;
                                            let bar_col = if in_sel { M3_PRIMARY } else { M3_OUTLINE };
                                            wp.rect_filled(bar_rect, CornerRadius::same(2), bar_col);
                                        }
                                    }

                                    let sel_rect = egui::Rect::from_min_max(
                                        egui::pos2(sel_left, rect.top() + 4.0),
                                        egui::pos2(sel_right, rect.bottom() - 4.0),
                                    );
                                    wp.rect_filled(
                                        sel_rect,
                                        CornerRadius::same(10),
                                        Color32::from_rgba_unmultiplied(208, 188, 255, 24),
                                    );
                                    wp.rect_stroke(
                                        sel_rect,
                                        CornerRadius::same(10),
                                        Stroke::new(1.8_f32, M3_PRIMARY),
                                        egui::StrokeKind::Inside,
                                    );

                                    for hx in [sel_left, sel_right] {
                                        let h_rect = egui::Rect::from_center_size(
                                            egui::pos2(hx, rect.center().y),
                                            Vec2::new(8.0, 38.0),
                                        );
                                        wp.rect_filled(h_rect, CornerRadius::same(4), M3_PRIMARY);
                                        wp.line_segment(
                                            [
                                                egui::pos2(hx, rect.center().y - 8.0),
                                                egui::pos2(hx, rect.center().y + 8.0),
                                            ],
                                            Stroke::new(1.5_f32, M3_ON_PRIMARY),
                                        );
                                    }

                                    ui.add_space(8.0);

                                    ui.horizontal(|ui| {
                                        ui.label(
                                            RichText::new(format!("{:.2}s  -  {:.2}s", self.start_sec, end_sec))
                                                .font(FontId::proportional(13.0))
                                                .color(M3_ON_SURFACE),
                                        );
                                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                            ui.label(
                                                RichText::new(str.drag_to_trim)
                                                    .font(FontId::proportional(12.0))
                                                    .color(M3_ON_SURFACE_VARIANT),
                                            );
                                        });
                                    });

                                    ui.add_space(12.0);
                                    ui.horizontal(|ui| {
                                        if m3_pill_button(ui, str.preview, Vec2::new(104.0, 38.0), false, true).clicked() {
                                            self.preview.play(pcm_i16, TARGET_SAMPLE_RATE);
                                        }
                                        if m3_pill_button(ui, str.stop, Vec2::new(82.0, 38.0), false, true).clicked() {
                                            self.preview.stop();
                                        }
                                        if m3_pill_button(ui, str.change_file, Vec2::new(124.0, 38.0), false, true).clicked() {
                                            want_pick = true;
                                        }
                                    });
                                } else {
                                    let drop_w = ui.available_width();
                                    let (drop_rect, resp) = ui.allocate_exact_size(Vec2::new(drop_w, 180.0), Sense::click());
                                    let fill = if resp.hovered() { M3_SURFACE_HIGH } else { M3_SURFACE };
                                    let p = ui.painter();
                                    p.rect_filled(drop_rect, CornerRadius::same(18), fill);
                                    p.text(
                                        drop_rect.center() - Vec2::new(0.0, 10.0),
                                        egui::Align2::CENTER_CENTER,
                                        str.drop_audio_here,
                                        FontId::proportional(16.0),
                                        M3_ON_SURFACE,
                                    );
                                    p.text(
                                        drop_rect.center() + Vec2::new(0.0, 14.0),
                                        egui::Align2::CENTER_CENTER,
                                        str.supported_formats,
                                        FontId::proportional(12.5),
                                        M3_ON_SURFACE_VARIANT,
                                    );
                                    if resp.clicked() {
                                        want_pick = true;
                                    }
                                }
                                if want_pick {
                                    self.pick_file();
                                }
                            }

                            Step::ConnectEarbuds => {
                                ui.label(
                                    RichText::new(str.connect_title)
                                        .font(FontId::proportional(18.0))
                                        .strong()
                                        .color(M3_ON_SURFACE),
                                );
                                ui.add_space(14.0);

                                if let Some(dev) = self.devices.get(self.selected_idx) {
                                    egui::Frame::new()
                                        .fill(M3_SURFACE)
                                        .corner_radius(CornerRadius::same(18))
                                        .inner_margin(egui::Margin::same(18))
                                        .show(ui, |ui| {
                                            ui.horizontal(|ui| {
                                                ui.vertical(|ui| {
                                                    ui.label(
                                                        RichText::new(&dev.name)
                                                            .font(FontId::proportional(16.5))
                                                            .strong()
                                                            .color(M3_ON_SURFACE),
                                                    );
                                                    ui.add_space(4.0);
                                                    ui.label(
                                                        RichText::new(&dev.mac)
                                                            .font(FontId::proportional(12.5))
                                                            .color(M3_ON_SURFACE_VARIANT),
                                                    );
                                                });
                                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                                    if dev.connected {
                                                        m3_badge(ui, "Connected", Color32::from_rgb(28, 62, 46), M3_GREEN);
                                                    } else {
                                                        m3_badge(ui, "Standby", Color32::from_rgb(66, 52, 26), M3_AMBER);
                                                    }
                                                });
                                            });
                                        });

                                    ui.add_space(12.0);
                                    if !dev.connected {
                                        ui.label(
                                            RichText::new(str.open_case_connect)
                                                .font(FontId::proportional(13.0))
                                                .color(M3_AMBER),
                                        );
                                    } else {
                                        ui.label(
                                            RichText::new(str.connected_ready)
                                                .font(FontId::proportional(13.0))
                                                .color(M3_ON_SURFACE_VARIANT),
                                        );
                                    }
                                    if !is_verified_model(&dev.name) {
                                        ui.add_space(8.0);
                                        egui::Frame::new()
                                            .fill(Color32::from_rgb(56, 44, 22))
                                            .stroke(Stroke::new(1.0_f32, M3_AMBER))
                                            .corner_radius(CornerRadius::same(12))
                                            .inner_margin(egui::Margin::symmetric(12, 8))
                                            .show(ui, |ui| {
                                                ui.label(
                                                    RichText::new(str.unsupported_model_warning)
                                                        .font(FontId::proportional(12.0))
                                                        .color(M3_AMBER),
                                                );
                                            });
                                    }
                                } else {
                                    egui::Frame::new()
                                        .fill(M3_SURFACE)
                                        .corner_radius(CornerRadius::same(18))
                                        .inner_margin(egui::Margin::same(18))
                                        .show(ui, |ui| {
                                            ui.label(
                                                RichText::new(str.no_freebuds)
                                                    .font(FontId::proportional(16.0))
                                                    .strong()
                                                    .color(M3_AMBER),
                                            );
                                            ui.add_space(4.0);
                                            ui.label(
                                                RichText::new(str.pair_first)
                                                    .font(FontId::proportional(13.0))
                                                    .color(M3_ON_SURFACE_VARIANT),
                                            );
                                        });
                                }

                                ui.add_space(18.0);
                                ui.horizontal(|ui| {
                                    if m3_pill_button(ui, str.refresh, Vec2::new(110.0, 38.0), false, true).clicked() {
                                        self.refresh_devices();
                                    }
                                    if self.devices.len() > 1 {
                                        if m3_pill_button(ui, str.switch_device, Vec2::new(130.0, 38.0), false, true).clicked() {
                                            self.show_device_picker = true;
                                        }
                                    }
                                });
                                ui.add_space(12.0);
                                egui::Frame::new()
                                    .fill(M3_SURFACE)
                                    .corner_radius(CornerRadius::same(14))
                                    .inner_margin(egui::Margin::symmetric(14, 10))
                                    .show(ui, |ui| {
                                        ui.label(
                                            RichText::new(str.close_other_apps_hint)
                                                .font(FontId::proportional(12.0))
                                                .color(M3_ON_SURFACE_VARIANT),
                                        );
                                    });
                            }

                            Step::CheckInCase => {
                                if self.monitor_rx.is_some() {
                                    ctx.request_repaint_after(Duration::from_millis(250));
                                }
                                ui.label(
                                    RichText::new(str.check_case_title)
                                        .font(FontId::proportional(18.0))
                                        .strong()
                                        .color(M3_ON_SURFACE),
                                );
                                ui.add_space(14.0);

                                let st = self.case_status;
                                let mut toggle_left = false;
                                let mut toggle_right = false;

                                ui.columns(2, |cols| {
                                    for (idx, (side_name, side_char)) in
                                        [(str.left_earbud, "L"), (str.right_earbud, "R")]
                                            .into_iter()
                                            .enumerate()
                                    {
                                        let in_case = st.map(|s| if idx == 0 { s.left_in_case } else { s.right_in_case });
                                        let pct = st.map(|s| if idx == 0 { s.left_pct } else { s.right_pct });

                                        let (bg, border_col, badge_bg, badge_fg, status_text) = match in_case {
                                            Some(true) => (
                                                Color32::from_rgb(22, 36, 30),
                                                M3_GREEN,
                                                Color32::from_rgb(28, 62, 46),
                                                M3_GREEN,
                                                format!("{} ({}%)", str.in_case, pct.unwrap_or(100)),
                                            ),
                                            Some(false) => (
                                                Color32::from_rgb(44, 24, 28),
                                                M3_RED,
                                                Color32::from_rgb(74, 34, 38),
                                                M3_RED,
                                                str.put_back.to_string(),
                                            ),
                                            None => (
                                                M3_SURFACE,
                                                M3_OUTLINE,
                                                M3_SURFACE_HIGH,
                                                M3_ON_SURFACE_VARIANT,
                                                str.checking.to_string(),
                                            ),
                                        };

                                        let col_ui = &mut cols[idx];
                                        let w = col_ui.available_width();
                                        let frame_resp = egui::Frame::new()
                                            .fill(bg)
                                            .stroke(Stroke::new(1.5_f32, border_col))
                                            .corner_radius(CornerRadius::same(20))
                                            .inner_margin(egui::Margin::same(16))
                                            .show(col_ui, |ui| {
                                                ui.set_width((w - 32.0).max(120.0));
                                                ui.set_min_height(140.0);
                                                ui.vertical_centered(|ui| {
                                                    ui.add_space(10.0);
                                                    ui.label(
                                                        RichText::new(side_char)
                                                            .font(FontId::proportional(38.0))
                                                            .strong()
                                                            .color(border_col),
                                                    );
                                                    ui.add_space(4.0);
                                                    ui.label(
                                                        RichText::new(side_name)
                                                            .font(FontId::proportional(13.0))
                                                            .color(M3_ON_SURFACE_VARIANT),
                                                    );
                                                    ui.add_space(12.0);
                                                    m3_badge(ui, &status_text, badge_bg, badge_fg);
                                                });
                                            })
                                            .response;

                                        if self.demo_mode && frame_resp.interact(Sense::click()).clicked() {
                                            if idx == 0 {
                                                toggle_left = true;
                                            } else {
                                                toggle_right = true;
                                            }
                                        }
                                    }
                                });

                                if let Some(cs) = &mut self.case_status {
                                    if toggle_left {
                                        cs.left_in_case = !cs.left_in_case;
                                    }
                                    if toggle_right {
                                        cs.right_in_case = !cs.right_in_case;
                                    }
                                }

                                ui.add_space(12.0);
                                if let Some(s) = st {
                                    if s.left_in_case && s.right_in_case {
                                        let msg = if self.demo_mode {
                                            str.both_inside_demo
                                        } else {
                                            str.both_inside_ready
                                        };
                                        ui.label(RichText::new(msg).font(FontId::proportional(13.0)).color(M3_GREEN));
                                    } else if !s.left_in_case && !s.right_in_case {
                                        ui.label(RichText::new(str.put_both_back).font(FontId::proportional(13.0)).color(M3_RED));
                                    } else if !s.left_in_case {
                                        ui.label(RichText::new(str.put_left_back).font(FontId::proportional(13.0)).color(M3_RED));
                                    } else {
                                        ui.label(RichText::new(str.put_right_back).font(FontId::proportional(13.0)).color(M3_RED));
                                    }
                                } else if let Some(err) = &self.monitor_error {
                                    ui.label(RichText::new(format!("Waiting... ({err})")).font(FontId::proportional(12.5)).color(M3_AMBER));
                                } else {
                                    ui.label(RichText::new(str.checking_case).font(FontId::proportional(13.0)).color(M3_AMBER));
                                }
                            }

                            Step::Flash => {
                                let t = ctx.input(|i| i.time);
                                ctx.request_repaint_after(Duration::from_millis(if self.busy { 16 } else { 33 }));

                                let smooth_progress = ctx.animate_value_with_time(
                                    egui::Id::new("flash_ring_progress"),
                                    self.progress as f32 / 100.0,
                                    0.18,
                                );

                                let stage_w = ui.available_width();
                                let (stage_rect, _) = ui.allocate_exact_size(Vec2::new(stage_w, 178.0), Sense::hover());
                                let sp = ui.painter_at(stage_rect);
                                let center = stage_rect.center();
                                let base_r = 52.0_f32;

                                // Expanding soundwave ripples
                                if self.busy || !self.done {
                                    let wave_col = if self.status_error { M3_RED } else { M3_PRIMARY };
                                    let speed = if self.busy { 0.85 } else { 0.4 };
                                    for offset in [0.0_f64, 0.5_f64] {
                                        let p = ((t * speed + offset) % 1.0) as f32;
                                        let r = base_r + 8.0 + p * 28.0;
                                        let alpha = ((1.0 - p) * (if self.busy { 95.0 } else { 40.0 })) as u8;
                                        sp.circle_stroke(
                                            center,
                                            r,
                                            Stroke::new(1.8_f32, Color32::from_rgba_unmultiplied(wave_col.r(), wave_col.g(), wave_col.b(), alpha)),
                                        );
                                    }
                                } else {
                                    sp.circle_filled(
                                        center,
                                        base_r + 22.0,
                                        Color32::from_rgba_unmultiplied(129, 212, 168, 30),
                                    );
                                }

                                // Inner disc & track ring
                                sp.circle_filled(center, base_r, M3_SURFACE);
                                sp.circle_stroke(center, base_r, Stroke::new(5.0_f32, M3_SURFACE_HIGH));

                                if self.done {
                                    sp.circle_stroke(center, base_r, Stroke::new(5.0_f32, M3_GREEN));
                                    sp.line_segment(
                                        [center + Vec2::new(-16.0, 2.0), center + Vec2::new(-4.0, 14.0)],
                                        Stroke::new(3.8_f32, M3_GREEN),
                                    );
                                    sp.line_segment(
                                        [center + Vec2::new(-4.0, 14.0), center + Vec2::new(18.0, -11.0)],
                                        Stroke::new(3.8_f32, M3_GREEN),
                                    );
                                } else {
                                    if self.busy && smooth_progress > 0.01 {
                                        let steps = (smooth_progress * 72.0).ceil() as usize;
                                        let mut arc_pts = Vec::with_capacity(steps + 1);
                                        for i in 0..=steps {
                                            let a = -std::f32::consts::FRAC_PI_2
                                                + (i as f32 / steps.max(1) as f32) * smooth_progress * std::f32::consts::TAU;
                                            arc_pts.push(center + Vec2::new(a.cos() * base_r, a.sin() * base_r));
                                        }
                                        if arc_pts.len() >= 2 {
                                            sp.add(egui::Shape::line(arc_pts, Stroke::new(5.0_f32, M3_PRIMARY)));
                                        }
                                        // Highlight dot at arc head
                                        let head_a = -std::f32::consts::FRAC_PI_2 + smooth_progress * std::f32::consts::TAU;
                                        sp.circle_filled(
                                            center + Vec2::new(head_a.cos() * base_r, head_a.sin() * base_r),
                                            4.0,
                                            M3_TERTIARY,
                                        );
                                    }

                                    if self.busy {
                                        sp.text(
                                            center,
                                            egui::Align2::CENTER_CENTER,
                                            format!("{}%", self.progress),
                                            FontId::proportional(22.0),
                                            M3_PRIMARY,
                                        );
                                    } else {
                                        let arrow_col = if self.status_error { M3_RED } else { M3_PRIMARY };
                                        sp.line_segment(
                                            [center + Vec2::new(0.0, 14.0), center + Vec2::new(0.0, -13.0)],
                                            Stroke::new(3.0_f32, arrow_col),
                                        );
                                        sp.line_segment(
                                            [center + Vec2::new(-10.0, -2.0), center + Vec2::new(0.0, -14.0)],
                                            Stroke::new(3.0_f32, arrow_col),
                                        );
                                        sp.line_segment(
                                            [center + Vec2::new(10.0, -2.0), center + Vec2::new(0.0, -14.0)],
                                            Stroke::new(3.0_f32, arrow_col),
                                        );
                                    }
                                }

                                ui.add_space(4.0);

                                ui.vertical_centered(|ui| {
                                    if self.status_error {
                                        ui.label(RichText::new(&self.status).font(FontId::proportional(13.0)).color(M3_RED));
                                    } else if self.done {
                                        ui.label(
                                            RichText::new(str.flash_done)
                                                .font(FontId::proportional(15.0))
                                                .strong()
                                                .color(M3_GREEN),
                                        );
                                    } else if self.busy {
                                        ui.label(
                                            RichText::new(str.flash_uploading)
                                                .font(FontId::proportional(13.5))
                                                .color(M3_ON_SURFACE_VARIANT),
                                        );
                                    } else {
                                        ui.label(
                                            RichText::new(str.flash_ready)
                                                .font(FontId::proportional(14.0))
                                                .color(M3_ON_SURFACE_VARIANT),
                                        );
                                    }

                                    ui.add_space(12.0);

                                    let selected_mac = self.devices.get(self.selected_idx).map(|d| d.mac.clone());
                                    let can_flash = !self.busy
                                        && self.loaded_audio.is_some()
                                        && selected_mac.is_some();

                                    if self.done && !self.busy {
                                        ui.horizontal(|ui| {
                                            if m3_pill_button(ui, str.back_to_hub, Vec2::new(160.0, 42.0), false, true).clicked() {
                                                self.done = false;
                                                self.progress = 0;
                                                self.status.clear();
                                                self.start_load_hub();
                                                self.step = Step::CaseHub;
                                            }
                                            ui.add_space(8.0);
                                            if m3_pill_button(ui, str.flash_another, Vec2::new(170.0, 42.0), true, true).clicked() {
                                                self.step = Step::SelectAudio;
                                                self.done = false;
                                                self.progress = 0;
                                                self.status.clear();
                                            }
                                        });
                                    } else if !self.busy {
                                        if m3_pill_button(ui, str.flash_btn, Vec2::new(170.0, 42.0), true, can_flash).clicked() {
                                            self.preview.stop();
                                            if let (Some(audio), Some(mac)) = (&self.loaded_audio, selected_mac) {
                                                let (_, pcm_bytes) = process_clip(audio, self.start_sec, self.duration_sec, true, 0.0);
                                                let name = self.tone_name.clone();
                                                let target_vol = self.box_tone.map(|s| s.volume).unwrap_or(15);
                                                let (tx, rx) = mpsc::channel();
                                                self.rx = Some(rx);
                                                self.busy = true;
                                                self.done = false;
                                                self.progress = 0;
                                                self.status_error = false;
                                                let demo = self.demo_mode;
                                                thread::spawn(move || {
                                                    let res = if demo {
                                                        for pct in (4..=100).step_by(4) {
                                                            let _ = tx.send(WorkerEvent::Progress(pct, format!("Uploading... {pct}%")));
                                                            thread::sleep(Duration::from_millis(75));
                                                        }
                                                        Ok(())
                                                    } else {
                                                        let _ = tx.send(WorkerEvent::Progress(0, "Connecting via Bluetooth SPP...".to_string()));
                                                        match SppStream::connect(&mac, 1, Duration::from_secs(5)) {
                                                            Ok(mut stream) => {
                                                                flash_case_sound(&mut stream, &pcm_bytes, &name, target_vol, |pct, msg| {
                                                                    let _ = tx.send(WorkerEvent::Progress(pct, msg.to_string()));
                                                                })
                                                            }
                                                            Err(e) => Err(e),
                                                        }
                                                    };
                                                    let _ = tx.send(WorkerEvent::Done(res));
                                                });
                                            }
                                        }
                                    }
                                });
                            }
                        }
                        }

                        if !self.show_settings && !self.show_info && !self.show_device_picker && self.step == Step::SelectAudio && self.status_error && !self.status.is_empty() {
                            ui.add_space(8.0);
                            ui.label(RichText::new(&self.status).font(FontId::proportional(12.5)).color(M3_RED));
                        }
                        inner_scroll_h = ui.min_rect().height();
                            });
                    });

                let overflow = inner_scroll_h - visible_inner_h;
                if overflow > 4.0 {
                    let cur_size = ctx.screen_rect().size();
                    let new_h = (cur_size.y + overflow + 16.0).clamp(460.0, 740.0);
                    if (new_h - cur_size.y).abs() > 2.0 {
                        ctx.send_viewport_cmd(egui::ViewportCommand::InnerSize(Vec2::new(cur_size.x, new_h)));
                    }
                }

                ui.add_space(14.0);

                // Bottom navigation bar
                ui.horizontal(|ui| {
                    if self.show_settings || self.show_info || self.show_device_picker {
                        if m3_pill_button(ui, str.back, Vec2::new(108.0, 38.0), false, true).clicked() {
                            self.show_settings = false;
                            self.show_info = false;
                            self.show_device_picker = false;
                        }
                    } else {
                        if m3_pill_button(ui, str.info_btn, Vec2::new(86.0, 38.0), false, !self.busy).clicked() {
                            self.show_info = true;
                            self.show_settings = false;
                            self.show_device_picker = false;
                        }
                        if self.step != Step::ConnectEarbuds && !(self.step == Step::Flash && self.done) {
                            if m3_pill_button(ui, str.back, Vec2::new(108.0, 38.0), false, !self.busy).clicked() {
                                if self.step == Step::CheckInCase {
                                    self.stop_monitor();
                                }
                                self.step = match self.step {
                                    Step::ConnectEarbuds => Step::ConnectEarbuds,
                                    Step::CaseHub => Step::ConnectEarbuds,
                                    Step::SelectAudio => Step::CaseHub,
                                    Step::CheckInCase => Step::SelectAudio,
                                    Step::Flash => {
                                        self.start_monitor();
                                        Step::CheckInCase
                                    }
                                };
                            }
                        }

                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            match self.step {
                                Step::ConnectEarbuds => {
                                    let can_next = self
                                        .devices
                                        .get(self.selected_idx)
                                        .map(|d| d.connected)
                                        .unwrap_or(false);
                                    if m3_pill_button(ui, str.next, Vec2::new(124.0, 40.0), true, can_next).clicked() {
                                        self.start_load_hub();
                                        self.step = Step::CaseHub;
                                    }
                                }
                                Step::CaseHub => {}
                                Step::SelectAudio => {
                                    let can_next = self.loaded_audio.is_some();
                                    if m3_pill_button(ui, str.next, Vec2::new(124.0, 40.0), true, can_next).clicked() {
                                        self.preview.stop();
                                        self.case_status = None;
                                        self.monitor_error = None;
                                        self.step = Step::CheckInCase;
                                        self.start_monitor();
                                    }
                                }
                                Step::CheckInCase => {
                                    let both_in_case = self
                                        .case_status
                                        .map(|s| s.left_in_case && s.right_in_case)
                                        .unwrap_or(false);
                                    if m3_pill_button(ui, str.next, Vec2::new(124.0, 40.0), true, both_in_case).clicked() {
                                        self.stop_monitor();
                                        self.done = false;
                                        self.progress = 0;
                                        self.status.clear();
                                        self.status_error = false;
                                        self.step = Step::Flash;
                                    }
                                }
                                Step::Flash => {}
                            }
                        });
                    }
                });
            });

        if !self.update_dismissed {
            if let UpdateState::Available { version, url } = &self.update_state {
                let version = version.clone();
                let url = url.clone();
                egui::Area::new(egui::Id::new("update_modal_card"))
                    .order(egui::Order::Foreground)
                    .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
                    .show(ctx, |ui| {
                        egui::Frame::new()
                            .fill(M3_SURFACE_CONTAINER)
                            .stroke(Stroke::new(1.5_f32, M3_PRIMARY))
                            .corner_radius(CornerRadius::same(24))
                            .inner_margin(egui::Margin::same(24))
                            .show(ui, |ui| {
                                ui.set_width(340.0);
                                ui.vertical_centered(|ui| {
                                    ui.label(
                                        RichText::new(str.update_dialog_title)
                                            .font(FontId::proportional(20.0))
                                            .strong()
                                            .color(M3_ON_SURFACE),
                                    );
                                    ui.add_space(10.0);
                                });
                                ui.vertical_centered(|ui| {
                                    ui.label(
                                        RichText::new((str.update_dialog_body)(&version))
                                            .font(FontId::proportional(14.0))
                                            .color(M3_ON_SURFACE_VARIANT),
                                    );
                                });
                                ui.add_space(20.0);
                                ui.horizontal(|ui| {
                                    if m3_pill_button(ui, str.later, Vec2::new(164.0, 40.0), false, true).clicked() {
                                        self.update_dismissed = true;
                                    }
                                    ui.add_space(12.0);
                                    if m3_pill_button(ui, str.download, Vec2::new(164.0, 40.0), true, true).clicked() {
                                        ctx.open_url(egui::OpenUrl::new_tab(url));
                                        self.update_dismissed = true;
                                    }
                                });
                            });
                    });
            }
        }
    }
}

fn main() -> eframe::Result {
    let demo_mode = std::env::args().any(|a| a == "--demo");
    let mut viewport = egui::ViewportBuilder::default()
        .with_decorations(false)
        .with_transparent(true)
        .with_inner_size([540.0, 520.0])
        .with_min_inner_size([500.0, 505.0]);
    if let Ok(icon) = eframe::icon_data::from_png_bytes(include_bytes!("../assets/icon.png")) {
        viewport = viewport.with_icon(std::sync::Arc::new(icon));
    }
    let options = eframe::NativeOptions {
        viewport,
        ..Default::default()
    };
    eframe::run_native(
        "FreeBuds CaseSound",
        options,
        Box::new(move |cc| Ok(Box::new(App::new(cc, demo_mode)))),
    )
}
