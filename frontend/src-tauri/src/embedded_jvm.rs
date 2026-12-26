//! Windows 进程内嵌 HotSpot JVM 托管模块。
//!
//! <p>通过 JNI 动态加载随包 {@code runtime/bin/server/jvm.dll}，在 Tauri 宿主进程内直接启动与关闭
//! Spring Boot（{@code com.summit.lx.LingXiApplication}），消除独立的 {@code javaw.exe} 进程。</p>
//!
//! <p>约束：HotSpot 单进程生命周期内仅允许创建一次 {@code JavaVM}，因此 {@link EmbeddedJvm} 以全局单例持有；
//! 宿主退出或启动失败重试时，通过调用 {@code LingXiApplication.shutdownEmbedded()} 优雅释放 Spring 容器，
//! 而非销毁进程级 JVM。</p>

use std::ffi::{c_char, c_void, CString, OsStr};
use std::os::windows::ffi::OsStrExt;
use std::path::{Path, PathBuf};
use std::ptr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use windows_sys::Win32::Foundation::HMODULE;
use windows_sys::Win32::Globalization::{WideCharToMultiByte, CP_ACP};
use windows_sys::Win32::System::LibraryLoader::{
    GetProcAddress, LoadLibraryExW, LOAD_WITH_ALTERED_SEARCH_PATH,
};

const JNI_OK: i32 = 0;
const JNI_VERSION_1_8: i32 = 0x0001_0008;
const MAIN_CLASS_INTERNAL: &str = "com/summit/lx/LingXiApplication";

// 以下 vtable 偏移量均与 JDK 21 include/jni.h 逐项对齐。
const VM_ATTACH_CURRENT_THREAD: usize = 4;
const VM_DETACH_CURRENT_THREAD: usize = 5;

const ENV_FIND_CLASS: usize = 6;
const ENV_EXCEPTION_OCCURRED: usize = 15;
const ENV_EXCEPTION_CLEAR: usize = 17;
const ENV_DELETE_LOCAL_REF: usize = 23;
const ENV_GET_OBJECT_CLASS: usize = 31;
const ENV_GET_METHOD_ID: usize = 33;
const ENV_CALL_OBJECT_METHOD_A: usize = 36;
const ENV_GET_STATIC_METHOD_ID: usize = 113;
const ENV_CALL_STATIC_VOID_METHOD_A: usize = 143;
const ENV_NEW_STRING: usize = 163;
const ENV_GET_STRING_LENGTH: usize = 164;
const ENV_GET_STRING_CHARS: usize = 165;
const ENV_RELEASE_STRING_CHARS: usize = 166;
const ENV_NEW_OBJECT_ARRAY: usize = 172;
const ENV_SET_OBJECT_ARRAY_ELEMENT: usize = 174;

type JObject = *mut c_void;
type JClass = JObject;
type JString = JObject;
type JThrowable = JObject;
type JObjectArray = JObject;
type JMethodId = *mut c_void;
type JSize = i32;
type JBoolean = u8;

/// JNI `jvalue` 联合体（仅覆盖当前调用所需的引用槽位，按 8 字节对齐）。
#[repr(C)]
#[derive(Copy, Clone)]
union JValue {
    l: JObject,
    _pad: i64,
}

#[repr(C)]
struct JavaVmOption {
    option_string: *mut c_char,
    extra_info: *mut c_void,
}

#[repr(C)]
struct JavaVmInitArgs {
    version: i32,
    n_options: i32,
    options: *mut JavaVmOption,
    ignore_unrecognized: JBoolean,
}

/// 指向 `JNIInvokeInterface_` 函数表指针数组的 `JavaVM*`。
type JavaVmPtr = *mut *const *const c_void;
/// 指向 `JNINativeInterface_` 函数表指针数组的 `JNIEnv*`。
type JniEnvPtr = *mut *const *const c_void;

type CreateJavaVmFn =
    unsafe extern "system" fn(*mut JavaVmPtr, *mut *mut c_void, *mut c_void) -> i32;
type AttachCurrentThreadFn =
    unsafe extern "system" fn(JavaVmPtr, *mut *mut c_void, *mut c_void) -> i32;
type DetachCurrentThreadFn = unsafe extern "system" fn(JavaVmPtr) -> i32;

