import CryptoKit
import Foundation
import KotlinModules

/// The crypto primitives of voice chat, from CryptoKit: X25519, HMAC-SHA256 and
/// ChaCha20-Poly1305. Kotlin calls them through `VoiceCryptoBridge`.
final class VoiceCryptoKit: NSObject, VoiceCryptoBridge {

    func makePrivateKey() -> Data {
        Curve25519.KeyAgreement.PrivateKey().rawRepresentation
    }

    func publicKey(privateKey: Data) -> Data? {
        try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: privateKey).publicKey.rawRepresentation
    }

    func agree(privateKey: Data, peerPublicKey_ peerPublicKey: Data) -> Data? {
        guard let own = try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: privateKey),
              let peer = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: peerPublicKey),
              let secret = try? own.sharedSecretFromKeyAgreement(with: peer)
        else { return nil }
        return secret.withUnsafeBytes { Data($0) }
    }

    func hmacSha256(key: Data, data_ data: Data) -> Data {
        Data(HMAC<SHA256>.authenticationCode(for: data, using: SymmetricKey(data: key)))
    }

    func seal(key: Data, nonce: Data, aad: Data, plain_ plain: Data) -> Data? {
        guard let nonce = try? ChaChaPoly.Nonce(data: nonce),
              let box = try? ChaChaPoly.seal(plain, using: SymmetricKey(data: key), nonce: nonce, authenticating: aad)
        else { return nil }
        return box.ciphertext + box.tag
    }

    func open(key: Data, nonce: Data, aad: Data, sealed_ sealed: Data) -> Data? {
        guard sealed.count >= 16,
              let nonce = try? ChaChaPoly.Nonce(data: nonce),
              let box = try? ChaChaPoly.SealedBox(nonce: nonce, ciphertext: sealed.dropLast(16), tag: sealed.suffix(16))
        else { return nil }
        return try? ChaChaPoly.open(box, using: SymmetricKey(data: key), authenticating: aad)
    }
}
