//! The initial handheld save host admits one literal file for one authenticated
//! peer and one local game receipt. Native launch and transfer leases must use
//! the same authority; a UI's "not running" indication is not such proof.
//!
//! No production caller grants a lease yet. The managed Android launch backend
//! must provide its actual stopped/launch receipt before enabling this path.
//! Admission constructors therefore compile only in the regression test build;
//! production retains the empty listener/claim path, but cannot stage a grant.

use droidtop_agent_core::keys::PeerId;
#[cfg(test)]
use droidtop_agent_core::managed_save::DirectoryIdentity;
use droidtop_agent_core::managed_save::ManagedSaveFile;
use droidtop_agent_core::proto::GameRef;
#[cfg(test)]
use droidtop_agent_core::saves;
use droidtop_agent_core::{Error, Result};
#[cfg(test)]
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

#[cfg(test)]
const MAX_SAVE_BYTES: u64 = 64 * 1024 * 1024;

#[derive(Clone, Debug, PartialEq, Eq)]
pub(super) struct LocalGameReceipt {
    pub key: String,
    pub version: String,
    /// Locally admitted copy receipt, not a remotely supplied title.
    pub receipt: String,
}

/// Explicitly approved scope, never built from a peer request or a glob.
#[derive(Clone, Debug)]
pub(super) struct SaveApproval {
    peer: PeerId,
    game: LocalGameReceipt,
    #[cfg(test)]
    root: PathBuf,
    #[cfg(test)]
    root_identity: DirectoryIdentity,
    #[cfg(test)]
    parent_identity: DirectoryIdentity,
    #[cfg(test)]
    literal: String,
    #[cfg(test)]
    max_bytes: u64,
    #[cfg(test)]
    archive: PathBuf,
    #[cfg(test)]
    archive_identity: DirectoryIdentity,
}

#[cfg(test)]
impl SaveApproval {
    pub(super) fn admit(
        peer: PeerId,
        game: LocalGameReceipt,
        root: PathBuf,
        literal: String,
        max_bytes: u64,
        archive: PathBuf,
    ) -> Option<Self> {
        let (token, pieces) = saves::parse_name(&literal)?;
        if token != "<base>"
            || literal.contains(['*', '?'])
            || game.key.is_empty()
            || game.version.is_empty()
            || game.receipt.is_empty()
            || max_bytes == 0
            || max_bytes > MAX_SAVE_BYTES
        {
            return None;
        }
        let root_identity = DirectoryIdentity::existing(&root).ok()?;
        let archive_identity = DirectoryIdentity::existing(&archive).ok()?;
        if archive.starts_with(&root) || root.starts_with(&archive) {
            return None;
        }
        let file = pieces.iter().fold(root.clone(), |path, part| path.join(part));
        let parent = file.parent()?.to_owned();
        let parent_identity = DirectoryIdentity::existing(&parent).ok()?;
        if parent_identity.device != root_identity.device {
            return None;
        }
        let approval = Self { peer, game, root, root_identity, parent_identity, literal, max_bytes, archive, archive_identity };
        approval.open_scope().ok()?;
        Some(approval)
    }

    fn open_scope(&self) -> Result<ManagedSaveFile> {
        ManagedSaveFile::open(
            self.root.clone(),
            self.root_identity,
            self.parent_identity,
            self.literal.clone(),
            self.max_bytes,
            self.archive.clone(),
            self.archive_identity,
            false,
        )
    }
}

#[derive(Debug, PartialEq, Eq)]
enum State {
    Unknown,
    Stopped(LocalGameReceipt),
    Transferring(LocalGameReceipt),
    #[cfg(test)]
    Running(LocalGameReceipt),
}

/// Shared native admission gate. Unknown is the default; dropping a launch
/// without an explicit backend stop acknowledgement never asserts "stopped".
#[derive(Clone, Debug)]
pub(super) struct LaunchGate(Arc<Mutex<State>>);

