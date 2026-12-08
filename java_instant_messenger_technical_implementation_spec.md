# Technical Implementation Specification: Java Instant Messenger

This document defines the exact package structure, binary wire protocol, concurrency model, and phased build plan for the Java-native Instant Messenger. Every class aligns directly with the 5-member module breakdown in `project.md`.

---

## 1. Repository & Package Layout

Keep the project pure standard-library Java (JDK 17+ or JDK 11+, zero external Maven/Gradle dependencies) so it compiles cleanly anywhere with `javac` and runs via `java -jar`.

```text
instant-messenger/
├── README.md
├── users.properties               # Pre-seeded user accounts (username=salt:sha256_hash)
├── downloads/                     # Default client output folder for received files
└── src/
    └── com/
        └── teamchat/
            ├── common/            # [Member 2] Shared protocol & packet framing
            │   ├── Protocol.java
            │   └── Packet.java
            ├── server/            # [Members 1, 3, 4] Multi-threaded relay server
            │   ├── ServerConfig.java
            │   ├── ChatServer.java
            │   ├── ClientHandler.java
            │   ├── AuthManager.java
            │   └── MessageRouter.java
            └── client/            # [Members 4, 5] Client engine & UI
                ├── ChatClient.java
                ├── FileTransferService.java
                └── ClientUI.java
```

---

## 2. Wire Protocol Specification (`Protocol.java` & `Packet.java`)

Because the messenger transmits both UTF-8 text and arbitrary binary file bytes over a single TCP stream, standard `BufferedReader.readLine()` is unsafe (newline bytes `0x0A` appear inside binary files). Instead, use a **length-prefixed binary frame** over `DataInputStream` and `DataOutputStream`.

### Frame Structure

Every message sent in either direction follows this exact byte layout:

| Offset | Field | Java Type | Size | Description |
| :--- | :--- | :--- | :--- | :--- |
| `0` | `opcode` | `byte` | 1 byte | Identifies packet type (see table below). |
| `1` | `payloadLength` | `int` | 4 bytes | Length $N$ in bytes of `payload` ($0 \le N \le 65536$). |
| `5` | `payload` | `byte[N]` | $N$ bytes | Structured UTF-8 fields + optional binary chunk. |

### Opcode Table

| Opcode | Name | Direction | Payload Format (`DataOutputStream` encoding) |
| :--- | :--- | :--- | :--- |
| `0x01` | `LOGIN_REQ` | Client $\rightarrow$ Server | `writeUTF(username)` + `writeUTF(password)` |
| `0x02` | `LOGIN_OK` | Server $\rightarrow$ Client | `writeUTF(welcomeMessage)` |
| `0x03` | `LOGIN_FAIL` | Server $\rightarrow$ Client | `writeUTF(reason)` |
| `0x04` | `STATUS_LIST` | Server $\rightarrow$ Client | `writeInt(count)` + repeated `[writeUTF(user), writeBoolean(isOnline)]` |
| `0x05` | `CHAT_MSG` | Bidirectional | `writeUTF(sender)` + `writeUTF(recipient)` + `writeUTF(text)` |
| `0x06` | `FILE_META` | Bidirectional | `writeUTF(transferId)` + `writeUTF(sender)` + `writeUTF(recipient)` + `writeUTF(fileName)` + `writeLong(fileSize)` |
| `0x07` | `FILE_CHUNK` | Bidirectional | `writeUTF(transferId)` + `writeUTF(recipient)` + `writeInt(chunkLen)` + `write(bytes, 0, chunkLen)` |
| `0x08` | `FILE_END` | Bidirectional | `writeUTF(transferId)` + `writeUTF(sender)` + `writeUTF(recipient)` + `writeUTF(sha256Hex)` |
| `0x09` | `ERROR_MSG` | Server $\rightarrow$ Client | `writeUTF(errorText)` |
| `0x0A` | `PING` | Client $\rightarrow$ Server | Empty payload (`payloadLength = 0`) |
| `0x0B` | `PONG` | Server $\rightarrow$ Client | Empty payload (`payloadLength = 0`) |
| `0x0C` | `LOGOUT` | Client $\rightarrow$ Server | Empty payload (`payloadLength = 0`) |

