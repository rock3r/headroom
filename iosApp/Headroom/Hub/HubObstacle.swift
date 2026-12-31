import Foundation
import Network

/// Something on this device that keeps Headroom from a hub that does not answer.
enum HubObstacle {
    /// This device has no network at all.
    case offline
    /// The user has not allowed Headroom to reach the local network.
    case denied

    /// Nil when nothing here is in the way, so the hub itself or the network must be.
    static func find(to address: String) async -> HubObstacle? {
        guard let (host, port) = endpoint(address) else { return nil }
        for await path in NWPathMonitor() {
            if path.status == .unsatisfied { return .offline }
            break
        }
        // Apple has no question for this permission. It only gives the reason when a connection fails.
        let connection = NWConnection(host: host, port: port, using: .tcp)
        connection.start(queue: .global())
        defer { connection.cancel() }
        for _ in 0 ..< 20 {
            if connection.currentPath?.unsatisfiedReason == .localNetworkDenied { return .denied }
            if connection.state == .ready { return nil }
            if (try? await Task.sleep(for: .milliseconds(100))) == nil { return nil }
        }
        return nil
    }

    /// Reads `192.168.1.20:8750` and `[fd00::1]:8750`.
    static func endpoint(_ address: String) -> (NWEndpoint.Host, NWEndpoint.Port)? {
        guard let colon = address.lastIndex(of: ":"), let number = UInt16(address[address.index(after: colon)...]),
              let port = NWEndpoint.Port(rawValue: number)
        else { return nil }
        let host = address[..<colon].trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
        return host.isEmpty ? nil : (NWEndpoint.Host(host), port)
    }
}
