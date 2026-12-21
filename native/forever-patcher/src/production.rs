// Production JNI guard path adapted from RealmDeck forever-patcher-jni
// (MIT; reference revision 3550e371ddcccd96937518f64e7d04b59774fb1d).
// Restricts inspection/writes to launcher-owned game processes and validated stores.

const RESULT_VERSION: u64 = 1;
const MAX_FIND_PROCESSES: usize = 4096;
const MAX_CANDIDATES: usize = 64;
const MAX_ANCESTRY_DEPTH: usize = 64;
const MAX_PROC_STAT_BYTES: usize = 64 * 1024;
const MAX_PROC_STATUS_BYTES: usize = 64 * 1024;
const MAX_PROC_MAPS_BYTES: usize = 1024 * 1024;
const MAX_CONTRACT_BYTES: usize = 64 * 1024;
const MAX_WINE_IMAGE_BYTES: u32 = 128 * 1024 * 1024;
const CANONICAL_CONTRACT: &str = include_str!("../forever/contract.json");
const SCAN_TIMEOUT: Duration = Duration::from_secs(60);
const SCAN_MAX_BYTES: u64 = 4 * 1024 * 1024 * 1024;
const SCAN_MAX_OPS: u64 = 32_768;
static APPLY_LOCK: Mutex<()> = Mutex::new(());
static VERIFIED_STORES: Mutex<Option<VerifiedStores>> = Mutex::new(None);

struct VerifiedStores {
    pid: u32,
    start_ticks: u64,
    executable: PathBuf,
    blocks: Vec<u64>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct ProcStat {
    comm: String,
    ppid: u32,
    start_ticks: u64,
}

#[derive(Clone, Debug)]
struct ProcFs {
    root: PathBuf,
}

impl ProcFs {
    fn host() -> Self {
        Self { root: PathBuf::from("/proc") }
    }

    fn path(&self, pid: u32, name: &str) -> PathBuf {
        self.root.join(pid.to_string()).join(name)
    }

    fn stat(&self, pid: u32, budget: &WorkBudget) -> io::Result<ProcStat> {
        let bytes = self.read_bounded(pid, "stat", MAX_PROC_STAT_BYTES, budget)?;
        parse_proc_stat_bytes(&bytes)
    }

    fn uid(&self, pid: u32, budget: &WorkBudget) -> io::Result<u32> {
        let bytes = self.read_bounded(pid, "status", MAX_PROC_STATUS_BYTES, budget)?;
        let text = std::str::from_utf8(&bytes).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
        text.lines()
            .find_map(|line| line.strip_prefix("Uid:").map(str::trim))
            .and_then(|line| line.split_whitespace().next())
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "status sin Uid"))
            .and_then(|uid| uid.parse::<u32>().map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e)))
    }

    fn app_cgroup(&self, pid: u32, budget: &WorkBudget) -> io::Result<String> {
        let bytes = self.read_bounded(pid, "cgroup", MAX_PROC_STATUS_BYTES, budget)?;
        let text = std::str::from_utf8(&bytes).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
        let mut unified = text.lines().filter_map(|line| line.strip_prefix("0::"));
        let path = unified.next().ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "unified cgroup entry missing"))?;
        if unified.next().is_some() || path.is_empty() || !path.starts_with('/') || path.contains("..") {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "ambiguous or malformed unified cgroup"));
        }
        Ok(path.to_string())
    }

    fn exe_matches(&self, pid: u32, expected: &Path, budget: &WorkBudget) -> io::Result<bool> {
        budget.begin_op()?;
        let link = std::fs::read_link(self.path(pid, "exe")).map_err(|error| {
            budget.record_read_error(&error);
            error
        })?;
        budget.charge(link.as_os_str().len())?;
        budget.check()?;
        Ok(normalize_proc_path(&link) == expected)
    }

    #[allow(dead_code)] // Test regression proves this partial-map predicate is insufficient on its own.
    fn maps_matches(&self, pid: u32, expected: &Path, budget: &WorkBudget) -> io::Result<bool> {
        let bytes = self.read_bounded(pid, "maps", MAX_PROC_MAPS_BYTES, budget)?;
        let text = std::str::from_utf8(&bytes).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
        let metadata = std::fs::metadata(expected)?;
        let expected_inode = metadata.ino();
        Ok(text.lines().any(|line| {
            let mut cols = line.split_whitespace();
            let _range = cols.next();
            let perms = cols.next().unwrap_or("");
            let offset = cols.next().and_then(|value| u64::from_str_radix(value, 16).ok()).unwrap_or(0);
            let _dev = cols.next();
            let inode = cols.next().and_then(|value| value.parse::<u64>().ok());
            let path = cols.next().map(Path::new).map(normalize_proc_path);
            // A Wine process normally has /proc/exe pointing at wine, so the
            // fallback must be a real executable image mapping, not an r-- data
            // mapping. Exact path + inode + nonzero file offset binds it to the
            // verified PE file rather than a same-name or copied data mapping.
            perms.as_bytes().get(0) == Some(&b'r')
                && perms.as_bytes().get(2) == Some(&b'x')
                && offset > 0
                && inode == Some(expected_inode)
                && path.as_ref().is_some_and(|path| path == expected)
        }))
    }

    fn wine_image_matches(
        &self,
        pid: u32,
        expected: &Path,
        comm: &[u8],
        budget: &WorkBudget,
    ) -> io::Result<bool> {
        if !comm_is_client(comm) { return Ok(false); }
        let pe = PeIdentity::read(expected)?;
        let cmdline = self.read_bounded(pid, "cmdline", 64 * 1024, budget)?;
        let bytes = self.read_bounded(pid, "maps", MAX_PROC_MAPS_BYTES, budget)?;
        let text = std::str::from_utf8(&bytes).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
        let end = pe.image_base.checked_add(pe.image_size as u64).ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "PE image range overflow"))?;
        let Some(mut mapping) = parse_wine_mapping(&text, pe.image_base, end) else { return Ok(false) };
        if !mapping.covers_executable_sections(&pe.executable_sections) { return Ok(false); }
        mapping.wine_prefix = std::fs::canonicalize(&mapping.wine_prefix)?;
        if !wine_cmdline_matches(&cmdline, &mapping.wine_prefix, expected) { return Ok(false); }
        Ok(!pe.executable_sections.is_empty())
    }

    fn read_bounded(&self, pid: u32, name: &str, limit: usize, budget: &WorkBudget) -> io::Result<Vec<u8>> {
        budget.begin_op()?;
        let path = self.path(pid, name);
        let metadata = match std::fs::metadata(&path) {
            Ok(metadata) => metadata,
            Err(error) => {
                budget.record_read_error(&error);
                return Err(error);
            }
        };
        if metadata.len() > limit as u64 {
            budget.mark_incomplete();
            return Err(io::Error::new(io::ErrorKind::UnexpectedEof, format!("/proc/{pid}/{name} exceeds bounded read")));
        }
        let mut file = match File::open(&path) {
            Ok(file) => file,
            Err(error) => {
                budget.record_read_error(&error);
                return Err(error);
            }
        };
        let mut bytes = Vec::with_capacity(metadata.len().min(limit as u64) as usize);
        std::io::Read::by_ref(&mut file).take(limit as u64 + 1).read_to_end(&mut bytes).map_err(|error| {
            budget.record_read_error(&error);
            error
        })?;
        if bytes.len() > limit {
            budget.mark_incomplete();
            return Err(io::Error::new(io::ErrorKind::UnexpectedEof, format!("/proc/{pid}/{name} grew beyond bounded read")));
        }
        budget.charge(bytes.len())?;
        budget.check()?;
        Ok(bytes)
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct WineImageMapping {
    image_base: u64,
    wine_prefix: PathBuf,
    executable_ranges: Vec<(u64, u64)>,
}

#[derive(Clone, Copy)]
struct ProcMapEntry<'a> {
    start: u64,
    end: u64,
    perms: &'a str,
    offset: u64,
    device: &'a str,
    inode: u64,
    path: Option<&'a str>,
}

fn parse_proc_map_entry(line: &str) -> Option<ProcMapEntry<'_>> {
    let mut cols = line.split_whitespace();
    let (Some(range), Some(perms), Some(offset), Some(device), Some(inode)) =
        (cols.next(), cols.next(), cols.next(), cols.next(), cols.next()) else { return None };
    let (start, end) = range.split_once('-')?;
    let (start, end, offset, inode) = (
        u64::from_str_radix(start, 16).ok()?,
        u64::from_str_radix(end, 16).ok()?,
        u64::from_str_radix(offset, 16).ok()?,
        inode.parse::<u64>().ok()?,
    );
    let (major, minor) = device.split_once(':')?;
    u64::from_str_radix(major, 16).ok()?;
    u64::from_str_radix(minor, 16).ok()?;
    if start >= end || perms.len() != 4 { return None; }
    let path = line.splitn(6, char::is_whitespace).nth(5).map(str::trim).filter(|path| !path.is_empty());
    Some(ProcMapEntry { start, end, perms, offset, device, inode, path })
}

