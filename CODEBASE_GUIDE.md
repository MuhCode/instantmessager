# TeamChat Codebase Guide

A complete reference of the repository file structure, every class and method, and the current protocol and UI elements in the project.

## 1. File Structure

```text
InstantMessager/
├── .gitignore                                             # Excludes out/, *.class, IDE files, and downloaded files
├── LICENSE                                                # MIT License (Copyright 2026 MuhCode)
├── README.md                                              # Clone, compile, run, and cloud VM setup instructions
├── CODEBASE_GUIDE.md                                      # This file
├── users.properties                                       # Pre-seeded accounts (alice, bob, charlie, dave, eve; pass: 123)
├── downloads/
│   └── .gitkeep                                           # Default folder where received files are saved
├── out/                                                   # Compiled .class output (gitignored, created by javac)
├── team_project_2_java_instant_messenger_plan.md          # Team assignment, rubric, and presentation plan
├── java_instant_messenger_technical_implementation_spec.md# Technical wire spec and class blueprints
└── src/
    └── com/
        └── teamchat/
            ├── common/
            │   ├── Protocol.java                          # Opcodes, limits, and binary stream read/write
            │   └── Packet.java                            # Immutable packet record + payload encoders/decoders
            ├── server/
            │   ├── ServerConfig.java                      # Port and users.properties config parsing
            │   ├── AuthManager.java                       # Salted SHA-256 login verification and roster builder
            │   ├── MessageRouter.java                     # 1-to-1 chat and file packet relay
            │   ├── ClientHandler.java                     # Per-client thread (auth, keepalive, dispatch, cleanup)
            │   └── ChatServer.java                        # ServerSocket accept loop, session map, shutdown hook
            └── client/
                ├── FileTransferService.java               # 8 KB chunked file sending/receiving + SHA-256 checks
                ├── ChatClient.java                        # Client socket, listener thread, 20s heartbeat, async send
                └── ClientUI.java                          # Swing desktop GUI (default) and --cli terminal mode
```

---

## 2. Current Elements

### Wire Protocol Opcodes (`Protocol.java`)
Every TCP message uses a 5-byte header (`[1-byte opcode][4-byte payloadLength]`) followed by `payloadLength` bytes:

| Opcode | Name | Direction | Payload |
| :--- | :--- | :--- | :--- |
| `0x01` | `OP_LOGIN_REQ` | Client -> Server | `username`, `password` |
| `0x02` | `OP_LOGIN_OK` | Server -> Client | `welcomeMessage` |
| `0x03` | `OP_LOGIN_FAIL` | Server -> Client | `reason` |
| `0x04` | `OP_STATUS_LIST` | Server -> Client | `count`, then repeated `(username, online)` |
| `0x05` | `OP_CHAT_MSG` | Bidirectional | `sender`, `recipient`, `text` |
| `0x06` | `OP_FILE_META` | Bidirectional | `transferId`, `sender`, `recipient`, `fileName`, `fileSize` |
| `0x07` | `OP_FILE_CHUNK` | Bidirectional | `transferId`, `recipient`, `chunkLen`, raw bytes |
| `0x08` | `OP_FILE_END` | Bidirectional | `transferId`, `sender`, `recipient`, `sha256Hex` |
| `0x09` | `OP_ERROR_MSG` | Server -> Client | `errorText` |
| `0x0A` | `OP_PING` | Client -> Server | Empty |
| `0x0B` | `OP_PONG` | Server -> Client | Empty |
| `0x0C` | `OP_LOGOUT` | Client -> Server | Empty |

### Active Limits & Defaults
- Max packet payload: `65,536` bytes (`64 KB`)
- Max chat message text: `16,384` bytes (`16 KB`)
- File chunk size: `8,192` bytes (`8 KB`)
- Client heartbeat interval: `20,000 ms` (20 seconds)
- Client connect timeout: `5,000 ms` (5 seconds)
- Server pre-auth timeout: `60,000 ms` (60 seconds), max `5` failed login attempts
- Default server host/port: `127.0.0.1:8080`
- Pre-seeded accounts in `users.properties`: `alice`, `bob`, `charlie`, `dave`, `eve` (password `123`)

