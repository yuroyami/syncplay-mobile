import CryptoKit
import Foundation
import NIO
import NIOFoundationCompat
import NIOTransportServices
import NIOExtras
import NIOSSL
import NIOTLS
import KotlinModules

/**
 The iOS network client, built on SwiftNIO. It subclasses the shared `NetworkManager` and
 implements `ChannelInboundHandler` to receive server data. It is the default iOS client because,
 unlike Ktor, it supports the TLS upgrade: a Syncplay connection starts in plain text and then
 switches the same socket to TLS.
 */
@preconcurrency
class SwiftNioNetworkManager: NetworkManager, ChannelInboundHandler, @unchecked Sendable {
    typealias InboundIn = ByteBuffer

    /// The network thread reads the connection while the app's threads replace and clear it, so
    /// every access goes through the lock.
    private let connectionLock = NSLock()
    private var lockedChannel: Channel?
    private var lockedGroup: EventLoopGroup?

    private var channel: Channel? {
        connectionLock.lock()
        defer { connectionLock.unlock() }
        return lockedChannel
    }

    private func setChannel(_ new: Channel?) {
        connectionLock.lock()
        defer { connectionLock.unlock() }
        lockedChannel = new
    }

    private func setGroup(_ new: EventLoopGroup) {
        connectionLock.lock()
        defer { connectionLock.unlock() }
        lockedGroup = new
    }

    /// Clears the connection and hands it to the caller, in one step.
    private func takeConnection() -> (Channel?, EventLoopGroup?) {
        connectionLock.lock()
        defer { connectionLock.unlock() }
        let taken = (lockedChannel, lockedGroup)
        lockedChannel = nil
        lockedGroup = nil
        return taken
    }

    /// Clears the channel if it is still `closed`. False when a newer connection has replaced it.
    private func forget(_ closed: Channel) -> Bool {
        connectionLock.lock()
        defer { connectionLock.unlock() }
        guard lockedChannel === closed else { return false }
        lockedChannel = nil
        return true
    }

    override init(viewmodel: RoomViewmodel) {
        super.init(viewmodel: viewmodel)
    }

    /**
     Opens a TCP connection to the Syncplay server, with a 10-second connect timeout. On success
     it keeps the `channel`. On failure it throws, and the shared `connect()` turns the error into
     `onConnectionFailed()`. Inbound bytes are split into lines before they reach this handler,
     with a 64 KiB limit, so a peer that never sends a newline cannot grow the buffer forever.
     */
    override func connectSocket() async throws {
        let group = NIOTSEventLoopGroup()
        setGroup(group)

        let host = self.viewmodel.session.serverHost
        let port = Int(self.viewmodel.session.serverPort)

        let result: EventLoopFuture<Channel> = NIOTSConnectionBootstrap(group: group)
        .connectTimeout(TimeAmount.seconds(10))
        // Fail at once, with the reason, when Network.framework cannot connect. By default the
        // channel waits for the network instead, so a refused port or an unknown name would end
        // only at the timeout, and the room could not say which one it was.
        .channelOption(NIOTSChannelOptions.waitForActivity, value: false)
        .channelInitializer { channel in
            channel.pipeline.addHandler(ByteToMessageHandler(BoundedLineFrameDecoder(maxLength: 65536))).flatMap {
                channel.pipeline.addHandler(self)
            }.flatMap {
                // Closes the channel on an error, after the TLS handshake tracker has seen it.
                channel.pipeline.addHandler(ErrorThenCloseHandler())
            }
        }.connect(host: host, port: port)

        let connected: Channel
        do {
            connected = try await result.get()
        } catch {
            // The shared code reads the reason from the error text, for example "Connection
            // refused" or "NoSuchRecord". A Swift error reaches Kotlin as an NSError, so its Swift
            // description goes into the NSError's own text.
            throw NSError(domain: "SwiftNioNetworkManager", code: 1, userInfo: [NSLocalizedDescriptionKey: "\(error)"])
        }
        // A server that closed the socket before this point went unnoticed, because
        // channelInactive found no current channel, so that close is reported here as a failed connect.
        let open = try await adoptIfOpen(connected) { self.setChannel(connected) }.get()
        if !open {
            setChannel(nil)
            throw NSError(domain: "SwiftNioNetworkManager", code: 2, userInfo: [NSLocalizedDescriptionKey: "The server closed the connection"])
        }
        print("Connected!")
    }

