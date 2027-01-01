# HD graphics design

Keep the versioned manifest and file operations in Vanilla. Use same-volume staging keyed by digest so both T variants coexist and shared packs are stored once. Verify before swapping, track active mode, back up original filenames and reverse failed moves. Run blocking operations off the Compose thread. Reuse launcher controls; no new visual pattern or launch hook.