### Swing UI Elements (`ClientUI.SwingWindow` & `ClientUI.LoginDialog`)
- Theme (`ClientUI.Theme`): Dark slate palette (`BG_DARKEST`, `BG_DARK`, `BG_MAIN`, `BG_SELECT`) with blurple, green, amber, and red accents using the cross-platform look-and-feel.
- Login window (`LoginDialog`): Dark-mode modal `JDialog` with Server Host, Port, Username, Password fields, inline error label, and Enter-key submission.
- Top header bar: Shows `TeamChat` title, connected `host:port`, live online user count (`X / Y online`), and logged-in user badge (`● username`).
- Left sidebar (`JList<Packet.UserStatus>`): Registered users under `DIRECT MESSAGES` with green `●` (online) or gray `○` (offline) indicators and `(you)` marker; clicking a user selects them as the recipient.
- Center panel: Rich styled `JTextPane` chat log (muted timestamps, blurple outgoing tags, green incoming sender tags, amber `[FILE]` notices, red errors), status bar with a live `JProgressBar`, and bottom input bar (recipient `JComboBox`, message `JTextField`, `Send` and `Send File` buttons).

### CLI Commands (`ClientUI.CliRunner`, via `--cli`)
- `/msg <user> <text>` — sends a 1-to-1 message.
- `/send <user> <file>` — sends a file asynchronously.
- `/users` — prints the latest online/offline roster.
- `/quit` — logs out and exits.

---

## 3. Package: `com.teamchat.common`

### `Protocol.java`
Defines the 12 opcode constants, size/timing constants, and low-level framing:
- `writePacket(DataOutputStream out, Packet packet)` — checks `payload.length <= MAX_PAYLOAD_BYTES`, writes opcode, length, and payload bytes, then flushes.
- `readPacket(DataInputStream in)` — reads opcode and length, validates `0 <= length <= MAX_PAYLOAD_BYTES`, reads the full payload with `readFully()`, and returns a `Packet`.

### `Packet.java`
Java `record Packet(byte opcode, byte[] payload)` with defensive byte-array copying in the compact constructor and `payload()`.
- Inner payload records: `LoginRequest`, `UserStatus`, `ChatMessage`, `FileMeta`, `FileChunk`, `FileEnd`.
- `payload()` — returns a defensive clone of the payload bytes.
- `reader()` — wraps the payload bytes in a `DataInputStream` for decoding.
- Builders: `loginReq(...)`, `loginOk(...)`, `loginFail(...)`, `errorMsg(...)`, `statusList(...)`, `chatMsg(...)` (enforces the 16 KB cap), `fileMeta(...)`, `fileChunk(...)`, `fileEnd(...)`, `ping()`, `pong()`, `logout()`.
- Decoders: `decodeSingleUtf()`, `decodeLoginReq()`, `decodeStatusList()`, `decodeChatMsg()`, `decodeFileMeta()`, `decodeFileChunk()`, `decodeFileEnd()`.
- Private helpers: `singleUtf(...)`, `encode(...)`, `requireNonNull(...)`, and `PayloadWriter` functional interface.

---

## 4. Package: `com.teamchat.server`

### `ServerConfig.java`
Java `record ServerConfig(int port, Path usersFile)` with defaults `8080` and `users.properties`.
- Compact constructor — validates port `0..65535` (0 allowed for ephemeral test ports) and non-null `usersFile`.
- `fromArgs(String[] args)` — reads `--port` and `--users` CLI flags, falling back to `CHAT_PORT` / `CHAT_USERS_FILE` env vars and then defaults.
- `parseEnvPort()` / `parsePort(String raw)` — parses and validates port `1..65535`.

### `AuthManager.java`
Loads salted SHA-256 credentials from `users.properties` into an unmodifiable map of `Credential(byte[] salt, byte[] expectedHash)`.
- `loadFromFile(Path usersFile)` — reads `users.properties` as UTF-8, strips any leading UTF-8 BOM (`\uFEFF`), and parses every `username=hexSalt:hexSha256` line.
- `authenticate(String username, String password)` — hashes `salt + password` with SHA-256 and compares using constant-time `MessageDigest.isEqual()`.
- `buildStatusPacket(Set<String> onlineUsers)` — builds a sorted `OP_STATUS_LIST` packet for all registered users.
- `createEntry(String password)` — generates a random 16-byte salt and returns `hexSalt:hexSha256`.
- `main(String[] args)` — standalone CLI utility (`java -cp out com.teamchat.server.AuthManager <user> <pass>`) that prints a ready-to-paste `users.properties` line.
- Private helpers: `parseCredential(...)`, `sha256(...)`.