#[cfg(test)]
impl LaunchGate {
    pub(super) fn new() -> Self {
        Self(Arc::new(Mutex::new(State::Unknown)))
    }

    // This must be called only by the actual managed backend following an
    // authoritative stop receipt, not by the shell or an untrusted request.
    pub(super) fn admit_stopped(&self, receipt: LocalGameReceipt) -> bool {
        let Ok(mut state) = self.0.lock() else { return false };
        if *state != State::Unknown {
            return false;
        }
        *state = State::Stopped(receipt);
        true
    }

    pub(super) fn begin_launch(&self, receipt: &LocalGameReceipt) -> Option<LaunchLease> {
        let mut state = self.0.lock().ok()?;
        if *state != State::Stopped(receipt.clone()) {
            return None;
        }
        *state = State::Running(receipt.clone());
        Some(LaunchLease { gate: self.clone(), receipt: receipt.clone(), stopped: false })
    }

    pub(super) fn begin_transfer(&self, approval: SaveApproval, peer: PeerId) -> Option<SaveSession> {
        if peer != approval.peer {
            return None;
        }
        let scope = approval.open_scope().ok()?;
        let mut state = self.0.lock().ok()?;
        if *state != State::Stopped(approval.game.clone()) {
            return None;
        }
        *state = State::Transferring(approval.game.clone());
        Some(SaveSession { gate: self.clone(), approval, scope, transport_stop: None, deadline: None })
    }
}

#[cfg(test)]
pub(super) struct LaunchLease {
    gate: LaunchGate,
    receipt: LocalGameReceipt,
    stopped: bool,
}

#[cfg(test)]
impl LaunchLease {
    /// The backend has actually stopped this exact launch; other or missing
    /// receipts cannot clear the gate.
    pub(super) fn acknowledge_stopped(mut self, receipt: &LocalGameReceipt) -> bool {
        if receipt != &self.receipt {
            return false;
        }
        let Ok(mut state) = self.gate.0.lock() else { return false };
        if *state != State::Running(self.receipt.clone()) {
            return false;
        }
        *state = State::Stopped(self.receipt.clone());
        self.stopped = true;
        true
    }
}

#[cfg(test)]
impl Drop for LaunchLease {
    fn drop(&mut self) {
        if self.stopped {
            return;
        }
        if let Ok(mut state) = self.gate.0.lock() {
            if *state == State::Running(self.receipt.clone()) {
                *state = State::Unknown;
            }
        }
    }
}

/// One session consumes the transfer lease; it cannot be reused concurrently
/// by another authenticated connection, or while a managed launch is running.
pub(super) struct SaveSession {
    gate: LaunchGate,
    approval: SaveApproval,
    scope: ManagedSaveFile,
    transport_stop: Option<Arc<AtomicBool>>,
    deadline: Option<Instant>,
}

impl SaveSession {
    fn active(&self) -> bool {
        if self.deadline.is_some_and(|until| until <= Instant::now())
            || self.transport_stop.as_ref().is_some_and(|stop| stop.load(Ordering::Acquire))
        {
            return false;
        }
        self.gate.0.lock().ok().is_some_and(|state| *state == State::Transferring(self.approval.game.clone()))
            && self.scope.current().is_ok()
    }

    pub(super) fn offers(&self, peer: &PeerId) -> bool {
        peer == &self.approval.peer && self.active()
    }

    pub(super) fn deadline(&self) -> Option<Instant> {
        self.deadline
    }

    pub(super) fn managed(&self, peer: &PeerId, game: &GameRef) -> Result<&ManagedSaveFile> {
        if game.key != self.approval.game.key || !self.offers(peer) {
            return Err(Error::Protocol("no current exact save approval for this peer and game".into()));
        }
        Ok(&self.scope)
    }
}