type FindClassFn = unsafe extern "system" fn(JniEnvPtr, *const c_char) -> JClass;
type ExceptionOccurredFn = unsafe extern "system" fn(JniEnvPtr) -> JThrowable;
type ExceptionClearFn = unsafe extern "system" fn(JniEnvPtr);
type DeleteLocalRefFn = unsafe extern "system" fn(JniEnvPtr, JObject);
type GetObjectClassFn = unsafe extern "system" fn(JniEnvPtr, JObject) -> JClass;
type GetMethodIdFn =
    unsafe extern "system" fn(JniEnvPtr, JClass, *const c_char, *const c_char) -> JMethodId;
type CallObjectMethodAFn =
    unsafe extern "system" fn(JniEnvPtr, JObject, JMethodId, *const JValue) -> JObject;
type GetStaticMethodIdFn =
    unsafe extern "system" fn(JniEnvPtr, JClass, *const c_char, *const c_char) -> JMethodId;
type CallStaticVoidMethodAFn =
    unsafe extern "system" fn(JniEnvPtr, JClass, JMethodId, *const JValue);
type NewStringFn = unsafe extern "system" fn(JniEnvPtr, *const u16, JSize) -> JString;
type GetStringLengthFn = unsafe extern "system" fn(JniEnvPtr, JString) -> JSize;
type GetStringCharsFn = unsafe extern "system" fn(JniEnvPtr, JString, *mut JBoolean) -> *const u16;
type ReleaseStringCharsFn = unsafe extern "system" fn(JniEnvPtr, JString, *const u16);
type NewObjectArrayFn =
    unsafe extern "system" fn(JniEnvPtr, JSize, JClass, JObject) -> JObjectArray;
type SetObjectArrayElementFn =
    unsafe extern "system" fn(JniEnvPtr, JObjectArray, JSize, JObject);

/// 内嵌 JVM 的启动规格。
pub struct EmbeddedJvmLaunchSpec {
    pub runtime_dir: PathBuf,
    pub jar_path: PathBuf,
    pub user_data_dir: PathBuf,
    pub jvm_args: Vec<String>,
    pub spring_args: Vec<String>,
}

/// 已创建的进程级 `JavaVM` 单例句柄（持有 `jvm.dll` 模块句柄以防卸载）。
struct EmbeddedJvm {
    vm: JavaVmPtr,
    _module: HMODULE,
}

unsafe impl Send for EmbeddedJvm {}
unsafe impl Sync for EmbeddedJvm {}

static GLOBAL_JVM: OnceLock<EmbeddedJvm> = OnceLock::new();
static INIT_LOCK: Mutex<()> = Mutex::new(());

/// 返回随包 `runtime` 目录下 `jvm.dll` 的标准路径。
pub fn resolve_jvm_dll(runtime_dir: &Path) -> PathBuf {
    runtime_dir.join("bin").join("server").join("jvm.dll")
}

/// 组装传给 `JNI_CreateJavaVM` 的 JVM 选项列表（包含 classpath 与 `user.dir`）。
pub fn build_jvm_options(
    jvm_args: &[String],
    jar_path: &Path,
    user_data_dir: &Path,
) -> Vec<String> {
    let mut options: Vec<String> = jvm_args.to_vec();
    options.push(format!("-Djava.class.path={}", jar_path.display()));
    options.push(format!("-Duser.dir={}", user_data_dir.display()));
    options
}

/// 确保进程级 JVM 已创建，并在独立后台线程启动 `LingXiApplication.main(spring_args)`。
///
/// <p>返回的 `Arc<AtomicBool>` 仅在本轮启动线程因 JNI 错误或 Java 异常退出时置 `true`；
/// Spring Boot 正常启动完成并从 `main` 返回时保持 `false`。</p>
pub fn launch(spec: EmbeddedJvmLaunchSpec) -> Result<Arc<AtomicBool>, String> {
    let jvm = ensure_jvm_initialized(&spec)?;
    let launch_failed = Arc::new(AtomicBool::new(false));
    let failed_flag = Arc::clone(&launch_failed);
    let user_data_dir = spec.user_data_dir.clone();
    let spring_args = spec.spring_args;

    std::thread::Builder::new()
        .name("lx-embedded-jvm".to_string())
        .spawn(move || {
            if let Err(err) = invoke_main(jvm.vm, &spring_args) {
                failed_flag.store(true, Ordering::Release);
                crate::path_safety::host_log(
                    &user_data_dir,
                    "ERROR",
                    "Backend",
                    &format!("内嵌 JVM 启动 Spring Boot 失败: {err}"),
                );
            }
        })
        .map_err(|err| format!("创建内嵌 JVM 启动线程失败: {err}"))?;

    Ok(launch_failed)
}

