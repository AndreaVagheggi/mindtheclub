# MindTheClub: Technical White Paper

**Private messaging without a message server: how it works, and where to check it in the code**

| | |
|---|---|
| Application | MindTheClub for Android |
| Website and download | [www.mindtheclub.com](https://www.mindtheclub.com/) |
| Version described | Release 2.64 (version code 1164) |
| Source | commit [`b50130a`](https://github.com/AndreaVagheggi/mindtheclub/tree/b50130ab8af2f98b2252d95adda1469111c55bb2) |
| Licence of the client | GNU GPL v3.0 |
| Audience | Engineers and security reviewers who want to understand the system without reading all of it |

MindTheClub sends messages, photos, videos and calls directly from one phone to another. There is no account to create, no phone number to give, and no server that keeps your conversations. This paper explains how that is achieved.

You do not have to take our word for it. The client is open source, and this paper links to the lines that implement each function, at the exact commit above. Paths are relative to `app/src/main/java/com/bolimot/mindtheclub/`. The small server side components are not public: they are described in words, and are built to see as little as possible.

## Why MindTheClub is strong

| Strength | How it is achieved | Section |
|---|---|---|
| **No message server** | Messages wait on the sender's phone and travel phone to phone. There is no central archive to breach, sell or hand over | [1](#1-the-system-in-one-page), [9](#9-sending-a-message) |
| **No phone number, no email** | An identity is a random id and a key pair created on the phone | [2](#2-identity) |
| **Sealed sender on every push signal** | The push relay and Google's push service are not told who is writing to you. A signal that cannot be sealed is not sent | [6](#6-push-signals-and-sealed-sender) |
| **Private signalling** | The room where two phones meet does not learn their user ids and cannot read what they exchange | [7](#7-connection-signalling) |
| **Keys verified by people** | Contacts are verified by key fingerprint, and a changed key is never accepted silently | [3](#3-becoming-contacts), [4](#4-when-a-key-changes) |
| **Encrypted group calls** | Every frame is encrypted on the phone. The media server does not receive the key | [15](#15-group-calls) |
| **Messages that arrive** | Transfers resume where they stopped, and the sender's phone keeps trying for up to 14 days | [11](#11-delivery-proof-and-recovery) |
| **Groups that help themselves** | Members pass content on to each other, so one weak connection does not hold back the group | [12](#12-groups) |
| **Standard cryptography** | HPKE through Google Tink, DTLS through WebRTC, AES-256-GCM. Nothing home made | [5](#5-the-cryptographic-envelope) |
| **Open client** | GPLv3 source, readable by anyone | [21](#21-code-map) |

## Contents

1. [The system in one page](#1-the-system-in-one-page)
2. [Identity](#2-identity)
3. [Becoming contacts](#3-becoming-contacts)
4. [When a key changes](#4-when-a-key-changes)
5. [The cryptographic envelope](#5-the-cryptographic-envelope)
6. [Push signals and sealed sender](#6-push-signals-and-sealed-sender)
7. [Connection signalling](#7-connection-signalling)
8. [Transports](#8-transports)
9. [Sending a message](#9-sending-a-message)
10. [Receiving a message](#10-receiving-a-message)
11. [Delivery proof and recovery](#11-delivery-proof-and-recovery)
12. [Groups](#12-groups)
13. [Clubs](#13-clubs)
14. [One to one calls](#14-one-to-one-calls)
15. [Group calls](#15-group-calls)
16. [Data on the device](#16-data-on-the-device)
17. [Encrypted backup and moving to a new phone](#17-encrypted-backup-and-moving-to-a-new-phone)
18. [Server side components](#18-server-side-components)
19. [Who can see what](#19-who-can-see-what)
20. [Design choices and their boundaries](#20-design-choices-and-their-boundaries)
21. [Code map](#21-code-map)

---

## 1. The system in one page

MindTheClub moves message content directly between phones. No component run by the company stores a message or forwards one in readable form. What remains on the server side is the minimum needed for two sleeping phones to find each other: a push relay, a signalling room, a TURN relay for networks that block direct paths, and a small database holding public keys and shared lists.

```mermaid
flowchart LR
  A[Phone A] -- "1. sealed wake up" --> P[Push relay and FCM]
  P -- "sealed wake up" --> B[Phone B]
  A <-- "2. sealed SDP and ICE" --> S[Signalling room]
  S <-- "sealed SDP and ICE" --> B
  A <== "3. message content, DTLS, phone to phone" ==> B
```

The life of a one to one message:

1. The content is split into chunks and written to tables on the sender's phone.
2. The sender wakes the recipient with a small push signal, sealed to the recipient's public key.
3. Both phones meet in a short lived signalling room and exchange connection descriptions, sealed as well.
4. A WebRTC data channel opens and the chunks cross it.
5. The recipient assembles and saves the message, then sends `allReceived`. Only then does the sender drop its copy of the chunks.
6. If any step fails, both sides retry independently until the message arrives or a time limit passes.

Three principles explain most design choices:

- **The endpoints hold the state.** An undelivered message waits on the sender's phone, not on a server.
- **Push is a doorbell.** It carries signals about messages, never the text or media of a message.
- **Loss is expected.** Connections drop, phones sleep, push signals expire. Recovery is part of the protocol, not an afterthought.

## 2. Identity

There is no account, phone number or email address. An identity is created on the phone and has two parts.

**A random user id.** A UUID version 4 without dashes, generated at first start ([`initApplication`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/start/initApplication.kt#L16-L36), [`guid`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/utilities.kt#L97-L99)).

**A hybrid key pair.** Generated with Google Tink using the template `DHKEM_X25519_HKDF_SHA256_HKDF_SHA256_AES_256_GCM`, which is HPKE as in RFC 9180 ([template and context](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L15-L20)). The keyset is stored encrypted by a master key held in the Android Keystore, and that master key never leaves the device ([`keysetHandle`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L82-L92)).

**The fingerprint** is the first 16 bytes of the SHA-256 of the serialised public keyset, in URL safe Base64 without padding ([`fingerprintOf`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L206-L214)). It is what contacts exchange to verify a key.

The public key is published in the user's document in Firestore through a cloud function, together with the push token ([`updateMyFcmToken`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/updateMyFcmToken.kt#L10-L50)). To show that it owns the identity, the client asks for a challenge that the server encrypts to the published public key, opens it with the private key and returns the result ([`fetchOwnershipProof`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/updateMyFcmToken.kt#L62-L82)).

**One identity, one installation.** Each installation has its own random id, never included in a backup ([`InstallationIdentity`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/InstallationIdentity.kt#L8-L43)). At start the app compares it with the published one. If another installation has taken the identity over, for example after a restore on a new phone, the old phone deactivates itself instead of competing for deliveries ([takeover check](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/start/initApplication.kt#L54-L75)).

## 3. Becoming contacts

### 3.1 The invitation carries the fingerprint

A QR code and an invite link contain the same four values: name, user id, bio and key fingerprint ([`buildInviteLink`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/sharingProfile.kt#L110-L121), [`parseQRCode`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/parseQRCode.kt#L7-L35)). The key itself is not in the link. The fingerprint is enough, because it lets the other phone check the key it downloads.

This is the root of trust of the system: the key served by the database is accepted only if it matches a fingerprint received by another path. The strength of the check equals the strength of that path. A code scanned in person is the strongest form. A link sent through another app is as trustworthy as that app and the chat it was sent in.

### 3.2 The handshake

```mermaid
sequenceDiagram
  participant S as Scanner
  participant D as Firestore
  participant I as Inviter
  I-->>S: QR code or link (user id, fingerprint)
  S->>D: read inviter's public key
  Note over S: fingerprint must match, otherwise stop
  S->>D: contact request, name, bio and own fingerprint sealed
  S-->>I: sealed contactRequest signal
  I->>D: read request, unseal, read scanner's public key
  Note over I: fingerprint must match, otherwise stop
  I-->>S: profile, over the peer to peer channel
```

1. The scanner downloads the inviter's key and verifies it **before** writing anything ([`AcquireContactWorker`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/works/AcquireContactWorker.kt#L77-L85)).
2. [`fetchAndStorePublicKeyVerified`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L32-L80) refuses a key with no expected fingerprint, and a key whose fingerprint differs.
3. The request holds the scanner's name, bio and fingerprint sealed to the inviter's key. The scanner's user id is readable, because it is the address of the document ([request payload](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/writeMySelfOnRemotePeerFirestore.kt#L28-L56)).
4. The inviter unseals the fingerprint and verifies the scanner's key against it before accepting ([`acceptNewContact`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/acceptNewContact.kt#L173-L181)).
5. The request document is deleted once the contact is added ([cleanup](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/acceptNewContact.kt#L227-L230)).

### 3.3 Automatic or manual acceptance

With **Auto-invite mode**, on by default, incoming requests are accepted automatically so that a scanned code works even while the inviter's app is closed ([`isAutoInviteEnabled`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/acceptNewContact.kt#L29-L33)). Users who prefer to review each request can switch it off in the settings. Requests sent by the app from a club member list are marked as such and wait for a manual decision whatever the setting ([club requests](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/acceptNewContact.kt#L123-L128)).

### 3.4 Members of a group who are not contacts

People in the same group may not know each other. Their phones can exchange a small profile (name, bio, picture) for display inside that group. The serving phone checks group membership first ([`serve`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/MemberProfileExchange.kt#L160-L231)), and names of people who are not contacts are shown with a leading `~` ([marker](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/MemberProfileExchange.kt#L83)). This does not make them contacts: a direct message from someone who is not a contact is refused ([direct contact gate](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/receiving/receiveData.kt#L56-L65), [`DirectContactGate`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/directContactGate.kt#L37-L68)).

## 4. When a key changes

If a contact reinstalls without a backup, the key published for that user id no longer matches the one verified at pairing. The app never replaces it silently:

- the mismatch is recorded and the stored key stays in use ([mismatch](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L62-L69));
- the chat shows a dialog and the user decides;
- on acceptance the key is downloaded again and must match the exact fingerprint that was recorded. If it changed once more, the user is asked again ([`acceptNewIdentity`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/PeerIdentityChange.kt#L53-L84)).

The reasoning is written in [the class comment](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/PeerIdentityChange.kt#L10-L24): in a system that does not trust its server, the user's explicit decision is the defence against a substituted key.

Auto-invite mode does not bypass this rule. A request from a known contact with a different fingerprint is recorded as a key change and is not accepted automatically ([existing contact branch](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/acceptNewContact.kt#L88-L121)).

## 5. The cryptographic envelope

Push signals, connection signalling, contact requests and Bluetooth frames all use the same primitive.

| Element | Value |
|---|---|
| Scheme | HPKE, RFC 9180, base mode |
| KEM | DHKEM(X25519, HKDF-SHA256) |
| KDF | HKDF-SHA256 |
| AEAD | AES-256-GCM |
| Context info | `mtc-identity` |
| Implementation | Google Tink for Android |
| Encoding | URL safe Base64 |

The code is in [`encryptFor`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L221-L238) and [`decrypt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L240-L257).

Each encryption uses a fresh ephemeral key, so sealing the same text twice gives unrelated results. Only the holder of the recipient's private key can open an envelope, and any alteration in transit makes decryption fail.

Two notes for the specialist:

- **Base mode provides confidentiality, not sender authentication.** The sender's id is a field inside the sealed content, and the application checks it against its contacts and groups ([section 6.3](#63-checks-on-arrival)).
- **Envelopes and content have separate protection.** The envelope key is long lived, so forward secrecy is not a property of the envelope. Over WebRTC, message content travels inside DTLS, with keys negotiated afresh for each connection.

Other primitives in use:

| Purpose | Primitive |
|---|---|
| Message content and one to one call data channel | DTLS, as implemented by WebRTC |
| One to one call media | DTLS-SRTP, as implemented by WebRTC |
| Group call media | AES-GCM on each frame, under a call key ([section 15](#15-group-calls)) |
| Backup file | AES-256-GCM, key from PBKDF2 ([section 17](#17-encrypted-backup-and-moving-to-a-new-phone)) |
| Key fingerprints, signalling slots, transfer ids | SHA-256 |

## 6. Push signals and sealed sender

### 6.1 What a push signal is

A sleeping Android phone can only be reached reliably through the system push service, here Firebase Cloud Messaging (FCM). MindTheClub uses it for short signals: "I want to connect", "I have a message for you", "I received everything", "I am calling". The complete list is in [`Notify`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/tools/objects.kt#L50-L109). **Message text and media are never placed in a push signal.**

### 6.2 Sealed sender

Before a signal leaves the phone, every application field except the recipient's id is moved into one JSON object and sealed to the recipient's key ([`sealPayload`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/fcmSend.kt#L94-L122)). The sealed fields include the sender's id, the type of signal, its content, the call id and, for a group call, the call key.

```
What the app builds                 What leaves the phone
-------------------                 ---------------------
toUserId    B                       toUserId   B
fromUserId  A              --->     enc        1
type        pending                 payload    <HPKE ciphertext>
content     <message id>
callId      notACall
```

The relay therefore routes a signal by recipient, without being told who sent it. On arrival the phone opens the payload with its private key and only then learns the sender and the type ([`openPayload`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L119-L140)).

**Sealed for everyone, or not sent.** Sealing covers contacts and people who are not contacts, such as other members of a group:

- for a contact, the phone uses the key verified at pairing, with no network access;
- for anyone else, it uses the key published in that person's user document, kept for 24 hours. This key is used only to seal, and never turns anyone into a verified contact ([`MemberKeys`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/MemberKeys.kt#L12-L73)).

There is no clear text fallback. If no key can be obtained, or sealing fails, the signal does not leave the phone, and queued signals are retried when the cause is temporary ([key lookup](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/fcmSend.kt#L134-L150), [`SendFcmWorker`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/works/SendFcmWorker.kt#L34-L57)).

Around the sealed payload travels a small delivery envelope ([envelope](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/fcmSend.kt#L152-L162)):

| Field | Purpose |
|---|---|
| `collapseKey` | Lets FCM replace an older undelivered signal with a newer equivalent one. For most signals it is built from the message id and the signal name ([`notifyRemotePeer`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/notify.kt#L30-L35)) |
| `instant` | The signal is only useful now, so it gets a short lifetime |
| `isOffer` | Connection offers, short lifetime too |
| `wake` | Whether the signal deserves high priority ([wake types](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/fcmSend.kt#L23-L34)) |

This envelope stays outside the seal because FCM needs it to deliver. It is kept to the minimum: it does not name the sender and contains no message text. The collapse key shows the kind of signal and a random identifier, usually a message id and for some group signals the group id.

### 6.3 Checks on arrival

The phone checks that a signal is addressed to this user, that the sender it names is not blocked, and that this sender is a recognised peer: a contact, someone in the middle of the contact handshake, or a member of a shared group. Contact requests, group invitations and group removals can legitimately come from someone else, and are checked against the corresponding database document ([gate](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L175-L199), [`isRecognisedPeer`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L1541-L1570)).

## 7. Connection signalling

To open a WebRTC connection two phones must exchange session descriptions (SDP) and network candidates (ICE). They do so in a temporary room, reached over a TLS WebSocket and named by a channel id sent inside the sealed push signal.

**The room does not learn who is talking.** Each side announces itself with a slot, not a user id:

```
slot = Base64url( SHA-256( channelId | userId ) )
```

The channel id is different for each connection attempt, so the same person has a different slot every time and the room cannot link two connections by slot ([`slotFor`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/CloudflareSignal.kt#L72-L86)).

**The room does not learn what is said.** Offers, answers and candidates are sealed to the other phone's public key. If sealing is not possible, the client refuses to send ([`sendSignal`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/CloudflareSignal.kt#L135-L182)). This matters for two reasons: candidates contain IP addresses, and the SDP contains the DTLS certificate fingerprint that binds the encrypted channel to this negotiation.

For a contact, the key used is the one stored for that contact. For a group member who is not a contact there is no stored key and no fingerprint to compare, so the key is read from the member's published document ([`recoverPeerPublicKey`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/CloudflareSignal.kt#L52-L70)).

Rooms are short lived: the client gives up after 45 seconds without a peer ([timeouts](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/CloudflareSignal.kt#L30-L37)), and the server closes a room after ten minutes at the latest (server side, not verifiable here).

## 8. Transports

A single interface, [`Transport`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/transport/Transport.kt#L3-L6), hides how bytes travel. [`TransportRouter.connect`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/transport/TransportRouter.kt#L14-L30) picks one for each dispatch.

### 8.1 WebRTC data channel

This is the normal path. The initiator creates an unordered data channel ([`setupDataChannel`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/RTCClient.kt#L1866-L1881)); each chunk is self describing, so order is irrelevant. The other side receives it in [`onDataChannel`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/RTCClient.kt#L1344-L1400). WebRTC encrypts the channel with DTLS from one phone to the other.

ICE servers come from a small service that issues temporary TURN credentials, with public STUN servers as a fallback ([`getIceServers`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/IceServers.kt#L15-L38)). Three kinds of path are possible:

| Path | When | Who carries the packets |
|---|---|---|
| Host | Same local network | Nobody else |
| Server reflexive | Through NAT, direct over the internet | Only the network operators |
| Relay | No direct path is possible | A Cloudflare TURN server, which forwards DTLS packets it cannot decrypt |

In a peer to peer connection **the two phones normally learn each other's IP address**. A mode that forces relay paths exists only in test builds and is not active in the published app ([`IpPrivacy`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/IpPrivacy.kt#L8-L36)).

Before each chunk the sender waits for the local buffer to drain below 200,000 bytes. A buffer that stays full for 15 seconds counts as a failed connection ([`sendData`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/RTCClient.kt#L1939-L1996)).

### 8.2 Bluetooth

An optional transport for phones close to each other, off by default ([`isEnabledByUser`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/transport/BluetoothPresence.kt#L11-L20)). When the user turns it on it is tried first. Chunks travel over an RFCOMM socket, and each frame is sealed to the recipient's public key by the application, so confidentiality does not rely on Bluetooth pairing ([`sendData`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/transport/BluetoothTransport.kt#L60-L73)).

### 8.3 Connection management

[`webRTCConnect`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/ConnectionManager.kt#L212-L347) allows one connection attempt per peer at a time, drops requests superseded by a newer one, and applies a 15 second pause after a failure. The pause applies only to outgoing attempts: a peer that contacts us is reachable by definition.

## 9. Sending a message

```mermaid
flowchart TD
  M[sendMessage] --> R{Group?}
  R -- no --> W[Send worker: build chunk tables]
  R -- yes --> G[Fanout, section 12] --> W
  W --> D[Dispatch worker]
  D --> T[TransportRouter.connect]
  T --> C[Write chunks still marked unsent]
  C --> K[completed signal]
  K --> X[Wait for allReceived]
```

**Routing.** [`sendMessage`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/send.kt#L48-L85) is the entry point for all content. Two local chats never enter this path: the optional AI assistant, which talks to a cloud model and says so to the user, and the note to self.

**Chunking.** Media are read in blocks of 40,000 bytes, Base64 encoded and stored as rows, at most 100 per table ([`sendMessageWork`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/send.kt#L245-L389)). Each row carries the metadata of the message plus its position and the total. Text is a single row. The block size is deliberately small: large blocks build a queue that starves ICE connectivity checks on relayed paths.

**Persistence before transmission.** Chunks are in the database before a connection is attempted. If the app is killed, nothing is lost, and the next attempt sends only rows with `sent = 0` ([`dispatchBatch`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/dispatch.kt#L136-L194)).

**Dispatch.** [`dispatchMessage`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/dispatch.kt#L57-L134) opens the transport and walks the tables. At most two media transfers run at once, and small messages skip that queue ([media gate](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/dispatch.kt#L24-L39)).

**Retries.** The dispatch runs in [`DispatchWorker`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/works/DispatchWorker.kt#L116-L302) under Android WorkManager, which survives process death. After repeated failures it stops occupying the network and hands over to the recovery layer.

**What "sent" means.** A chunk is marked sent when it has been written to the transport. There is deliberately no acknowledgement per chunk. The proof of delivery is described in section 11.

## 10. Receiving a message

1. **Wake up.** A `dataCall` signal asks the phone to join a signalling room ([`DATA_CALL`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L825-L860)). If the content is already complete, the phone answers `allReceived` and no connection is opened. At most three senders of the same content are admitted together ([`tryAdmitSender`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/ConnectionManager.kt#L102-L117)).
2. **Queue.** Each chunk received goes to a bounded queue read by a single consumer ([`MessageProcessor`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/processor/MessageProcessor.kt#L20-L63)).
3. **Filter.** [`receiveData`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/receiving/receiveData.kt#L30-L65) drops chunks from blocked users, chunks of cancelled transfers, and direct messages from people who are not contacts.
4. **Store.** Chunks are stored once each, keyed by content and position. A set split with a different chunk size is discarded and rebuilt, so that two versions can never be mixed ([storage](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/receiving/receiveData.kt#L104-L159)).
5. **Assemble.** When all chunks are present, [`fullMessageReceivedEvent`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/receiving/allReceivedEvent.kt#L47-L168) rebuilds the content. A claim per content prevents two copies from being assembled at once. Media run in a dedicated worker, so that assembly survives power saving.
6. **Save and confirm.** The message is saved ([`saveMessage`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/database/message/MessageRepository.kt#L189-L255)) and only then is `allReceived` sent ([save, then confirm](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/receiving/receiveManager.kt#L616-L632)).

The order in step 6 is essential: `allReceived` makes the sender delete its chunks, so it must never precede a successful save.

## 11. Delivery proof and recovery

**Delivery has exactly one proof: the recipient's `allReceived`.** Until it arrives the sender keeps the chunks and shows the message as sent, not delivered. On arrival it updates the status, deletes the chunk tables and closes the pending entry ([`ALL_RECEIVED`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L909-L992)).

| Signal | Direction | Meaning |
|---|---|---|
| `dataCall` | sender to recipient | Join me now in this room. Short lifetime on purpose |
| `pending` | sender to recipient | I hold a message for you. Durable announcement |
| `sendMe` | recipient to sender | Send it, optionally only the missing range of chunks |
| `completed` | sender to recipient | I have written every chunk |
| `someMissing`, `allMissing` | recipient to sender | These chunks, or all of them, did not arrive |
| `allReceived` | recipient to sender | Assembled and saved |

Two independent ladders keep a message alive:

- **Sender.** Each undelivered message is recorded and announced again after 10, 20, 45, 90 minutes, 3 hours, then every 4 hours ([`getBackoffDelay`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/PendingMessageTracker.kt#L135-L156)), for at most 14 days ([`retryOutgoing`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/works/PendingRetryWorker.kt#L223-L277)).
- **Recipient.** A phone that knows it is owed a message asks again on its own: up to 6 requests in about seven hours ([limits](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/IncomingPendingTracker.kt#L28-L32), [`retryIncoming`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/works/PendingRetryWorker.kt#L279-L395)).

Partial transfers have their own nets: [`InboxRecoveryWorker`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/works/InboxRecoveryWorker.kt#L58-L238) restarts stuck assemblies and asks for missing chunks, and [`StalePlaceholderCheckWorker`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/works/StalePlaceholderCheckWorker.kt#L46-L106) checks a stalled group transfer after five minutes. Requests carry the missing range, so an interrupted video resumes instead of restarting. A brake pauses requests that repeatedly gain nothing, for 30 minutes and never for good ([`shouldAsk`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/RecoveryProgress.kt#L47-L103)).

The intervals are requests to Android, which may delay them when a phone is idle. Because messages wait on the sender's phone and not on a server, the two phones need a common moment online within the 14 days. That is the trade that makes a message archive unnecessary.

## 12. Groups

### 12.1 Structure

A group is a Firestore document holding its name, picture, description and the map of member ids with their roles, up to 63 members ([limits](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/groupInvite.kt#L43-L47), [`createGroupNow`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/groupInvite.kt#L209-L263)). Joining by link adds the member to that map ([`joinGroupByInvite`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/groupInvite.kt#L171-L207)). Group messages are not stored there: they travel from phone to phone like any other message.

### 12.2 Fanout and relay

Sending a video to sixty people from one phone would exhaust its uplink. The sender serves two members, and each member who completes the message forwards it to two more.

```mermaid
flowchart TD
  O[Sender] --> A[Member] & B[Member]
  A --> C[Member] & D[Member]
  B --> E[Member] & F[Member]
```

- The width is fixed at 2 ([constants](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/sendGroup.kt#L42-L44)).
- [`sendGroupMessageSuspend`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/sendGroup.kt#L280-L421) reads the current members, creates a delivery document and serves the first two. For heavy media it first asks a few members whether they are awake ([`PeerProbe`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/PeerProbe.kt#L13-L56)).
- [`propagateGroupMessageSuspend`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/sendGroup.kt#L656-L718) runs on each member that completed the message and serves the next ones.

Every hop is a separate phone to phone connection with its own encryption. A relaying member is a member of the group, so it reads the message as any member does and is trusted to pass it on. No one outside the group takes part in the relay. Protection comes from the encryption of each hop, without a separate group key or signature.

### 12.3 One content, many copies

Each hop has its own message id, so the same photo can reach a phone from two members under two ids. What identifies the content is the triple of group, original sender and date ([`contentKeyOf`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/contentKey.kt#L8-L19)). The id of a hop is a truncated SHA-256 of that triple plus the recipient, which makes it stable across retries and lets an interrupted transfer resume ([`groupHopId`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/contentKey.kt#L31-L83)).

### 12.4 The delivery document

To avoid serving a member twice, the phones coordinate through a small document for each message. It records the group id, the sender id, the message id and date, the members still to serve and those holding a complete copy, with an expiry date 14 days ahead ([creation](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/sendGroup.kt#L322-L338)). A member marks itself complete only after saving the message ([`markContentComplete`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/sendGroup.kt#L762-L786)), so recovery can ask someone who certainly has it ([`pickRecoverySource`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/RecoverySource.kt#L27-L69)).

The document never contains any part of the message. It is a coordination record, readable on the database, of which member wrote to which group and when, and it carries an expiry date.

### 12.5 Delivered and seen

The sender keeps the status of each member. The message shows as delivered when no member is left at "sent" ([`promoteGroupAggregate`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/sendGroup.kt#L423-L451)), and as seen when all members have seen it ([`GROUP_SEEN`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L1090-L1119)).

## 13. Clubs

A club is a public list of people who share an interest. It is not a chat: there are no posts and no club messages. Joining publishes a member entry with name, bio and a small picture, which is public by design, because its purpose is to be found ([`joinClub`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/clubs.kt#L11-L54)).

A creator may list a club in Discover and choose its topics. From the member list one can send a contact request. Here the two people have not met, so the key and its fingerprint come from the member's published document, and from there the normal handshake runs ([`addMember`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/fragments/ClubMembersFragment.kt#L166-L209)). Scanning a code in person remains the strongest verification. Because the contact is new, two protections apply: the request always waits for a manual decision, and calls start switched off on both sides ([`initForNewContact`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/CallPermission.kt#L78-L88)).

Any user can report a club ([`reportClub`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/clubInvite.kt#L213-L238)). Repeated reports remove it from Discover until it is reviewed (server side).

## 14. One to one calls

A call uses the same building blocks as a message: a sealed push signal (`audioCall`, `videoCall`), a signalling room with sealed SDP and ICE, and a WebRTC connection between the two phones ([incoming audio call](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L317-L345)). Audio and video are encrypted with DTLS-SRTP from phone to phone, also when TURN relays the packets.

Calls can be switched off for each contact. The refusal happens on the called phone before it rings, so it does not depend on the caller's version ([`refuseCallIfSwitchedOff`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L1486-L1497), [`CallPermission`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/CallPermission.kt#L24-L43)).

If the connection fails during a call, the initiator restarts ICE on the same connection, with up to three attempts ([reconnection](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/RTCClient.kt#L883-L963)).

## 15. Group calls

With up to eight participants ([limit](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupCallConfig.kt#L13-L14)) a full mesh would overload phones, so media pass through a selective forwarding unit (SFU) run by Cloudflare. An SFU terminates transport encryption, so on its own it could see the media. MindTheClub therefore encrypts every frame before it leaves the phone.

- **The key.** Whoever starts the call generates 256 random bits ([`newKey`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/CallCrypto.kt#L28-L29)).
- **Distribution.** The key travels only in signals sealed to each invited person ([`startCall`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupCallManager.kt#L196-L212)).
- **Media.** Each audio and video track gets a WebRTC frame cryptor using AES-GCM ([sender side](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupRtcClient.kt#L539-L583), [receiver side](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupRtcClient.kt#L585-L601)). The key is installed before anything is published ([`join`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupCallManager.kt#L351-L355)).
- **Who is present.** Participants appear in the call room under a random id. Their user id is encrypted with the call key, so the room does not receive the guest list ([roster entry](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupCallManager.kt#L374-L387)).
- **When someone leaves.** The host generates a new key and sends it, sealed, to each person still present. Their keys are looked up as they join, so a rotation does not wait for the network ([key preparation](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupCallManager.kt#L553-L557), [on leave](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupCallManager.kt#L574-L578), [`rekey`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupCallManager.kt#L635-L658)).

The SFU forwards frames it cannot read. Like any network relay, it sees IP addresses, timing, traffic volume and the number of participants.

## 16. Data on the device

- **Messages, contacts and chunks** are in a Room database (`mtc.db`) in the app's private storage ([`provideDatabase`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/database/database/DatabaseProvider.kt#L25-L45)). It is protected by Android's application sandbox and file based encryption, with no second layer of its own. It is in device protected storage, so messages can arrive after a reboot, before the first unlock.
- **Received files** go to `Downloads/MindTheClub` ([received files](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/receiving/receiveManager.kt#L535-L588)), and photos and videos to the shared `Pictures` and `Movies` folders ([folders](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/mediaStorage.kt#L17-L25)), so they appear in the gallery and in other apps the user has authorised.
- **System backups** are switched off, so Android does not copy this data to a cloud account ([manifest](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/AndroidManifest.xml#L54-L55)).
- **Diagnostic logs** are written only in test builds ([`debugLine`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/debug.kt#L18-L50)).

### Disappearing messages

A chat can have a timer of 24 hours, 7 days or 90 days ([choices](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/DisappearingTimer.kt#L39-L40)). Each message carries its own timer, and every phone computes the same deadline and removes its copy without telling anyone. The clock starts at the send time, or at the arrival time if earlier ([`stampIncoming`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/DisappearingTimer.kt#L182-L221)). Removal also stops running transfers and deletes chunks, files and reactions, leaving an empty marker for 14 days so that late copies are recognised and discarded ([`expireMessage`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/functions/DisappearingSweep.kt#L127-L173)). Media with a deadline stay in private storage and never reach the gallery. As in any messenger, the feature keeps honest conversations tidy: it cannot prevent a screenshot.

## 17. Encrypted backup and moving to a new phone

A backup is a file created by the user, protected by a password and stored where the user chooses. The company never receives it.

| Element | Value |
|---|---|
| Key derivation | PBKDF2 with HMAC-SHA256, 200,000 iterations, random 16 byte salt |
| Encryption | AES-256-GCM, random 12 byte IV, 128 bit tag |
| Layout | salt, IV, ciphertext |
| Minimum password | 8 characters ([check](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/views/BackupRestoreActivity.kt#L118-L124)) |

The constants are in [`BackupManager`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/backup/BackupManager.kt#L46-L50), the encryption in [`encrypt`, `decrypt`, `deriveKey`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/backup/BackupManager.kt#L420-L460).

The file contains contacts, settings, optionally messages, and the **private identity key** ([`createBackup`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/backup/BackupManager.kt#L54-L144)). Without the key a new phone would be a new identity that no contact recognises. The file and its password together are the identity, so the password should be long and unique. Media files are referenced by name but not included, and disappearing messages are left out.

On restore the key is encrypted again with the new phone's Keystore, and the result is verified before it is used ([`importIdentityKeyset`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L136-L198)). Restoring a different identity over an existing one is refused ([conflict check](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/backup/BackupManager.kt#L168-L190)). The old phone then deactivates itself, as described in section 2.

## 18. Server side components

These components are not in the public repository. The descriptions reflect their behaviour at the time of this version.

| Component | What it does | What it does not do |
|---|---|---|
| Push relay (Cloudflare Worker) | Accepts a sealed signal, limits the rate for each recipient, forwards it | Does not store signals, cannot open the sealed payload |
| Push function (Cloud Function) | Looks up the recipient's push token, hands the signal to FCM | Does not store signals, cannot open the sealed payload |
| Token registration (Cloud Function) | Stores push token, public key and installation id. Refuses to replace a published key without proof of possession of the old one | Never receives a private key |
| Signalling (Cloudflare Durable Object) | Passes sealed frames between two slots in a temporary room | Writes no frames to storage, cannot open them |
| ICE service (Cloudflare Worker) | Issues temporary TURN credentials | Does not see traffic |
| TURN (Cloudflare) | Relays DTLS and SRTP packets when no direct path exists | Cannot decrypt them |
| Group call relay (Cloudflare SFU) | Forwards encrypted media frames | Does not hold the call key |
| Firestore and Storage (Google) | User documents, contact requests, groups, delivery documents, clubs, group and club pictures | Hold no message text or message media |

There is no login. Access to the database is governed by its security rules and by the random identifiers of the documents.

The optional AI assistant is a separate service: what the user writes to it is processed by a language model at Cloudflare, under a random id unrelated to the user id ([`requestReply`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/assistant/AiAssistant.kt#L203-L207)). The app states this before first use.

## 19. Who can see what

| | Message content | Sender of a push signal | Social graph | IP address |
|---|---|---|---|---|
| Your contact | Yes, it is for them | Yes | Only what you share | Normally yes, peer to peer |
| Group member | Group messages | Yes | Members of the group | Of the members they connect to |
| Company push relay | No | No, sealed | No, except group ids in some collapse keys | Of the sending phone, as any web service |
| Google FCM | No | No, sealed | No, except group ids in some collapse keys | Of the receiving phone |
| Signalling room | No | Not applicable | No, slots differ each time | Of both phones |
| TURN | No, encrypted packets | Not applicable | No | Of both phones |
| Firestore | No | Not applicable | Group members, group delivery records, club members, open contact requests | Of the connecting phone |

"No" means that the component is not given the information. The roles are deliberately split, so that no single relay sees both people and purpose. The design minimises metadata. Defeating an observer who correlates timing and addresses across the whole network is outside its scope.

## 20. Design choices and their boundaries

Every secure system is a set of choices. These are ours, with what each one implies.

| Choice | What it gives | What it implies |
|---|---|---|
| Direct connections | No server in the middle of a conversation | The two phones normally learn each other's IP address |
| System push for waking phones | Reliable delivery with little battery use | Google and the relay see that a phone receives a signal, and its delivery envelope (section 6.2) |
| Shared lists on a database | Groups that work without an administrator online | Group membership and delivery records are readable metadata, without content (section 12) |
| Public clubs | People with a common interest can find each other | A club profile is public |
| Trust between people | No authority decides who is who | A contact is as well verified as the path that carried the fingerprint, and groups trust their members |
| Data on the phone | You own your conversations | Protecting the phone, with a screen lock, protects them |

The server side code is not public. The protections described here do not rest on it alone: sealed signals, sealed signalling, encryption between phones, frame encryption in group calls and key verification are all applied by the open client.

This paper is written by the makers of MindTheClub and is not an independent audit. Independent review is welcome: the code is there to be read.

## 21. Code map

| Area | Start here |
|---|---|
| Keys and envelopes | [`crypto/KeyManager.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/KeyManager.kt#L13-L258) |
| Contact handshake | [`contactAcquisition/acceptNewContact.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/contactAcquisition/acceptNewContact.kt#L80-L277) |
| Keys for people who are not contacts | [`crypto/MemberKeys.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/crypto/MemberKeys.kt#L12-L73) |
| Outgoing push signals | [`firebase/fcmSend.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/fcmSend.kt#L92-L210) |
| Incoming push signals | [`firebase/myFirebaseMessagingService.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/firebase/myFirebaseMessagingService.kt#L142-L365) |
| Signalling client | [`webrtc/CloudflareSignal.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/CloudflareSignal.kt#L81-L298) |
| WebRTC connection | [`webrtc/RTCClient.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/RTCClient.kt#L65-L100) |
| Choice of transport | [`transport/TransportRouter.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/transport/TransportRouter.kt#L14-L30) |
| Chunking | [`sending/send.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/send.kt#L245-L389) |
| Dispatch | [`sending/dispatch.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/dispatch.kt#L57-L194) |
| Group fanout and relay | [`sending/sendGroup.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/sending/sendGroup.kt#L280-L718) |
| Reception and assembly | [`receiving/receiveData.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/receiving/receiveData.kt#L30-L160) |
| Recovery workers | [`works/PendingRetryWorker.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/works/PendingRetryWorker.kt#L172-L396) |
| Group calls | [`webrtc/group/GroupCallManager.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/webrtc/group/GroupCallManager.kt#L29-L40) |
| Backup | [`backup/BackupManager.kt`](https://github.com/AndreaVagheggi/mindtheclub/blob/b50130ab8af2f98b2252d95adda1469111c55bb2/app/src/main/java/com/bolimot/mindtheclub/backup/BackupManager.kt#L35-L460) |

---

**Try it:** [www.mindtheclub.com](https://www.mindtheclub.com/)

MindTheClub is a trademark of MindTheClub Ltd. The GPLv3 licence covers the source code and not the name or the logo.