    /// Always `true`: SwiftNIO supports the TLS upgrade.
    override func supportsTLS() -> Bool {
        return true
    }

    /// The IP address of the open socket, for the "Successfully reached" line in chat.
    override func serverIpAddress() -> String? {
        return channel?.remoteAddress?.ipAddress
    }

    /// Closes the channel and shuts down the event loop group without blocking the caller.
    override func terminateExistingConnection() {
        let (closing, group) = takeConnection()
        closing?.close(promise: nil)
        group?.shutdownGracefully { _ in }
    }

    /// Writes a UTF-8 string and waits until the transport accepts it. A failed write throws, so
    /// the shared retry and queue logic sees the real result.
    override func writeActualString(s: String) async throws {
        guard let channel = channel else {
            // asError() keeps the Kotlin type, so the shared retry logic can tell "no socket" apart.
            throw NetworkManager.SocketGoneException().asError()
        }

        let data = s.data(using: .utf8)!
        let buffer = channel.allocator.buffer(bytes: data)
        try await channel.writeAndFlush(buffer).get()
    }

    /**
     Upgrades the connection to TLS and waits for the handshake before it returns. It inserts a
     `NIOSSLClientHandler` at the head of the pipeline, plus a one-shot tracking handler that
     settles when the handshake ends. The caller (`RoomCallback.onReceivedTLS`) sends `Hello`
     right after this returns, so the channel must be fully encrypted by then. The certificate is
     checked against the host name the user typed (`session.tlsPeerHost`), which is also sent as
     SNI. It is not checked against the official server's name or the IP that the socket dialled.
     A certificate that the system refuses still passes when the person trusted its fingerprint for
     this address. Otherwise the fingerprint goes to the room, which asks the person about it. A
     failure throws, and the caller reports it.
     */
    override func upgradeTls() async throws {
        // Without a channel there is nothing to upgrade, so throw. A plain return reads as a
        // finished handshake: the caller then sets `encrypted` and shows the lock on a plain socket.
        guard let channel = channel else {
            throw NetworkManager.SocketGoneException().asError()
        }
        let configuration = TLSConfiguration.makeClientConfiguration()
        let sslContext = try NIOSSLContext(configuration: configuration)
        let peerHost = self.viewmodel.session.tlsPeerHost
        let pinned = self.pinnedCertificateFingerprint()
        // SNI carries names only, and the library throws on an IP address. The check below still
        // compares the certificate with the address (#270).
        let serverName = SwiftNioNetworkManager.isIpAddress(peerHost) ? nil : peerHost
        let tlsHandler = try NIOSSLClientHandler(context: sslContext, serverHostname: serverName) { [weak self] certificates, promise in
            guard let leaf = certificates.first, let der = try? leaf.toDERBytes() else {
                promise.succeed(.failed)
                return
            }
            let fingerprint = SwiftNioNetworkManager.fingerprint(of: der)
            SwiftNioNetworkManager.systemTrusts(certificates, host: peerHost) { trusted in
                if trusted || fingerprint == pinned {
                    promise.succeed(.certificateVerified)
                } else {
                    self?.reportUntrustedCertificate(fingerprint: fingerprint)
                    promise.succeed(.failed)
                }
            }
        }

        let handshakePromise = channel.eventLoop.makePromise(of: Void.self)
        let trackingHandler = TLSHandshakeTrackingHandler(promise: handshakePromise)

        // Add the tracking handler before the TLS handler. Added after it, the tracker can miss a
        // handshake that already finished or failed, and the promise then only ends at the timeout.
        try await channel.pipeline.addHandler(trackingHandler).get()
        try await channel.pipeline.addHandler(tlsHandler, position: .first).get()

        // A server that accepts the socket and then sends nothing must not block this call forever.
        let deadline = channel.eventLoop.scheduleTask(in: .seconds(15)) { trackingHandler.timedOut() }
        defer { deadline.cancel() }
        try await handshakePromise.futureResult.get()
    }