/// 若内嵌 JVM 已创建，通知 Spring 容器执行优雅停机（`LingXiApplication.shutdownEmbedded()`）。
pub fn shutdown(user_data_dir: Option<&Path>) {
    let Some(jvm) = GLOBAL_JVM.get() else {
        return;
    };
    if let Err(err) = invoke_shutdown(jvm.vm) {
        if let Some(dir) = user_data_dir {
            crate::path_safety::host_log(
                dir,
                "WARN",
                "Backend",
                &format!("内嵌 JVM 优雅停机失败: {err}"),
            );
        }
    }
}

fn ensure_jvm_initialized(spec: &EmbeddedJvmLaunchSpec) -> Result<&'static EmbeddedJvm, String> {
    if let Some(existing) = GLOBAL_JVM.get() {
        return Ok(existing);
    }
    let _guard = INIT_LOCK
        .lock()
        .map_err(|_| "内嵌 JVM 初始化锁已损坏".to_string())?;
    if let Some(existing) = GLOBAL_JVM.get() {
        return Ok(existing);
    }

    let jvm_dll = resolve_jvm_dll(&spec.runtime_dir);
    if !jvm_dll.is_file() {
        return Err(format!("未找到 jvm.dll: {}", jvm_dll.display()));
    }

    // 把 runtime/bin 追加到进程 PATH，确保 jvm.dll 及其后续按需加载的 java.dll/net.dll 等原生库
    // 能解析到同目录的 VC++ 运行库与 jli.dll，同时不改动 WebView2 的默认 DLL 搜索策略。
    append_runtime_bin_to_path(&spec.runtime_dir);

    let wide_path = to_wide_null(jvm_dll.as_os_str());
    let module = unsafe { LoadLibraryExW(wide_path.as_ptr(), ptr::null_mut(), LOAD_WITH_ALTERED_SEARCH_PATH) };
    if module.is_null() {
        let code = std::io::Error::last_os_error();
        return Err(format!("加载 jvm.dll 失败 ({}): {code}", jvm_dll.display()));
    }

    let proc_name = CString::new("JNI_CreateJavaVM").expect("固定 C 符号不含 NUL");
    let raw_sym = unsafe { GetProcAddress(module, proc_name.as_ptr() as *const u8) };
    let Some(sym) = raw_sym else {
        return Err("jvm.dll 缺少导出符号 JNI_CreateJavaVM".to_string());
    };
    let create_jvm: CreateJavaVmFn = unsafe { std::mem::transmute(sym) };

    let option_strings = build_jvm_options(&spec.jvm_args, &spec.jar_path, &spec.user_data_dir);
    let encoded_options: Vec<Vec<u8>> = option_strings
        .iter()
        .map(|opt| encode_windows_acp_nul(opt))
        .collect::<Result<Vec<_>, _>>()?;
    let mut jni_options: Vec<JavaVmOption> = encoded_options
        .iter()
        .map(|bytes| JavaVmOption {
            option_string: bytes.as_ptr() as *mut c_char,
            extra_info: ptr::null_mut(),
        })
        .collect();

    let mut init_args = JavaVmInitArgs {
        version: JNI_VERSION_1_8,
        n_options: jni_options.len() as i32,
        options: jni_options.as_mut_ptr(),
        ignore_unrecognized: 1,
    };

    let mut vm: JavaVmPtr = ptr::null_mut();
    let mut env: *mut c_void = ptr::null_mut();
    let rc = unsafe { create_jvm(&mut vm, &mut env, &mut init_args as *mut _ as *mut c_void) };
    if rc != JNI_OK || vm.is_null() {
        return Err(format!("JNI_CreateJavaVM 返回错误码: {rc}"));
    }

    // JNI_CreateJavaVM 会默认将当前线程（tokio worker）附加到 JVM，立即解绑避免工作线程残留附加态。
    unsafe {
        let _ = detach_current_thread(vm);
    }

    let _ = GLOBAL_JVM.set(EmbeddedJvm {
        vm,
        _module: module,
    });
    GLOBAL_JVM
        .get()
        .ok_or_else(|| "内嵌 JVM 单例写入失败".to_string())
}

fn append_runtime_bin_to_path(runtime_dir: &Path) {
    let bin_dir = runtime_dir.join("bin");
    let server_dir = bin_dir.join("server");
    let current = std::env::var_os("PATH").unwrap_or_default();
    let mut paths: Vec<PathBuf> = std::env::split_paths(&current).collect();
    for dir in [bin_dir, server_dir] {
        if dir.is_dir() && !paths.iter().any(|existing| existing == &dir) {
            paths.push(dir);
        }
    }
    if let Ok(joined) = std::env::join_paths(paths) {
        std::env::set_var("PATH", joined);
    }
}