---

## 3. Detailed Class Blueprints

### Module 1: Server Core & Concurrency (`ChatServer.java`, `ClientHandler.java`, `ServerConfig.java`)
* **`ServerConfig.java`:** Reads port (`default: 8080`, override via CLI `--port 443` or env var `CHAT_PORT`) and `users.properties` path.
* **`ChatServer.java`:**
  * Binds `new ServerSocket(port)`.
  * Maintains `ConcurrentHashMap<String, ClientHandler> activeSessions` mapping authenticated usernames to their active handler.
  * Runs an `ExecutorService` (`Executors.newCachedThreadPool()`) to spawn a `ClientHandler` for every `welcomeSocket.accept()`.
  * Registers a `Runtime.getRuntime().addShutdownHook(...)` to close sockets cleanly on stop.
* **`ClientHandler.java` (implements `Runnable`):**
  * Wraps `socket.getInputStream()` in `DataInputStream` and `socket.getOutputStream()` in `DataOutputStream`.
  * **Thread-safe writes:** Exposes `public synchronized void sendPacket(Packet p)` so multiple threads (incoming chat from User B, status broadcasts, `PONG` replies) never interleave bytes on the same socket.
  * **Lifecycle:**
    1. Loops until `LOGIN_REQ` succeeds via `AuthManager`.
    2. Registers `(username, this)` in `activeSessions` and calls `broadcastRoster()`.
    3. Enters main `while (running)` loop reading frames via `Protocol.readPacket(in)` and dispatching to `MessageRouter`.
    4. `finally` block: Removes `username` from `activeSessions`, closes `socket`, and calls `broadcastRoster()` so all peers immediately see `OFFLINE`.

### Module 2: Wire Framing (`Protocol.java`, `Packet.java`)
* **`Packet.java`:** Immutable record/class holding `byte opcode` and `byte[] payload`. Provides helper builders (`Packet.chatMsg(...)`, `Packet.fileChunk(...)`, etc.) using `ByteArrayOutputStream` + `DataOutputStream`.
* **`Protocol.java`:**
  * `writePacket(DataOutputStream out, Packet packet)`: Writes `opcode`, writes `payload.length`, writes `payload`, and calls `out.flush()`.
  * `readPacket(DataInputStream in)`: Reads `opcode` (`readByte()`), reads `len` (`readInt()`), validates `0 <= len <= 65536` (guards against malformed/corrupt streams), allocates `byte[] buf = new byte[len]`, and calls `in.readFully(buf)` so partial TCP reads never corrupt a packet.

### Module 3: Authentication & Presence (`AuthManager.java`)
* **Credential Storage (`users.properties`):**
  * Stores pre-configured demo accounts (e.g., `alice`, `bob`, `charlie`, `dave`, `eve`) formatted as `username=hexSalt:hexSha256`.
  * Includes a `main` utility method in `AuthManager` to generate hashed entries from the command line.
* **Authentication Rules:**
  * Rejects unknown usernames or mismatched SHA-256 hashes with `LOGIN_FAIL`.
  * Rejects duplicate logins if `activeSessions.containsKey(username)` is already true (prevents session hijacking during live demos).
* **Presence Broadcasting:**
  * `buildStatusPacket(Set<String> allKnownUsers, Set<String> onlineUsers)` builds `STATUS_LIST` containing both online and offline registered users so the client UI renders a complete user list with live status indicators.

### Module 4: Messaging & File Transfer (`MessageRouter.java`, `FileTransferService.java`)
* **`MessageRouter.java` (Server-side):**
  * Receives `CHAT_MSG`, `FILE_META`, `FILE_CHUNK`, and `FILE_END` from sender's `ClientHandler`.
  * Looks up `ClientHandler target = activeSessions.get(recipient)`.
  * If `target == null`, replies to sender with `ERROR_MSG("User '" + recipient + "' is offline.")`.
  * Otherwise forwards the packet directly to `target.sendPacket(packet)`.
