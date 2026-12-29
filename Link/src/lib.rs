//! Private transport for DeskPilot's pinned HTTPS protocol only.
//! One QUIC bidirectional stream carries one HTTP/TLS connection. The PC destination
//! is fixed by the local app at startup and can never be selected by a remote peer.
use iroh::{
    endpoint::{presets, Connection},
    Endpoint, EndpointId, SecretKey,
};
use std::future::IntoFuture;
use std::{
    collections::HashMap,
    net::Ipv4Addr,
    sync::{
        atomic::{AtomicU64, Ordering},
        LazyLock, Mutex,
    },
    time::Duration,
};
use tokio::{
    io::{copy, AsyncWriteExt},
    net::{TcpListener, TcpStream},
    runtime::Runtime,
    task::{AbortHandle, JoinSet},
    time::timeout,
};

const ALPN: &[u8] = b"deskpilot/https/2";
const LOCAL: Ipv4Addr = Ipv4Addr::LOCALHOST;
const WAIT: Duration = Duration::from_secs(25);
static RT: LazyLock<Runtime> = LazyLock::new(|| {
    tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .thread_name("DeskPilot link")
        .build()
        .expect("async runtime")
});
static LINKS: LazyLock<Mutex<HashMap<u64, AbortHandle>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));
static NEXT: AtomicU64 = AtomicU64::new(1);

fn track(task: tokio::task::JoinHandle<()>, port: u16) -> u64 {
    let handle = (NEXT.fetch_add(1, Ordering::Relaxed) << 16) | port as u64;
    LINKS.lock().unwrap().insert(handle, task.abort_handle());
    handle
}

async fn pipe(
    socket: TcpStream,
    mut send: iroh::endpoint::SendStream,
    mut recv: iroh::endpoint::RecvStream,
) {
    let _ = socket.set_nodelay(true);
    let (mut input, mut output) = socket.into_split();
    let write = async {
        let result = copy(&mut input, &mut send).await;
        let _ = send.finish();
        result
    };
    let read = async {
        let result = copy(&mut recv, &mut output).await;
        let _ = output.shutdown().await;
        result
    };
    let _ = tokio::try_join!(write, read);
}
async fn accept_peer(conn: Connection, port: u16) {
    let mut streams = JoinSet::new();
    while let Ok((send, recv)) = conn.accept_bi().await {
        while streams.try_join_next().is_some() {}
        if streams.len() >= 16 {
            continue;
        }
        streams.spawn(async move {
            if let Ok(socket) = TcpStream::connect((LOCAL, port)).await {
                pipe(socket, send, recv).await;
            }
        });
    }
}
async fn serve(endpoint: Endpoint, port: u16) {
    let mut peers = JoinSet::new();
    while let Some(request) = endpoint.accept().await {
        while peers.try_join_next().is_some() {}
        if peers.len() >= 12 {
            request.refuse();
            continue;
        }
        peers.spawn(async move {
            if let Ok(Ok(c)) = timeout(WAIT, request.into_future()).await {
                accept_peer(c, port).await;
            }
        });
    }
}
async fn start_host(key: [u8; 32], port: u16, out: &mut [u8; 32]) -> Option<u64> {
    let endpoint = Endpoint::builder(presets::N0)
        .secret_key(SecretKey::from_bytes(&key))
        .alpns(vec![ALPN.to_vec()])
        .bind()
        .await
        .ok()?;
    timeout(WAIT, endpoint.online()).await.ok()?;
    out.copy_from_slice(endpoint.id().as_bytes());
    Some(track(tokio::spawn(serve(endpoint, port)), 0))
}