fn parse_wine_mapping(text: &str, expected_start: u64, expected_end: u64) -> Option<WineImageMapping> {
    let mut lines = text.lines();
    let first = loop {
        let entry = parse_proc_map_entry(lines.next()?)?;
        if entry.start < expected_start {
            if entry.end > expected_start { return None; }
            continue;
        }
        if entry.start != expected_start { return None; }
        break entry;
    };
    if first.end > expected_end || first.offset != 0 || first.perms != "r-xp" || first.inode == 0 {
        return None;
    }
    let map_path = first.path?;
    let deleted_path = map_path.strip_suffix(" (deleted)")?;
    let path = Path::new(deleted_path).to_str()?;
    let marker = "/.wine/.wineserver/";
    let marker_at = path.find(marker)?;
    let suffix = &path[marker_at + marker.len()..];
    let mut suffix_parts = suffix.split('/');
    let server = suffix_parts.next()?;
    let tmpmap = suffix_parts.next()?;
    let wine_prefix = PathBuf::from(format!("{}/.wine", &path[..marker_at]));
    if !Path::new(deleted_path).is_absolute() || suffix_parts.next().is_some()
        || !server.starts_with("server-") || !tmpmap.starts_with("tmpmap-")
        || server.len() <= "server-".len() || tmpmap.len() <= "tmpmap-".len()
    { return None; }

    let mut executable_ranges = Vec::new();
    let mut cursor = first.start;
    let mut current = first;
    loop {
        if current.start != cursor || current.end > expected_end
            || current.offset != current.start.checked_sub(expected_start)?
            || current.device != first.device || current.inode != first.inode || current.path != Some(map_path)
        { return None; }
        if current.perms == "r-xp" { executable_ranges.push((current.start, current.end)); }
        cursor = current.end;
        if cursor == expected_end { break; }
        if cursor > expected_end { return None; }
        current = parse_proc_map_entry(lines.next()?)?;
    }
    if let Some(next) = lines.next() {
        if parse_proc_map_entry(next)?.start < expected_end { return None; }
    }
    Some(WineImageMapping { image_base: expected_start, wine_prefix, executable_ranges })
}

impl WineImageMapping {
    fn covers_executable_sections(&self, sections: &[PeSection]) -> bool {
        sections.iter().all(|section| {
            let mut cursor = self.image_base + section.rva as u64;
            let end = cursor + section.raw_size.max(section.virtual_size) as u64;
            for &(start, finish) in &self.executable_ranges {
                if finish <= cursor { continue; }
                if start > cursor { return false; }
                cursor = finish.min(end);
                if cursor == end { return true; }
            }
            cursor == end
        })
    }
}

fn wine_cmdline_matches(cmdline: &[u8], wine_prefix: &Path, expected: &Path) -> bool {
    let mut args = cmdline.split(|byte| *byte == 0);
    let (Some(argv0), Some(main_executable)) = (args.next(), args.next()) else { return false };
    if argv0.is_empty() { return false; }
    std::str::from_utf8(main_executable).ok()
        .and_then(|arg| resolve_wine_executable_arg(arg, wine_prefix))
        .is_some_and(|path| path == expected)
}

fn resolve_wine_executable_arg(arg: &str, wine_prefix: &Path) -> Option<PathBuf> {
    let bytes = arg.as_bytes();
    if bytes.len() < 4 || !bytes[0].is_ascii_alphabetic() || bytes[1] != b':'
        || !matches!(bytes[2], b'\\' | b'/')
    { return None; }
    let drive = (bytes[0] as char).to_ascii_lowercase();
    let drive_link = wine_prefix.join("dosdevices").join(format!("{drive}:"));
    let link_target = std::fs::read_link(&drive_link).ok()?;
    let link_target = if link_target.is_absolute() { link_target } else { drive_link.parent()?.join(link_target) };
    let root = std::fs::canonicalize(link_target).ok()?;
    let mut candidate = root;
    for component in arg[3..].split(['\\', '/']) {
        if component.is_empty() || component == "." || component == ".."
            || component.contains(':') || component.chars().any(|c| "*?<>|\"".contains(c))
        { return None; }
        candidate.push(component);
    }
    std::fs::canonicalize(candidate).ok()
}

struct PeSection { rva: u32, raw_size: u32, virtual_size: u32 }
struct PeIdentity { image_base: u64, image_size: u32, executable_sections: Vec<PeSection> }

impl PeIdentity {
    fn read(path: &Path) -> io::Result<Self> {
        let mut file = File::open(path)?;
        let file_len = file.metadata()?.len();
        let mut dos = [0u8; 0x40]; file.read_exact(&mut dos)?;
        if &dos[..2] != b"MZ" { return Err(io::Error::new(io::ErrorKind::InvalidData, "not PE")); }
        let pe = u32::from_le_bytes(dos[0x3c..0x40].try_into().unwrap()) as u64;
        if pe.checked_add(24).is_none_or(|end| end > file_len) { return Err(io::Error::new(io::ErrorKind::InvalidData, "PE header out of bounds")); }
        file.seek(SeekFrom::Start(pe))?;
        let mut coff = [0u8; 24]; file.read_exact(&mut coff)?;
        if &coff[..4] != b"PE\0\0" || u16::from_le_bytes(coff[4..6].try_into().unwrap()) != 0xaa64 {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "not AA64 PE"));
        }
        let sections = u16::from_le_bytes(coff[6..8].try_into().unwrap()) as usize;
        let opt_size = u16::from_le_bytes(coff[20..22].try_into().unwrap()) as usize;
        if sections == 0 || sections > 96 || opt_size < 60 || opt_size > 4096
            || pe.checked_add(24 + opt_size as u64 + sections as u64 * 40).is_none_or(|end| end > file_len)
        { return Err(io::Error::new(io::ErrorKind::InvalidData, "invalid PE layout")); }
        let mut opt = vec![0; opt_size]; file.read_exact(&mut opt)?;
        if u16::from_le_bytes(opt[..2].try_into().unwrap()) != 0x20b || opt_size < 60 {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "not PE32+"));
        }
        let image_base = u64::from_le_bytes(opt[24..32].try_into().unwrap());
        let image_size = u32::from_le_bytes(opt[56..60].try_into().unwrap());
        let mut executable_sections = Vec::new();
        let mut executable_bytes = 0u32;
        let mut has_executable_raw_payload = false;
        for _ in 0..sections {
            let mut s = [0u8; 40]; file.read_exact(&mut s)?;
            let virtual_size = u32::from_le_bytes(s[8..12].try_into().unwrap());
            let raw_size = u32::from_le_bytes(s[16..20].try_into().unwrap());
            let raw_offset = u32::from_le_bytes(s[20..24].try_into().unwrap());
            let flags = u32::from_le_bytes(s[36..40].try_into().unwrap());
            let mapped_size = raw_size.max(virtual_size);
            if flags & 0x2000_0000 != 0 && mapped_size > 0 {
                let rva = u32::from_le_bytes(s[12..16].try_into().unwrap());
                if (raw_size > 0 && raw_offset.checked_add(raw_size).is_none_or(|end| end as u64 > file_len))
                    || rva.checked_add(mapped_size).is_none_or(|end| end > image_size)
                    || executable_bytes.checked_add(mapped_size).is_none_or(|total| total > image_size)
                {
                    return Err(io::Error::new(io::ErrorKind::InvalidData, "invalid executable section bounds"));
                }
                executable_bytes += mapped_size;
                has_executable_raw_payload |= raw_size > 0;
                executable_sections.push(PeSection { rva, raw_size, virtual_size });
            }
        }
        if image_base == 0 || image_size == 0 || image_size > MAX_WINE_IMAGE_BYTES
            || image_base.checked_add(image_size as u64).is_none() || !has_executable_raw_payload
        { return Err(io::Error::new(io::ErrorKind::InvalidData, "invalid image dimensions")); }
        Ok(Self { image_base, image_size, executable_sections })
    }
}

fn normalize_proc_path(path: &Path) -> PathBuf {
    if path.is_absolute() { path.to_path_buf() } else { path.to_path_buf() }
}

/// `/proc/<pid>/stat` has a comm field which may contain spaces and `)`.
/// Parsing from the final `)` avoids treating those characters as columns.
fn parse_proc_stat(text: &str) -> io::Result<ProcStat> {
    let open = text.find('(').ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "stat sin comm"))?;
    let close = text.rfind(')').ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "stat sin comm"))?;
    if close <= open { return Err(io::Error::new(io::ErrorKind::InvalidData, "stat sin comm")); }
    let fields: Vec<&str> = text[close + 1..].split_whitespace().collect();
    // fields[0] is field 3 (state), fields[1] is field 4 (ppid), and
    // fields[19] is field 22 (starttime), per proc_pid_stat(5).
    if fields.len() <= 19 {
        return Err(io::Error::new(io::ErrorKind::InvalidData, "stat incompleto"));
    }
    let ppid = fields[1].parse::<u32>().map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
    let start_ticks = fields[19].parse::<u64>().map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
    Ok(ProcStat { comm: text[open + 1..close].trim().to_string(), ppid, start_ticks })
}

fn comm_is_client(comm: &[u8]) -> bool {
    let name = String::from_utf8_lossy(comm);
    let name = name.trim();
    name.eq_ignore_ascii_case("WowB-ARM64.exe") || name.eq_ignore_ascii_case("Wow-ARM64.exe")
}

fn parse_proc_stat_bytes(bytes: &[u8]) -> io::Result<ProcStat> {
    let text = std::str::from_utf8(bytes).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
    parse_proc_stat(text)
}

#[derive(Clone, Debug)]
struct OwnedIdentity {
    pid: u32,
    start_ticks: u64,
    current_pid: u32,
    current_uid: u32,
    executable: PathBuf,
}

#[derive(Debug)]
enum IdentityError {
    NotFound(String),
    Rejected(String),
    Permission(String),
}

impl IdentityError {
    fn kind(&self) -> &'static str {
        match self {
            Self::NotFound(_) => "not_found",
            Self::Rejected(_) => "identity",
            Self::Permission(_) => "permission_denied",
        }
    }

    fn detail(&self) -> &str {
        match self {
            Self::NotFound(s) | Self::Rejected(s) | Self::Permission(s) => s,
        }
    }
}

fn canonical_executable(path: &str) -> Result<PathBuf, String> {
    let input = Path::new(path);
    if !input.is_absolute() {
        return Err("executablePath must be absolute".to_string());
    }
    std::fs::canonicalize(input).map_err(|e| format!("executablePath is not readable: {e}"))
}