fn invoke_main(vm: JavaVmPtr, spring_args: &[String]) -> Result<(), String> {
    let env = unsafe { attach_current_thread(vm)? };
    let result = unsafe {
        let main_class = find_class(env, MAIN_CLASS_INTERNAL)?;
        let main_method =
            get_static_method_id(env, main_class, "main", "([Ljava/lang/String;)V")?;
        let string_class = find_class(env, "java/lang/String")?;
        let args_array = new_string_array(env, string_class, spring_args)?;
        let call_args = [JValue { l: args_array }];
        call_static_void_method_a(env, main_class, main_method, call_args.as_ptr());
        let exc = take_exception_message(env);
        delete_local_ref(env, args_array);
        delete_local_ref(env, string_class);
        delete_local_ref(env, main_class);
        match exc {
            Some(msg) => Err(msg),
            None => Ok(()),
        }
    };
    unsafe {
        let _ = detach_current_thread(vm);
    }
    result
}

fn invoke_shutdown(vm: JavaVmPtr) -> Result<(), String> {
    let env = unsafe { attach_current_thread(vm)? };
    let result = unsafe {
        let main_class = find_class(env, MAIN_CLASS_INTERNAL)?;
        let shutdown_method = get_static_method_id(env, main_class, "shutdownEmbedded", "()V")?;
        call_static_void_method_a(env, main_class, shutdown_method, ptr::null());
        let exc = take_exception_message(env);
        delete_local_ref(env, main_class);
        match exc {
            Some(msg) => Err(msg),
            None => Ok(()),
        }
    };
    unsafe {
        let _ = detach_current_thread(vm);
    }
    result
}

unsafe fn attach_current_thread(vm: JavaVmPtr) -> Result<JniEnvPtr, String> {
    let vtable = *vm;
    let attach: AttachCurrentThreadFn = std::mem::transmute(*vtable.add(VM_ATTACH_CURRENT_THREAD));
    let mut env: *mut c_void = ptr::null_mut();
    let rc = attach(vm, &mut env, ptr::null_mut());
    if rc != JNI_OK || env.is_null() {
        return Err(format!("AttachCurrentThread 失败: {rc}"));
    }
    Ok(env as JniEnvPtr)
}

unsafe fn detach_current_thread(vm: JavaVmPtr) -> i32 {
    let vtable = *vm;
    let detach: DetachCurrentThreadFn = std::mem::transmute(*vtable.add(VM_DETACH_CURRENT_THREAD));
    detach(vm)
}

unsafe fn find_class(env: JniEnvPtr, name: &str) -> Result<JClass, String> {
    let c_name = CString::new(name).map_err(|_| format!("非法类名: {name}"))?;
    let f: FindClassFn = std::mem::transmute(*(*env).add(ENV_FIND_CLASS));
    let cls = f(env, c_name.as_ptr());
    if cls.is_null() {
        let detail = take_exception_message(env).unwrap_or_else(|| "类未找到".to_string());
        return Err(format!("FindClass({name}) 失败: {detail}"));
    }
    Ok(cls)
}

unsafe fn get_static_method_id(
    env: JniEnvPtr,
    cls: JClass,
    name: &str,
    sig: &str,
) -> Result<JMethodId, String> {
    let c_name = CString::new(name).map_err(|_| format!("非法方法名: {name}"))?;
    let c_sig = CString::new(sig).map_err(|_| format!("非法签名: {sig}"))?;
    let f: GetStaticMethodIdFn = std::mem::transmute(*(*env).add(ENV_GET_STATIC_METHOD_ID));
    let id = f(env, cls, c_name.as_ptr(), c_sig.as_ptr());
    if id.is_null() {
        let detail = take_exception_message(env).unwrap_or_else(|| "方法未找到".to_string());
        return Err(format!("GetStaticMethodID({name}{sig}) 失败: {detail}"));
    }
    Ok(id)
}

unsafe fn call_static_void_method_a(
    env: JniEnvPtr,
    cls: JClass,
    method: JMethodId,
    args: *const JValue,
) {
    let f: CallStaticVoidMethodAFn =
        std::mem::transmute(*(*env).add(ENV_CALL_STATIC_VOID_METHOD_A));
    f(env, cls, method, args);
}

