use core::ffi::{c_char, c_void};
use crate::ffi::*;
use siglus_scene_vm::android_host::*;
use siglus_scene_vm::display_ffi::{siglus_game_name_from_dir, siglus_string_free};

type MessageBoxCallback = unsafe extern "C" fn(*mut c_void, u64, i32, *const c_char, *const c_char);

// Match the two JNI bridges. Rust's type checker also checks the return value of
// set_surface, which the upstream C header still declares as void.
const _: unsafe extern "C" fn(*mut c_void, *mut c_void) = siglus_android_init_context;
const _: unsafe extern "C" fn(*mut c_void, u32, u32, f64, *const c_char) -> *mut c_void =
    siglus_android_create;
const _: unsafe extern "C" fn(*mut c_void, Option<MessageBoxCallback>, *mut c_void) =
    siglus_android_set_native_messagebox_callback;
const _: unsafe extern "C" fn(*mut c_void, u64, i64) = siglus_android_submit_messagebox_result;
const _: unsafe extern "C" fn(*mut c_void, u32) -> i32 = siglus_android_step;
const _: unsafe extern "C" fn(*mut c_void, u32, u32) = siglus_android_resize;
const _: unsafe extern "C" fn(*mut c_void, *mut c_void, u32, u32) -> i32 = siglus_android_set_surface;
const _: unsafe extern "C" fn(*mut c_void, i32, f64, f64) = siglus_android_touch;
const _: unsafe extern "C" fn(*mut c_void, i32, *const c_char, i32) = siglus_android_key_event;
const _: unsafe extern "C" fn(*mut c_void, i32) = siglus_android_key_up;
const _: unsafe extern "C" fn(*mut c_void, *mut i32) -> i32 = siglus_android_ime_area;
const _: unsafe extern "C" fn(*mut c_void, *const c_char) = siglus_android_text_input;
const _: unsafe extern "C" fn(*mut c_void, *const c_char, i32, i32) = siglus_android_ime_preedit;
const _: unsafe extern "C" fn(*mut c_void) = siglus_android_destroy;
const _: unsafe extern "C" fn(*mut c_char) = siglus_string_free;
const _: unsafe extern "C" fn(*const c_char) -> *mut c_char = siglus_game_name_from_dir;

// FbHandle is opaque on the C++ side (void*).
const _: unsafe extern "C" fn(*mut c_char) = game_string_free;
const _: unsafe extern "C" fn(*const c_char, i32, *const c_char) -> *mut c_char = game_scan_json;
const _: unsafe extern "C" fn(*const c_char, *const c_char, *const c_char) -> *mut c_char =
    game_probe_json;
const _: unsafe extern "C" fn(*const c_char) -> i32 = game_add_font_file;
const _: unsafe extern "C" fn(
    *const c_char,
    *const c_char,
    *const c_char,
    *mut *mut c_char,
) -> *mut FbHandle = game_fb_open;
const _: unsafe extern "C" fn(*mut FbHandle, u32) -> i32 = game_fb_step;
const _: unsafe extern "C" fn(*mut FbHandle, *mut u32, *mut u32) -> *const u8 = game_fb_frame;
const _: unsafe extern "C" fn(*mut FbHandle, i32, i32) = game_fb_pointer_move;
const _: unsafe extern "C" fn(*mut FbHandle, i32, i32) = game_fb_pointer_button;
const _: unsafe extern "C" fn(*mut FbHandle, i32) = game_fb_wheel;
const _: unsafe extern "C" fn(*mut FbHandle, u32, i32) = game_fb_key;
const _: unsafe extern "C" fn(*mut FbHandle, *const c_char) = game_fb_text;
const _: unsafe extern "C" fn(*mut FbHandle) -> i32 = game_fb_cursor_visible;
const _: unsafe extern "C" fn(*mut FbHandle) -> *const c_char = game_fb_title;
const _: unsafe extern "C" fn(*mut FbHandle) = game_fb_close;
