use forever_patcher::{KEY_LEN, load_contract};
use std::error::Error;
use std::io::{self, Read, Write};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;

fn main() -> Result<(), Box<dyn Error>> {
    let mut args = std::env::args_os().skip(1);
    if args.next().as_deref() != Some(std::ffi::OsStr::new("--contract")) {
        return Err("usage: store_holder --contract PATH".into());
    }
    let contract_path = args.next().ok_or("missing contract path")?;
    if args.next().is_some() {
        return Err("unexpected argument".into());
    }

    let contract = load_contract(contract_path)?;
    let mut store = vec![0; contract.block_size()];
    for (index, entry) in store.chunks_exact_mut(contract.entry_size).enumerate() {
        entry[..4].copy_from_slice(&((index as u32) + 1).to_le_bytes());
        entry[4..4 + KEY_LEN].copy_from_slice(&contract.known_keys[index]);
        entry[4 + KEY_LEN] = contract.expected_flags[index];
        entry[4 + KEY_LEN + 1..4 + KEY_LEN + 4].fill(0);
    }

    let stop = Arc::new(AtomicBool::new(false));
    let reader_stop = Arc::clone(&stop);
    std::thread::spawn(move || {
        let mut byte = [0u8; 1];
        let _ = io::stdin().read(&mut byte);
        reader_stop.store(true, Ordering::Release);
    });

    println!("{}", std::process::id());
    io::stdout().flush()?;
    loop {
        if stop.load(Ordering::Acquire) {
            return Ok(());
        }

        let key_offset = (contract.target_group - 1) * contract.entry_size + 4;
        let mut observed = [0u8; KEY_LEN];
        for (offset, byte) in observed.iter_mut().enumerate() {
            // The parent process writes the key through /proc/<pid>/mem.
            *byte = unsafe { std::ptr::read_volatile(store.as_ptr().add(key_offset + offset)) };
        }
        if observed == contract.new_key {
            println!("PATCHED");
        } else {
            println!("PENDING");
        }
        io::stdout().flush()?;
        std::thread::sleep(Duration::from_millis(500));
    }
}
