# Synkplay voice protocol, version 1

This document describes how Synkplay clients in one Syncplay room talk to each other by voice. It gives every byte layout, so that another client can talk to Synkplay.

Voice needs no change on the Syncplay server. The clients find each other through the server and then send sound directly to each other over UDP.

## Terms

- **Voice entry**: the key `voice` in the `features` object of a client's `Hello`. It says that the client can do voice and holds its public key.
- **Voice session**: the time from voice turning on in a room until it turns off, the user leaves or switches the room, or the connection to the server ends.
- **Descriptor**: the data that a client sends so that the others can reach it: a session number, a sequence number and candidate addresses.
- **Control line**: a chat line that carries a descriptor.
- **Link**: the encrypted UDP path between two clients.
- **Side A** and **side B**: the two ends of a link. Side A has the smaller public key.

## Conventions

- Every number is unsigned and big-endian.
- Base64url means RFC 4648, section 5, without padding.
- `||` joins byte strings.
- Strings in keys and labels are ASCII. User names are UTF-8.

## 1. Voice entry

A client that can do voice sends this entry in the `features` of its `Hello`:

```json
"voice": "<44 characters>"
```

The text is base64url of 33 bytes:

| Bytes | Field |
|---|---|
| 1 | Version, 1 |
| 32 | X25519 public key |

- The client makes a new key pair for each connection to the server. The key stays the same for the whole connection.
- The entry says that the client *can* do voice. It does not say that voice is on. The entry holds no address.
- A client reads the entries of the other users from the `features` of each user in a `List` reply and in a join event.

### Own-row check

A server can drop feature keys that it does not know. So, after each `List` reply, the client looks for its own row: its own user name, in its own room.

1. The row holds exactly the entry text that the client sent: voice can work.
2. The row has no `voice` entry: the server drops the key. Voice is not available.
3. There is no row, or the text is different: the client asks for one new `List`. If the check fails again, voice is not available.

If two users of a room have the same public key, the client refuses voice with both of them.

## 2. Control lines

A control line is a chat line of this form:

```text
[voice] <descriptor in base64url>
```

### Descriptor

| Bytes | Field |
|---|---|
| 1 | Version, 1 |
| 1 | Flags. Bit 0: request. Bit 1: full. Other bits are 0 and a reader ignores them. |
| 2 | Session number |
| 2 | Sequence number |
| rest | Candidates, one after the other |

A candidate:

| Bytes | Field |
|---|---|
| 1 | Kind. High 4 bits: origin. Low 4 bits: family, 4 or 6. |
| 4 or 16 | IPv4 or IPv6 address |
| 2 | UDP port |

| Origin | Meaning |
|---|---|
| 0 | Host: an address of the device itself, such as a global IPv6 address |
| 1 | Reflexive: the public address and port that a STUN server saw |
| 2 | Mapped: an address and port that the router maps to the device |

- A reader skips a candidate with an unknown origin.
- A family other than 4 or 6, a cut header or a cut candidate makes the token unreadable.
- A line that does not parse is normal chat. Synkplay hides every control line that parses, its own echo included.

Line lengths: 26 characters with one IPv4 candidate, 42 with one IPv6 candidate, 51 with both.

### Fitting the chat limit

The server cuts chat lines at its limit (`maxChatMessageLength`, 150 by default). The client adds candidates in its order (public IPv4 first) while the line fits the limit. The first candidate that does not fit ends the list. If no candidate fits, voice is not available.

If candidates were left out and no path works after the first 10 seconds of probes, the client sends one new descriptor (the next sequence number) that starts with the left-out candidates.

### Numbers

- The session number counts the voice sessions of one server connection. It starts at 1.
- The sequence number counts the descriptors of one session. It starts at 1.
- No number wraps. When the sequence number is used up, the client starts a new session. When the session number is used up, voice is not available until the next connection.
- For one user, the descriptor with the higher session number wins. Inside one session, the higher sequence number wins. For two different descriptors with equal numbers, the first one wins.
- When a user connects again, its voice entry has a new key. The client drops all older descriptors of that user.

### Sending