/// One pending, already admitted, exclusive save lease. The listener only
/// claims it after actual peer authentication. No JSON operation registers it:
/// the managed backend must supply the lease; ordinary startup is empty.
#[derive(Clone)]
pub(super) struct ManagedOffers {
    pending: Arc<Mutex<Option<PendingOffer>>>,
    claimed_lifetime: Duration,
}
impl Default for ManagedOffers {
    fn default() -> Self {
        Self { pending: Arc::new(Mutex::new(None)), claimed_lifetime: Duration::from_secs(600) }
    }
}
struct PendingOffer {
    expiry: Instant,
    session: SaveSession,
}

impl ManagedOffers {
    #[cfg(test)]
    fn with_claimed_lifetime(claimed_lifetime: Duration) -> Self {
        Self { claimed_lifetime, ..Self::default() }
    }

    #[cfg(test)]
    pub(super) fn stage(&self, session: SaveSession, lifetime: Duration) -> bool {
        if lifetime.is_zero() || lifetime > Duration::from_secs(120) || !session.active() {
            return false;
        }
        let Some(expiry) = Instant::now().checked_add(lifetime) else {
            return false;
        };
        self.expire();
        let Ok(mut pending) = self.pending.lock() else {
            return false;
        };
        if pending.is_some() {
            return false;
        }
        *pending = Some(PendingOffer { expiry, session });
        true
    }

    pub(super) fn expire(&self) {
        if let Ok(mut pending) = self.pending.lock() {
            if pending.as_ref().is_some_and(|offer| offer.expiry <= Instant::now() || !offer.session.active()) {
                *pending = None;
            }
        }
    }

    pub(super) fn claim(&self, peer: &PeerId, stop: Arc<AtomicBool>) -> Option<SaveSession> {
        self.expire();
        let mut pending = self.pending.lock().ok()?;
        let offer = pending.as_ref()?;
        if stop.load(Ordering::Acquire) || offer.expiry <= Instant::now() || !offer.session.offers(peer) {
            return None;
        }
        let mut session = pending.take()?.session;
        session.transport_stop = Some(stop);
        session.deadline = Some(Instant::now().checked_add(self.claimed_lifetime)?);
        Some(session)
    }

    pub(super) fn clear(&self) {
        if let Ok(mut pending) = self.pending.lock() {
            *pending = None;
        }
    }
}

impl Drop for SaveSession {
    fn drop(&mut self) {
        if let Ok(mut state) = self.gate.0.lock() {
            if *state == State::Transferring(self.approval.game.clone()) {
                // A storage/mount replacement revokes the stopped receipt
                // until the actual backend verifies the new one.
                *state = if self.scope.current().is_ok() { State::Stopped(self.approval.game.clone()) } else { State::Unknown };
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::api::HandheldHost;
    use droidtop_agent_core::channel::Channel;
    use droidtop_agent_core::keys::DeviceKey;
    use droidtop_agent_core::proto::{Request, Response, NOT_OFFERED};
    use droidtop_agent_core::savesync::{entry_for, send_contents};
    use droidtop_agent_core::server::serve;
    use std::fs;
    use std::net::{TcpListener, TcpStream};
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::thread;

    struct Fixture {
        dir: PathBuf,
        root: PathBuf,
        archive: PathBuf,
        file: PathBuf,
        receipt: LocalGameReceipt,
        game: GameRef,
    }

    impl Fixture {
        fn new() -> Self {
            static NEXT: AtomicUsize = AtomicUsize::new(0);
            let dir = std::env::temp_dir().join(format!("handheld-save-{}-{}", std::process::id(), NEXT.fetch_add(1, Ordering::Relaxed)));
            fs::create_dir(&dir).unwrap();
            let root = dir.join("game");
            let archive = dir.join("archive");
            fs::create_dir(&root).unwrap();
            fs::create_dir(&archive).unwrap();
            let file = root.join("slot.sav");
            fs::write(&file, b"handheld original").unwrap();
            fs::write(root.join("sibling.sav"), b"not shared").unwrap();
            let receipt = LocalGameReceipt { key: "rom:fixture".into(), version: "v1".into(), receipt: "synthetic approval".into() };
            let game = GameRef { key: receipt.key.clone(), title: "Synthetic game".into() };
            Self { dir, root, archive, file, receipt, game }
        }

        fn approval(&self, peer: PeerId) -> SaveApproval {
            SaveApproval::admit(peer, self.receipt.clone(), self.root.clone(), "<base>/slot.sav".into(), 4096, self.archive.clone())
                .unwrap()
        }

        fn host(&self, peer: PeerId, save: Option<SaveSession>) -> HandheldHost {
            HandheldHost {
                name: "Handheld fixture".into(),
                values: Default::default(),
                state: self.dir.join("announced.json"),
                writing: Arc::new(Mutex::new(())),
                peer: None,
                save: None,
            }
            .for_peer(peer, save)
        }
    }

    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.dir);
        }
    }