    /// Whether `host` is an IPv4 or IPv6 address, not a name.
    private static func isIpAddress(_ host: String) -> Bool {
        var v4 = in_addr()
        var v6 = in6_addr()
        return inet_pton(AF_INET, host, &v4) == 1 || inet_pton(AF_INET6, host, &v6) == 1
    }

    /// The SHA-256 of a certificate's DER bytes, as colon-separated pairs of uppercase hex. It must
    /// match `CertificatePins.fingerprintOf` in the shared code, which the pins are compared with.
    private static func fingerprint(of der: [UInt8]) -> String {
        SHA256.hash(data: der).map { String(format: "%02X", $0) }.joined(separator: ":")
    }

    /// The system's own trust decision for `certificates`, with the host name check for `host`. A
    /// custom check replaces the TLS library's default one, so this does the default one's work.
    private static func systemTrusts(_ certificates: [NIOSSLCertificate], host: String, completion: @escaping (Bool) -> Void) {
        let chain = certificates.compactMap { certificate -> SecCertificate? in
            guard let der = try? certificate.toDERBytes() else { return nil }
            return SecCertificateCreateWithData(nil, Data(der) as CFData)
        }
        var trust: SecTrust?
        guard !chain.isEmpty,
              SecTrustCreateWithCertificates(chain as CFArray, SecPolicyCreateSSL(true, host as CFString), &trust) == errSecSuccess,
              let trust else {
            completion(false)
            return
        }
        // The evaluation can fetch intermediate certificates, so it runs off the event loop.
        DispatchQueue.global(qos: .userInitiated).async {
            completion(SecTrustEvaluateWithError(trust, nil))
        }
    }

    // MARK: - Channel Handler Methods

    /// Decodes the inbound `ByteBuffer` as UTF-8 and forwards it to `handlePacket(jsonString:)`.
    /// Only the current channel counts. A line from a socket that was already replaced belongs to
    /// a room this client has left, so it must not be answered.
    func channelRead(context: ChannelHandlerContext, data: NIOAny) {
        guard context.channel === channel else { return }
        var buffer = self.unwrapInboundIn(data)
        // readString decodes straight from the buffer. A detour through Data would copy every
        // inbound line twice before anything reads it.
        if let received = buffer.readString(length: buffer.readableBytes) {
            self.handlePacket(jsonString: received)
        }
    }

    /// Flushes buffered data after a read cycle.
    func channelReadComplete(context: ChannelHandlerContext) {
        context.flush()
    }

    /// Called when the socket closes. Only the current channel counts, because the teardown of an
    /// old socket is expected. A close during the handshake means the server closed the connection
    /// (after a wrong password, for example). That case must report `onConnectionFailed()`, or the
    /// room stays stuck with no callback at all.
    func channelInactive(context: ChannelHandlerContext) {
        guard forget(context.channel) else {
            context.fireChannelInactive()
            return
        }
        let current = self.state.value as? ConnectionState
        if current == ConnectionState.connecting {
            viewmodel.callback.onConnectionFailed()
        } else if current == ConnectionState.connected {
            viewmodel.callback.onDisconnected()
        }
        context.fireChannelInactive()
    }

    /// Logs the error and passes it on. `ErrorThenCloseHandler`, later in the pipeline, hands it to
    /// the TLS handshake tracker and then closes the channel.
    func errorCaught(context: ChannelHandlerContext, error: Error) {
        print("Reader exception: \(error)")
        context.fireErrorCaught(error)
    }
}