- The server sends each chat line back to its sender. A client that does not see its own control line within 3 seconds sends it again. After 3 tries, the client shows that the control line did not get through.
- A client sends at most 6 control lines per minute. A newer line replaces a waiting older line.
- A client never queues a control line for a reconnect.
- A client sends control lines only when its room has other members and every one of them has a voice entry. A member without a voice entry, such as a Syncplay PC user, sees each control line as chat text. While such a member is in the room, the client sends no control line of any kind and keeps none for later. A server with the relay has no such limit (see "Server relay").
- When the last member without a voice entry leaves, the client sends its current descriptor with the request bit and the next sequence number, if it held back a line of its own. So the missing links form, and a request that came in meanwhile gets its answer.
- The client learns the members from each `List` reply and from each join, leave and room switch event.

### Server relay

A server can carry the descriptors apart from the chat. Such a server says `"voiceRelay": true` in its `Hello` features. The Synkplay built-in server does this.

- On such a server, the client sends `{"Voice": {"token": "<token>"}}` in place of a control line. The token is the same text that follows `[voice] ` in a control line.
- The server sends `{"Voice": {"username": "<sender>", "token": "<token>"}}` to each member of the sender's room that has a voice entry, the sender included. Other members and other rooms get nothing.
- The server drops a token longer than 200 characters, and a `Voice` message from a client without a voice entry. It limits each client to a burst of 8 messages, then one every 5 seconds.
- The client reads a relayed token as a control line from that user. All the rules of this document stay the same. The chat limit of the server does not apply.
- No member sees a relayed token, so a member without a voice entry does not hold back the control lines on such a server.

## 3. Rules

1. When voice turns on in a room, the client starts a voice session, collects its candidates, and sends its descriptor with the request bit.
2. A client with voice off hides control lines and stores nothing from them.
3. A client with voice on stores the descriptor of each control line. It answers each request with its own current descriptor, without the request bit. It does not answer when its own current descriptor went through the room's chat after that request.
4. When a descriptor changes (a network change, or left-out candidates), the client sends it with the next sequence number and without the request bit.
5. **Room switch.** The voice session ends at the moment of the switch. The client cancels its waiting lookups, timers and control lines, and drops a control line of the ended session at the moment of sending. It ignores incoming control lines until a `List` reply shows it in the new room.
6. **Unknown sender.** A control line from a member whose voice entry the client does not know waits. The client asks for one new `List`, then handles the line.
7. When a member leaves the user list, the client closes that link and drops that descriptor.
8. **Member without voice.** On a server without the relay, a member without a voice entry holds back every control line of the client, see "Sending". The client still stores and hides the control lines that it receives. A link that is up stays up.
9. **Voice is full.** The first 5 members with voice on form the voice set, in the order of their first control lines in the room's chat. The member of the set whose user name sorts first answers a later request with the full bit and no candidates. A full answer names nobody. So a client takes it as its own only while no member has answered its request yet.
10. **Groups.** In a set of more than two members, the answers follow section 7.

## 4. Keys

All primitives come from the platform: X25519 (RFC 7748), HMAC-SHA256 and HKDF (RFC 5869), and ChaCha20-Poly1305 (RFC 8439).

1. Each side computes the X25519 secret from its private key and the public key of the other side. An all-zero secret is refused. Equal public keys are refused.
2. Side A is the side whose public key is smaller as an unsigned byte string.
3. The link keys come from HKDF-SHA256:
   - salt: `synkplay voice 1` (16 bytes)
   - input: the X25519 secret
   - info: `link` || version (1 byte) || public key of A || public key of B || session of A (2 bytes) || session of B (2 bytes)
   - length: 72 bytes
4. The 72 bytes are, in this order: the key from A to B (32), the key from B to A (32), the link id from A to B (4), the link id from B to A (4).
5. The nonce of a packet is 4 zero bytes followed by its counter in 8 bytes.

### Key context

Both public keys and both session numbers form one key context. The send counter and the replay window belong to the key context. A link that is lost and found again continues both. When either side starts a new session, both sides derive new keys, and the counters start at 0.

