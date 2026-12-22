//! Android apps following the person between paired devices (mytop-project/tracker#1012, convergence step C2;
//! mytop-sync docs/APPS.md, the `apps` protocol). OniiDroid sends an installed app to a computer (the push flow:
//! it connects, offers, waits for the person there, then sends the files), and fetches the apps a computer keeps
//! for it (the pull flow). Android itself installs what arrives, through OniiDroid's ApkInstaller, which asks the
//! person again.
//!
//! Operations, each with the usual connection arguments (`seed`, `peer`, `addresses`, `name`, `disco`, `rendezvous`):
//!
//! - `app_send`: `package`, `label`, `version_name`, `version_code`, `signers`, `abis`, `apks` (`[{"name":
//!   "base.apk", "path": ...}]`), `dir` (an empty private folder for the offer), `cancel` (a file whose appearance
//!   withdraws the offer), `progress` (a progress file), `wait_ms` (how long to wait for an answer). The reply's
//!   `state` is the offer's last state (`installed`, `declined`, `expired`, `failed`, or `withdrawn` when cancelled),
//!   or `{"result": "agent_too_old"}` for a computer that takes no apps.
//! - `app_offers`: `{"offers": [...]}`, the offers that computer keeps for this device.
//! - `app_fetch`: `offer` (one of those), `dir` (where its files arrive), `progress`; the reply's `folder` holds them.
//! - `app_done`: `id`, `outcome` (`{"outcome": "installed"}`, `declined`, or `failed` with a `message`).

use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use droidtop_agent_core::apps::{self, AppFile, AppOffer, OfferState, Outcome as AppOutcome, OFFER_LIFETIME_MS};
use serde::Deserialize;
use serde_json::{json, Value};

use super::{bye, connect, key_of, path_arg, progress_file, Failure, Outcome};

#[derive(Deserialize)]
struct Apk {
    name: String,
    path: PathBuf,
}

fn now_ms() -> i64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0)
}

fn strings(v: &Value) -> Vec<String> {
    v.as_array().map(|a| a.iter().filter_map(|s| s.as_str().map(str::to_lowercase)).collect()).unwrap_or_default()
}

/// Puts each APK in [`dir`] under its offer name (a symbolic link: Android's APKs are readable where they are, and
/// are not copied) and describes the offer.
fn make_offer(args: &Value, dir: &Path) -> Result<AppOffer, Failure> {
    let apks: Vec<Apk> = serde_json::from_value(args["apks"].clone())?;
    std::fs::create_dir_all(dir).map_err(|e| Failure::Error(e.to_string()))?;
    let mut files: Vec<AppFile> = Vec::new();
    for apk in &apks {
        if !apps::is_file_name(&apk.name) || apk.name == apps::DATA_TAR {
            return Err(Failure::Error(format!("{} is not an APK an offer carries", apk.name)));
        }
        let link = dir.join(&apk.name);
        let _ = std::fs::remove_file(&link);
        #[cfg(unix)]
        std::os::unix::fs::symlink(&apk.path, &link).map_err(|e| Failure::Error(e.to_string()))?;
        #[cfg(not(unix))]
        std::fs::copy(&apk.path, &link).map_err(|e| Failure::Error(e.to_string()))?;
        files.push(apps::describe_file(&link, &apk.name)?);
    }
    let offer = AppOffer {
        id: apps::new_id(),
        package: args["package"].as_str().unwrap_or_default().to_string(),
        label: args["label"].as_str().unwrap_or_default().to_string(),
        version_name: args["version_name"].as_str().filter(|v| !v.is_empty()).map(str::to_string),
        version_code: args["version_code"].as_u64().unwrap_or(0),
        signers: strings(&args["signers"]),
        abis: strings(&args["abis"]),
        files,
        with_data: false,
        made_ms: now_ms(),
    };
    offer.check()?;
    Ok(offer)
}

fn state_json(id: &str, state: &OfferState) -> Value {
    json!({ "id": id, "state": serde_json::to_value(state).unwrap_or(Value::Null) })
}