fn verify_pe_aa64(path: &Path) -> Result<(), String> {
    let mut file = File::open(path).map_err(|e| format!("executable cannot be opened: {e}"))?;
    let size = file.metadata().map_err(|e| format!("executable metadata failed: {e}"))?.len();
    if size < 0x40 {
        return Err("executable is shorter than a DOS header".to_string());
    }
    let mut dos = [0u8; 0x40];
    file.read_exact(&mut dos).map_err(|e| format!("executable DOS header read failed: {e}"))?;
    if &dos[0..2] != b"MZ" {
        return Err("executable is not a PE image (MZ missing)".to_string());
    }
    let pe_offset = u32::from_le_bytes(dos[0x3c..0x40].try_into().unwrap()) as u64;
    if pe_offset.checked_add(26).filter(|end| *end <= size).is_none() {
        return Err("PE header is outside executable".to_string());
    }
    file.seek(SeekFrom::Start(pe_offset)).map_err(|e| format!("PE header seek failed: {e}"))?;
    let mut header = [0u8; 26];
    file.read_exact(&mut header).map_err(|e| format!("PE header read failed: {e}"))?;
    if &header[0..4] != b"PE\0\0" {
        return Err("PE signature missing".to_string());
    }
    if u16::from_le_bytes([header[4], header[5]]) != 0xaa64 {
        return Err("executable is not PE AA64".to_string());
    }
    if u16::from_le_bytes([header[24], header[25]]) != 0x20b {
        return Err("PE optional header is not PE32+".to_string());
    }
    Ok(())
}

fn validate_owned_identity(
    procfs: &ProcFs,
    current_pid: u32,
    current_uid: u32,
    pid: u32,
    expected_start_ticks: u64,
    executable: &Path,
    budget: &WorkBudget,
) -> Result<OwnedIdentity, IdentityError> {
    if pid == 0 || pid == current_pid {
        return Err(IdentityError::Rejected("target is not a game descendant".to_string()));
    }
    let stat = procfs.stat(pid, budget).map_err(|e| classify_proc_error("target stat", e))?;
    if stat.start_ticks != expected_start_ticks {
        return Err(IdentityError::Rejected("PID starttime does not match; possible PID reuse".to_string()));
    }
    let uid = procfs.uid(pid, budget).map_err(|e| classify_proc_error("target uid", e))?;
    if uid != current_uid {
        return Err(IdentityError::Rejected("target UID is not the launcher UID".to_string()));
    }
    let exe_ok = procfs.exe_matches(pid, executable, budget).map_err(|e| classify_proc_error("target exe", e))?;
    let mut child = pid;
    let mut seen = std::collections::BTreeSet::new();
    let mut descended = false;
    let mut orphaned_to_init = false;
    for _ in 0..MAX_ANCESTRY_DEPTH {
        if !seen.insert(child) {
            break;
        }
        let parent = procfs.stat(child, budget).map_err(|e| classify_proc_error("ancestry stat", e))?.ppid;
        if parent == current_pid {
            descended = true;
            break;
        }
        if parent == 1 {
            orphaned_to_init = true;
            break;
        }
        if parent == 0 || parent == child {
            break;
        }
        let parent_uid = procfs.uid(parent, budget).map_err(|e| classify_proc_error("ancestry uid", e))?;
        if parent_uid != current_uid {
            return Err(IdentityError::Rejected("process ancestry crosses a different UID".to_string()));
        }
        child = parent;
    }
    if !descended && orphaned_to_init {
        let expected_cgroup = format!("/uid_{current_uid}/pid_{current_pid}");
        let expected_apps_cgroup = format!("/apps{expected_cgroup}");
        let target_cgroup = procfs.app_cgroup(pid, budget).map_err(|e| classify_proc_error("target cgroup", e))?;
        let launcher_cgroup = procfs.app_cgroup(current_pid, budget).map_err(|e| classify_proc_error("launcher cgroup", e))?;
        if target_cgroup != launcher_cgroup || (target_cgroup != expected_cgroup && target_cgroup != expected_apps_cgroup) {
            return Err(IdentityError::Rejected("orphaned target does not share the exact launcher UID/PID cgroup".to_string()));
        }
    } else if !descended {
        return Err(IdentityError::Rejected("target is not a verifiable descendant of the launcher".to_string()));
    }
    if !exe_ok {
        // Only inspect target process memory after PID, UID, ancestry and exact
        // orphan-cgroup ownership have all been established.
        let wine_copy = procfs.wine_image_matches(pid, executable, stat.comm.as_bytes(), budget)
            .map_err(|e| classify_proc_error("target Wine image", e))?;
        if !wine_copy {
            return Err(IdentityError::Rejected("target executable is not the exact executable or a verified Wine image".to_string()));
        }
    }
    Ok(OwnedIdentity { pid, start_ticks: expected_start_ticks, current_pid, current_uid, executable: executable.to_path_buf() })
}

fn classify_proc_error(context: &str, error: io::Error) -> IdentityError {
    match error.raw_os_error() {
        Some(libc::ENOENT | libc::ESRCH) => IdentityError::NotFound(format!("{context}: process disappeared")),
        Some(libc::EACCES | libc::EPERM) => IdentityError::Permission(format!("{context}: permission denied")),
        _ => IdentityError::Rejected(format!("{context}: {error}")),
    }
}

fn current_uid() -> u32 {
    // Android and Linux both provide getuid through libc; this is the UID of
    // the app process, not a caller-supplied value.
    unsafe { libc::getuid() }
}

fn find_owned(executable_path: &str) -> String {
    let executable = match canonical_executable(executable_path) {
        Ok(p) => p,
        Err(e) => return find_json(Vec::new(), 0, 0, Some(("invalid_executable", e))),
    };
    if let Err(e) = verify_pe_aa64(&executable) {
        return find_json(Vec::new(), 0, 0, Some(("wrong_executable", e)));
    }
    let procfs = ProcFs::host();
    let budget = WorkBudget::new();
    let current_pid = std::process::id();
    let uid = current_uid();
    let mut scanned = 0usize;
    let mut rejected = 0usize;
    if budget.begin_op().is_err() {
        return find_json(Vec::new(), 0, 0, Some(("incomplete", "process discovery budget exhausted".to_string())));
    }
    let mut candidates = Vec::new();
    let entries = match std::fs::read_dir(&procfs.root) {
        Ok(e) => e,
        Err(e) => {
            budget.record_read_error(&e);
            return find_json(Vec::new(), 0, 0, Some(("incomplete", format!("process discovery unreadable: {e}"))));
        }
    };
    let mut entries = entries;
    loop {
        if budget.check().is_err() {
            break;
        }
        if scanned >= MAX_FIND_PROCESSES {
            if entries.next().is_some() {
                budget.mark_incomplete();
            }
            break;
        }
        let entry = match entries.next() {
            Some(Ok(entry)) => entry,
            Some(Err(error)) => {
                budget.record_read_error(&error);
                continue;
            }
            None => break,
        };
        let Ok(pid) = entry.file_name().to_string_lossy().parse::<u32>() else { continue };
        scanned += 1;
        let stat = match procfs.stat(pid, &budget) {
            Ok(stat) => stat,
            Err(_) => continue,
        };
        match validate_owned_identity(&procfs, current_pid, uid, pid, stat.start_ticks, &executable, &budget) {
            Ok(_) => {
                candidates.push(json!({"pid": pid, "startTicks": stat.start_ticks}));
                if candidates.len() >= MAX_CANDIDATES {
                    budget.mark_incomplete();
                    break;
                }
            }
            Err(_) => rejected += 1,
        }
    }
    if budget.exhausted() || !budget.coverage_complete() {
        return find_json(candidates, scanned, rejected, Some(("incomplete", "process discovery coverage was incomplete".to_string())));
    }
    find_json(candidates, scanned, rejected, None)
}

fn find_json(candidates: Vec<Value>, scanned: usize, rejected: usize, error: Option<(&str, String)>) -> String {
    let mut out = Map::new();
    out.insert("version".to_string(), json!(RESULT_VERSION));
    let status = if error.as_ref().is_some_and(|(kind, _)| *kind == "incomplete") {
        "INCOMPLETE"
    } else if candidates.is_empty() {
        "NOT_FOUND"
    } else {
        "VALIDATED"
    };
    out.insert("status".to_string(), json!(status));
    out.insert("candidates".to_string(), Value::Array(candidates));
    out.insert("scanned".to_string(), json!(scanned));
    out.insert("rejected".to_string(), json!(rejected));
    if let Some((kind, detail)) = error {
        out.insert("errorKind".to_string(), json!(kind));
        out.insert("error".to_string(), json!(detail));
    }
    Value::Object(out).to_string()
}

#[derive(Clone, Debug)]
struct WorkBudget {
    deadline: Instant,
    max_bytes: u64,
    max_ops: u64,
    bytes: std::sync::Arc<std::sync::atomic::AtomicU64>,
    ops: std::sync::Arc<std::sync::atomic::AtomicU64>,
    exhausted: std::sync::Arc<std::sync::atomic::AtomicBool>,
    incomplete: std::sync::Arc<std::sync::atomic::AtomicBool>,
    read_errors: std::sync::Arc<std::sync::atomic::AtomicU64>,
    permission_errors: std::sync::Arc<std::sync::atomic::AtomicU64>,
    write_attempts: std::sync::Arc<std::sync::atomic::AtomicU64>,
    committed_bytes: std::sync::Arc<std::sync::atomic::AtomicU64>,
    possible_partial_writes: std::sync::Arc<std::sync::atomic::AtomicU64>,
    mutation_unknown: std::sync::Arc<std::sync::atomic::AtomicBool>,
}

impl WorkBudget {
    fn new() -> Self {
        Self {
            deadline: Instant::now() + SCAN_TIMEOUT,
            max_bytes: SCAN_MAX_BYTES,
            max_ops: SCAN_MAX_OPS,
            bytes: Arc::new(std::sync::atomic::AtomicU64::new(0)),
            ops: Arc::new(std::sync::atomic::AtomicU64::new(0)),
            exhausted: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            incomplete: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            read_errors: Arc::new(std::sync::atomic::AtomicU64::new(0)),
            permission_errors: Arc::new(std::sync::atomic::AtomicU64::new(0)),
            write_attempts: Arc::new(std::sync::atomic::AtomicU64::new(0)),
            committed_bytes: Arc::new(std::sync::atomic::AtomicU64::new(0)),
            possible_partial_writes: Arc::new(std::sync::atomic::AtomicU64::new(0)),
            mutation_unknown: Arc::new(std::sync::atomic::AtomicBool::new(false)),
        }
    }

