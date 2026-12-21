use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jfloat, jfloatArray, jint, jintArray, jlong, jstring};
use jni::{JNIEnv, JavaVM};

use crate::audio::{LoadedAudio, decode_bytes, process_clip};
use crate::huawei::{
    BoxToneState, flash_case_sound, read_box_tone_state, read_earbuds_in_case,
    write_box_tone_state,
};
use crate::SppTransport;

struct JniSppTransport {
    jvm: JavaVM,
    bridge: GlobalRef,
}

impl SppTransport for JniSppTransport {
    fn write_all(&mut self, data: &[u8]) -> Result<(), String> {
        let mut env = self
            .jvm
            .attach_current_thread()
            .map_err(|e| format!("JNI attach failed: {e}"))?;
        let arr = env
            .byte_array_from_slice(data)
            .map_err(|e| format!("JNI byte array failed: {e}"))?;
        let ok = env
            .call_method(
                self.bridge.as_obj(),
                "write",
                "([B)Z",
                &[JValue::Object(&arr)],
            )
            .map_err(|e| format!("JNI write call failed: {e}"))?
            .z()
            .map_err(|e| format!("JNI write return error: {e}"))?;
        if ok {
            Ok(())
        } else {
            Err("Bluetooth write failed".to_string())
        }
    }