    fn session(host: HandheldHost, server_key: DeviceKey, client_key: DeviceKey, f: impl FnOnce(&mut Channel<TcpStream>)) {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let server_id = server_key.peer_id();
        let peer = client_key.peer_id();
        let server = thread::spawn(move || {
            let (stream, _) = listener.accept().unwrap();
            let mut ch = Channel::accept(stream, &server_key, |p| *p == peer).unwrap();
            serve(&mut ch, &host).unwrap();
        });
        let mut ch = Channel::connect(TcpStream::connect(addr).unwrap(), &client_key, &server_id).unwrap();
        assert!(matches!(
            ask(
                &mut ch,
                Request::Hello {
                    name: "Synthetic client".into(),
                    version: droidtop_agent_core::PROTOCOL_VERSION,
                    features: droidtop_agent_core::FEATURES.iter().map(|f| f.to_string()).collect(),
                    disco: None
                }
            ),
            Response::Hello { .. }
        ));
        f(&mut ch);
        let _ = ch.send_json(&Request::Bye);
        drop(ch);
        server.join().unwrap();
    }

    fn ask(ch: &mut Channel<TcpStream>, request: Request) -> Response {
        ch.send_json(&request).unwrap();
        ch.recv_json().unwrap()
    }

    #[test]
    fn encrypted_handheld_host_offers_and_receives_only_the_approved_existing_file() {
        let fixture = Fixture::new();
        let client = DeviceKey::generate();
        let peer = client.peer_id();
        let gate = LaunchGate::new();
        assert!(gate.admit_stopped(fixture.receipt.clone()));
        let lease = gate.begin_transfer(fixture.approval(peer), peer).unwrap();
        assert!(gate.begin_launch(&fixture.receipt).is_none());
        let host = fixture.host(peer, Some(lease));
        let incoming = fixture.dir.join("incoming");
        fs::write(&incoming, b"verified peer replacement").unwrap();
        session(host, DeviceKey::generate(), client, |ch| {
            let spec = ask(ch, Request::SaveSpec { game: fixture.game.clone() });
            assert!(matches!(spec, Response::SaveSpec { spec: Some(s) } if s.patterns == vec!["<base>/slot.sav"]));
            let manifest = ask(ch, Request::SaveManifest { game: fixture.game.clone() });
            assert!(matches!(manifest, Response::Manifest { files } if files.len()==1 && files[0].name=="<base>/slot.sav"));
            let wrong = GameRef { key: "rom:other".into(), title: fixture.game.title.clone() };
            assert!(matches!(ask(ch, Request::SaveSpec { game: wrong }), Response::Error { .. }));
            let file = entry_for("<base>/slot.sav", &incoming).unwrap();
            ch.send_json(&Request::FilePut { game: fixture.game.clone(), file: file.clone() }).unwrap();
            send_contents(ch, &incoming, file.size).unwrap();
            assert!(matches!(ch.recv_json::<Response>().unwrap(), Response::Ok));
            let sibling = entry_for("<base>/sibling.sav", &incoming).unwrap();
            ch.send_json(&Request::FilePut { game: fixture.game.clone(), file: sibling.clone() }).unwrap();
            assert!(matches!(ch.recv_json::<Response>().unwrap(), Response::Error { .. }));
        });
        assert_eq!(fs::read(&fixture.file).unwrap(), b"verified peer replacement");
        assert_eq!(fs::read(fixture.root.join("sibling.sav")).unwrap(), b"not shared");
        assert!(gate.begin_launch(&fixture.receipt).is_some());
    }