pub(super) fn app_send(args: &Value) -> Outcome {
    let key = key_of(args)?;
    let dir = path_arg(args, "dir")?;
    let cancel = args["cancel"].as_str().map(PathBuf::from);
    let wait = Duration::from_millis(args["wait_ms"].as_u64().unwrap_or(OFFER_LIFETIME_MS as u64).min(OFFER_LIFETIME_MS as u64));
    let mut progress = progress_file(args["progress"].as_str().map(PathBuf::from));
    let offer = make_offer(args, &dir)?;
    let mut s = connect(&key, args)?;
    if !s.features.iter().any(|f| f == apps::FEATURE) {
        bye(s);
        return Ok(json!({ "result": "agent_too_old" }));
    }
    let cancelled = || cancel.as_ref().is_some_and(|c| c.exists());
    let result = (|| -> Result<Value, Failure> {
        let mut state = apps::offer(&mut s.ch, &offer)?;
        let deadline = Instant::now() + wait;
        while state == OfferState::Waiting {
            if cancelled() || Instant::now() >= deadline {
                apps::withdraw(&mut s.ch, &offer.id)?;
                return Ok(json!({ "id": offer.id, "state": { "state": "withdrawn" } }));
            }
            std::thread::sleep(Duration::from_millis(1500));
            state = apps::state(&mut s.ch, &offer.id)?;
        }
        if state == OfferState::Accepted {
            state = apps::push(&mut s.ch, &offer, &dir, &mut progress)?;
        }
        Ok(state_json(&offer.id, &state))
    })();
    bye(s);
    let _ = std::fs::remove_dir_all(&dir);
    result
}

pub(super) fn app_offers(args: &Value) -> Outcome {
    let key = key_of(args)?;
    let mut s = connect(&key, args)?;
    let reply = if s.features.iter().any(|f| f == apps::FEATURE) {
        let offers: Vec<AppOffer> = apps::offers(&mut s.ch)?.into_iter().filter(|o| o.check().is_ok() && !o.expired(now_ms())).collect();
        json!({ "offers": offers })
    } else {
        json!({ "offers": [], "result": "agent_too_old" })
    };
    bye(s);
    Ok(reply)
}

pub(super) fn app_fetch(args: &Value) -> Outcome {
    let key = key_of(args)?;
    let offer: AppOffer = serde_json::from_value(args["offer"].clone())?;
    let dir = path_arg(args, "dir")?;
    std::fs::create_dir_all(&dir).map_err(|e| Failure::Error(e.to_string()))?;
    let mut progress = progress_file(args["progress"].as_str().map(PathBuf::from));
    let mut s = connect(&key, args)?;
    let folder = apps::pull(&mut s.ch, &offer, &dir, &mut progress);
    bye(s);
    Ok(json!({ "folder": folder?.display().to_string() }))
}

pub(super) fn app_done(args: &Value) -> Outcome {
    let key = key_of(args)?;
    let id = args["id"].as_str().unwrap_or_default().to_string();
    let outcome: AppOutcome = serde_json::from_value(args["outcome"].clone())?;
    let mut s = connect(&key, args)?;
    let done = apps::done(&mut s.ch, &id, outcome);
    bye(s);
    done?;
    Ok(json!({}))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_offer_is_made_from_the_apps_files_by_link() {
        let dir = std::env::temp_dir().join(format!("droidtop-app-offer-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let apk = dir.join("installed.apk");
        std::fs::write(&apk, b"PK pretend apk").unwrap();
        let args = json!({
            "package": "org.example.notes", "label": "Notes", "version_name": "1.0", "version_code": 3,
            "signers": ["AB".repeat(32)], "abis": ["arm64-v8a"],
            "apks": [{ "name": "base.apk", "path": apk }],
        });
        let offer = make_offer(&args, &dir.join("offer")).unwrap_or_else(|_| panic!("offer not made"));
        assert_eq!(offer.files[0].path, "base.apk");
        assert_eq!(offer.files[0].size, 14);
        assert_eq!(offer.signers, vec!["ab".repeat(32)], "signer digests are lower case");
        assert!(!offer.with_data);
        let bad = json!({ "package": "org.example.notes", "label": "Notes", "apks": [{ "name": "data.tar", "path": apk }] });
        assert!(make_offer(&bad, &dir.join("bad")).is_err());
    }
}