## 5. Packets

Each packet is one UDP datagram:

| Bytes | Field |
|---|---|
| 1 | Type |
| 4 | Link id of the direction |
| 8 | Counter |
| rest | Encrypted body and its 16-byte tag |

- The 13-byte header is the associated data of the encryption.
- The link id only helps the receiver find the key.
- One counter per direction covers every packet type and every path. It never starts again inside one key context.
- The receiver keeps a replay window of 64 packets. It moves the window only after a packet passed authentication.

### Bodies

| Type | Name | Body |
|---|---|---|
| 1 | Probe | probe id (4), flags (1, bit 0: nominate) |
| 2 | Probe reply | probe id (4) |
| 3 | Sound | timestamp (4), one Opus frame (1 or more bytes) |
| 4 | State | mode (1), event (1), timestamp (4), received (2), lost (2) |
| 5 | Relay | kind (1), name length (1), user name, session (2), sequence (2), sealed descriptor (rest, can be empty) |

- Mode: 0 off, 1 hear, 2 speak.
- Event: 0 none (a keepalive or a loss report), 1 talk start, 2 talk end, 3 goodbye.
- A body of the wrong length, or with an unknown mode, event or kind, is dropped.

## 6. Link and sound

### Paths

1. Each side binds one UDP socket per address family after the room join.
2. Both sides send probes to each candidate of the other side: 5 per second for 10 seconds, then one every 15 seconds. All probes of one device together stay under 20 packets per second.
3. A path counts only after an authenticated round trip. The receiver answers to the source address that it saw.
4. Side A picks a path among the confirmed ones and sends a probe with the nominate flag on it. Side B then uses that path.
5. A keepalive (a state packet) goes out every 15 seconds. A link with no packet for 45 seconds is lost, and probing starts again.
6. With no path after 10 seconds, the member shows "cannot connect". The slow probes go on.

### Sound

- A sound packet holds one Opus frame of 20 ms, 48 kHz, mono, 32 kbit/s by default.
- The timestamp counts samples at 48 kHz. It wraps at 32 bits. A receiver compares timestamps with serial number arithmetic.
- A talk start comes before the first frame of a talk. A talk end carries the timestamp that follows the last frame.
- The receiver reports every 2 seconds how many sound packets it received and lost in that time.
- When the loss is over 15 percent for 6 seconds, the sender drops to 16 kbit/s. When the loss is over 40 percent for 10 seconds, the sender pauses. After 20 seconds of low loss, it steps back up.
- These levels apply per listener. The sender sends one stream at the lowest rate of its listeners. A paused listener gets no sound, and the other listeners still get it.
- A paused listener gets no packets, so it can only report empty reports. After 20 seconds of empty reports, the sender tries that listener again at 16 kbit/s.
- A goodbye frees the place of its sender in the voice group at once, so a newcomer can take it.

## 7. Groups

In a room with more than two voice users, each member answers a newcomer in the order of the user names. The first member answers with its control line at once. Each next member answers 5 seconds after the one before it, and only while its own sealed descriptor is not confirmed as delivered.

### Sealed descriptor

A member (the author) seals its own descriptor for one newcomer. Another member (the carrier) carries it over its link to the newcomer. The carrier cannot read it, change it, or make one in another member's name.

Seal key: HKDF-SHA256 with

- salt: `synkplay voice 1`
- input: the X25519 secret of the author's private key and the newcomer's public key
- info: `seal` || version (1) || author's public key || newcomer's public key || newcomer's session (2)
- length: 32 bytes

The blob:

| Bytes | Field |
|---|---|
| 1 | Version, 1 |
| 2 | Author's session |
| 2 | Author's sequence |
| rest | ChaCha20-Poly1305 of the clear part, with its tag |

- The first 5 bytes are the associated data.
- The nonce is 4 zero bytes || 4 zero bytes || session (2) || sequence (2).
- The clear part is: author name length (1) || author name || newcomer name length (1) || newcomer name || candidates (as in a descriptor).
- The newcomer checks both names after it opens the blob.

### Relay packets