    fn check(&self) -> io::Result<()> {
        use std::sync::atomic::Ordering;
        if Instant::now() >= self.deadline {
            self.exhausted.store(true, Ordering::Relaxed);
            return Err(io::Error::new(io::ErrorKind::TimedOut, "patch scan timeout"));
        }
        Ok(())
    }

    fn begin_op(&self) -> io::Result<()> {
        use std::sync::atomic::Ordering;
        self.check()?;
        let ops = self.ops.fetch_add(1, Ordering::Relaxed).saturating_add(1);
        if ops > self.max_ops {
            self.exhausted.store(true, Ordering::Relaxed);
            return Err(io::Error::new(io::ErrorKind::TimedOut, "patch read budget exceeded"));
        }
        Ok(())
    }

    fn charge(&self, bytes: usize) -> io::Result<()> {
        use std::sync::atomic::Ordering;
        let bytes = bytes as u64;
        let total = self.bytes.fetch_add(bytes, Ordering::Relaxed).saturating_add(bytes);
        if total > self.max_bytes {
            self.exhausted.store(true, Ordering::Relaxed);
            return Err(io::Error::new(io::ErrorKind::TimedOut, "patch read budget exceeded"));
        }
        self.check()
    }

    fn reserve(&self, bytes: usize) -> io::Result<()> {
        self.begin_op()?;
        self.charge(bytes)
    }

    fn exhausted(&self) -> bool {
        self.exhausted.load(std::sync::atomic::Ordering::Relaxed)
    }
    fn mark_incomplete(&self) {
        self.incomplete.store(true, std::sync::atomic::Ordering::Relaxed);
    }
    fn coverage_complete(&self) -> bool {
        !self.exhausted()
            && !self.incomplete.load(std::sync::atomic::Ordering::Relaxed)
            && self.read_errors() == 0
    }
    fn bytes(&self) -> u64 { self.bytes.load(std::sync::atomic::Ordering::Relaxed) }
    fn ops(&self) -> u64 { self.ops.load(std::sync::atomic::Ordering::Relaxed) }
    fn record_read_error(&self, error: &io::Error) {
        use std::sync::atomic::Ordering;
        self.read_errors.fetch_add(1, Ordering::Relaxed);
        self.incomplete.store(true, Ordering::Relaxed);
        if matches!(error.raw_os_error(), Some(libc::EACCES | libc::EPERM)) {
            self.permission_errors.fetch_add(1, Ordering::Relaxed);
        }
    }
    fn read_errors(&self) -> u64 { self.read_errors.load(std::sync::atomic::Ordering::Relaxed) }
    fn permission_errors(&self) -> u64 { self.permission_errors.load(std::sync::atomic::Ordering::Relaxed) }
    fn record_write_attempt(&self) {
        self.write_attempts.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }
    fn record_committed(&self, bytes: usize) {
        self.committed_bytes.fetch_add(bytes as u64, std::sync::atomic::Ordering::Relaxed);
    }
    fn record_mutation_unknown(&self) {
        self.possible_partial_writes.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        self.mutation_unknown.store(true, std::sync::atomic::Ordering::Relaxed);
    }
    fn write_attempts(&self) -> u64 { self.write_attempts.load(std::sync::atomic::Ordering::Relaxed) }
    fn committed_bytes(&self) -> u64 { self.committed_bytes.load(std::sync::atomic::Ordering::Relaxed) }
    fn possible_partial_writes(&self) -> u64 { self.possible_partial_writes.load(std::sync::atomic::Ordering::Relaxed) }
    fn mutation_unknown(&self) -> bool { self.mutation_unknown.load(std::sync::atomic::Ordering::Relaxed) }
}

/// A process-memory fd opened only after identity validation. Keeping this fd
/// open prevents a later PID reuse from redirecting a read/write to a new
/// process (the fd still refers to the original proc inode).
struct PinnedProcessMemory {
    identity: OwnedIdentity,
    procfs: ProcFs,
    budget: WorkBudget,
    file: Mutex<File>,
}

impl PinnedProcessMemory {
    fn open(identity: OwnedIdentity, writable: bool, budget: WorkBudget) -> io::Result<Self> {
        budget.begin_op()?;
        let path = ProcFs::host().path(identity.pid, "mem");
        let file = OpenOptions::new().read(true).write(writable).open(path)?;
        let mem = Self { identity, procfs: ProcFs::host(), budget, file: Mutex::new(file) };
        mem.revalidate().map_err(|e| io::Error::new(io::ErrorKind::PermissionDenied, e.detail().to_string()))?;
        Ok(mem)
    }

    fn revalidate(&self) -> Result<(), IdentityError> {
        validate_owned_identity(&self.procfs, self.identity.current_pid, self.identity.current_uid, self.identity.pid, self.identity.start_ticks, &self.identity.executable, &self.budget).map(|_| ())
    }
}

impl forever_patcher::MemoryAccess for PinnedProcessMemory {
    fn regions(&self) -> io::Result<Vec<forever_patcher::Region>> {
        let bytes = self.procfs.read_bounded(self.identity.pid, "maps", MAX_PROC_MAPS_BYTES, &self.budget)?;
        let text = std::str::from_utf8(&bytes).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
        let mut regions = Vec::new();
        for line in text.lines() {
            let mut cols = line.split_whitespace();
            let (Some(range), Some(perms)) = (cols.next(), cols.next()) else { continue };
            let mut rest = cols.skip(3);
            if let Some(path) = rest.next() {
                if path.starts_with('/') { continue; }
            }
            let p: Vec<char> = perms.chars().collect();
            let Some((start, end)) = range.split_once('-').and_then(|(a, b)| Some((u64::from_str_radix(a, 16).ok()?, u64::from_str_radix(b, 16).ok()?))) else { continue };
            if p.len() >= 4 && p[0] == 'r' && p[1] == 'w' && p[2] == '-' && p[3] == 'p' && end > start {
                regions.push(forever_patcher::Region { start, end });
            }
        }
        Ok(regions)
    }

    fn read(&self, addr: u64, buf: &mut [u8]) -> io::Result<()> {
        self.budget.reserve(buf.len())?;
        let mut file = self.file.lock().map_err(|_| io::Error::other("memory fd mutex poisoned"))?;
        file.seek(SeekFrom::Start(addr))?;
        match file.read_exact(buf) {
            Ok(()) => self.budget.check(),
            Err(error) => {
                self.budget.record_read_error(&error);
                Err(error)
            }
        }
    }

    fn write(&self, addr: u64, data: &[u8]) -> io::Result<()> {
        self.budget.check()?;
        self.revalidate().map_err(|e| io::Error::new(io::ErrorKind::PermissionDenied, e.detail().to_string()))?;
        self.budget.reserve(data.len())?;
        let mut file = self.file.lock().map_err(|_| io::Error::other("memory fd mutex poisoned"))?;
        file.seek(SeekFrom::Start(addr))?;
        file.write_all(data)?;
        self.budget.check()
    }
}

/// Adds the production-only guard around the core API. `patch_stores` still
/// decides which stores are valid and which address is the target; this guard
/// makes its final write conditional on a fresh complete-block validation and
/// verifies the exact 32-byte read-back.
struct GuardedMemory<'a, M: forever_patcher::MemoryAccess> {
    inner: &'a M,
    inner_budgets_reads: bool,
    contract: &'a forever_patcher::KeyStoreContract,
    budget: WorkBudget,
    approved: Arc<Mutex<std::collections::BTreeSet<u64>>>,
    scan_complete: Arc<std::sync::atomic::AtomicBool>,
}

impl<'a, M: forever_patcher::MemoryAccess> GuardedMemory<'a, M> {
    fn new(inner: &'a M, contract: &'a forever_patcher::KeyStoreContract, budget: WorkBudget) -> Self {
        Self {
            inner,
            inner_budgets_reads: false,
            contract,
            budget,
            approved: Arc::new(Mutex::new(std::collections::BTreeSet::new())),
            scan_complete: Arc::new(std::sync::atomic::AtomicBool::new(false)),
        }
    }

    fn with_budgeted_inner(inner: &'a M, contract: &'a forever_patcher::KeyStoreContract, budget: WorkBudget) -> Self {
        let mut guard = Self::new(inner, contract, budget);
        guard.inner_budgets_reads = true;
        guard
    }

    fn approve_complete(&self, stores: &[forever_patcher::FoundStore]) -> bool {
        if !self.budget.coverage_complete() {
            return false;
        }
        let mut approved = self.approved.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        approved.clear();
        approved.extend(stores.iter().map(|store| store.addr));
        self.scan_complete.store(true, std::sync::atomic::Ordering::Release);
        true
    }
}

fn apply_pending_stores<M: forever_patcher::MemoryAccess>(
    guarded: &GuardedMemory<'_, M>,
    contract: &forever_patcher::KeyStoreContract,
    stores: &[forever_patcher::FoundStore],
) -> io::Result<()> {
    if stores.iter().filter(|store| !store.already_patched).take(2).count() > 1 {
        return Err(io::Error::new(io::ErrorKind::InvalidData, "multiple pending valid stores are ambiguous for apply"));
    }
    for store in stores.iter().filter(|store| !store.already_patched) {
        guarded.write(contract.target_key_addr(store.addr), &contract.new_key)?;
    }
    Ok(())
}