unsafe fn new_string_array(
    env: JniEnvPtr,
    string_class: JClass,
    items: &[String],
) -> Result<JObjectArray, String> {
    let new_arr: NewObjectArrayFn = std::mem::transmute(*(*env).add(ENV_NEW_OBJECT_ARRAY));
    let set_elem: SetObjectArrayElementFn =
        std::mem::transmute(*(*env).add(ENV_SET_OBJECT_ARRAY_ELEMENT));
    let arr = new_arr(env, items.len() as JSize, string_class, ptr::null_mut());
    if arr.is_null() {
        let detail = take_exception_message(env).unwrap_or_else(|| "分配数组失败".to_string());
        return Err(format!("NewObjectArray 失败: {detail}"));
    }
    for (idx, item) in items.iter().enumerate() {
        let jstr = new_java_string(env, item)?;
        set_elem(env, arr, idx as JSize, jstr);
        delete_local_ref(env, jstr);
    }
    Ok(arr)
}

unsafe fn new_java_string(env: JniEnvPtr, text: &str) -> Result<JString, String> {
    let utf16: Vec<u16> = text.encode_utf16().collect();
    let f: NewStringFn = std::mem::transmute(*(*env).add(ENV_NEW_STRING));
    let jstr = f(env, utf16.as_ptr(), utf16.len() as JSize);
    if jstr.is_null() {
        let detail = take_exception_message(env).unwrap_or_else(|| "分配字符串失败".to_string());
        return Err(format!("NewString 失败: {detail}"));
    }
    Ok(jstr)
}

unsafe fn delete_local_ref(env: JniEnvPtr, obj: JObject) {
    if obj.is_null() {
        return;
    }
    let f: DeleteLocalRefFn = std::mem::transmute(*(*env).add(ENV_DELETE_LOCAL_REF));
    f(env, obj);
}

unsafe fn take_exception_message(env: JniEnvPtr) -> Option<String> {
    let occurred: ExceptionOccurredFn = std::mem::transmute(*(*env).add(ENV_EXCEPTION_OCCURRED));
    let clear: ExceptionClearFn = std::mem::transmute(*(*env).add(ENV_EXCEPTION_CLEAR));
    let throwable = occurred(env);
    if throwable.is_null() {
        return None;
    }
    clear(env);

    let msg = describe_throwable(env, throwable).unwrap_or_else(|| "Java 未捕获异常".to_string());
    delete_local_ref(env, throwable);
    Some(msg)
}

unsafe fn describe_throwable(env: JniEnvPtr, throwable: JThrowable) -> Option<String> {
    let get_cls: GetObjectClassFn = std::mem::transmute(*(*env).add(ENV_GET_OBJECT_CLASS));
    let get_mid: GetMethodIdFn = std::mem::transmute(*(*env).add(ENV_GET_METHOD_ID));
    let call_obj: CallObjectMethodAFn = std::mem::transmute(*(*env).add(ENV_CALL_OBJECT_METHOD_A));
    let clear: ExceptionClearFn = std::mem::transmute(*(*env).add(ENV_EXCEPTION_CLEAR));

    let cls = get_cls(env, throwable);
    if cls.is_null() {
        clear(env);
        return None;
    }
    let name = CString::new("toString").ok()?;
    let sig = CString::new("()Ljava/lang/String;").ok()?;
    let mid = get_mid(env, cls, name.as_ptr(), sig.as_ptr());
    delete_local_ref(env, cls);
    if mid.is_null() {
        clear(env);
        return None;
    }
    let jstr = call_obj(env, throwable, mid, ptr::null());
    if jstr.is_null() {
        clear(env);
        return None;
    }
    let text = read_java_string(env, jstr);
    delete_local_ref(env, jstr);
    text
}

unsafe fn read_java_string(env: JniEnvPtr, jstr: JString) -> Option<String> {
    let get_len: GetStringLengthFn = std::mem::transmute(*(*env).add(ENV_GET_STRING_LENGTH));
    let get_chars: GetStringCharsFn = std::mem::transmute(*(*env).add(ENV_GET_STRING_CHARS));
    let rel_chars: ReleaseStringCharsFn =
        std::mem::transmute(*(*env).add(ENV_RELEASE_STRING_CHARS));

    let len = get_len(env, jstr);
    if len < 0 {
        return None;
    }
    let chars = get_chars(env, jstr, ptr::null_mut());
    if chars.is_null() {
        return None;
    }
    let slice = std::slice::from_raw_parts(chars, len as usize);
    let text = String::from_utf16_lossy(slice);
    rel_chars(env, jstr, chars);
    Some(text)
}