* **`FileTransferService.java` (Client-side):**
  * **Sending (`sendFile(File file, String recipient)`):**
    1. Generates a unique `transferId = UUID.randomUUID().toString()`.
    2. Computes SHA-256 digest while streaming and sends `FILE_META`.
    3. Reads file in **`8192`-byte (`8 KB`) chunks** via `BufferedInputStream`, sending each as a `FILE_CHUNK` packet (keeps memory usage under a few kilobytes regardless of file size).
    4. Sends `FILE_END` with the final SHA-256 hex string.
  * **Receiving:**
    * Tracks active incoming transfers in `Map<String, IncomingFileState>` keyed by `transferId`.
    * Writes incoming chunks directly to `downloads/<safeFileName>` via `BufferedOutputStream`, updates cumulative `MessageDigest`, and verifies the SHA-256 hash upon `FILE_END`.

### Module 5: Client Application & UI (`ChatClient.java`, `ClientUI.java`)
* **`ChatClient.java`:**
  * Connects outbound via `Socket socket = new Socket()` with `socket.connect(new InetSocketAddress(host, port), 5000)`.
  * Spawns two daemon threads once authenticated:
    1. **`ServerListenerThread`:** Continuously calls `Protocol.readPacket(in)` and pushes decoded events (`onMessage`, `onRosterUpdate`, `onFileProgress`, `onDisconnect`) to `ClientUI`.
    2. **`HeartbeatThread`:** Sends `PING` every `20 seconds` so campus NAT/firewalls never drop an idle TCP connection.
* **`ClientUI.java` (Swing GUI or Clean CLI):**
  * **Recommended for Live Demo:** Lightweight Java Swing window (`JFrame`) with:
    * Login dialog (Server IP/Host, Port, Username, Password).
    * Left sidebar: Registered users list with green `[ONLINE]` / gray `[OFFLINE]` badges.
    * Center panel: Timestamped chat log + file transfer notifications.
    * Bottom bar: Recipient selector, message text box + `Send` button, and `Send File...` (`JFileChooser`) button.
  * Uses `SwingUtilities.invokeLater(...)` for all UI updates triggered from `ServerListenerThread`.

---

## 4. Phased Build & Testing Plan

Build and verify in 5 incremental stages so you always have a working demoable artifact:

| Phase | Milestone | Files Built | Verification Test |
| :--- | :--- | :--- | :--- |
| **Phase 1** | **Framed Echo & Multi-Client Server** | `Packet.java`, `Protocol.java`, `ServerConfig.java`, `ChatServer.java`, `ClientHandler.java` | Connect 2 terminal clients simultaneously; verify `PING`/`PONG` and clean disconnect handling without server exceptions. |
| **Phase 2** | **Login & Live Presence** | `AuthManager.java`, `users.properties` | Test valid login (`LOGIN_OK`), invalid password (`LOGIN_FAIL`), duplicate login rejection, and live `ONLINE`/`OFFLINE` updates across two windows. |
| **Phase 3** | **Client-to-Client Text Chat** | `MessageRouter.java`, `ChatClient.java` (text flow) | Send messages between `alice` and `bob`; verify offline recipient returns `ERROR_MSG` cleanly. |
| **Phase 4** | **Chunked File Transfer + SHA-256** | `FileTransferService.java` | Transfer a `.txt`, `.png`, and multi-megabyte `.pdf`/`.zip` between clients; verify identical SHA-256 checksums on both ends. |
| **Phase 5** | **Swing UI & Cloud / School Wi-Fi Test** | `ClientUI.java`, `systemd` service on AWS EC2/Lightsail | Deploy server `.jar` to cloud VM on port `8080`/`443`; test 2 laptops on school Wi-Fi logging in, chatting, and transferring a file. |

---

## 5. Build & Run Commands (Zero-Dependency CLI)

```bash
# 1. Compile all Java sources
mkdir -p out
javac -d out $(find src -name "*.java")

# 2. Run the Server (on AWS VM or localhost)
java -cp out com.teamchat.server.ChatServer --port 8080

# 3. Run Client #1 and Client #2 (on demo laptops)
java -cp out com.teamchat.client.ClientUI
```