### `MessageRouter.java`
Routes authenticated chat and file packets using the shared `activeSessions` map and an `activeTransfers` map (`transferId -> TransferOwner(sender, recipient)`).
- `route(ClientHandler senderHandler, Packet packet)` — dispatches `OP_CHAT_MSG`, `OP_FILE_META`, `OP_FILE_CHUNK`, and `OP_FILE_END`, or replies with `OP_ERROR_MSG` for unknown opcodes.
- `cleanupTransfersFor(String username)` — removes any in-flight `activeTransfers` entries involving a disconnected user.
- `routeChat(...)` — looks up the recipient, overwrites `sender` with `senderHandler.getUsername()`, and forwards the packet.
- `routeFileMeta(...)` — validates metadata, registers `transferId` ownership, stamps `sender`, and forwards to the recipient.
- `routeFileChunk(...)` — verifies `transferId` ownership and forwards the chunk to the recipient.
- `routeFileEnd(...)` — verifies and removes `transferId` ownership, stamps `sender`, and forwards to the recipient.
- Private helpers: `lookupTarget(...)` (returns recipient or sends offline `OP_ERROR_MSG`), `isValidOwner(...)`.

### `ClientHandler.java`
Implements `Runnable`; one instance runs per connected TCP socket.
- `getUsername()` — returns the authenticated username (or `null` before login).
- `sendPacket(Packet packet)` — `synchronized` wrapper around `Protocol.writePacket()` so concurrent writes never interleave bytes.
- `close()` — sets `running = false` and closes the socket.
- `run()` — runs `authenticateLoop()`, clears the pre-auth socket timeout, broadcasts the roster, runs `messageLoop()`, and cleans up the session and socket in `finally`.
- `authenticateLoop()` — enforces the 60s timeout and 5-attempt limit, replies to `OP_PING`, rejects non-login commands before auth, and calls `tryLogin(...)`.
- `tryLogin(Packet.LoginRequest req)` — checks credentials via `AuthManager`, registers the session atomically via `ChatServer.registerSession()`, and sends `OP_LOGIN_OK` or `OP_LOGIN_FAIL`.
- `messageLoop()` — reads packets until disconnect/logout, handles `OP_PING` -> `OP_PONG` and `OP_LOGOUT`, and forwards everything else to `MessageRouter.route()`.
- Private helpers: `displayName()`, `closeSocketQuietly()`.

### `ChatServer.java`
Owns the `ServerSocket`, `activeSessions` (`ConcurrentHashMap`), `MessageRouter`, and cached thread pool.
- `startAsync()` — binds the port, starts `acceptLoop()` on a dedicated thread, and returns the bound port (used by tests).
- `startBlocking()` — binds the port and runs `acceptLoop()` on the current thread (used by `main`).
- `registerSession(String username, ClientHandler handler)` — inserts into `activeSessions` with `putIfAbsent()` to block duplicate logins.
- `unregisterSession(String username, ClientHandler handler)` — removes the session, cleans up transfers, and calls `broadcastRoster()`.
- `broadcastRoster()` — builds one `OP_STATUS_LIST` packet and sends it to every active `ClientHandler`.
- `stop()` — closes the `ServerSocket`, closes all active client handlers, clears the map, and shuts down the thread pool.
- `log(String message)` — prints a timestamped `[SERVER]` line to stdout.
- `acceptLoop()` — accepts incoming sockets, sets `TCP_NODELAY`, and submits a `ClientHandler` to the thread pool.
- `main(String[] args)` — loads `ServerConfig` and `AuthManager`, registers a JVM shutdown hook for `stop()`, and calls `startBlocking()`.

---

## 5. Package: `com.teamchat.client`