fn to_wide_null(s: &OsStr) -> Vec<u16> {
    s.encode_wide().chain(std::iter::once(0)).collect()
}

/// 将字符串按当前 Windows 活动代码页（`CP_ACP`）编码为以 `\0` 结尾的字节串，
/// 与 HotSpot `JNI_CreateJavaVM` 在 Windows 上解析 `optionString` 的口径一致。
fn encode_windows_acp_nul(text: &str) -> Result<Vec<u8>, String> {
    let wide: Vec<u16> = text.encode_utf16().collect();
    if wide.is_empty() {
        return Ok(vec![0]);
    }
    let needed = unsafe {
        WideCharToMultiByte(
            CP_ACP,
            0,
            wide.as_ptr(),
            wide.len() as i32,
            ptr::null_mut(),
            0,
            ptr::null(),
            ptr::null_mut(),
        )
    };
    if needed <= 0 {
        return Err(format!("JVM 参数编码为 Windows ACP 失败: {text}"));
    }
    let mut buf = vec![0u8; needed as usize + 1];
    let written = unsafe {
        WideCharToMultiByte(
            CP_ACP,
            0,
            wide.as_ptr(),
            wide.len() as i32,
            buf.as_mut_ptr(),
            needed,
            ptr::null(),
            ptr::null_mut(),
        )
    };
    if written <= 0 {
        return Err(format!("JVM 参数写入 Windows ACP 缓冲区失败: {text}"));
    }
    buf[written as usize] = 0;
    Ok(buf)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolve_jvm_dll_points_to_server_jvm() {
        let runtime = PathBuf::from(r"D:\LX\resources\backend\runtime");
        assert_eq!(
            resolve_jvm_dll(&runtime),
            PathBuf::from(r"D:\LX\resources\backend\runtime\bin\server\jvm.dll")
        );
    }

    #[test]
    fn build_jvm_options_appends_classpath_and_user_dir() {
        let base = vec!["-Xmx768m".to_string()];
        let jar = Path::new(r"D:\LX\resources\backend\app\app.jar");
        let data = Path::new(r"C:\Users\demo\AppData\Roaming\LingXi");
        let opts = build_jvm_options(&base, jar, data);
        assert_eq!(opts[0], "-Xmx768m");
        assert_eq!(opts[1], r"-Djava.class.path=D:\LX\resources\backend\app\app.jar");
        assert_eq!(opts[2], r"-Duser.dir=C:\Users\demo\AppData\Roaming\LingXi");
    }

    #[test]
    fn encode_windows_acp_nul_terminates_with_zero() {
        let encoded = encode_windows_acp_nul("-Xmx768m").expect("ASCII 参数应成功编码");
        assert_eq!(encoded, b"-Xmx768m\0");
    }

    #[test]
    #[ignore = "需要本机已构建 frontend/build/backend/win-x64 随包产物"]
    fn smoke_load_bundled_jvm_and_resolve_main_class() {
        let manifest_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
        let bundle_dir = manifest_dir
            .parent()
            .unwrap()
            .join("build")
            .join("backend")
            .join("win-x64");
        let runtime_dir = bundle_dir.join("runtime");
        let jar_path = bundle_dir.join("app").join("app.jar");
        assert!(resolve_jvm_dll(&runtime_dir).is_file(), "缺少随包 jvm.dll");
        assert!(jar_path.is_file(), "缺少随包 app.jar");

        let spec = EmbeddedJvmLaunchSpec {
            runtime_dir,
            jar_path,
            user_data_dir: std::env::temp_dir(),
            jvm_args: vec!["-Xms64m".to_string(), "-Xmx128m".to_string()],
            spring_args: vec![],
        };
        let jvm = ensure_jvm_initialized(&spec).expect("应成功加载随包 jvm.dll 并创建 JVM");
        unsafe {
            let env = attach_current_thread(jvm.vm).expect("应成功附加当前线程");
            let main_cls = find_class(env, MAIN_CLASS_INTERNAL).expect("应能解析 LingXiApplication");
            let main_mid =
                get_static_method_id(env, main_cls, "main", "([Ljava/lang/String;)V")
                    .expect("应能解析 main(String[])");
            assert!(!main_mid.is_null());
            delete_local_ref(env, main_cls);
            let _ = detach_current_thread(jvm.vm);
        }
    }
}