async fn phone(listener: TcpListener, id: EndpointId, relay_only: bool) {
    let mut builder = Endpoint::builder(presets::N0);
    if relay_only {
        builder = builder.clear_ip_transports();
    }
    let Ok(endpoint) = builder.bind().await else {
        return;
    };
    let mut tasks = JoinSet::new();
    let link = std::sync::Arc::new(tokio::sync::Mutex::new(None::<Connection>));
    while let Ok((socket, _)) = listener.accept().await {
        while tasks.try_join_next().is_some() {}
        if tasks.len() >= 16 {
            continue;
        }
        let endpoint = endpoint.clone();
        let link = link.clone();
        tasks.spawn(async move {
            let mut slot = link.lock().await;
            if slot.as_ref().is_none_or(|c| c.close_reason().is_some()) {
                let Ok(Ok(c)) = timeout(WAIT, endpoint.connect(id, ALPN)).await else {
                    return;
                };
                *slot = Some(c);
            }
            let conn = slot.as_ref().unwrap().clone();
            drop(slot);
            let Ok(Ok((send, recv))) = timeout(WAIT, conn.open_bi()).await else {
                return;
            };
            pipe(socket, send, recv).await;
        });
    }
}

fn start_phone(remote: [u8; 32], relay_only: bool) -> Option<u64> {
    let id = EndpointId::from_bytes(&remote).ok()?;
    let listener = std::net::TcpListener::bind((LOCAL, 0)).ok()?;
    let port = listener.local_addr().ok()?.port();
    listener.set_nonblocking(true).ok()?;
    let _enter = RT.enter();
    let listener = TcpListener::from_std(listener).ok()?;
    Some(track(RT.spawn(phone(listener, id, relay_only)), port))
}

/// # Safety
/// Both pointers must refer to separate buffers of exactly 32 bytes during this call.
#[cfg(windows)]
#[no_mangle]
pub unsafe extern "C" fn dp_host(key: *const [u8; 32], port: u16, id: *mut [u8; 32]) -> u64 {
    if key.is_null() || id.is_null() || port < 1024 {
        return 0;
    }
    std::panic::catch_unwind(|| RT.block_on(start_host(*key, port, &mut *id)))
        .ok()
        .flatten()
        .unwrap_or(0)
}

/// # Safety
/// The test client receives a 32-byte public endpoint identifier.
#[cfg(windows)]
#[no_mangle]
pub unsafe extern "C" fn dp_phone(id: *const [u8; 32], relay_only: u8) -> u64 {
    if id.is_null() {
        return 0;
    }
    std::panic::catch_unwind(|| start_phone(*id, relay_only != 0))
        .ok()
        .flatten()
        .unwrap_or(0)
}
#[no_mangle]
pub extern "C" fn dp_stop(handle: u64) {
    if let Ok(mut links) = LINKS.lock() {
        if let Some(task) = links.remove(&handle) {
            task.abort();
        }
    }
}

// Use Android's active network DNS configuration, including cellular networks
// that block external DNS. Retain one global Application reference per process.
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_umer_deskpilot_InternetLink_configure(
    env: jni::JNIEnv,
    _class: jni::objects::JClass,
    application: jni::objects::JObject,
) -> jni::sys::jboolean {
    static READY: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    if application.is_null() {
        return jni::sys::JNI_FALSE;
    }
    let configured = READY.get_or_init(|| {
        let Ok(vm) = env.get_java_vm() else {
            return false;
        };
        let Ok(context) = env.new_global_ref(application) else {
            return false;
        };
        // SAFETY: JavaVM is process-wide, and the global Application reference
        // is intentionally kept alive until process exit, as required by Iroh.
        let context = Box::leak(Box::new(context));
        unsafe {
            iroh::dns::install_android_jni_context(
                vm.get_java_vm_pointer().cast(),
                context.as_obj().as_raw().cast(),
            );
        }
        true
    });
    if *configured {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}

// Pass the public endpoint ID as four Java longs. No JNI objects or pointers are retained.
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_umer_deskpilot_InternetLink_open(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    a: i64,
    b: i64,
    c: i64,
    d: i64,
) -> i64 {
    let mut id = [0u8; 32];
    for (i, piece) in [a, b, c, d].iter().enumerate() {
        id[i * 8..(i + 1) * 8].copy_from_slice(&piece.to_be_bytes());
    }
    std::panic::catch_unwind(|| start_phone(id, false))
        .ok()
        .flatten()
        .unwrap_or(0) as i64
}
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_umer_deskpilot_InternetLink_stop(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) {
    dp_stop(handle as u64)
}