    fn read(&mut self, buf: &mut [u8]) -> Result<usize, String> {
        let mut env = self
            .jvm
            .attach_current_thread()
            .map_err(|e| format!("JNI attach failed: {e}"))?;
        let res = env
            .call_method(
                self.bridge.as_obj(),
                "read",
                "(I)[B",
                &[JValue::Int(buf.len() as jint)],
            )
            .map_err(|e| format!("JNI read call failed: {e}"))?
            .l()
            .map_err(|e| format!("JNI read return error: {e}"))?;
        if res.is_null() {
            return Err("Bluetooth read failed or timed out".to_string());
        }
        let jarr: JByteArray = res.into();
        let bytes = env
            .convert_byte_array(jarr)
            .map_err(|e| format!("JNI convert_byte_array failed: {e}"))?;
        let n = bytes.len().min(buf.len());
        buf[..n].copy_from_slice(&bytes[..n]);
        Ok(n)
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeCoreVersion<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let ver = env!("CARGO_PKG_VERSION");
    env.new_string(format!("freebuds-casesound-core v{ver}"))
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeDecodeAudio<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
    ext: JString<'local>,
) -> jlong {
    let Ok(raw) = env.convert_byte_array(&bytes) else {
        return 0;
    };
    let ext_str: Option<String> = env.get_string(&ext).ok().map(|s| s.into());
    match decode_bytes(raw, ext_str.as_deref()) {
        Ok(loaded) => Box::into_raw(Box::new(loaded)) as jlong,
        Err(_) => 0,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeGetDuration<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) -> jfloat {
    if handle == 0 {
        return 0.0;
    }
    let audio = unsafe { &*(handle as *const LoadedAudio) };
    audio.duration_secs()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeGetWaveform<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    bars: jint,
) -> jfloatArray {
    let count = bars.max(1) as usize;
    let mut peaks = vec![0.0_f32; count];
    if handle != 0 {
        let audio = unsafe { &*(handle as *const LoadedAudio) };
        let samples = &audio.mono_samples;
        if !samples.is_empty() {
            let step = (samples.len() / count).max(1);
            let norm = samples
                .iter()
                .step_by((samples.len() / 2000).max(1))
                .map(|s| s.abs())
                .fold(0.0_f32, f32::max)
                .max(0.05);
            for b in 0..count {
                let i0 = b * step;
                let i1 = (i0 + step).min(samples.len());
                if i0 >= i1 {
                    break;
                }
                let p = samples[i0..i1]
                    .iter()
                    .map(|s| s.abs())
                    .fold(0.0_f32, f32::max)
                    / norm;
                peaks[b] = p.clamp(0.0, 1.0);
            }
        }
    }
    let Ok(arr) = env.new_float_array(count as i32) else {
        return std::ptr::null_mut();
    };
    let _ = env.set_float_array_region(&arr, 0, &peaks);
    arr.into_raw()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeProcessClip<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    start_sec: jfloat,
    duration_sec: jfloat,
) -> jbyteArrayOrNull {
    if handle == 0 {
        return std::ptr::null_mut();
    }
    let audio = unsafe { &*(handle as *const LoadedAudio) };
    let (_, pcm_bytes) = process_clip(audio, start_sec, duration_sec, true, 0.0);
    env.byte_array_from_slice(&pcm_bytes)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[allow(non_camel_case_types)]
type jbyteArrayOrNull = jni::sys::jbyteArray;

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeFreeAudio<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut LoadedAudio));
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeCheckInCase<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    socket_bridge: JObject<'local>,
) -> jintArray {
    let Ok(jvm) = env.get_java_vm() else {
        return std::ptr::null_mut();
    };
    let Ok(bridge_ref) = env.new_global_ref(socket_bridge) else {
        return std::ptr::null_mut();
    };
    let mut transport = JniSppTransport {
        jvm,
        bridge: bridge_ref,
    };
    let Ok(st) = read_earbuds_in_case(&mut transport) else {
        return std::ptr::null_mut();
    };
    let vals = [
        if st.left_in_case { 1 } else { 0 },
        if st.right_in_case { 1 } else { 0 },
        st.left_pct as jint,
        st.right_pct as jint,
    ];
    let Ok(arr) = env.new_int_array(4) else {
        return std::ptr::null_mut();
    };
    let _ = env.set_int_array_region(&arr, 0, &vals);
    arr.into_raw()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeReadBoxToneState<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    socket_bridge: JObject<'local>,
) -> jintArray {
    let Ok(jvm) = env.get_java_vm() else {
        return std::ptr::null_mut();
    };
    let Ok(bridge_ref) = env.new_global_ref(socket_bridge) else {
        return std::ptr::null_mut();
    };
    let mut transport = JniSppTransport {
        jvm,
        bridge: bridge_ref,
    };
    let Ok(st) = read_box_tone_state(&mut transport) else {
        return std::ptr::null_mut();
    };
    let vals: [jint; 11] = [
        if st.master_enabled { 1 } else { 0 },
        if st.lid_enabled { 1 } else { 0 },
        st.volume as jint,
        st.tone_id as jint,
        if st.is_custom { 1 } else { 0 },
        st.dev_id[0] as jint,
        st.dev_id[1] as jint,
        st.dev_id[2] as jint,
        st.dev_id[3] as jint,
        st.dev_id[4] as jint,
        st.dev_id[5] as jint,
    ];
    let Ok(arr) = env.new_int_array(11) else {
        return std::ptr::null_mut();
    };
    let _ = env.set_int_array_region(&arr, 0, &vals);
    arr.into_raw()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeWriteBoxToneState<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    socket_bridge: JObject<'local>,
    state_arr: jintArray,
) -> jstring {
    let Ok(jvm) = env.get_java_vm() else {
        return std::ptr::null_mut();
    };
    let Ok(bridge_ref) = env.new_global_ref(socket_bridge) else {
        return std::ptr::null_mut();
    };
    let arr_obj = unsafe { JObject::from_raw(state_arr) };
    let arr: jni::objects::JIntArray = arr_obj.into();
    let mut vals = [0 as jint; 11];
    if env.get_int_array_region(&arr, 0, &mut vals).is_err() {
        return env
            .new_string("Invalid box tone state array")
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut());
    }
    let state = BoxToneState {
        master_enabled: vals[0] != 0,
        lid_enabled: vals[1] != 0,
        volume: vals[2].clamp(0, 15) as u8,
        tone_id: vals[3].clamp(0, u16::MAX as i32) as u16,
        is_custom: vals[4] != 0,
        dev_id: [
            vals[5] as u8,
            vals[6] as u8,
            vals[7] as u8,
            vals[8] as u8,
            vals[9] as u8,
            vals[10] as u8,
        ],
    };
    let mut transport = JniSppTransport {
        jvm,
        bridge: bridge_ref,
    };
    match write_box_tone_state(&mut transport, &state) {
        Ok(()) => std::ptr::null_mut(),
        Err(e) => env
            .new_string(e)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut()),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pw_yardev_freebuds_1casesound_CoreBridge_nativeFlashCaseSound<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    socket_bridge: JObject<'local>,
    pcm: JByteArray<'local>,
    tone_name: JString<'local>,
    volume: jint,
    progress_cb: JObject<'local>,
) -> jstring {
    let Ok(jvm) = env.get_java_vm() else {
        return std::ptr::null_mut();
    };
    let Ok(cb_jvm) = env.get_java_vm() else {
        return std::ptr::null_mut();
    };
    let Ok(bridge_ref) = env.new_global_ref(socket_bridge) else {
        return std::ptr::null_mut();
    };
    let Ok(cb_ref) = env.new_global_ref(progress_cb) else {
        return std::ptr::null_mut();
    };
    let Ok(pcm_bytes) = env.convert_byte_array(&pcm) else {
        return env
            .new_string("Invalid PCM buffer")
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut());
    };
    let name: String = env
        .get_string(&tone_name)
        .map(Into::into)
        .unwrap_or_else(|_| "CustomTone".to_string());

    let mut transport = JniSppTransport {
        jvm,
        bridge: bridge_ref,
    };

    let res = flash_case_sound(&mut transport, &pcm_bytes, &name, volume as u8, |pct, msg| {
        if let Ok(mut cb_env) = cb_jvm.attach_current_thread() {
            if let Ok(jmsg) = cb_env.new_string(msg) {
                let _ = cb_env.call_method(
                    cb_ref.as_obj(),
                    "onProgress",
                    "(ILjava/lang/String;)V",
                    &[JValue::Int(pct as jint), JValue::Object(&jmsg)],
                );
            }
        }
    });

    match res {
        Ok(()) => std::ptr::null_mut(),
        Err(e) => env
            .new_string(e)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut()),
    }
}