| Kind | From, to | User name field | Blob |
|---|---|---|---|
| 1 Forward request | author to carrier | the newcomer | the sealed descriptor |
| 2 Forward | carrier to newcomer | the author | the sealed descriptor |
| 3 Delivered | newcomer to carrier | the author | empty |
| 4 Delivery report | carrier to author | the newcomer | empty |

The session and sequence fields are the author's numbers.

## 8. Test vectors

- X25519, HMAC-SHA256, HKDF and ChaCha20-Poly1305: the vectors of RFC 7748 (section 6.1), RFC 4231 (test case 2), RFC 5869 (test case 1) and RFC 8439 (section 2.8.2).
- The worked examples below use fixed keys and fixed payloads, so every implementation must give the same bytes. The Opus frame is the stand-in `fcfffe`.

Private keys of the examples:

| User | Private key |
|---|---|
| Alice | `77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a` (RFC 7748) |
| Bob | `5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb` (RFC 7748) |
| Carol | `c0c1c2c3c4c5c6c7c8c9cacbcccdcecfd0d1d2d3d4d5d6d7d8d9dadbdcdddedf` |
| Dave | `d0d1d2d3d4d5d6d7d8d9dadbdcdddedfe0e1e2e3e4e5e6e7e8e9eaebecedeeef` |

All sessions are 1. Packet bytes are hex.

## 9. Worked example: two users

Alice and Bob are in one room. Alice turns voice on. Her first control line is lost, so she sends it again after 3 seconds. Bob answers. They find a path, and Alice talks. One sound packet is lost, and Bob reports it.

Alice's candidates are `203.0.113.10:50000` (reflexive) and `2001:db8::a` port 50000 (host). Bob's candidate is `198.51.100.20:40000` (reflexive).

1. Alice voice entry:

   ```text
   AYUg8AmJMKdUdIt93LQ-91oNvzoNJjga9OukqY6qm05q
   ```

2. Bob voice entry:

   ```text
   Ad6e2317fcG001thwuzkNTc_g0PIW3hnTa38fhRviCtP
   ```

3. Alice control line (request), lost:

   ```text
   [voice] AQEAAQABFMsAcQrDUAYgAQ24AAAAAAAAAAAAAAAKw1A
   ```

4. Alice control line, sent again after 3 s:

   ```text
   [voice] AQEAAQABFMsAcQrDUAYgAQ24AAAAAAAAAAAAAAAKw1A
   ```

5. Bob control line (answer):

   ```text
   [voice] AQAAAQABFMYzZBScQA
   ```

6. Link info (side A is Alice):

   ```text
   6c696e6b018520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6ade9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f00010001
   ```

7. Key A to B:

   ```text
   67b9528b42b5ea85093bccbfd4fe40a86c85b1074a2742f56fb2396848b97243
   ```

8. Key B to A:

   ```text
   86f0ef3916b3e1215a5db59355d04de32ba36a1dfa0dffc99b6ac38011581318
   ```

9. Link id A to B:

   ```text
   f7ace44e
   ```

10. Link id B to A:

   ```text
   72c17bed
   ```

11. Alice probe 1 (counter 0):

   ```text
   01f7ace44e00000000000000003129e632f892b106d55d7c48cb852e0bf6a4d6c872
   ```

12. Bob probe reply 1 (counter 0):

   ```text
   0272c17bed000000000000000057705cc37a5e45b8a15cdc43c49f385dec7bf553
   ```

13. Alice probe 2, nominates the path (counter 1):

   ```text
   01f7ace44e000000000000000199730b0515bda3725bc53e1029b974c5ff29299749
   ```

14. Alice talk start (counter 2):

   ```text
   04f7ace44e00000000000000022d1ef7a27f1d50409dd93fe2a74b56abfab402ff21f5ef8473de
   ```

15. Alice sound, timestamp 0 (counter 3):

   ```text
   03f7ace44e00000000000000036258c753c2a71db712208db3a19acade44c9fd7b10207f
   ```

16. Alice sound, timestamp 960 (counter 4), lost:

   ```text
   03f7ace44e00000000000000049acd6a5699d1dba8068e7cb9797cd9227fa08b394d77ba
   ```