    #[test]
    fn wrong_peer_has_no_offer_and_missing_mount_cannot_create_fallback() {
        let fixture = Fixture::new();
        let owner = DeviceKey::generate().peer_id();
        let wrong = DeviceKey::generate();
        let wrong_id = wrong.peer_id();
        let gate = LaunchGate::new();
        assert!(gate.admit_stopped(fixture.receipt.clone()));
        assert!(gate.begin_transfer(fixture.approval(owner), wrong_id).is_none());
        // A peer known for announcements — but not for this save — still has no offer.
        session(fixture.host(wrong_id, None), DeviceKey::generate(), wrong, |ch| {
            assert!(
                matches!(ask(ch, Request::SaveSpec { game: fixture.game.clone() }), Response::Error { code: Some(c), .. } if c==NOT_OFFERED)
            );
        });
        let client = DeviceKey::generate();
        let peer = client.peer_id();
        let lease = gate.begin_transfer(fixture.approval(peer), peer).unwrap();
        fs::rename(&fixture.root, fixture.dir.join("mount-withdrawn")).unwrap();
        session(fixture.host(peer, Some(lease)), DeviceKey::generate(), client, |ch| {
            assert!(
                matches!(ask(ch, Request::SaveManifest { game: fixture.game.clone() }), Response::Error { code: Some(c), .. } if c==NOT_OFFERED)
            );
        });
        assert!(!fixture.root.exists());
        assert_eq!(fs::read(fixture.dir.join("mount-withdrawn/slot.sav")).unwrap(), b"handheld original");
        assert!(gate.begin_launch(&fixture.receipt).is_none());
    }

    #[test]
    fn launch_and_transfer_share_actual_lease_and_scope_refuses_aliases() {
        let fixture = Fixture::new();
        let peer = DeviceKey::generate().peer_id();
        let gate = LaunchGate::new();
        assert!(gate.begin_transfer(fixture.approval(peer), peer).is_none());
        assert!(gate.admit_stopped(fixture.receipt.clone()));
        let launch = gate.begin_launch(&fixture.receipt).unwrap();
        assert!(gate.begin_transfer(fixture.approval(peer), peer).is_none());
        let wrong_version = LocalGameReceipt { version: "other".into(), ..fixture.receipt.clone() };
        assert!(!launch.acknowledge_stopped(&wrong_version));
        assert!(gate.begin_transfer(fixture.approval(peer), peer).is_none());
        assert!(gate.admit_stopped(fixture.receipt.clone()));
        let launch = gate.begin_launch(&fixture.receipt).unwrap();
        assert!(launch.acknowledge_stopped(&fixture.receipt));
        let lease = gate.begin_transfer(fixture.approval(peer), peer).unwrap();
        assert!(gate.begin_transfer(fixture.approval(peer), peer).is_none());
        drop(lease);
        assert!(SaveApproval::admit(
            peer,
            fixture.receipt.clone(),
            fixture.root.clone(),
            "<base>/*.sav".into(),
            4096,
            fixture.archive.clone()
        )
        .is_none());
        fs::rename(&fixture.file, fixture.root.join("SLOT.SAV")).unwrap();
        assert!(SaveApproval::admit(
            peer,
            fixture.receipt.clone(),
            fixture.root.clone(),
            "<base>/slot.sav".into(),
            4096,
            fixture.archive.clone()
        )
        .is_none());
    }

