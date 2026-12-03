#![allow(non_snake_case)]

use argon2::password_hash::{PasswordHash, PasswordHasher, SaltString};
use argon2::{Algorithm, Argon2, Params, Version};
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jfloat, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use rand_core::OsRng;
use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;

const PIN_DOMAIN_PREFIX: &[u8] = b"zenith-vault-pin-v1:";
const ARGON2_MEMORY_KIB: u32 = 12_288; // 12 MiB keeps vault verification under <40MB total app RAM
const ARGON2_ITERATIONS: u32 = 2;
const ARGON2_PARALLELISM: u32 = 1;
const ARGON2_OUTPUT_LEN: usize = 32;
const SCRUB_DEADBAND_MS: i64 = 16;

fn is_valid_pin(pin: &str) -> bool {
    let bytes = pin.as_bytes();
    (4..=6).contains(&bytes.len()) && bytes.iter().all(|b| b.is_ascii_digit())
}

fn prehash_pin(pin: &str) -> [u8; 32] {
    let mut hasher = Sha256::new();
    hasher.update(PIN_DOMAIN_PREFIX);
    hasher.update(pin.as_bytes());
    let digest = hasher.finalize();
    let mut out = [0u8; 32];
    out.copy_from_slice(&digest);
    out
}

pub fn hash_pin_inner(pin: &str) -> Option<String> {
    if !is_valid_pin(pin) {
        return None;
    }
    let prehash = prehash_pin(pin);
    let params = Params::new(
        ARGON2_MEMORY_KIB,
        ARGON2_ITERATIONS,
        ARGON2_PARALLELISM,
        Some(ARGON2_OUTPUT_LEN),
    )
    .ok()?;
    let argon2 = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let salt = SaltString::generate(&mut OsRng);
    let phc = argon2.hash_password(&prehash, &salt).ok()?;
    Some(phc.to_string())
}

pub fn verify_pin_inner(pin: &str, stored_phc: &str) -> bool {
    if !is_valid_pin(pin) || stored_phc.trim().is_empty() {
        return false;
    }
    let Ok(parsed) = PasswordHash::new(stored_phc) else {
        return false;
    };
    if parsed.algorithm.as_str() != "argon2id" {
        return false;
    }
    let (Some(salt), Some(expected_hash)) = (parsed.salt, parsed.hash) else {
        return false;
    };
    let Ok(params) = Params::try_from(&parsed) else {
        return false;
    };
    let version = parsed
        .version
        .and_then(|v| Version::try_from(v).ok())
        .unwrap_or(Version::V0x13);

    let argon2 = Argon2::new(Algorithm::Argon2id, version, params);
    let prehash = prehash_pin(pin);
    let Ok(computed) = argon2.hash_password(&prehash, salt) else {
        return false;
    };
    let Some(actual_hash) = computed.hash else {
        return false;
    };

    let expected_bytes = expected_hash.as_bytes();
    let actual_bytes = actual_hash.as_bytes();
    if expected_bytes.len() != actual_bytes.len() {
        return false;
    }
    bool::from(expected_bytes.ct_eq(actual_bytes))
}

pub fn compute_scrub_target_inner(
    start_ms: i64,
    duration_ms: i64,
    delta_x_px: f32,
    screen_width_px: f32,
    last_emitted_ms: i64,
) -> i64 {
    if duration_ms <= 0 {
        return 0;
    }
    let clamped_start = start_ms.clamp(0, duration_ms);
    if !delta_x_px.is_finite() || !screen_width_px.is_finite() || screen_width_px <= 1.0 {
        return clamped_start;
    }

    let span_ms = (duration_ms as f64 * 0.25).clamp(30_000.0, 180_000.0);
    let norm = (delta_x_px as f64 / screen_width_px as f64).clamp(-1.5, 1.5);
    let abs_norm = norm.abs();
    let sign = if norm >= 0.0 { 1.0 } else { -1.0 };

    // Smooth micro-scrubbing precision curve near zero, linear transition for longer drags
    let curved = if abs_norm < 0.08 {
        norm * (0.4 + 0.6 * (abs_norm / 0.08))
    } else {
        sign * (0.08 + (abs_norm - 0.08) * 1.05)
    };

    let raw_target = (clamped_start as f64 + curved * span_ms)
        .round()
        .clamp(0.0, duration_ms as f64) as i64;

    if last_emitted_ms >= 0
        && raw_target != 0
        && raw_target != duration_ms
        && (raw_target - last_emitted_ms).abs() < SCRUB_DEADBAND_MS
    {
        return last_emitted_ms.clamp(0, duration_ms);
    }

    raw_target
}

fn format_clock(total_seconds: i64, include_hours: bool) -> String {
    let clamped = total_seconds.max(0);
    let hours = clamped / 3600;
    let minutes = (clamped % 3600) / 60;
    let seconds = clamped % 60;
    if include_hours || hours > 0 {
        format!("{hours:02}:{minutes:02}:{seconds:02}")
    } else {
        format!("{minutes:02}:{seconds:02}")
    }
}