17. Alice sound, timestamp 1920 (counter 5):

   ```text
   03f7ace44e000000000000000592a01285cba60712b2ae15de73903a2df860d421b56b09
   ```

18. Alice talk end, timestamp 2880 (counter 6):

   ```text
   04f7ace44e0000000000000006b657cf4fa414a68f7e9ba743d1d02ef6b8526601ec4956599d96
   ```

19. Bob loss report: 2 received, 1 lost (counter 1):

   ```text
   0472c17bed00000000000000010fb2d848e279907ba7151e0ef10ff929d0e1484a93f4af90d3f1
   ```

## 10. Worked example: a join into a group of four

Alice, Bob and Carol talk in a room. Dave joins and turns voice on. Alice is first by name, so she answers with her control line at once. Bob and Carol seal their descriptors for Dave and ask Alice to carry them. The packet with Bob's descriptor is lost. Carol's arrives, Dave opens it, and Alice reports the delivery to Carol. Bob gets no delivery report, so 5 seconds later he answers with his own control line.

Dave's candidate is `192.0.2.44:41000`, Carol's is `198.51.100.30:42000`. Alice and Bob use the candidates of section 9. Alice's answer has sequence 2, because her first descriptor of the session was sent before.

1. Carol voice entry:

   ```text
   AdwsyjHo5Du9kd_35HXMozR-tHgQfVvXZaukrkoww11E
   ```

2. Dave voice entry:

   ```text
   AWs-5nRjWDy-PcCP6dB2XCZm_1IQ3VJ8nYcF5EknyA1V
   ```

3. Dave control line (request):

   ```text
   [voice] AQEAAQABFMAAAiygKA
   ```

4. Alice control line (answer at once, first by name):

   ```text
   [voice] AQAAAQACFMsAcQrDUA
   ```

5. Bob sealed descriptor for Dave:

   ```text
   0100010001ec51b621dd3cc39d5c2b4297388320039608d42ed827620d14c7d93c3305eff2
   ```

6. Carol sealed descriptor for Dave:

   ```text
   01000100014464c5399ed996d7771aa4152049da2b2168efd6d09958dd55dc4baea5b7cb4479e9
   ```

7. Bob to Alice: forward request for Dave (counter 0):

   ```text
   0572c17bed0000000000000000567418a3875d7b906c0acead81e0486ba8a2bc9b7189da6f34cdd04f8f5965ddc632980b8e6e9a47d48019ea24ae362dc647317a5c9af650786d8d5e4a03ee
   ```

8. Carol to Alice: forward request for Dave (counter 0):

   ```text
   057f283e7e0000000000000000cf5589ebc5673a3fc9f937c1b3b2008da9ad8cae52a49e3f8c00f5696e51c2c54123f82c2495462a68891df19dd77b9f0938afc716709d3ce599ac057b0162f6b0
   ```

9. Alice to Dave: Bob's descriptor (counter 0), lost:

   ```text
   05b2038d57000000000000000006a52b9b90fc6dbf196cfd439075947451664adf7d70a231cca4b9d5e1aeb3142757a8605c6fa6ac55a1d79d953bbdbd591a5b0434311261c16429833686
   ```

10. Alice to Dave: Carol's descriptor (counter 1):

   ```text
   05b2038d570000000000000001852cdb2b43d8b54ee39106644a3368423e2e3be59af0259dfecf268ed8a5a036ec53df6bd8a0db54d9e968ed4f45ab75bd4b9b48d509f0d1a8416a4b208f71c85098
   ```

11. Dave to Alice: Carol's descriptor opened (counter 0):

   ```text
   050fea255300000000000000007a9f101375527808a5461beb27769dfe7e98015270ddffdc92f542
   ```

12. Alice to Carol: delivery report (counter 0):

   ```text
   0545c784860000000000000000d68f454d716b950a2c3865853b06a1cb2a9a8f6f0f48bc480fd8
   ```

13. Bob control line after 5 s without a delivery report:

   ```text
   [voice] AQAAAQABFMYzZBScQA
   ```