fn validate_full_block<M: forever_patcher::MemoryAccess>(mem: &M, block: u64, c: &forever_patcher::KeyStoreContract) -> io::Result<Option<bool>> {
        let mut buf = vec![0u8; c.block_size()];
    mem.read(block, &mut buf)?;
    let mut already = false;
    for i in 0..c.entry_count {
        let base = i * c.entry_size;
        let id = u32::from_le_bytes(buf[base..base + 4].try_into().map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "store id out of range"))?);
        if id != i as u32 + 1 || buf[base + 4 + forever_patcher::KEY_LEN] != c.expected_flags[i] {
            return Ok(None);
        }
        let pad: [u8; 3] = buf[base + 4 + forever_patcher::KEY_LEN + 1..base + c.entry_size].try_into().map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "store padding out of range"))?;
        if !c.accepts_padding(&pad) { return Ok(None); }
        let key = &buf[base + 4..base + 4 + forever_patcher::KEY_LEN];
        if i + 1 == c.target_group {
            if key == c.new_key { already = true; }
            else if key != c.known_keys[i] { return Ok(None); }
        } else if key != c.known_keys[i] { return Ok(None); }
    }
    Ok(Some(already))
}

impl<M: forever_patcher::MemoryAccess> forever_patcher::MemoryAccess for GuardedMemory<'_, M> {
    fn regions(&self) -> io::Result<Vec<forever_patcher::Region>> { self.inner.regions() }

    fn read(&self, addr: u64, buf: &mut [u8]) -> io::Result<()> {
        if !self.inner_budgets_reads {
            self.budget.reserve(buf.len())?;
        }
        match self.inner.read(addr, buf) {
            Ok(()) => Ok(()),
            Err(error) => {
                if !self.inner_budgets_reads {
                    self.budget.record_read_error(&error);
                }
                Err(error)
            }
        }
    }

    fn write(&self, addr: u64, data: &[u8]) -> io::Result<()> {
        if data.len() != forever_patcher::KEY_LEN || data != self.contract.new_key {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "guard rejected non-target write"));
        }
        if !self.scan_complete.load(std::sync::atomic::Ordering::Acquire) || !self.budget.coverage_complete() {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "guard rejected write without a complete scan in this pass"));
        }
        let offset = ((self.contract.target_group - 1) * self.contract.entry_size + 4) as u64;
        let block = addr.checked_sub(offset).ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "guard rejected target address"))?;
        if !self.approved.lock().unwrap_or_else(|poisoned| poisoned.into_inner()).contains(&block) {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "guard rejected unapproved store target"));
        }
        match validate_full_block(self, block, self.contract)? {
            Some(true) => return Err(io::Error::new(io::ErrorKind::InvalidData, "guard rejected already-patched block")),
            Some(false) => {}
            None => return Err(io::Error::new(io::ErrorKind::InvalidData, "guard rejected changed store block")),
        }
        self.budget.record_write_attempt();
        if let Err(error) = self.inner.write(addr, data) {
            self.budget.record_mutation_unknown();
            return Err(error);
        }
        let mut readback = [0u8; forever_patcher::KEY_LEN];
        if let Err(error) = self.read(addr, &mut readback) {
            self.budget.record_mutation_unknown();
            return Err(error);
        }
        if readback != data {
            self.budget.record_mutation_unknown();
            return Err(io::Error::new(io::ErrorKind::InvalidData, "target key read-back mismatch"));
        }
        self.budget.record_committed(data.len());
        Ok(())
    }
}

fn validate_production_contract(c: &forever_patcher::KeyStoreContract) -> Result<(), String> {
    if c.entry_size != 40 || c.entry_count != 12 || c.target_group != 8 || c.anchor_group != 1 {
        return Err("contract is not the canonical Forever group-8 contract".to_string());
    }
    Ok(())
}

fn load_canonical_contract(path: &str) -> Result<forever_patcher::KeyStoreContract, String> {
    let path = Path::new(path);
    let metadata = std::fs::metadata(path).map_err(|e| format!("contract metadata failed: {e}"))?;
    if metadata.len() > MAX_CONTRACT_BYTES as u64 {
        return Err("contract exceeds the 64 KiB bound".to_string());
    }
    let mut file = File::open(path).map_err(|e| format!("contract cannot be opened: {e}"))?;
    let mut bytes = Vec::with_capacity(metadata.len() as usize);
    file.take(MAX_CONTRACT_BYTES as u64 + 1).read_to_end(&mut bytes).map_err(|e| format!("contract read failed: {e}"))?;
    if bytes.len() > MAX_CONTRACT_BYTES {
        return Err("contract exceeds the 64 KiB bound".to_string());
    }
    if bytes != CANONICAL_CONTRACT.as_bytes() {
        return Err("contract does not exactly match the embedded canonical contract".to_string());
    }
    load_contract_from_json(CANONICAL_CONTRACT).map_err(|e| e.to_string())
}

fn result_json(status: &str, pid: u32, start_ticks: u64, stores: usize, bytes_written: u64, budget: Option<&WorkBudget>, error: Option<(&str, String)>) -> String {
    let mut out = Map::new();
    out.insert("version".to_string(), json!(RESULT_VERSION));
    out.insert("status".to_string(), json!(status));
    out.insert("pid".to_string(), json!(pid));
    out.insert("startTicks".to_string(), json!(start_ticks));
    out.insert("stores".to_string(), json!(stores));
    out.insert("bytesWritten".to_string(), json!(budget.map_or(bytes_written, WorkBudget::committed_bytes)));
    if let Some(b) = budget {
        out.insert("coverage".to_string(), json!({"readBytes": b.bytes(), "readOps": b.ops(), "readErrors": b.read_errors(), "permissionDeniedReads": b.permission_errors(), "timeoutMs": SCAN_TIMEOUT.as_millis(), "maxReadBytes": SCAN_MAX_BYTES, "maxReadOps": SCAN_MAX_OPS, "complete": b.coverage_complete()}));
        out.insert("writeAttempts".to_string(), json!(b.write_attempts()));
        out.insert("possiblePartialWrites".to_string(), json!(b.possible_partial_writes()));
        out.insert("mutationUnknown".to_string(), json!(b.mutation_unknown()));
    }
    if let Some((kind, detail)) = error {
        out.insert("errorKind".to_string(), json!(kind));
        out.insert("error".to_string(), json!(detail));
    }
    Value::Object(out).to_string()
}

fn io_kind(error: &io::Error) -> &'static str {
    if error.kind() == io::ErrorKind::TimedOut || error.raw_os_error() == Some(libc::ETIMEDOUT) {
        "timeout"
    } else {
        match error.raw_os_error() {
            Some(libc::EACCES | libc::EPERM) => "permission_denied",
            Some(libc::ENOENT | libc::ESRCH) => "not_found",
            _ => "memory_access",
        }
    }
}