    fn real_listener(fixture: &Fixture, server: &DeviceKey, peers: &[PeerId], offers: ManagedOffers) -> (crate::api::Serving, u16) {
        let args = serde_json::json!({
            "seed": droidtop_agent_core::hex::encode(&server.seed()),
            "name": "Synthetic listener",
            "port": 0,
            "peers": peers.iter().map(PeerId::to_hex).collect::<Vec<_>>(),
            "state": fixture.dir.join("real-listener.json"),
        });
        crate::api::start_handheld_listener(&args, offers, false).ok().expect("loopback listener starts")
    }

    fn connect_listener(port: u16, client: &DeviceKey, server: &DeviceKey) -> Channel<TcpStream> {
        let stream = TcpStream::connect(("127.0.0.1", port)).unwrap();
        stream.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
        stream.set_write_timeout(Some(Duration::from_secs(3))).unwrap();
        let mut ch = Channel::connect(stream, client, &server.peer_id()).unwrap();
        assert!(matches!(
            ask(
                &mut ch,
                Request::Hello {
                    name: "Synthetic client".into(),
                    version: droidtop_agent_core::PROTOCOL_VERSION,
                    features: droidtop_agent_core::FEATURES.iter().map(|f| f.to_string()).collect(),
                    disco: None,
                }
            ),
            Response::Hello { .. }
        ));
        ch
    }

    #[test]
    fn actual_listener_claims_once_for_the_exact_authenticated_peer() {
        let fixture = Fixture::new();
        let server = DeviceKey::generate();
        let client = DeviceKey::generate();
        let wrong = DeviceKey::generate();
        let peer = client.peer_id();
        let offers = ManagedOffers::default();
        let gate = LaunchGate::new();
        assert!(gate.admit_stopped(fixture.receipt.clone()));
        assert!(offers.stage(gate.begin_transfer(fixture.approval(peer), peer).unwrap(), Duration::from_secs(10)));
        let (serving, port) = real_listener(&fixture, &server, &[peer, wrong.peer_id()], offers);
        let mut other = connect_listener(port, &wrong, &server);
        assert!(matches!(ask(&mut other, Request::SaveSpec { game: fixture.game.clone() }), Response::Error { .. }));
        let _ = other.send_json(&Request::Bye);
        drop(other);
        let mut ch = connect_listener(port, &client, &server);
        assert!(matches!(ask(&mut ch, Request::SaveSpec { game: fixture.game.clone() }), Response::SaveSpec { spec: Some(_) }));
        let incoming = fixture.dir.join("incoming-real");
        fs::write(&incoming, b"real listener copy").unwrap();
        let entry = entry_for("<base>/slot.sav", &incoming).unwrap();
        ch.send_json(&Request::FilePut { game: fixture.game.clone(), file: entry.clone() }).unwrap();
        send_contents(&mut ch, &incoming, entry.size).unwrap();
        assert!(matches!(ch.recv_json::<Response>().unwrap(), Response::Ok));
        ch.send_json(&Request::Bye).unwrap();
        drop(ch);
        let mut replay = connect_listener(port, &client, &server);
        assert!(matches!(ask(&mut replay, Request::SaveSpec { game: fixture.game.clone() }), Response::Error { .. }));
        let _ = replay.send_json(&Request::Bye);
        drop(replay);
        serving.stop();
        assert_eq!(fs::read(&fixture.file).unwrap(), b"real listener copy");
        assert_eq!(fs::read(fixture.root.join("sibling.sav")).unwrap(), b"not shared");
    }