### `FileTransferService.java`
Handles 8 KB chunked streaming, running SHA-256 digests, filename sanitization, `.part` temp files, and collision renaming.
- Interfaces: `PacketSender` (`send(Packet)`), `TransferCallback` (`onFileProgress`, `onFileReceived`, `onFileSent`, `onError`).
- Inner class: `IncomingTransfer` — holds output stream, `.part` path, sanitized filename, expected size, bytes received, and running SHA-256 `MessageDigest`.
- `sendFile(...)` — checks the file is readable, sends `OP_FILE_META`, streams 8 KB `OP_FILE_CHUNK` packets while updating SHA-256, and sends `OP_FILE_END` with the final hex hash.
- `handleFileMeta(...)` — creates `downloads/`, sanitizes the filename, opens a hidden `.<transferId>.part` file, and tracks it in `incoming`.
- `handleFileChunk(...)` — writes chunk bytes to the `.part` stream, updates the digest, and reports progress.
- `handleFileEnd(...)` — closes the `.part` stream, compares SHA-256 digests with `MessageDigest.isEqual()`, deletes `.part` on mismatch, or moves it to a unique final path via `commitPartFile()`.
- `closeAll()` — closes and deletes any incomplete `.part` files on disconnect.
- `sanitizeFileName(String rawName)` — strips directory paths (`/` and `\`) and replaces illegal characters with `_`.
- Private helpers: `commitPartFile(...)`, `resolveUniquePath(...)` (appends `(1)`, `(2)`, etc. on collision), `hashesEqual(...)`, `closeAndDelete(...)`, `newSha256()`.

### `ChatClient.java`
Manages the client TCP connection, background threads, and callbacks.
- Inner record/interface: `LoginResult(boolean success, String message)` and `ClientListener extends FileTransferService.TransferCallback` (adds `onMessage`, `onRosterUpdate`, `onDisconnect`).
- `connect(String host, int port)` — connects with a 5-second timeout and sets `TCP_NODELAY`.
- `login(String user, String password)` — sends `OP_LOGIN_REQ`, reads `OP_LOGIN_OK` or `OP_LOGIN_FAIL`, and starts background threads on success.
- `getUsername()` / `isConnected()` — state getters.
- `sendChat(String recipient, String text)` — sends `OP_CHAT_MSG`.
- `sendFileAsync(Path file, String recipient)` — runs `FileTransferService.sendFile()` on a single-thread daemon worker so the UI never freezes.
- `sendPacket(Packet packet)` — `synchronized` wrapper around `Protocol.writePacket()`.
- `disconnect()` — sends `OP_LOGOUT` (best effort) and calls `closeResources(null)`.
- `startBackgroundThreads()` — starts `ServerListener-Thread` (`listenLoop`) and schedules `Heartbeat-Thread` (`sendHeartbeat`) every 20 seconds.
- `sendHeartbeat()` — sends `OP_PING` or closes resources on I/O failure.
- `listenLoop()` — continuously reads packets and passes them to `dispatchIncoming()`.
- `dispatchIncoming(Packet packet)` — routes `OP_STATUS_LIST`, `OP_CHAT_MSG`, `OP_FILE_*`, `OP_ERROR_MSG`, and `OP_PONG`.
- `closeResources(String disconnectReason)` — shuts down worker/heartbeat pools, cleans up `.part` files, closes the socket, and triggers `onDisconnect()` once.
- `daemonThread(Runnable task, String name)` — helper to create named daemon threads.

### `ClientUI.java`
Entry point that launches either the dark-mode Swing GUI or the CLI runner.
- `main(String[] args)` — runs `CliRunner` if `--cli` is passed, otherwise applies the cross-platform LAF and launches `SwingWindow` on the Swing Event Dispatch Thread.
- `applyCrossPlatformLaf()` — sets `UIManager` to the cross-platform look-and-feel so custom dark colors render consistently on Windows and macOS.
- `timestamp()` — formats the current local time as `[HH:mm:ss] `.
- **`Theme` (inner class):** Holds dark-slate color constants, fonts, `inputBorder()`, `styleField(...)`, and `createButton(...)`.
- **`LoginDialog` (inner class, extends `JDialog`):**
  - `buildUi()`, `addLabeledField(...)`, `attemptLogin()` — renders the dark-mode sign-in window, validates connection/login, displays inline errors, and returns the authenticated `ChatClient`.
- **`SwingWindow` (inner class, implements `ChatClient.ClientListener`):**
  - `start()`, `initStyles()`, `addStyle(...)` — opens `LoginDialog`, configures `StyledDocument` text styles (`TIME`, `TEXT`, `OUT`, `IN`, `FILE`, `ERR`, `SYS`), and shows the main window.
  - `buildFrame()`, `buildHeaderBar()`, `buildSidebar()`, `selectClickedRecipient()`, `buildCenterPanel()`, `buildStatusBar()`, `buildInputBar()` — builds the header, roster sidebar, styled chat pane, `JProgressBar` status bar, and input controls.
  - `onSendMessage()`, `onSendFile()`, `appendTagLine(...)`, `appendStyled(...)` — handles sending text/files and appending colored lines to `JTextPane`.
  - `onMessage(...)`, `onRosterUpdate(...)`, `onFileProgress(...)`, `onFileReceived(...)`, `onFileSent(...)`, `onError(...)`, `onDisconnect(...)` — marshals all network callbacks onto the Swing EDT via `SwingUtilities.invokeLater()`.
  - `RosterRenderer` — custom `DefaultListCellRenderer` showing green `●` / gray `○` status dots and `(you)` on the local user.
- **`CliRunner` (inner class, implements `ChatClient.ClientListener`):**
  - `run()` — reads `--host`, `--port`, `--downloads`, `--user`, `--pass` (or prompts interactively), connects, logs in, and runs `readCommands()`.
  - `readCommands(...)`, `dispatchCommand(...)` — parses `/msg`, `/send`, `/users`, and `/quit`.
  - `getArg(...)`, `promptArg(...)` — CLI flag and stdin prompt helpers.
  - Listener callbacks (`onMessage`, `onRosterUpdate`, `onFileProgress`, `onFileReceived`, `onFileSent`, `onError`, `onDisconnect`) — print incoming events directly to stdout/stderr.