pub fn format_scrub_hud_inner(start_ms: i64, target_ms: i64, duration_ms: i64) -> String {
    let safe_duration = duration_ms.max(0);
    let safe_start = start_ms.clamp(0, safe_duration);
    let safe_target = target_ms.clamp(0, safe_duration);

    let delta_ms = safe_target - safe_start;
    let sign = if delta_ms >= 0 { '+' } else { '-' };
    let delta_sec = delta_ms.abs() / 1000;
    let delta_clock = format_clock(delta_sec, false);

    let use_hours = safe_duration >= 3_600_000;
    let target_clock = format_clock(safe_target / 1000, use_hours);
    let duration_clock = format_clock(safe_duration / 1000, use_hours);

    format!("[{sign}{delta_clock}] ({target_clock} / {duration_clock})")
}

fn jstring_to_rust(env: &mut JNIEnv<'_>, input: &JString<'_>) -> Option<String> {
    if input.is_null() {
        return None;
    }
    env.get_string(input).ok().map(String::from)
}

fn rust_to_jstring(env: &mut JNIEnv<'_>, text: &str) -> jstring {
    env.new_string(text)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_zenith_vaultplayer_core_RustBridge_hashPin<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pin: JString<'local>,
) -> jstring {
    let Some(pin_str) = jstring_to_rust(&mut env, &pin) else {
        return std::ptr::null_mut();
    };
    match hash_pin_inner(&pin_str) {
        Some(hash) => rust_to_jstring(&mut env, &hash),
        None => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zenith_vaultplayer_core_RustBridge_verifyPin<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pin: JString<'local>,
    stored_hash: JString<'local>,
) -> jboolean {
    let Some(pin_str) = jstring_to_rust(&mut env, &pin) else {
        return JNI_FALSE;
    };
    let Some(hash_str) = jstring_to_rust(&mut env, &stored_hash) else {
        return JNI_FALSE;
    };
    if verify_pin_inner(&pin_str, &hash_str) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zenith_vaultplayer_core_RustBridge_computeScrubTarget<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    start_ms: jlong,
    duration_ms: jlong,
    delta_x_px: jfloat,
    screen_width_px: jfloat,
    last_emitted_ms: jlong,
) -> jlong {
    compute_scrub_target_inner(start_ms, duration_ms, delta_x_px, screen_width_px, last_emitted_ms)
}

#[no_mangle]
pub extern "system" fn Java_com_zenith_vaultplayer_core_RustBridge_formatScrubHud<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    start_ms: jlong,
    target_ms: jlong,
    duration_ms: jlong,
) -> jstring {
    let formatted = format_scrub_hud_inner(start_ms, target_ms, duration_ms);
    rust_to_jstring(&mut env, &formatted)
}

#[no_mangle]
pub extern "system" fn Java_com_zenith_vaultplayer_core_RustBridge_nativeVersion<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    rust_to_jstring(&mut env, concat!("zenith-core/", env!("CARGO_PKG_VERSION")))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pin_hash_and_verify_4_to_6_digits() {
        for pin in ["0429", "13579", "908172"] {
            let phc = hash_pin_inner(pin).expect("valid PIN should hash");
            assert!(phc.starts_with("$argon2id$"));
            assert!(verify_pin_inner(pin, &phc));
            assert!(!verify_pin_inner("0000", &phc));
            assert!(!verify_pin_inner("04291", &phc));
        }
    }

    #[test]
    fn rejects_invalid_pins_and_malformed_hashes() {
        assert!(hash_pin_inner("123").is_none());
        assert!(hash_pin_inner("1234567").is_none());
        assert!(hash_pin_inner("12a4").is_none());
        assert!(!verify_pin_inner("1234", ""));
        assert!(!verify_pin_inner("1234", "$argon2i$v=19$m=12288,t=2,p=1$abc$def"));
    }

    #[test]
    fn scrub_target_forward_backward_clamping_and_deadband() {
        let dur = 340_000; // 05:40
        let start = 79_000; // 01:19

        let forward = compute_scrub_target_inner(start, dur, 200.0, 1080.0, -1);
        assert!(forward > start && forward <= dur);

        let backward = compute_scrub_target_inner(start, dur, -200.0, 1080.0, -1);
        assert!(backward < start && backward >= 0);

        let clamped_start = compute_scrub_target_inner(1_000, dur, -2000.0, 1080.0, -1);
        assert_eq!(clamped_start, 0);

        let clamped_end = compute_scrub_target_inner(dur - 500, dur, 2000.0, 1080.0, -1);
        assert_eq!(clamped_end, dur);

        // Micro-jitter within 16ms deadband preserves last emitted value
        let first = compute_scrub_target_inner(start, dur, 40.0, 1080.0, -1);
        let jitter = compute_scrub_target_inner(start, dur, 40.2, 1080.0, first);
        assert_eq!(jitter, first);
    }

    #[test]
    fn scrub_hud_matches_spec_format() {
        assert_eq!(
            format_scrub_hud_inner(79_000, 83_000, 340_000),
            "[+00:04] (01:23 / 05:40)"
        );
        assert_eq!(
            format_scrub_hud_inner(79_000, 67_000, 340_000),
            "[-00:12] (01:07 / 05:40)"
        );
        assert_eq!(
            format_scrub_hud_inner(3_600_000, 3_665_000, 7_200_000),
            "[+01:05] (01:01:05 / 02:00:00)"
        );
    }
}
