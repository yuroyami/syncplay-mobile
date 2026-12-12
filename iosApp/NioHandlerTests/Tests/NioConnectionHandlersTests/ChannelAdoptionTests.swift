import NIOCore
import NIOEmbedded
import XCTest
@testable import NioConnectionHandlers

/// A server that closes the socket before the manager stores it must not go unnoticed.
final class ChannelAdoptionTests: XCTestCase {
    private final class Flag: @unchecked Sendable { var raised = false }

    func testAnOpenChannelIsAdopted() throws {
        let channel = EmbeddedChannel()
        try channel.connect(to: SocketAddress(ipAddress: "127.0.0.1", port: 8999)).wait()
        let adopted = Flag()
        let open = adoptIfOpen(channel) { adopted.raised = true }
        channel.embeddedEventLoop.run()
        XCTAssertTrue(try open.wait())
        XCTAssertTrue(adopted.raised)
    }

    func testAChannelThatClosedFirstIsReportedClosed() throws {
        let channel = EmbeddedChannel()
        try channel.connect(to: SocketAddress(ipAddress: "127.0.0.1", port: 8999)).wait()
        try channel.close().wait()
        let open = adoptIfOpen(channel) {}
        channel.embeddedEventLoop.run()
        XCTAssertFalse(try open.wait(), "a closed channel must be reported, not adopted as open")
    }
}