fn inspect_owned(pid: i32, start_ticks: i64, executable_path: &str, contract_path: &str, apply: bool) -> String {
    let pid_u = match u32::try_from(pid) { Ok(p) if p > 0 => p, _ => return result_json("REJECTED", 0, 0, 0, 0, None, Some(("identity", "invalid pid".to_string()))) };
    let ticks = match u64::try_from(start_ticks) { Ok(t) => t, _ => return result_json("REJECTED", pid_u, 0, 0, 0, None, Some(("identity", "invalid startTicks".to_string()))) };
    let executable = match canonical_executable(executable_path) {
        Ok(p) => p,
        Err(e) => return result_json("REJECTED", pid_u, ticks, 0, 0, None, Some(("wrong_executable", e))),
    };
    if let Err(e) = verify_pe_aa64(&executable) {
        return result_json("REJECTED", pid_u, ticks, 0, 0, None, Some(("wrong_executable", e)));
    }
    let contract = match load_canonical_contract(contract_path) {
        Ok(c) => c,
        Err(e) => return result_json("REJECTED", pid_u, ticks, 0, 0, None, Some(("contract", e))),
    };
    if let Err(e) = validate_production_contract(&contract) {
        return result_json("REJECTED", pid_u, ticks, 0, 0, None, Some(("contract", e)));
    }
    let procfs = ProcFs::host();
    let current_pid = std::process::id();
    let uid = current_uid();
    let budget = WorkBudget::new();
    let _apply_guard = apply.then(|| APPLY_LOCK.lock().unwrap_or_else(|poisoned| poisoned.into_inner()));
    let identity = match validate_owned_identity(&procfs, current_pid, uid, pid_u, ticks, &executable, &budget) {
        Ok(i) => i,
        Err(e) => {
            if budget.read_errors() > 0 || budget.exhausted() {
                return result_json("INCOMPLETE", pid_u, ticks, 0, 0, Some(&budget), Some(("read_coverage", e.detail().to_string())));
            }
            return result_json("REJECTED", pid_u, ticks, 0, 0, None, Some((e.kind(), e.detail().to_string())));
        }
    };
    if !budget.coverage_complete() {
        return result_json("INCOMPLETE", pid_u, ticks, 0, 0, Some(&budget), Some(("read_coverage", "identity coverage was incomplete".to_string())));
    }
    let memory = match PinnedProcessMemory::open(identity, apply, budget.clone()) {
        Ok(m) => m,
        Err(e) => return result_json("INCOMPLETE", pid_u, ticks, 0, 0, Some(&budget), Some((io_kind(&e), e.to_string()))),
    };
    let guarded = GuardedMemory::with_budgeted_inner(&memory, &contract, budget.clone());
    if let Err(e) = memory.revalidate() {
        return result_json("REJECTED", pid_u, ticks, 0, 0, Some(&budget), Some((e.kind(), e.detail().to_string())));
    }
    if apply {
        let mut cache = VERIFIED_STORES.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        let applicable = cache.as_ref().is_some_and(|verified| {
            verified.pid == pid_u && verified.start_ticks == ticks && verified.executable == executable
        });
        if applicable {
            let blocks = cache.as_ref().unwrap().blocks.clone();
            let mut changed = false;
            for block in &blocks {
                match validate_full_block(&guarded, *block, &contract) {
                    Ok(Some(true)) => {}
                    Ok(Some(false)) | Ok(None) => { changed = true; break; }
                    Err(_) => { changed = true; break; }
                }
            }
            if !changed {
                if let Err(e) = memory.revalidate() {
                    *cache = None;
                    return result_json("REJECTED", pid_u, ticks, blocks.len(), 0, Some(&budget), Some((e.kind(), e.detail().to_string())));
                }
                return result_json("ALREADY_PATCHED", pid_u, ticks, blocks.len(), 0, Some(&budget), None);
            }
            *cache = None;
        } else {
            *cache = None;
        }
    }
    let found = match forever_patcher::scan_stores(&guarded, &contract) {
        Ok(found) => found,
        Err(e) => {
            let status = if !budget.coverage_complete() { "INCOMPLETE" } else { "ERROR" };
            return result_json(status, pid_u, ticks, 0, 0, Some(&budget), Some((io_kind(&e), e.to_string())));
        }
    };
    if !budget.coverage_complete() {
        let kind = if budget.exhausted() { "read_budget" } else if budget.permission_errors() > 0 { "permission_denied" } else { "read_coverage" };
        return result_json("INCOMPLETE", pid_u, ticks, found.len(), 0, Some(&budget), Some((kind, "complete read-only coverage was not established".to_string())));
    }
    if let Err(e) = memory.revalidate() {
        return result_json("REJECTED", pid_u, ticks, found.len(), 0, Some(&budget), Some((e.kind(), e.detail().to_string())));
    }
    if !budget.coverage_complete() {
        return result_json("INCOMPLETE", pid_u, ticks, found.len(), 0, Some(&budget), Some(("read_coverage", "identity changed during capture".to_string())));
    }
    if found.is_empty() {
        return result_json("NOT_FOUND", pid_u, ticks, 0, 0, Some(&budget), Some(("store_not_found", "no complete compatible key store was found".to_string())));
    }
    if !apply {
        let all_patched = found.iter().all(|store| store.already_patched);
        return result_json(if all_patched { "ALREADY_PATCHED" } else { "VALIDATED" }, pid_u, ticks, found.len(), 0, Some(&budget), None);
    }
    if !guarded.approve_complete(&found) {
        return result_json("INCOMPLETE", pid_u, ticks, found.len(), 0, Some(&budget), Some(("read_coverage", "approved target set lacks a complete scan".to_string())));
    }
    if let Err(error) = apply_pending_stores(&guarded, &contract, &found) {
        if budget.mutation_unknown() {
            return result_json("INCOMPLETE", pid_u, ticks, found.len(), 0, Some(&budget), Some(("mutation_unknown", error.to_string())));
        }
        let kind = if error.kind() == io::ErrorKind::InvalidData { "identity" } else { io_kind(&error) };
        return result_json(if budget.committed_bytes() > 0 { "REJECTED" } else { "REJECTED" }, pid_u, ticks, found.len(), 0, Some(&budget), Some((kind, error.to_string())));
    }
    if !budget.coverage_complete() {
        return result_json("INCOMPLETE", pid_u, ticks, found.len(), 0, Some(&budget), Some(("read_coverage", "coverage became incomplete during apply".to_string())));
    }
    if budget.mutation_unknown() {
        return result_json("INCOMPLETE", pid_u, ticks, found.len(), 0, Some(&budget), Some(("mutation_unknown", "a write or read-back may have partially mutated memory".to_string())));
    }
    let all_patched = found.iter().all(|store| store.already_patched);
    if all_patched || budget.committed_bytes() > 0 {
        *VERIFIED_STORES.lock().unwrap_or_else(|poisoned| poisoned.into_inner()) = Some(VerifiedStores {
            pid: pid_u,
            start_ticks: ticks,
            executable,
            blocks: found.iter().map(|store| store.addr).collect(),
        });
    }
    result_json(if all_patched { "ALREADY_PATCHED" } else { "PATCHED" }, pid_u, ticks, found.len(), 0, Some(&budget), None)
}

fn jni_text<'local>(env: &mut JNIEnv<'local>, value: String) -> JString<'local> {
    match env.new_string(value) {
        Ok(value) => value,
        Err(_) => unsafe { JString::from_raw(std::ptr::null_mut()) },
    }
}

fn jni_input(env: &mut JNIEnv<'_>, value: &JString<'_>) -> Result<String, String> {
    env.get_string(value).map(|s| s.into()).map_err(|_| "JNI String argument is unreadable".to_string())
}

/// `com.wowforever.launcher.ForeverPatchBridge.findOwnedGameProcesses`.
#[no_mangle]
pub unsafe extern "system" fn Java_com_wowforever_launcher_ForeverPatchBridge_findOwnedGameProcesses<'local>(
    mut env: JNIEnv<'local>, _class: JClass<'local>, executable_path: JString<'local>,
) -> JString<'local> {
    let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        jni_input(&mut env, &executable_path).map(|path| find_owned(&path)).unwrap_or_else(|e| find_json(Vec::new(), 0, 0, Some(("jni", e))))
    })).unwrap_or_else(|_| find_json(Vec::new(), 0, 0, Some(("panic", "native bridge aborted safely".to_string()))));
    jni_text(&mut env, out)
}