    #[test]
    fn actual_listener_stop_interrupts_partial_write_and_releases_exclusive_lease() {
        let fixture = Fixture::new();
        let server = DeviceKey::generate();
        let client = DeviceKey::generate();
        let peer = client.peer_id();
        let gate = LaunchGate::new();
        assert!(gate.admit_stopped(fixture.receipt.clone()));
        let offers = ManagedOffers::default();
        assert!(offers.stage(gate.begin_transfer(fixture.approval(peer), peer).unwrap(), Duration::from_secs(10)));
        let (serving, port) = real_listener(&fixture, &server, &[peer], offers);
        let mut ch = connect_listener(port, &client, &server);
        let incoming = fixture.dir.join("incoming-partial");
        fs::write(&incoming, vec![1u8; 4096]).unwrap();
        let entry = entry_for("<base>/slot.sav", &incoming).unwrap();
        ch.send_json(&Request::FilePut { game: fixture.game.clone(), file: entry }).unwrap();
        ch.send(&vec![1u8; 2048]).unwrap();
        let partial = fixture.root.join(".slot.sav.dtpart");
        for _ in 0..100 {
            if partial.exists() {
                break;
            }
            thread::sleep(Duration::from_millis(10));
        }
        assert!(partial.exists());
        assert!(serving.stop());
        assert!(ch.recv_json::<Response>().is_err());
        drop(ch);
        let mut released = false;
        for _ in 0..100 {
            if gate.begin_launch(&fixture.receipt).is_some() {
                released = true;
                break;
            }
            thread::sleep(Duration::from_millis(10));
        }
        assert!(released);
        assert!(!partial.exists());
        assert_eq!(fs::read(&fixture.file).unwrap(), b"handheld original");
        assert_eq!(fs::read(fixture.root.join("sibling.sav")).unwrap(), b"not shared");
    }

    #[test]
    fn pending_offer_expiry_releases_gate_and_leaves_listener_announcement_only() {
        let fixture = Fixture::new();
        let server = DeviceKey::generate();
        let client = DeviceKey::generate();
        let peer = client.peer_id();
        let gate = LaunchGate::new();
        assert!(gate.admit_stopped(fixture.receipt.clone()));
        let offers = ManagedOffers::default();
        assert!(offers.stage(gate.begin_transfer(fixture.approval(peer), peer).unwrap(), Duration::from_millis(10)));
        let (serving, port) = real_listener(&fixture, &server, &[peer], offers);
        thread::sleep(Duration::from_millis(300));
        let mut ch = connect_listener(port, &client, &server);
        assert!(matches!(ask(&mut ch, Request::SaveSpec { game: fixture.game.clone() }), Response::Error { .. }));
        assert!(gate.begin_launch(&fixture.receipt).is_some());
        serving.stop();
    }

    #[test]
    fn actual_claimed_deadline_interrupts_a_connection_with_an_incomplete_body() {
        let fixture = Fixture::new();
        let server = DeviceKey::generate();
        let client = DeviceKey::generate();
        let peer = client.peer_id();
        let gate = LaunchGate::new();
        assert!(gate.admit_stopped(fixture.receipt.clone()));
        let offers = ManagedOffers::with_claimed_lifetime(Duration::from_millis(400));
        assert!(offers.stage(gate.begin_transfer(fixture.approval(peer), peer).unwrap(), Duration::from_secs(10)));
        let (serving, port) = real_listener(&fixture, &server, &[peer], offers);
        let mut ch = connect_listener(port, &client, &server);
        let incoming = fixture.dir.join("deadline-partial");
        fs::write(&incoming, vec![1u8; 4096]).unwrap();
        let entry = entry_for("<base>/slot.sav", &incoming).unwrap();
        ch.send_json(&Request::FilePut { game: fixture.game.clone(), file: entry }).unwrap();
        ch.send(&vec![1u8; 2048]).unwrap();
        let partial = fixture.root.join(".slot.sav.dtpart");
        for _ in 0..30 {
            if partial.exists() {
                break;
            }
            thread::sleep(Duration::from_millis(5));
        }
        assert!(partial.exists());
        // No explicit stop: the listener's absolute deadline must close the transport.
        assert!(ch.recv_json::<Response>().is_err());
        drop(ch);
        assert!(serving.stop());
        assert!(gate.begin_launch(&fixture.receipt).is_some());
        assert!(!partial.exists());
        assert_eq!(fs::read(&fixture.file).unwrap(), b"handheld original");
    }
}
