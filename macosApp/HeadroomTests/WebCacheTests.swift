import Foundation
@testable import HeadroomApp
import Testing

/// macOS quits a sandboxed app to clear its cache folder when the disk is almost full, and nothing
/// opens Headroom again. So web requests must leave nothing there.
@Suite("Web cache")
struct WebCacheTests {
    /// The tests run inside the launched app, so this is what its own requests get.
    @Test func webRequestsKeepNothingOnDisk() {
        #expect((URLSessionConfiguration.default.urlCache?.diskCapacity ?? 0) == 0)
    }

    /// Sparkle keeps a downloaded version in the same folder, and still has to install it.
    @Test func onlyOldResponsesAreDeleted() throws {
        let files = FileManager.default
        let folder = files.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? files.removeItem(at: folder) }
        let update = "org.sparkle-project.Sparkle/Headroom.zip"
        for path in ["Cache.db", "Cache.db-shm", "Cache.db-wal", "fsCachedData/response", update] {
            let file = folder.appending(path: path)
            try files.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data("x".utf8).write(to: file)
        }

        WebCache.removeLeftovers(in: folder)

        #expect(try files.contentsOfDirectory(atPath: folder.path()) == ["org.sparkle-project.Sparkle"])
        #expect(files.fileExists(atPath: folder.appending(path: update).path()))
    }
}
