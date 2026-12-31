//! 远程接入身份（Ed25519 挑战握手）与同机判定（与 `remote-identity.cjs` / `host-identity.cjs` 1:1 兼容）。

use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, MutexGuard};
use std::time::{Duration, Instant};

use base64::engine::general_purpose::STANDARD as BASE64_STD;
use base64::Engine;
use chrono::{DateTime, Utc};
use ed25519_dalek::{Signer, SigningKey};
use pkcs8::{DecodePrivateKey, EncodePrivateKey, EncodePublicKey};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use url::Url;

const IDENTITY_FILE: &str = "identity.json";
const BACKENDS_FILE: &str = "backends.json";
const TOKEN_DIR: &str = "tokens";
const RENEW_MARGIN_SECS: i64 = 60;
const BACKEND_HOST_ID_TTL: Duration = Duration::from_secs(30);
/// 常规后端请求超时。
const BACKEND_TIMEOUT: Duration = Duration::from_secs(15);
/// 认领地址的超时：认领只是切换地址前的补充动作，等不到就照常切换。
const CLAIM_TIMEOUT: Duration = Duration::from_secs(3);
/// 缓存凭证交出去前的身份核对超时：本地转发端口会被别的隧道复用，后端也会被重建。
const TOKEN_PROBE_TIMEOUT: Duration = Duration::from_secs(3);
/// 身份核对结论的复用窗口：文件预览这类宿主路径每次取凭证都会走到这里，不能每次打一轮网络。
/// 只记「核对通过」的结论 —— 不可达是瞬态的，记下来会把刚就绪的后端抦在门外。
const IDENTITY_PROBE_TTL: Duration = Duration::from_secs(30);
const IDENTITY_CHANGED_MSG: &str = "后端身份已变化（实例标识或签署密钥指纹不符），可能是后端被重建，也可能是有人在冒充。确认无误后请删除该后端的记录并重新接入。";
/// 设备展示名上限：与后端 `RemoteDeviceService.normalizeName` 同口径（32 个字符，按 Unicode 码点计）。
const MAX_DEVICE_NAME_CHARS: usize = 32;
/// 临时文件序号：同进程并发写同一目标时靠它各自拿到独立的临时文件名。
static TMP_SEQ: AtomicU64 = AtomicU64::new(0);

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct StoredIdentity {
    version: u32,
    public_key: String,
    private_key: String,
    created_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct StoredBackends {
    version: u32,
    entries: Vec<RemoteBackendEntry>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteBackendEntry {
    pub base_url: String,
    pub alias: String,
    pub instance_id: String,
    pub fingerprint: String,
    pub device_id: String,
    pub device_name: String,
    pub kind: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub device_fingerprint: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub added_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub has_token: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ssh_target: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ssh_config_path: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ssh_profile: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct StoredToken {
    token: String,
    expires_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteBootstrapRequest {
    pub base_url: String,
    pub code: String,
    pub device_name: Option<String>,
    /// 本机后端列表里的显示名，不上报后端，与设备名互不影响。
    pub alias: Option<String>,
    pub kind: Option<String>,
    #[serde(default)]
    pub ssh_target: Option<String>,
    #[serde(default)]
    pub ssh_config_path: Option<String>,
    #[serde(default)]
    pub ssh_profile: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteAuthFailure {
    pub code: String,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteAuthRenewal {
    pub token: Option<String>,
    pub failure: Option<RemoteAuthFailure>,
}

impl From<IdentityError> for RemoteAuthRenewal {
    fn from(err: IdentityError) -> Self {
        Self {
            token: None,
            failure: Some(RemoteAuthFailure {
                code: err.code.to_string(),
                message: err.message,
            }),
        }
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ApiEnvelope<T> {
    code: i64,
    err_msg: Option<String>,
    data: Option<T>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RemoteIdentityResp {
    instance_id: String,
    fingerprint: String,
    #[serde(default)]
    host_id: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ChallengeResp {
    challenge: String,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct TokenResp {
    token: String,
    expires_in_seconds: Option<i64>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct BootstrapResp {
    instance_id: String,
    fingerprint: String,
    device_id: String,
    name: String,
    kind: String,
    device_fingerprint: Option<String>,
    token: String,
    expires_in_seconds: Option<i64>,
}

#[derive(Debug)]
pub struct IdentityError {
    pub code: &'static str,
    pub message: String,
}

impl IdentityError {
    fn new(code: &'static str, message: impl Into<String>) -> Self {
        Self {
            code,
            message: message.into(),
        }
    }
}

/// 远程接入身份管理器（直接读写 `%APPDATA%\LingXi(-development)\remote-identity`）。
pub struct RemoteIdentity {
    dir: PathBuf,
    bootstrap_code_path: PathBuf,
    /// 当前档位的本机默认后端 origin：自动接入读本机接入码只对它放行。
    local_origin: String,
    client: reqwest::Client,
    identity_cache: Mutex<Option<StoredIdentity>>,
    backends_lock: Mutex<()>,
    /// 核对通过过的「地址 + 记录身份」→ 核对时刻。
    probe_cache: Mutex<HashMap<String, Instant>>,
}

impl RemoteIdentity {
    pub fn new(dir: PathBuf, bootstrap_code_path: PathBuf, local_origin: String) -> Self {
        let client = reqwest::Client::builder()
            .timeout(BACKEND_TIMEOUT)
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .expect("构建 HTTP 客户端失败");
        Self {
            dir,
            bootstrap_code_path,
            local_origin,
            client,
            identity_cache: Mutex::new(None),
            backends_lock: Mutex::new(()),
            probe_cache: Mutex::new(HashMap::new()),
        }
    }

    fn identity_path(&self) -> PathBuf {
        self.dir.join(IDENTITY_FILE)
    }

    fn backends_path(&self) -> PathBuf {
        self.dir.join(BACKENDS_FILE)
    }

    fn token_path_checked(&self, instance_id: &str) -> Result<PathBuf, IdentityError> {
        let safe = crate::path_safety::sanitize_segment(instance_id.trim())
            .ok_or_else(|| IdentityError::new("INVALID_ARGUMENT", "instanceId 格式非法"))?;
        Ok(self.dir.join(TOKEN_DIR).join(format!("{safe}.json")))
    }

    fn ensure_identity(&self) -> Result<StoredIdentity, IdentityError> {
        let mut cache = self.identity_cache.lock().unwrap();
        if let Some(ref existing) = *cache {
            return Ok(existing.clone());
        }
        if let Some(stored) = read_json::<StoredIdentity>(&self.identity_path()) {
            if !stored.private_key.is_empty() && !stored.public_key.is_empty() {
                *cache = Some(stored.clone());
                return Ok(stored);
            }
        }

        let mut rng = rand::rngs::OsRng;
        let signing_key = SigningKey::generate(&mut rng);
        let verifying_key = signing_key.verifying_key();
        let pkcs8_der = signing_key
            .to_pkcs8_der()
            .map_err(|e| IdentityError::new("INTERNAL", format!("导出私钥失败: {e}")))?;
        let spki_der = verifying_key
            .to_public_key_der()
            .map_err(|e| IdentityError::new("INTERNAL", format!("导出公钥失败: {e}")))?;

        let created = StoredIdentity {
            version: 1,
            public_key: BASE64_STD.encode(spki_der.as_bytes()),
            private_key: BASE64_STD.encode(pkcs8_der.as_bytes()),
            created_at: Utc::now().to_rfc3339(),
        };
        write_json_atomic(&self.identity_path(), &created)
            .map_err(|e| IdentityError::new("INTERNAL", format!("写入身份文件失败: {e}")))?;
        *cache = Some(created.clone());
        Ok(created)
    }

    fn signing_key(&self) -> Result<SigningKey, IdentityError> {
        let stored = self.ensure_identity()?;
        let der = BASE64_STD
            .decode(stored.private_key.trim())
            .map_err(|e| IdentityError::new("INTERNAL", format!("私钥解码失败: {e}")))?;
        SigningKey::from_pkcs8_der(&der)
            .map_err(|e| IdentityError::new("INTERNAL", format!("解析 PKCS8 私钥失败: {e}")))
    }

    /// 读取已知后端清单（对外入口，自身拿短锁）。文件还不存在视为空表；读失败或解析失败必须报错 ——
    /// 把读失败当成空表再回写，会把其余已知后端一起抹掉。
    fn read_backends(&self) -> Result<Vec<RemoteBackendEntry>, IdentityError> {
        let _guard = self.lock_backends()?;
        self.read_backends_unlocked()
    }

    /// 读清单本体：调用方必须已持有 `backends_lock`（写路径的「读 → 改 → 写」不能自己再抢锁）。
    fn read_backends_unlocked(&self) -> Result<Vec<RemoteBackendEntry>, IdentityError> {
        let path = self.backends_path();
        let raw = match fs::read_to_string(&path) {
            Ok(raw) => raw,
            Err(err) if err.kind() == std::io::ErrorKind::NotFound => return Ok(Vec::new()),
            Err(err) => {
                return Err(IdentityError::new(
                    "INTERNAL",
                    format!("读取后端清单失败: {err}"),
                ))
            }
        };
        serde_json::from_str::<StoredBackends>(&raw)
            .map(|stored| stored.entries)
            .map_err(|err| IdentityError::new("INTERNAL", format!("解析后端清单失败: {err}")))
    }

    fn lock_backends(&self) -> Result<MutexGuard<'_, ()>, IdentityError> {
        self.backends_lock
            .lock()
            .map_err(|_| IdentityError::new("INTERNAL", "后端清单锁已中毒"))
    }

    /// 在锁内做一次「读 → 改 → 写」：并发进入的写路径互相排队，后写不会覆盖前写。
    fn mutate_backends<F, R>(&self, mutate: F) -> Result<R, IdentityError>
    where
        F: FnOnce(&mut Vec<RemoteBackendEntry>) -> R,
    {
        let _guard = self.lock_backends()?;
        let mut entries = self.read_backends_unlocked()?;
        let out = mutate(&mut entries);
        self.write_backends(&entries)?;
        // 台账变了（改址、重新接入、移除）：旧的核对结论一律作废
        self.probe_cache.lock().unwrap().clear();
        Ok(out)
    }

    fn write_backends(&self, entries: &[RemoteBackendEntry]) -> Result<(), IdentityError> {
        write_json_atomic(
            &self.backends_path(),
            &StoredBackends {
                version: 1,
                entries: entries.to_vec(),
            },
        )
        .map_err(|e| IdentityError::new("INTERNAL", format!("写入后端清单失败: {e}")))
    }

    fn find_entry(&self, base_url: &str) -> Result<Option<RemoteBackendEntry>, IdentityError> {
        let base = normalize_base(base_url)?;
        self.find_entry_by_base(&base)
    }

    /// 按已归一化的地址查记录：已经归一过地址的调用方用它，省一次重复解析。
    fn find_entry_by_base(&self, base: &str) -> Result<Option<RemoteBackendEntry>, IdentityError> {
        Ok(self.read_backends()?.into_iter().find(|e| e.base_url == base))
    }

    /// 按后端实例标识找记录：本地转发端口重开后地址变了，身份却是同一个。
    fn find_entry_by_instance(&self, instance_id: &str) -> Result<Option<RemoteBackendEntry>, IdentityError> {
        Ok(self
            .read_backends()?
            .into_iter()
            .find(|e| e.instance_id == instance_id))
    }

    /// 把一条记录的 baseUrl 刷成新地址（身份不变，只换入口）。
    fn refresh_base_url(&self, entry: &RemoteBackendEntry, new_base: &str) -> Result<RemoteBackendEntry, IdentityError> {
        self.mutate_backends(|all| {
            for item in all.iter_mut() {
                if item.instance_id == entry.instance_id {
                    item.base_url = new_base.to_string();
                }
            }
        })?;
        let mut updated = entry.clone();
        updated.base_url = new_base.to_string();
        Ok(updated)
    }

    fn read_valid_token(&self, instance_id: &str) -> Option<String> {
        let path = self.token_path_checked(instance_id).ok()?;
        let stored = read_json::<StoredToken>(&path)?;
        let expires = DateTime::parse_from_rfc3339(&stored.expires_at).ok()?;
        let remaining = expires.with_timezone(&Utc).signed_duration_since(Utc::now());
        if remaining.num_seconds() > RENEW_MARGIN_SECS {
            Some(stored.token)
        } else {
            None
        }
    }

    fn write_token(&self, instance_id: &str, token: &str, expires_in_seconds: i64) -> Result<(), IdentityError> {
        let path = self.token_path_checked(instance_id)?;
        let secs = expires_in_seconds.max(1);
        let expires_at = (Utc::now() + chrono::Duration::seconds(secs)).to_rfc3339();
        write_json_atomic(
            &path,
            &StoredToken {
                token: token.to_string(),
                expires_at,
            },
        )
        .map_err(|e| IdentityError::new("INTERNAL", format!("写入凭证失败: {e}")))
    }

    async fn call_json<T: serde::de::DeserializeOwned>(
        &self,
        url: &str,
        body: Option<serde_json::Value>,
    ) -> Result<T, IdentityError> {
        self.call_json_with_timeout(url, body, BACKEND_TIMEOUT).await
    }

    async fn call_json_with_timeout<T: serde::de::DeserializeOwned>(
        &self,
        url: &str,
        body: Option<serde_json::Value>,
        timeout: Duration,
    ) -> Result<T, IdentityError> {
        let req = match body {
            Some(json_body) => self.client.post(url).json(&json_body),
            None => self.client.get(url),
        }
        .timeout(timeout);
        let resp = req
            .send()
            .await
            .map_err(|e| IdentityError::new("BACKEND_UNREACHABLE", format!("无法连接后端：{e}")))?;

        let status = resp.status();
        let payload = resp.json::<ApiEnvelope<T>>().await.ok();

        if status.is_server_error() {
            let msg = payload
                .and_then(|p| p.err_msg)
                .unwrap_or_else(|| format!("后端服务异常（HTTP {}）", status.as_u16()));
            return Err(IdentityError::new("BACKEND_ERROR", msg));
        }
        if !status.is_success() {
            let msg = payload
                .and_then(|p| p.err_msg)
                .unwrap_or_else(|| format!("后端拒绝请求（HTTP {}）", status.as_u16()));
            return Err(IdentityError::new("BACKEND_REJECTED", msg));
        }

        let Some(env) = payload else {
            return Err(IdentityError::new("BACKEND_REJECTED", "后端返回非 JSON 响应"));
        };
        if env.code != 1 {
            return Err(IdentityError::new(
                "BACKEND_REJECTED",
                env.err_msg.unwrap_or_else(|| "后端返回失败".to_string()),
            ));
        }
        env.data
            .ok_or_else(|| IdentityError::new("BACKEND_REJECTED", "后端返回空数据"))
    }

    async fn verify_backend(
        &self,
        base: &str,
        expected: Option<&RemoteBackendEntry>,
        timeout: Duration,
    ) -> Result<RemoteIdentityResp, IdentityError> {
        let remote: RemoteIdentityResp = self
            .call_json_with_timeout(&format!("{base}/remote/identity"), None, timeout)
            .await?;
        if let Some(exp) = expected {
            ensure_identity_matches(&remote, exp)?;
        }
        Ok(remote)
    }

    fn read_local_bootstrap_code(&self) -> Option<String> {
        fs::read_to_string(&self.bootstrap_code_path)
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
    }

    /// 本机接入码只交给当前档位的本机默认后端。
    ///
    /// <p>回环地址的任意端口都可能站着别的后端（或别人开的隧道），把一次性接入码送过去
    /// 等于把本机接入窗口交给了对端。</p>
    fn local_bootstrap_code(&self, base: &str) -> Option<String> {
        if base != self.local_origin {
            return None;
        }
        self.read_local_bootstrap_code()
    }

    /// 缓存凭证交出前核对「这个地址后面还是不是记录里那台」。
    ///
    /// <p>只记核对通过的结论（同一会话里文件预览、媒体地址这类路径会反复取凭证）；
    /// 失败的结论不记 —— 后端刚就绪、隧道刚重建都可能只是没赶上，记住失败会把之后的请求白白拦住。</p>
    async fn verify_cached(&self, base: &str, entry: &RemoteBackendEntry) -> Result<(), IdentityError> {
        let key = format!("{base}\n{}\n{}", entry.instance_id, entry.fingerprint);
        let fresh = self
            .probe_cache
            .lock()
            .unwrap()
            .get(&key)
            .is_some_and(|at| at.elapsed() < IDENTITY_PROBE_TTL);
        if fresh {
            return Ok(());
        }
        match self.verify_backend(base, Some(entry), TOKEN_PROBE_TIMEOUT).await {
            Ok(_) => {
                self.probe_cache
                    .lock()
                    .unwrap()
                    .insert(key, Instant::now());
                Ok(())
            }
            Err(err) => {
                // 结论存疑就不再留旧的「通过」记录，下一次必须重新问过后端
                self.probe_cache.lock().unwrap().remove(&key);
                Err(err)
            }
        }
    }

    /// 获取可用凭证：本地缓存的凭证先核对后端身份再交出去。
    ///
    /// <p>本地转发端口会被别的隧道复用，后端也可能被重建。核对不通过时把原因原样带回，
    /// 而不是退化成「没有凭证」——调用方靠 {@code code} 区分未接入、不可达与身份变化。</p>
    pub async fn auth_token(&self, base_url: &str) -> RemoteAuthRenewal {
        let Ok(base) = normalize_base(base_url) else {
            return IdentityError::new("INVALID_ARGUMENT", "后端地址格式非法").into();
        };
        match self.find_entry_by_base(&base) {
            Ok(Some(entry)) => {
                if let Some(tok) = self.read_valid_token(&entry.instance_id) {
                    return match self.verify_cached(&base, &entry).await {
                        Ok(()) => RemoteAuthRenewal {
                            token: Some(tok),
                            failure: None,
                        },
                        Err(err) => err.into(),
                    };
                }
            }
            Ok(None) => {}
            Err(err) => return err.into(),
        }
        match self.ensure_token(base_url, false).await {
            Ok(token) => RemoteAuthRenewal {
                token: Some(token),
                failure: None,
            },
            Err(err) => err.into(),
        }
    }

    /// 认领地址：核对后端身份后，把已知后端记录里那台的 baseUrl 刷成新地址。
    ///
    /// <p>只做「问一次身份 + 刷地址」：不取凭证、不握手、不动本机接入码。认领是切换地址前的
    /// 补充动作，超时或失败一律返回 {@code None}，由调用方照常切换。</p>
    pub async fn claim_backend(&self, base_url: &str) -> Option<RemoteBackendEntry> {
        let base = normalize_base(base_url).ok()?;
        match self.find_entry(&base) {
            Ok(Some(entry)) => Some(entry),
            Ok(None) => self
                .adopt_known_backend(&base, CLAIM_TIMEOUT)
                .await
                .ok()
                .flatten(),
            Err(_) => None,
        }
    }

    /// 强制续期并返回 `{token, failure}`（跨 IPC 保留机器可读错误码）。
    pub async fn renew_token(&self, base_url: &str) -> RemoteAuthRenewal {
        // 握手成功后再覆盖本地缓存，避免后端短暂 5xx 或断网时误删仍有效的 token
        match self.ensure_token(base_url, true).await {
            Ok(token) => RemoteAuthRenewal {
                token: Some(token),
                failure: None,
            },
            Err(err) => err.into(),
        }
    }

    async fn ensure_token(&self, base_url: &str, force_refresh: bool) -> Result<String, IdentityError> {
        let base = normalize_base(base_url)?;
        let entry = match self.find_entry(&base)? {
            Some(e) => e,
            None => match self.adopt_known_backend(&base, BACKEND_TIMEOUT).await? {
                // 已经接入过这台后端，只是它换了个本地隧道地址
                Some(adopted) => adopted,
                None => {
                    let local_code = self.local_bootstrap_code(&base);
                    let Some(code) = local_code else {
                        return Err(IdentityError::new(
                            "NOT_PAIRED",
                            "当前后端尚未接入，请先用接入码完成接入",
                        ));
                    };
                    let paired = self
                        .bootstrap(RemoteBootstrapRequest {
                            base_url: base.clone(),
                            code,
                            device_name: None,
                            alias: None,
                            kind: Some("DESKTOP".to_string()),
                            ssh_target: None,
                            ssh_config_path: None,
                            ssh_profile: None,
                        })
                        .await?;
                    return self
                        .read_valid_token(&paired.instance_id)
                        .ok_or_else(|| IdentityError::new("INTERNAL", "配对后未读到有效凭证"));
                }
            },
        };

        if !force_refresh {
            if let Some(tok) = self.read_valid_token(&entry.instance_id) {
                return Ok(tok);
            }
        }
        self.handshake(&base, &entry).await
    }

    /// 地址没记录时先问后端身份：同一 instanceId 已经有记录就先核对指纹，一致才把它的 baseUrl 刷成新地址，否则返回空。
    async fn adopt_known_backend(
        &self,
        base: &str,
        timeout: Duration,
    ) -> Result<Option<RemoteBackendEntry>, IdentityError> {
        let remote = self.verify_backend(base, None, timeout).await?;
        let Some(previous) = self.find_entry_by_instance(&remote.instance_id)? else {
            return Ok(None);
        };
        ensure_identity_matches(&remote, &previous)?;
        self.refresh_base_url(&previous, base).map(Some)
    }

    /// 用设备私钥对挑战串签名换一张令牌（设备必须已登记）。
    async fn handshake(&self, base: &str, entry: &RemoteBackendEntry) -> Result<String, IdentityError> {
        // 握手是对「这台后端还是不是台账那台」的重新确认：之前记下的核对结论一律作废
        self.probe_cache.lock().unwrap().clear();
        self.verify_backend(base, Some(entry), BACKEND_TIMEOUT).await?;
        let challenge: ChallengeResp = self
            .call_json(
                &format!("{base}/remote/auth/challenge"),
                Some(serde_json::json!({ "deviceId": entry.device_id })),
            )
            .await?;

        let payload = format!(
            "lingxi-auth-v1\n{}\n{}\n{}\n{}",
            entry.instance_id, entry.fingerprint, entry.device_id, challenge.challenge
        );
        let signing_key = self.signing_key()?;
        let sig = signing_key.sign(payload.as_bytes());
        let signature = BASE64_STD.encode(sig.to_bytes());

        let tok: TokenResp = self
            .call_json(
                &format!("{base}/remote/auth/token"),
                Some(serde_json::json!({
                    "deviceId": entry.device_id,
                    "challenge": challenge.challenge,
                    "signature": signature,
                })),
            )
            .await?;

        self.write_token(
            &entry.instance_id,
            &tok.token,
            tok.expires_in_seconds.unwrap_or(3600),
        )?;
        Ok(tok.token)
    }

    /// 用一次性接入码接入后端。
    pub async fn bootstrap(&self, req: RemoteBootstrapRequest) -> Result<RemoteBackendEntry, IdentityError> {
        let base = normalize_base(&req.base_url)?;
        // 已有记录时按记录校验身份；地址变了时 adopt_known_backend 已拉过并核对 /remote/identity，避免重复请求
        match self.find_entry(&base)? {
            Some(entry) => {
                self.verify_backend(&base, Some(&entry), BACKEND_TIMEOUT).await?;
            }
            None => {
                self.adopt_known_backend(&base, BACKEND_TIMEOUT).await?;
            }
        }

        let id = self.ensure_identity()?;
        // 设备名：用户填的优先，没填用本机主机名；超长按字符截断，清洗后为空会退到后端地址的主机名。
        let device_name = clean_device_name(req.device_name.as_deref().unwrap_or_default())
            .or_else(|| clean_device_name(&default_device_name(&base)))
            .unwrap_or_else(|| base.clone());
        // 本机后端列表的显示名，不上报后端，与设备名互不影响
        let alias = clean_opt(req.alias);
        let kind = req.kind.filter(|s| !s.trim().is_empty()).unwrap_or_else(|| "DESKTOP".to_string());

        let res: BootstrapResp = self
            .call_json(
                &format!("{base}/remote/bootstrap"),
                Some(serde_json::json!({
                    "code": req.code.trim(),
                    "deviceName": device_name,
                    "kind": kind,
                    "publicKey": id.public_key,
                })),
            )
            .await?;

        let req_ssh_target = clean_opt(req.ssh_target);
        let req_ssh_config_path = clean_opt(req.ssh_config_path);
        let req_ssh_profile = clean_opt(req.ssh_profile);

        let BootstrapResp {
            instance_id,
            fingerprint,
            device_id,
            name,
            kind: res_kind,
            device_fingerprint,
            token,
            expires_in_seconds,
        } = res;

        // 读—改—写在同一把锁内：重新配对与删除/认领并发时不会把对方的写入盖掉。
        let entry = self.mutate_backends(move |all| {
            let (prev_target, prev_config, prev_profile) = all
                .iter()
                .find(|item| item.instance_id == instance_id)
                .map(|item| {
                    (
                        item.ssh_target.clone(),
                        item.ssh_config_path.clone(),
                        item.ssh_profile.clone(),
                    )
                })
                .unwrap_or((None, None, None));
            // 重新配对时按字段各自继承：只传 ssh_target 不会抹掉既有的 ssh_config_path / ssh_profile
            let entry = RemoteBackendEntry {
                base_url: base.clone(),
                alias: alias.unwrap_or_default(),
                instance_id,
                fingerprint,
                device_id,
                device_name: name,
                kind: res_kind,
                device_fingerprint,
                added_at: Some(Utc::now().to_rfc3339()),
                has_token: Some(true),
                ssh_target: req_ssh_target.or(prev_target),
                ssh_config_path: req_ssh_config_path.or(prev_config),
                ssh_profile: req_ssh_profile.or(prev_profile),
            };
            all.retain(|item| item.base_url != base && item.instance_id != entry.instance_id);
            all.push(entry.clone());
            entry
        })?;
        self.write_token(
            &entry.instance_id,
            &token,
            expires_in_seconds.unwrap_or(3600),
        )?;
        Ok(entry)
    }

    pub fn list(&self) -> Result<Vec<RemoteBackendEntry>, IdentityError> {
        Ok(self
            .read_backends()?
            .into_iter()
            .map(|mut entry| {
                entry.has_token = Some(self.read_valid_token(&entry.instance_id).is_some());
                entry
            })
            .collect())
    }

    pub fn remove(&self, instance_id: &str) -> Result<usize, IdentityError> {
        let token_path = self.token_path_checked(instance_id)?;
        let (matched, remaining) = self.mutate_backends(|all| {
            let before = all.len();
            all.retain(|e| e.instance_id != instance_id);
            (before != all.len(), all.len())
        })?;
        if !matched {
            return Ok(remaining);
        }
        let _ = fs::remove_file(token_path);
        Ok(remaining)
    }
}

/// 同机判定器（对齐后端 `HostIdentity`：trim → SHA-256 → 前 16 位小写 hex）。
pub struct HostIdentity {
    local_id: Option<String>,
    client: reqwest::Client,
    cache: Mutex<HashMap<String, (Option<String>, Instant)>>,
}

impl HostIdentity {
    pub fn new() -> Self {
        let local_id = read_raw_machine_id().map(|raw| host_fingerprint(&raw));
        let client = reqwest::Client::builder()
            .timeout(Duration::from_secs(5))
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .expect("构建 HostIdentity HTTP 客户端失败");
        Self {
            local_id,
            client,
            cache: Mutex::new(HashMap::new()),
        }
    }

    pub async fn is_local_backend(&self, base_url: &str) -> bool {
        let Some(ref local) = self.local_id else {
            return false;
        };
        let Ok(origin) = normalize_base(base_url) else {
            return false;
        };
        if let Ok(cache) = self.cache.lock() {
            if let Some((cached, at)) = cache.get(&origin) {
                if at.elapsed() < BACKEND_HOST_ID_TTL {
                    return cached.as_deref() == Some(local.as_str());
                }
            }
        }

        let resp = match self.client.get(format!("{origin}/remote/identity")).send().await {
            Ok(r) if r.status().is_success() => r,
            _ => return false,
        };
        let payload = resp
            .json::<ApiEnvelope<RemoteIdentityResp>>()
            .await
            .ok();
        let remote_host_id = payload.and_then(|p| p.data).and_then(|d| d.host_id);
        if let Ok(mut cache) = self.cache.lock() {
            cache.insert(origin, (remote_host_id.clone(), Instant::now()));
        }
        remote_host_id.as_deref() == Some(local.as_str())
    }
}

fn ensure_identity_matches(remote: &RemoteIdentityResp, expected: &RemoteBackendEntry) -> Result<(), IdentityError> {
    if remote.instance_id != expected.instance_id || remote.fingerprint != expected.fingerprint {
        return Err(IdentityError::new("IDENTITY_CHANGED", IDENTITY_CHANGED_MSG));
    }
    Ok(())
}

fn host_fingerprint(raw: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(raw.trim().as_bytes());
    let digest = hex::encode(hasher.finalize());
    digest.chars().take(16).collect()
}

#[cfg(windows)]
fn read_raw_machine_id() -> Option<String> {
    use windows_sys::Win32::System::Registry::{
        RegGetValueW, HKEY_LOCAL_MACHINE, RRF_RT_REG_SZ,
    };

    let subkey: Vec<u16> = "SOFTWARE\\Microsoft\\Cryptography\0"
        .encode_utf16()
        .collect();
    let value_name: Vec<u16> = "MachineGuid\0".encode_utf16().collect();
    let mut size: u32 = 0;

    unsafe {
        let status = RegGetValueW(
            HKEY_LOCAL_MACHINE,
            subkey.as_ptr(),
            value_name.as_ptr(),
            RRF_RT_REG_SZ,
            std::ptr::null_mut(),
            std::ptr::null_mut(),
            &mut size,
        );
        if status != 0 || size == 0 {
            return None;
        }
        let mut buf: Vec<u16> = vec![0; (size as usize / 2) + 1];
        let status = RegGetValueW(
            HKEY_LOCAL_MACHINE,
            subkey.as_ptr(),
            value_name.as_ptr(),
            RRF_RT_REG_SZ,
            std::ptr::null_mut(),
            buf.as_mut_ptr() as *mut _,
            &mut size,
        );
        if status != 0 {
            return None;
        }
        let len = buf.iter().position(|&c| c == 0).unwrap_or(buf.len());
        let text = String::from_utf16_lossy(&buf[..len]).trim().to_string();
        if text.is_empty() { None } else { Some(text) }
    }
}

#[cfg(not(windows))]
fn read_raw_machine_id() -> Option<String> {
    for path in ["/etc/machine-id", "/var/lib/dbus/machine-id"] {
        if let Ok(content) = fs::read_to_string(path) {
            let trimmed = content.trim().to_string();
            if !trimmed.is_empty() {
                return Some(trimmed);
            }
        }
    }
    None
}

fn normalize_base(raw: &str) -> Result<String, IdentityError> {
    let parsed = Url::parse(raw.trim())
        .map_err(|_| IdentityError::new("INVALID_URL", "后端地址不是合法的 URL"))?;
    if parsed.scheme() != "http" && parsed.scheme() != "https" {
        return Err(IdentityError::new("INVALID_URL", "后端地址必须是 http 或 https"));
    }
    Ok(parsed.origin().ascii_serialization())
}

fn read_json<T: serde::de::DeserializeOwned>(path: &Path) -> Option<T> {
    let raw = fs::read_to_string(path).ok()?;
    serde_json::from_str(&raw).ok()
}

/// 清洗设备展示名：去掉控制字符 → 取前 32 个字符 → 去掉首尾空白；清洗后为空返回 None。
fn clean_device_name(raw: &str) -> Option<String> {
    let cut: String = raw
        .chars()
        .filter(|c| !c.is_control())
        .take(MAX_DEVICE_NAME_CHARS)
        .collect();
    let trimmed = cut.trim();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed.to_string())
    }
}

/// 缺省设备展示名：本机主机名；取不到时退到后端地址的主机名。
fn default_device_name(base: &str) -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .ok()
        .filter(|name| !name.trim().is_empty())
        .or_else(|| {
            Url::parse(base)
                .ok()
                .and_then(|url| url.host_str().map(str::to_string))
        })
        .unwrap_or_else(|| base.to_string())
}

fn clean_opt(value: Option<String>) -> Option<String> {
    value
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

fn write_json_atomic<T: Serialize>(path: &Path, value: &T) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = path.with_extension(format!(
        "json.{}.{}.tmp",
        std::process::id(),
        TMP_SEQ.fetch_add(1, Ordering::Relaxed)
    ));
    let content = serde_json::to_string_pretty(value)?;
    fs::write(&tmp, content)?;
    fs::rename(&tmp, path)?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn legacy_backends_json_without_ssh_fields_deserializes() {
        let raw = r#"{
            "version": 1,
            "entries": [{
                "baseUrl": "http://127.0.0.1:50001",
                "alias": "alt",
                "instanceId": "inst-1",
                "fingerprint": "SHA256:abc",
                "deviceId": "dev-1",
                "deviceName": "alt",
                "kind": "DESKTOP"
            }]
        }"#;
        let parsed: StoredBackends = serde_json::from_str(raw).expect("老格式必须可反序列化");
        assert_eq!(parsed.entries.len(), 1);
        assert_eq!(parsed.entries[0].ssh_target, None);
        assert_eq!(parsed.entries[0].ssh_config_path, None);
        assert_eq!(parsed.entries[0].ssh_profile, None);
    }

    #[test]
    fn refresh_base_url_preserves_ssh_fields() {
        let dir = std::env::temp_dir().join(format!(
            "lingxi-identity-test-{}-{}",
            std::process::id(),
            Utc::now().timestamp_nanos_opt().unwrap_or_default()
        ));
        let identity = RemoteIdentity::new(dir.clone(), dir.join("bootstrap-code"), default_test_origin());
        let entry = RemoteBackendEntry {
            base_url: "http://127.0.0.1:50001".to_string(),
            alias: "alt".to_string(),
            instance_id: "inst-ssh".to_string(),
            fingerprint: "SHA256:xyz".to_string(),
            device_id: "dev-ssh".to_string(),
            device_name: "alt".to_string(),
            kind: "DESKTOP".to_string(),
            device_fingerprint: None,
            added_at: None,
            has_token: Some(true),
            ssh_target: Some("alt".to_string()),
            ssh_config_path: Some("C:/Users/me/.ssh/config".to_string()),
            ssh_profile: Some("default".to_string()),
        };
        identity.write_backends(&[entry.clone()]).expect("写入初始后端清单");
        let updated = identity
            .refresh_base_url(&entry, "http://127.0.0.1:59999")
            .expect("刷新 baseUrl 应成功");
        let _ = fs::remove_dir_all(&dir);

        assert_eq!(updated.base_url, "http://127.0.0.1:59999");
        assert_eq!(updated.ssh_target.as_deref(), Some("alt"));
        assert_eq!(
            updated.ssh_config_path.as_deref(),
            Some("C:/Users/me/.ssh/config")
        );
        assert_eq!(updated.ssh_profile.as_deref(), Some("default"));
    }

    #[test]
    fn corrupt_backends_file_is_an_error_not_an_empty_list() {
        let dir = std::env::temp_dir().join(format!(
            "lingxi-identity-corrupt-test-{}-{}",
            std::process::id(),
            Utc::now().timestamp_nanos_opt().unwrap_or_default()
        ));
        let identity = RemoteIdentity::new(dir.clone(), dir.join("bootstrap-code"), default_test_origin());
        // 还没有文件就是空表
        assert_eq!(identity.list().expect("缺失清单应该是空表").len(), 0);

        fs::create_dir_all(&dir).expect("创建测试目录");
        fs::write(dir.join("backends.json"), "{不是 JSON").expect("写入损坏的后端清单");
        assert!(
            identity.read_backends().is_err(),
            "损坏的清单必须报错，不能被当成空表再回写"
        );
        assert!(identity.list().is_err());
        // 认领也不能因为清单读不了就把地址当成未记录
        assert!(tauri::async_runtime::block_on(identity.claim_backend("http://127.0.0.1:50004")).is_none());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn claim_backend_returns_recorded_entry_without_network() {
        let dir = std::env::temp_dir().join(format!(
            "lingxi-identity-claim-test-{}-{}",
            std::process::id(),
            Utc::now().timestamp_nanos_opt().unwrap_or_default()
        ));
        let identity = RemoteIdentity::new(dir.clone(), dir.join("bootstrap-code"), default_test_origin());
        let entry = RemoteBackendEntry {
            base_url: "http://127.0.0.1:50003".to_string(),
            alias: "alt".to_string(),
            instance_id: "inst-claim".to_string(),
            fingerprint: "SHA256:claim".to_string(),
            device_id: "dev-claim".to_string(),
            device_name: "alt".to_string(),
            kind: "DESKTOP".to_string(),
            device_fingerprint: None,
            added_at: None,
            has_token: Some(true),
            ssh_target: Some("alt".to_string()),
            ssh_config_path: None,
            ssh_profile: None,
        };
        identity.write_backends(&[entry]).expect("写入初始后端清单");

        let claimed = tauri::async_runtime::block_on(identity.claim_backend("http://127.0.0.1:50003"))
            .expect("已记录的地址必须能认领到记录");
        assert_eq!(claimed.instance_id, "inst-claim");
        assert_eq!(claimed.ssh_target.as_deref(), Some("alt"));
        assert!(tauri::async_runtime::block_on(identity.claim_backend("not-a-url")).is_none());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn device_name_truncates_to_limit_and_drops_controls() {
        let ssh_target = "ibssh_qekgtdffmrqiu64qcoqa4yircq@ssh.instabox.sh:2222";
        let cleaned = clean_device_name(ssh_target).expect("超长 SSH 目标应被截断而不是整个丢弃");
        assert_eq!(cleaned.chars().count(), MAX_DEVICE_NAME_CHARS);
        assert!(ssh_target.starts_with(&cleaned));

        assert_eq!(clean_device_name(" \t\n "), None);
        assert_eq!(clean_device_name("  书房台式机\n").as_deref(), Some("书房台式机"));
        assert_eq!(
            clean_device_name(&"🙂".repeat(40)).map(|name| name.chars().count()),
            Some(MAX_DEVICE_NAME_CHARS)
        );
    }

    fn default_test_origin() -> String {
        "http://localhost:8088".to_string()
    }

    #[test]
    fn local_bootstrap_code_is_only_offered_to_the_local_default_origin() {
        let dir = std::env::temp_dir().join(format!(
            "lingxi-identity-bootstrap-code-test-{}-{}",
            std::process::id(),
            Utc::now().timestamp_nanos_opt().unwrap_or_default()
        ));
        fs::create_dir_all(&dir).expect("创建测试目录");
        fs::write(dir.join("bootstrap-code"), "123456").expect("写入本机接入码");
        let identity = RemoteIdentity::new(dir.clone(), dir.join("bootstrap-code"), default_test_origin());

        assert_eq!(
            identity.local_bootstrap_code("http://localhost:8088").as_deref(),
            Some("123456")
        );
        // 回环但换了地址：可能是别人的后端或别人的隧道，接入码不能给
        assert_eq!(identity.local_bootstrap_code("http://127.0.0.1:8088"), None);
        assert_eq!(identity.local_bootstrap_code("http://localhost:9000"), None);
        assert_eq!(identity.local_bootstrap_code("http://192.168.1.20:8088"), None);
        let _ = fs::remove_dir_all(&dir);
    }

    fn identity_in_temp_dir(tag: &str) -> (RemoteIdentity, PathBuf) {
        let dir = std::env::temp_dir().join(format!(
            "lingxi-identity-{tag}-{}-{}",
            std::process::id(),
            Utc::now().timestamp_nanos_opt().unwrap_or_default()
        ));
        let identity = RemoteIdentity::new(dir.clone(), dir.join("bootstrap-code"), default_test_origin());
        (identity, dir)
    }

    fn test_entry(base_url: &str, instance_id: &str, fingerprint: &str) -> RemoteBackendEntry {
        RemoteBackendEntry {
            base_url: base_url.to_string(),
            alias: String::new(),
            instance_id: instance_id.to_string(),
            fingerprint: fingerprint.to_string(),
            device_id: format!("dev-{instance_id}"),
            device_name: instance_id.to_string(),
            kind: "DESKTOP".to_string(),
            device_fingerprint: None,
            added_at: None,
            has_token: Some(true),
            ssh_target: None,
            ssh_config_path: None,
            ssh_profile: None,
        }
    }

    /// 一个确定没人监听的本地地址：绑一下拿到端口就放掉。
    fn closed_loopback_base() -> String {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("绑定空闲端口");
        let port = listener.local_addr().expect("读取端口").port();
        drop(listener);
        format!("http://127.0.0.1:{port}")
    }

    /// 假后端：只应答 `/remote/identity`，把身份串原样吐回；返回地址与收到的请求首行。
    fn spawn_identity_server(
        instance_id: &'static str,
        fingerprint: &'static str,
    ) -> (String, std::sync::Arc<Mutex<Vec<String>>>) {
        use std::io::{Read, Write};
        use std::sync::Arc;

        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("绑定假后端端口");
        let base = format!(
            "http://127.0.0.1:{}",
            listener.local_addr().expect("读取端口").port()
        );
        let seen = Arc::new(Mutex::new(Vec::new()));
        let recorded = Arc::clone(&seen);
        std::thread::spawn(move || {
            // 有界接客：测试进程不会为了一个不会关闭的监听线程一直挂着
            for mut stream in listener.incoming().flatten().take(8) {
                let mut buf = [0u8; 2048];
                let read = stream.read(&mut buf).unwrap_or(0);
                let request = String::from_utf8_lossy(&buf[..read]);
                let first_line = request.lines().next().unwrap_or_default().to_string();
                recorded.lock().unwrap().push(first_line);
                let body = format!(
                    "{{\"code\":1,\"data\":{{\"instanceId\":\"{instance_id}\",\"fingerprint\":\"{fingerprint}\"}}}}"
                );
                let response = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = stream.write_all(response.as_bytes());
                let _ = stream.flush();
            }
        });
        (base, seen)
    }

    #[test]
    fn cached_token_is_withheld_when_backend_is_unreachable() {
        let (identity, dir) = identity_in_temp_dir("token-unreachable");
        let base = closed_loopback_base();
        identity
            .write_backends(&[test_entry(&base, "inst-dead", "SHA256:dead")])
            .expect("写入后端清单");
        identity
            .write_token("inst-dead", "cached-token", 3600)
            .expect("写入缓存凭证");

        let out = tauri::async_runtime::block_on(identity.auth_token(&base));

        assert!(out.token.is_none(), "后端连不上时不得把缓存凭证交出去");
        assert_eq!(
            out.failure.map(|f| f.code).as_deref(),
            Some("BACKEND_UNREACHABLE"),
            "失败原因要原样带回，不能退化成「没有凭证」"
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn cached_token_is_handed_out_only_when_backend_identity_matches() {
        let (identity, dir) = identity_in_temp_dir("token-identity");
        let (base, requests) = spawn_identity_server("inst-live", "SHA256:live");
        identity
            .write_token("inst-live", "cached-token", 3600)
            .expect("写入缓存凭证");
        identity
            .write_backends(&[test_entry(&base, "inst-live", "SHA256:live")])
            .expect("写入后端清单");

        let out = tauri::async_runtime::block_on(identity.auth_token(&base));
        assert_eq!(out.token.as_deref(), Some("cached-token"), "身份对得上时照旧交缓存凭证");
        assert!(out.failure.is_none());
        assert!(
            requests.lock().unwrap()[0].starts_with("GET /remote/identity "),
            "核对必须真的问 /remote/identity"
        );

        // 端口后面换了另一台后端（隧道端口被复用、后端被重建）：旧凭证不能再交出去
        identity
            .write_backends(&[test_entry(&base, "inst-live", "SHA256:rebuilt")])
            .expect("改写后端清单");
        let rebuilt = tauri::async_runtime::block_on(identity.auth_token(&base));
        assert!(rebuilt.token.is_none(), "指纹对不上时不得把缓存凭证交出去");
        assert_eq!(rebuilt.failure.map(|f| f.code).as_deref(), Some("IDENTITY_CHANGED"));

        identity
            .write_token("inst-other", "other-token", 3600)
            .expect("写入另一台后端的缓存凭证");
        identity
            .write_backends(&[test_entry(&base, "inst-other", "SHA256:live")])
            .expect("改写后端清单");
        let other = tauri::async_runtime::block_on(identity.auth_token(&base));
        assert!(other.token.is_none(), "实例标识对不上时不得把缓存凭证交出去");
        assert_eq!(other.failure.map(|f| f.code).as_deref(), Some("IDENTITY_CHANGED"));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn identity_probe_is_reused_within_ttl() {
        let (identity, dir) = identity_in_temp_dir("token-probe-memo");
        let (base, requests) = spawn_identity_server("inst-memo", "SHA256:memo");
        identity
            .write_token("inst-memo", "cached-token", 3600)
            .expect("写入缓存凭证");
        identity
            .write_backends(&[test_entry(&base, "inst-memo", "SHA256:memo")])
            .expect("写入后端清单");

        for _ in 0..3 {
            let out = tauri::async_runtime::block_on(identity.auth_token(&base));
            assert_eq!(out.token.as_deref(), Some("cached-token"));
        }

        assert_eq!(
            requests.lock().unwrap().len(),
            1,
            "核对结论要在 TTL 内复用：文件预览这类路径每次取凭证都会走到这里"
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn renew_handshake_drops_the_cached_identity_verdict() {
        let (identity, dir) = identity_in_temp_dir("token-renew-memo");
        let (base, requests) = spawn_identity_server("inst-renew", "SHA256:renew");
        identity
            .write_token("inst-renew", "cached-token", 3600)
            .expect("写入缓存凭证");
        identity
            .write_backends(&[test_entry(&base, "inst-renew", "SHA256:renew")])
            .expect("写入后端清单");

        let first = tauri::async_runtime::block_on(identity.auth_token(&base));
        assert_eq!(first.token.as_deref(), Some("cached-token"), "首次核对应通过并记住");
        let after_first = requests.lock().unwrap().len();

        // 假后端没有 /remote/auth/challenge，续期必然失败；要点是它顺带把旧的核对结论作废了
        let renewed = tauri::async_runtime::block_on(identity.renew_token(&base));
        assert!(renewed.token.is_none());
        let after_renew = requests.lock().unwrap().len();
        assert!(after_renew > after_first, "续期路径必须自己重新问过后端");

        let again = tauri::async_runtime::block_on(identity.auth_token(&base));
        assert_eq!(again.token.as_deref(), Some("cached-token"));
        assert_eq!(
            requests.lock().unwrap().len(),
            after_renew + 1,
            "续期之后旧的核对结论不能再复用"
        );
        let _ = fs::remove_dir_all(&dir);
    }
}