/// `com.wowforever.launcher.ForeverPatchBridge.inspectOwnedGame`.
#[no_mangle]
pub unsafe extern "system" fn Java_com_wowforever_launcher_ForeverPatchBridge_inspectOwnedGame<'local>(
    mut env: JNIEnv<'local>, _class: JClass<'local>, pid: jint, start_ticks: jlong,
    executable_path: JString<'local>, contract_path: JString<'local>, apply: jboolean,
) -> JString<'local> {
    let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let executable = jni_input(&mut env, &executable_path);
        let contract = jni_input(&mut env, &contract_path);
        match (executable, contract) {
            (Ok(executable), Ok(contract)) => inspect_owned(pid, start_ticks, &executable, &contract, apply != 0),
            (Err(e), _) | (_, Err(e)) => result_json("ERROR", pid.max(0) as u32, start_ticks.max(0) as u64, 0, 0, None, Some(("jni", e))),
        }
    })).unwrap_or_else(|_| result_json("ERROR", pid.max(0) as u32, start_ticks.max(0) as u64, 0, 0, None, Some(("panic", "native bridge aborted safely".to_string()))));
    jni_text(&mut env, out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    use std::os::unix::fs::symlink;
    use forever_patcher::MemoryAccess as _;

    fn store_memory() -> (forever_patcher::KeyStoreContract, forever_patcher::SliceMemory) {
        let contract = load_contract_from_json(CANONICAL_CONTRACT).unwrap();
        let mut bytes = vec![0; contract.block_size()];
        for i in 0..contract.entry_count {
            let offset = i * contract.entry_size;
            bytes[offset..offset + 4].copy_from_slice(&((i + 1) as u32).to_le_bytes());
            bytes[offset + 4..offset + 36].copy_from_slice(&contract.known_keys[i]);
            bytes[offset + 36] = contract.expected_flags[i];
            bytes[offset + 37..offset + 40].copy_from_slice(&contract.accepted_paddings[0]);
        }
        (contract, forever_patcher::SliceMemory::new(0x1000, bytes))
    }

    #[test]
    fn canonical_contract_parses_without_temporary_filesystem_access() {
        let contract = forever_patcher::parse_contract(CANONICAL_CONTRACT).unwrap();
        assert_eq!(contract.entry_count, 12);
        assert_eq!(contract.target_group, 8);
    }

    #[test]
    fn wine_copy_identity_requires_exact_image_map_and_wineserver_tmpmap() {
        let accepted = "140000000-1443e0000 r-xp 00000000 fe:37 1300321 /data/app/.wine/.wineserver/server-fe37-1425a1/tmpmap-c46cf10b (deleted)";
        assert!(parse_wine_mapping(accepted, 0x140000000, 0x1443e0000).is_some());
        assert!(parse_wine_mapping(accepted, 0x140000000, 0x1443d0000).is_none());
        assert!(parse_wine_mapping("140000000-1443e0000 r--p 00000000 fe:37 1300321 /data/app/.wine/.wineserver/server-x/tmpmap-x (deleted)", 0x140000000, 0x1443e0000).is_none());
        assert!(parse_wine_mapping("140000000-1443e0000 r-xp 00000000 fe:37 1300321 /data/app/anonymous (deleted)", 0x140000000, 0x1443e0000).is_none());

        let backing = "/data/app/.wine/.wineserver/server-fe37-1425a1/tmpmap-c46cf10b (deleted)";
        let split_image = format!(
            "140000000-1443e0000 r-xp 00000000 fe:37 1300321 {backing}\n\
             1443e0000-146c80000 rw-s 043e0000 fe:37 1300321 {backing}\n\
             146c80000-146edd000 r--p 06c80000 fe:37 1300321 {backing}\n"
        );
        let mapping = parse_wine_mapping(&split_image, 0x140000000, 0x146edd000).unwrap();
        assert!(mapping.covers_executable_sections(&[PeSection { rva: 0x1000, raw_size: 0x20, virtual_size: 0x40 }]));
        assert!(!mapping.covers_executable_sections(&[PeSection { rva: 0x43dfff0, raw_size: 0x20, virtual_size: 0x40 }]), "data-only segments need not be executable");
        let gap = split_image.replace("1443e0000-146c80000", "1443f0000-146c80000");
        assert!(parse_wine_mapping(&gap, 0x140000000, 0x146edd000).is_none(), "a hole in the image extent is rejected");
        let changed_inode = split_image.replacen("043e0000 fe:37 1300321", "043e0000 fe:37 1300322", 1);
        assert!(parse_wine_mapping(&changed_inode, 0x140000000, 0x146edd000).is_none(), "segments with a changed backing inode are rejected");
        let changed_offset = split_image.replacen("043e0000 fe:37 1300321", "043e0001 fe:37 1300321", 1);
        assert!(parse_wine_mapping(&changed_offset, 0x140000000, 0x146edd000).is_none(), "segments with a mismatched file offset are rejected");
    }

    fn fixture_pe(code: &[u8]) -> Vec<u8> {
        assert_eq!(code.len(), 0x20);
        let mut bytes = vec![0; 0x220];
        bytes[..2].copy_from_slice(b"MZ");
        bytes[0x3c..0x40].copy_from_slice(&0x80u32.to_le_bytes());
        let pe = 0x80;
        bytes[pe..pe + 4].copy_from_slice(b"PE\0\0");
        bytes[pe + 4..pe + 6].copy_from_slice(&0xaa64u16.to_le_bytes());
        bytes[pe + 6..pe + 8].copy_from_slice(&2u16.to_le_bytes());
        bytes[pe + 20..pe + 22].copy_from_slice(&0xf0u16.to_le_bytes());
        let opt = pe + 24;
        bytes[opt..opt + 2].copy_from_slice(&0x20bu16.to_le_bytes());
        bytes[opt + 24..opt + 32].copy_from_slice(&0x140000000u64.to_le_bytes());
        bytes[opt + 56..opt + 60].copy_from_slice(&0x3000u32.to_le_bytes());
        let section = opt + 0xf0;
        bytes[section + 8..section + 12].copy_from_slice(&0x40u32.to_le_bytes());
        bytes[section + 12..section + 16].copy_from_slice(&0x1000u32.to_le_bytes());
        bytes[section + 16..section + 20].copy_from_slice(&0x20u32.to_le_bytes());
        bytes[section + 20..section + 24].copy_from_slice(&0x200u32.to_le_bytes());
        bytes[section + 36..section + 40].copy_from_slice(&0x20000000u32.to_le_bytes());
        let zero_raw_section = section + 40;
        bytes[zero_raw_section + 8..zero_raw_section + 12].copy_from_slice(&0x10u32.to_le_bytes());
        bytes[zero_raw_section + 12..zero_raw_section + 16].copy_from_slice(&0x2000u32.to_le_bytes());
        bytes[zero_raw_section + 36..zero_raw_section + 40].copy_from_slice(&0x20000000u32.to_le_bytes());
        bytes[0x200..0x220].copy_from_slice(code);
        bytes
    }

    #[test]
    fn accepts_measured_full_release_image_size() {
        let root = std::env::temp_dir().join(format!("forever-pe-size-{}-{}", std::process::id(), std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos()));
        fs::create_dir_all(&root).unwrap();
        let exe = root.join("Wow-ARM64.exe");
        let mut pe = fixture_pe(&(0..0x20).collect::<Vec<u8>>());
        pe[0x80 + 24 + 56..0x80 + 24 + 60].copy_from_slice(&116_248_576u32.to_le_bytes());
        fs::write(&exe, pe).unwrap();
        assert_eq!(PeIdentity::read(&exe).unwrap().image_size, 116_248_576);
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn wine_cmdline_and_client_comm_bind_exact_pe_mapping_without_code_comparison() {
        let root = std::env::temp_dir().join(format!("forever-wine-{}-{}", std::process::id(), std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos()));
        let wine_prefix = root.join(".wine");
        let game_root = root.join("WoW Forever");
        let exe = game_root.join("_forever_").join("Wow-ARM64.exe");
        fs::create_dir_all(wine_prefix.join("dosdevices")).unwrap();
        fs::create_dir_all(&exe.parent().unwrap()).unwrap();
        symlink(&game_root, wine_prefix.join("dosdevices/g:")).unwrap();
        let code: Vec<u8> = (0..0x20).collect();
        fs::write(&exe, fixture_pe(&code)).unwrap();
        let exe = fs::canonicalize(exe).unwrap();
        let cmdline = b"wine\0G:\\_forever_\\Wow-ARM64.exe\0-d3d11\0-config\0ClassicForever.wtf\0";
        assert!(wine_cmdline_matches(cmdline, &wine_prefix, &exe));
        assert!(!wine_cmdline_matches(b"wine\0Q:\\_forever_\\Wow-ARM64.exe\0", &wine_prefix, &exe));
        assert!(!wine_cmdline_matches(b"wine\0G:\\_forever_\\other.exe\0", &wine_prefix, &exe));

        let proc_root = root.join("proc");
        let pid = 17469;
        let proc_dir = proc_root.join(pid.to_string());
        fs::create_dir_all(&proc_dir).unwrap();
        fs::write(proc_dir.join("cmdline"), cmdline).unwrap();
        let map_path = wine_prefix.join(".wineserver/server-fe37-1425a1/tmpmap-c46cf10b");
        let maps_path = format!("{} (deleted)", map_path.display());
        fs::write(proc_dir.join("maps"), format!("140000000-140003000 r-xp 00000000 fe:37 1300321 {maps_path}\n")).unwrap();
        let mut runtime_mem = File::create(proc_dir.join("mem")).unwrap();
        runtime_mem.seek(SeekFrom::Start(0x140001000)).unwrap();
        runtime_mem.write_all(b"runtime code differs from disk").unwrap();
        drop(runtime_mem);
        let procfs = ProcFs { root: proc_root };
        assert!(procfs.wine_image_matches(pid, &exe, b" Wow-ARM64.exe ", &WorkBudget::new()).unwrap(), "a legitimate client comm and exact target argv/map should validate despite runtime code changes");
        assert!(!procfs.wine_image_matches(pid, &exe, b"explorer.exe", &WorkBudget::new()).unwrap(), "non-client comm must not validate");
        fs::write(proc_dir.join("cmdline"), b"wine\0G:\\_forever_\\other.exe\0").unwrap();
        assert!(!procfs.wine_image_matches(pid, &exe, b"Wow-ARM64.exe", &WorkBudget::new()).unwrap(), "wrong target argv must not validate");
        let mut no_raw_payload = fixture_pe(&code);
        no_raw_payload[0x198..0x19c].copy_from_slice(&0u32.to_le_bytes());
        fs::write(&exe, no_raw_payload).unwrap();
        assert!(PeIdentity::read(&exe).is_err(), "an executable PE with no raw code payload is not a strong identity");
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn bounded_budget_covers_large_game_scan() {
        const ESTIMATED_SCAN_BYTES: u64 = 2 * 1024 * 1024 * 1024;
        const PATCH_SCAN_CHUNK_BYTES: u64 = 1024 * 1024;
        let scan_ops = ESTIMATED_SCAN_BYTES.div_ceil(PATCH_SCAN_CHUNK_BYTES);
        assert!(ESTIMATED_SCAN_BYTES < SCAN_MAX_BYTES);
        assert!(scan_ops < SCAN_MAX_OPS);
        assert_eq!(SCAN_TIMEOUT, Duration::from_secs(60));
    }

    #[test]
    fn identity_checks_descendant_uid_start_ticks_and_exact_executable_mapping() {
        let root = std::env::temp_dir().join(format!("forever-identity-{}", std::process::id()));
        let exe = root.join("WowB-ARM64.exe");
        fs::create_dir_all(&root).unwrap();
        fs::write(&exe, b"game").unwrap();
        for (pid, ppid, ticks, uid, process_exe, map) in [
            (200, 100, 55, 42, exe.clone(), exe.clone()),
            (300, 1, 66, 42, exe.clone(), exe.clone()),
            (400, 100, 77, 99, exe.clone(), exe.clone()),
        ] {
            let dir = root.join(pid.to_string());
            fs::create_dir_all(&dir).unwrap();
            let mut stat = format!("{pid} (game) S {ppid}");
            for n in 0..17 { stat.push_str(&format!(" {}", n + 1)); }
            stat.push_str(&format!(" {ticks}\n"));
            fs::write(dir.join("stat"), stat).unwrap();
            fs::write(dir.join("status"), format!("Uid:\t{uid}\t{uid}\t{uid}\t{uid}\n")).unwrap();
            symlink(process_exe, dir.join("exe")).unwrap();
            let inode = fs::metadata(&map).unwrap().ino();
            fs::write(dir.join("maps"), format!("1000-2000 r-xp 00001000 00:00 {inode} {}\n", map.display())).unwrap();
        }
        let procfs = ProcFs { root: root.clone() };
        let budget = WorkBudget::new();
        assert!(validate_owned_identity(&procfs, 100, 42, 200, 55, &exe, &budget).is_ok());
        assert!(validate_owned_identity(&procfs, 100, 42, 300, 66, &exe, &budget).is_err());
        assert!(matches!(validate_owned_identity(&procfs, 100, 42, 400, 77, &exe, &budget), Err(IdentityError::Rejected(_))));
        assert!(matches!(validate_owned_identity(&procfs, 100, 42, 200, 999, &exe, &budget), Err(IdentityError::Rejected(_))));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn partial_expected_executable_mapping_does_not_prove_process_identity() {
        let root = std::env::temp_dir().join(format!("forever-partial-map-{}-{}", std::process::id(), std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos()));
        fs::create_dir_all(&root).unwrap();
        let exe = root.join("Wow-ARM64.exe");
        let unrelated = root.join("other.exe");
        fs::write(&exe, fixture_pe(&(0..0x20).collect::<Vec<u8>>())).unwrap();
        fs::write(&unrelated, b"unrelated executable").unwrap();

        let proc_root = root.join("proc");
        let pid = 200;
        let proc_dir = proc_root.join(pid.to_string());
        fs::create_dir_all(&proc_dir).unwrap();
        let mut stat = format!("{pid} (game) S 100");
        for n in 0..17 { stat.push_str(&format!(" {}", n + 1)); }
        stat.push_str(" 55\n");
        fs::write(proc_dir.join("stat"), stat).unwrap();
        fs::write(proc_dir.join("status"), "Uid:\t42\t42\t42\t42\n").unwrap();
        symlink(&unrelated, proc_dir.join("exe")).unwrap();
        fs::write(proc_dir.join("cmdline"), b"wine\0G:\\_forever_\\Other.exe\0").unwrap();
        let inode = fs::metadata(&exe).unwrap().ino();
        fs::write(proc_dir.join("maps"), format!("140001000-140002000 r-xp 00001000 00:00 {inode} {}\n", exe.display())).unwrap();

        let procfs = ProcFs { root: proc_root };
        assert!(procfs.maps_matches(pid, &exe, &WorkBudget::new()).unwrap(), "the old partial-map predicate matches this page");
        assert!(matches!(
            validate_owned_identity(&procfs, 100, 42, pid, 55, &exe, &WorkBudget::new()),
            Err(IdentityError::Rejected(_))
        ));
        fs::remove_dir_all(root).unwrap();
    }

    fn add_orphan_proc(root: &Path, pid: u32, ppid: u32, ticks: u64, uid: u32, exe: &Path, cgroup: Option<&str>) {
        let dir = root.join(pid.to_string());
        fs::create_dir_all(&dir).unwrap();
        let mut stat = format!("{pid} (game) S {ppid}");
        for n in 0..17 { stat.push_str(&format!(" {}", n + 1)); }
        stat.push_str(&format!(" {ticks}\n"));
        fs::write(dir.join("stat"), stat).unwrap();
        fs::write(dir.join("status"), format!("Uid:\t{uid}\t{uid}\t{uid}\t{uid}\n")).unwrap();
        symlink(exe, dir.join("exe")).unwrap();
        let inode = fs::metadata(exe).unwrap().ino();
        fs::write(dir.join("maps"), format!("1000-2000 r-xp 00001000 00:00 {inode} {}\n", exe.display())).unwrap();
        if let Some(cgroup) = cgroup { fs::write(dir.join("cgroup"), cgroup).unwrap(); }
    }

    #[test]
    fn orphaned_same_uid_process_accepted_only_with_exact_launcher_cgroup() {
        let root = std::env::temp_dir().join(format!("forever-cgroup-{}-{}", std::process::id(), Instant::now().elapsed().as_nanos()));
        let exe = root.join("WowB-ARM64.exe");
        fs::create_dir_all(&root).unwrap();
        fs::write(&exe, b"game").unwrap();
        let exact = "0::/uid_42/pid_100\n";
        add_orphan_proc(&root, 200, 1, 55, 42, &exe, Some(exact));
        add_orphan_proc(&root, 100, 1, 10, 42, &exe, Some(exact));
        let procfs = ProcFs { root: root.clone() };
        assert!(validate_owned_identity(&procfs, 100, 42, 200, 55, &exe, &WorkBudget::new()).is_ok());
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn orphan_cgroup_fallback_rejects_generic_other_app_uid_and_missing_entries() {
        let root = std::env::temp_dir().join(format!("forever-cgroup-reject-{}-{}", std::process::id(), Instant::now().elapsed().as_nanos()));
        let exe = root.join("WowB-ARM64.exe");
        fs::create_dir_all(&root).unwrap();
        fs::write(&exe, b"game").unwrap();
        add_orphan_proc(&root, 100, 1, 10, 42, &exe, Some("0::/uid_42/pid_100\n"));
        add_orphan_proc(&root, 201, 1, 51, 42, &exe, Some("0::/top-app\n"));
        add_orphan_proc(&root, 202, 1, 52, 42, &exe, Some("0::/uid_42/pid_999\n"));
        add_orphan_proc(&root, 203, 1, 53, 43, &exe, Some("0::/uid_43/pid_100\n"));
        add_orphan_proc(&root, 204, 1, 54, 42, &exe, None);
        add_orphan_proc(&root, 250, 1, 60, 99, &exe, Some("0::/uid_42/pid_100\n"));
        add_orphan_proc(&root, 205, 250, 55, 42, &exe, Some("0::/uid_42/pid_100\n"));
        let procfs = ProcFs { root: root.clone() };
        for (pid, ticks) in [(201, 51), (202, 52), (203, 53), (204, 54)] {
            assert!(matches!(validate_owned_identity(&procfs, 100, 42, pid, ticks, &exe, &WorkBudget::new()), Err(IdentityError::Rejected(_) | IdentityError::NotFound(_) | IdentityError::Permission(_))));
        }
        assert!(matches!(validate_owned_identity(&procfs, 100, 42, 205, 55, &exe, &WorkBudget::new()), Err(IdentityError::Rejected(_))));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn canonical_contract_and_incomplete_scan_gate_writes() {
        let (contract, memory) = store_memory();
        let guard = GuardedMemory::new(&memory, &contract, WorkBudget::new());
        let found = forever_patcher::scan_stores(&guard, &contract).unwrap();
        assert_eq!(found.len(), 1);
        assert!(!found[0].already_patched);
        guard.approve_complete(&found);
        apply_pending_stores(&guard, &contract, &found).unwrap();
        assert_eq!(guard.budget.write_attempts(), 1);
        let patched = forever_patcher::scan_stores(&guard, &contract).unwrap();
        assert_eq!(patched.len(), 1);
        assert!(patched[0].already_patched);
        guard.approve_complete(&patched);
        apply_pending_stores(&guard, &contract, &patched).unwrap();
        assert_eq!(guard.budget.write_attempts(), 1, "already-patched stores are not rewritten");
        assert_eq!(validate_production_contract(&contract), Ok(()));

        let mut tampered = CANONICAL_CONTRACT.as_bytes().to_vec();
        tampered.push(b' ');
        let path = std::env::temp_dir().join(format!("forever-tampered-{}", std::process::id()));
        fs::write(&path, tampered).unwrap();
        assert!(load_canonical_contract(path.to_str().unwrap()).is_err());
        fs::remove_file(path).unwrap();
    }

    #[test]
    fn multiple_pending_stores_are_rejected_before_any_write() {
        let (contract, one_store) = store_memory();
        let store_bytes = one_store.snapshot();
        let mut two_store_bytes = store_bytes.clone();
        two_store_bytes.extend_from_slice(&store_bytes);
        let memory = forever_patcher::SliceMemory::new(0x1000, two_store_bytes);
        let before = memory.snapshot();
        let guard = GuardedMemory::new(&memory, &contract, WorkBudget::new());
        let found = forever_patcher::scan_stores(&guard, &contract).unwrap();
        assert_eq!(found.len(), 2);
        assert!(found.iter().all(|store| !store.already_patched));
        assert!(guard.approve_complete(&found));

        let error = apply_pending_stores(&guard, &contract, &found).unwrap_err();
        assert_eq!(error.kind(), io::ErrorKind::InvalidData);
        assert_eq!(guard.budget.write_attempts(), 0);
        assert_eq!(memory.snapshot(), before, "ambiguous stores remain byte-for-byte unchanged");
    }

    #[test]
    fn incomplete_coverage_and_exhausted_budget_never_attempt_write() {
        let (contract, memory) = store_memory();
        let budget = WorkBudget::new();
        budget.exhausted.store(true, std::sync::atomic::Ordering::Relaxed);
        let guard = GuardedMemory::new(&memory, &contract, budget);
        assert!(!guard.approve_complete(&[]));
        assert!(guard.write(contract.target_key_addr(0x1000), &contract.new_key).is_err());
        assert_eq!(guard.budget.write_attempts(), 0);
    }

    #[test]
    fn incomplete_scan_after_valid_store_is_write_blocked() {
        struct ExtraUnreadableRegion(forever_patcher::SliceMemory);
        impl forever_patcher::MemoryAccess for ExtraUnreadableRegion {
            fn regions(&self) -> io::Result<Vec<forever_patcher::Region>> {
                let mut regions = self.0.regions()?;
                regions.push(forever_patcher::Region { start: 0x5000, end: 0x5010 });
                Ok(regions)
            }
            fn read(&self, addr: u64, out: &mut [u8]) -> io::Result<()> {
                if addr >= 0x5000 { return Err(io::Error::new(io::ErrorKind::PermissionDenied, "synthetic unreadable region")); }
                self.0.read(addr, out)
            }
            fn write(&self, addr: u64, data: &[u8]) -> io::Result<()> { self.0.write(addr, data) }
        }
        let (contract, memory) = store_memory();
        let memory = ExtraUnreadableRegion(memory);
        let guarded = GuardedMemory::new(&memory, &contract, WorkBudget::new());
        let found = forever_patcher::scan_stores(&guarded, &contract).unwrap();
        assert_eq!(found.len(), 1);
        assert!(!guarded.approve_complete(&found));
        assert!(guarded.write(contract.target_key_addr(0x1000), &contract.new_key).is_err());
        assert_eq!(guarded.budget.write_attempts(), 0);
    }

    #[test]
    fn partial_write_is_reported_as_unknown_mutation() {
        struct PartialWrite(forever_patcher::SliceMemory);
        impl forever_patcher::MemoryAccess for PartialWrite {
            fn regions(&self) -> io::Result<Vec<forever_patcher::Region>> { self.0.regions() }
            fn read(&self, addr: u64, out: &mut [u8]) -> io::Result<()> { self.0.read(addr, out) }
            fn write(&self, addr: u64, data: &[u8]) -> io::Result<()> {
                self.0.write(addr, &data[..8])?;
                Err(io::Error::other("synthetic partial write"))
            }
        }
        let (contract, memory) = store_memory();
        let memory = PartialWrite(memory);
        let guarded = GuardedMemory::new(&memory, &contract, WorkBudget::new());
        let found = forever_patcher::scan_stores(&guarded, &contract).unwrap();
        assert!(guarded.approve_complete(&found));
        assert!(guarded.write(contract.target_key_addr(0x1000), &contract.new_key).is_err());
        assert!(guarded.budget.mutation_unknown());
        assert_eq!(guarded.budget.possible_partial_writes(), 1);
    }
}
use super::*;
use forever_patcher;
use forever_patcher::MemoryAccess as _;

fn load_contract_from_json(json: &str) -> Result<forever_patcher::KeyStoreContract, String> {
    forever_patcher::parse_contract(json).map_err(|e| e.to_string())
}
