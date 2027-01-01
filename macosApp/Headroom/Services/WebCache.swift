import Foundation

/// Keeps web responses off the disk. When the disk is almost full, macOS quits a sandboxed app to
/// clear its cache folder, and nothing opens a menu bar app again. Headroom always asks for fresh
/// numbers, so it has no use for a cache.
enum WebCache {
    /// Must run before the first request: a session keeps the cache it started with.
    static func turnOff() {
        URLCache.shared = URLCache(memoryCapacity: 0, diskCapacity: 0)
    }

    /// Deletes the responses that Headroom 1.7.0 and older kept.
    static func removeLeftovers(in folder: URL = .cachesDirectory.appending(path: Bundle.main.bundleIdentifier ?? "")) {
        // Sparkle's downloads are in this folder too, so the folder itself stays.
        for name in ["Cache.db", "Cache.db-shm", "Cache.db-wal", "fsCachedData"] {
            try? FileManager.default.removeItem(at: folder.appending(path: name))
        }
    }
}
