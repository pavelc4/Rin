use rpkg::manager::download::{download_packages_parallel, DownloadSpec};
use sha2::{Digest, Sha256};
use std::fs;
use std::io::{Read, Write};
use std::net::TcpListener;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::Duration;

fn spawn_server(
    requests: usize,
    delay: Duration,
) -> (String, Arc<AtomicUsize>, thread::JoinHandle<()>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let addr = listener.local_addr().unwrap();
    let active = Arc::new(AtomicUsize::new(0));
    let max_active = Arc::new(AtomicUsize::new(0));
    let active_clone = Arc::clone(&active);
    let max_clone = Arc::clone(&max_active);
    let handle = thread::spawn(move || {
        let mut handlers = Vec::new();
        for _ in 0..requests {
            let (mut stream, _) = listener.accept().unwrap();
            let active = Arc::clone(&active_clone);
            let max_active = Arc::clone(&max_clone);
            handlers.push(thread::spawn(move || {
                let current = active.fetch_add(1, Ordering::SeqCst) + 1;
                max_active.fetch_max(current, Ordering::SeqCst);
                let mut request = [0u8; 2048];
                let _ = stream.read(&mut request);
                let body = b"fake-deb-payload";
                let headers = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                stream.write_all(headers.as_bytes()).unwrap();
                stream.write_all(&body[..4]).unwrap();
                stream.flush().unwrap();
                thread::sleep(delay);
                stream.write_all(&body[4..]).unwrap();
                stream.flush().unwrap();
                active.fetch_sub(1, Ordering::SeqCst);
            }));
        }
        for h in handlers {
            let _ = h.join();
        }
    });
    (format!("http://{addr}"), max_active, handle)
}

#[test]
fn downloads_multiple_packages_concurrently() {
    let (base, max_active, server) = spawn_server(3, Duration::from_millis(150));
    let dir = std::env::temp_dir().join(format!("rpkg-dl-par-{}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    let specs: Vec<DownloadSpec<'_>> = (0..3)
        .map(|i| DownloadSpec {
            url: format!("{base}/pkg{i}.deb"),
            dest: dir.join(format!("pkg{i}.deb")),
            label: format!("pkg{i}-1.0"),
            total_size: 16,
            sha256: "",
        })
        .collect();

    download_packages_parallel(&specs, 3, true).unwrap();
    server.join().unwrap();

    assert!(max_active.load(Ordering::SeqCst) >= 2, "downloads should overlap");
    for spec in &specs {
        assert_eq!(fs::read(&spec.dest).unwrap(), b"fake-deb-payload");
        assert!(!spec.dest.with_extension("part").exists());
    }
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn concurrency_limit_serializes_when_set_to_one() {
    let (base, max_active, server) = spawn_server(2, Duration::from_millis(80));
    let dir = std::env::temp_dir().join(format!("rpkg-dl-seq-{}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    let specs: Vec<DownloadSpec<'_>> = (0..2)
        .map(|i| DownloadSpec {
            url: format!("{base}/pkg{i}.deb"),
            dest: dir.join(format!("pkg{i}.deb")),
            label: format!("pkg{i}-1.0"),
            total_size: 16,
            sha256: "",
        })
        .collect();

    download_packages_parallel(&specs, 1, true).unwrap();
    server.join().unwrap();
    assert_eq!(max_active.load(Ordering::SeqCst), 1);
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn verifies_sha256_and_rejects_corrupt_payload() {
    let (base, _max_active, server) = spawn_server(1, Duration::from_millis(10));
    let dir = std::env::temp_dir().join(format!("rpkg-dl-sha-{}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    let digest = Sha256::digest(b"fake-deb-payload");
    let expected: String = digest.iter().map(|b| format!("{b:02x}")).collect();
    let specs = vec![DownloadSpec {
        url: format!("{base}/pkg.deb"),
        dest: dir.join("pkg.deb"),
        label: "pkg-1.0".to_string(),
        total_size: 16,
        sha256: expected.as_str(),
    }];

    download_packages_parallel(&specs, 1, true).unwrap();
    server.join().unwrap();
    assert_eq!(fs::read(&specs[0].dest).unwrap(), b"fake-deb-payload");
    let _ = fs::remove_dir_all(&dir);

    let (base, _max_active, server) = spawn_server(3, Duration::from_millis(10));
    let bad = vec![DownloadSpec {
        url: format!("{base}/pkg.deb"),
        dest: dir.join("bad.deb"),
        label: "bad-1.0".to_string(),
        total_size: 16,
        sha256: "0000000000000000000000000000000000000000000000000000000000000000",
    }];
    let err = download_packages_parallel(&bad, 1, true).unwrap_err();
    server.join().unwrap();
    assert!(err.to_string().contains("SHA-256"));
    assert!(!bad[0].dest.exists());
    assert!(!bad[0].dest.with_extension("part").exists());
    let _ = fs::remove_dir_all(&dir);
}
