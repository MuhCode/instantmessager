# TeamChat Codebase Guide

Quick rundown of the repo layout, wire protocol, and what each class does.

## 1. Repo Layout

```text
InstantMessager/
├── .gitignore
├── LICENSE
├── README.md
├── CODEBASE_GUIDE.md
├── run.bat                           # Win helper script (checks JDK, compiles, launches)
├── users.properties                  # test accounts (alice..eve, pass: 123)
├── downloads/
│   └── .gitkeep                      # where received files get saved
├── out/                              # compiled .class files (gitignored)
└── src/
    └── com/
        └── teamchat/
            ├── common/
            │   ├── Protocol.java     # opcodes, size limits, TCP read/write
            │   └── Packet.java       # packet record + encode/decode helpers
            ├── server/
            │   ├── ServerConfig.java # port and users.properties cfg
            │   ├── AuthManager.java  # salted SHA-256 auth + user roster
            │   ├── MessageRouter.java# 1-on-1 DM and file relay
            │   ├── ClientHandler.java# per-client thread (auth, ping, dispatch)
            │   └── ChatServer.java   # ServerSocket accept loop + session map
            └── client/
                ├── FileTransferService.java # 8 KB chunked file send/recv + SHA-256
                ├── ChatClient.java          # client socket, listener, 20s ping, async send
                └── ClientUI.java            # dark-mode Swing GUI and --cli mode
```

## 2. Protocol & Defaults

### Packet Opcodes (`Protocol.java`)
Every TCP frame has a 5-byte header (`[1-byte opcode][4-byte payloadLength]`) followed by the payload bytes:

| Opcode | Name | Direction | Payload |
| :--- | :--- | :--- | :--- |
| `0x01` | `OP_LOGIN_REQ` | Client -> Server | `username`, `password` |
| `0x02` | `OP_LOGIN_OK` | Server -> Client | `welcomeMessage` |
| `0x03` | `OP_LOGIN_FAIL` | Server -> Client | `reason` |
| `0x04` | `OP_STATUS_LIST` | Server -> Client | `count`, then `(username, online)` pairs |
| `0x05` | `OP_CHAT_MSG` | Both | `sender`, `recipient`, `text` |
| `0x06` | `OP_FILE_META` | Both | `transferId`, `sender`, `recipient`, `fileName`, `fileSize` |
| `0x07` | `OP_FILE_CHUNK` | Both | `transferId`, `recipient`, `chunkLen`, raw bytes |
| `0x08` | `OP_FILE_END` | Both | `transferId`, `sender`, `recipient`, `sha256Hex` |
| `0x09` | `OP_ERROR_MSG` | Server -> Client | `errorText` |
| `0x0A` | `OP_PING` | Client -> Server | Empty |
| `0x0B` | `OP_PONG` | Server -> Client | Empty |
| `0x0C` | `OP_LOGOUT` | Client -> Server | Empty |

### Limits & Defaults
- Max packet payload: `65,536` bytes (64 KB)
- Max chat msg size: `16,384` bytes (16 KB)
- File chunk size: `8,192` bytes (8 KB)
- Client heartbeat: `20,000 ms` (20s)
- Client connect timeout: `5,000 ms` (5s)
- Server pre-auth timeout: `60,000 ms` (60s), max `5` failed login tries
- Default host/port: `127.0.0.1:8080`
- Test accounts in `users.properties`: `alice`, `bob`, `charlie`, `dave`, `eve` (password `123`)

### Swing GUI (`ClientUI.SwingWindow` & `ClientUI.LoginDialog`)
- Theme (`ClientUI.Theme`): Dark palette (`BG_DARKEST`, `BG_DARK`, `BG_MAIN`, `BG_SELECT`) with blue/green/amber/red accents on cross-platform LAF.
- Login dialog (`LoginDialog`): Modal sign-in window with host, port, username, password inputs, inline error text, and Enter to submit.
- Header bar: Shows app title, connected `host:port`, online count (`X / Y online`), and your username badge.
- Sidebar (`JList<Packet.UserStatus>`): User list under `DIRECT MESSAGES` with green/gray dots and `(you)` tag. Clicking someone sets them as the active recipient.
- Main chat area: Styled `JTextPane` log (timestamps, colored sender tags, `[FILE]` updates, errors), status bar with `JProgressBar`, and bottom bar with recipient dropdown, text input, `Send`, and `Send File` buttons.

### CLI Mode (`ClientUI.CliRunner`, pass `--cli`)
- `/msg <user> <text>`: send a DM
- `/send <user> <file>`: send a file in the background
- `/users`: print online/offline users
- `/quit`: disconnect and exit

## 3. Package: `com.teamchat.common`

### `Protocol.java`
Holds the 12 opcodes, size/timeout constants, and raw socket framing:
- `writePacket(DataOutputStream out, Packet packet)`: checks payload size limit, writes opcode + length + bytes, flushes.
- `readPacket(DataInputStream in)`: reads opcode and length, checks bounds, uses `readFully()` to grab the full payload.

### `Packet.java`
Immutable `record Packet(byte opcode, byte[] payload)` that clones the byte array on construction and access.
- Payload records: `LoginRequest`, `UserStatus`, `ChatMessage`, `FileMeta`, `FileChunk`, `FileEnd`.
- `reader()`: wraps payload bytes in a `DataInputStream`.
- Builders: `loginReq`, `loginOk`, `loginFail`, `errorMsg`, `statusList`, `chatMsg` (checks 16 KB cap), `fileMeta`, `fileChunk`, `fileEnd`, `ping`, `pong`, `logout`.
- Decoders: `decodeSingleUtf`, `decodeLoginReq`, `decodeStatusList`, `decodeChatMsg`, `decodeFileMeta`, `decodeFileChunk`, `decodeFileEnd`.

## 4. Package: `com.teamchat.server`

### `ServerConfig.java`
Record `ServerConfig(int port, Path usersFile)` defaulting to `8080` and `users.properties`.
- Compact constructor checks port `0..65535` (0 works for OS-assigned test ports) and non-null `usersFile`.
- `fromArgs(String[] args)`: parses `--port` and `--users`, falling back to `CHAT_PORT` / `CHAT_USERS_FILE` env vars, then defaults.

### `AuthManager.java`
Reads salted SHA-256 credentials from `users.properties` into an unmodifiable map.
- `loadFromFile(Path usersFile)`: reads UTF-8, strips UTF-8 BOM if present, parses `username=hexSalt:hexSha256`.
- `authenticate(String username, String password)`: hashes `salt + password` with SHA-256 and checks with `MessageDigest.isEqual()`.
- `buildStatusPacket(Set<String> onlineUsers)`: creates a sorted `OP_STATUS_LIST` packet.
- `createEntry(String password)` / `main(String[] args)`: generates a new random 16-byte salt + hash entry from the CLI.

### `MessageRouter.java`
Relays chat and file packets using `activeSessions` and tracks in-flight transfers in `activeTransfers`.
- `route(ClientHandler senderHandler, Packet packet)`: dispatches chat and file opcodes, or returns `OP_ERROR_MSG` for anything unknown.
- `cleanupTransfersFor(String username)`: drops active transfer records when a user disconnects.
- `routeChat`, `routeFileMeta`, `routeFileChunk`, `routeFileEnd`: verifies target is online, stamps the real sender username so clients can't spoof, checks `transferId` ownership, and forwards packets.

### `ClientHandler.java`
`Runnable` spawned per client socket.
- `sendPacket(Packet packet)`: `synchronized` write wrapper so concurrent sends don't mix bytes.
- `run()`: runs `authenticateLoop()`, clears pre-auth timeout, broadcasts roster, runs `messageLoop()`, and cleans up in `finally`.
- `authenticateLoop()` / `tryLogin(...)`: enforces 60s timeout and 5 tries, checks creds via `AuthManager`, registers session atomically via `ChatServer.registerSession()`.
- `messageLoop()`: handles `OP_PING` -> `OP_PONG`, `OP_LOGOUT`, and forwards the rest to `MessageRouter.route()`.

### `ChatServer.java`
Manages the `ServerSocket`, `activeSessions` (`ConcurrentHashMap`), `MessageRouter`, and cached thread pool.
- `startAsync()` / `startBlocking()`: binds port and runs `acceptLoop()`.
- `registerSession(...)` / `unregisterSession(...)`: tracks online users with `putIfAbsent()` to block duplicate logins, cleans up transfers, and broadcasts roster updates.
- `broadcastRoster()`: sends `OP_STATUS_LIST` to every online client.
- `stop()`: closes server socket, disconnects clients, shuts down thread pool.
- `main(String[] args)`: loads config and creds, hooks JVM shutdown to `stop()`, starts listening.

## 5. Package: `com.teamchat.client`

### `FileTransferService.java`
Streams files in 8 KB chunks with SHA-256 checks, filename cleanup, `.part` temp files, and duplicate renaming.
- `sendFile(...)`: checks readability, sends `OP_FILE_META`, streams 8 KB `OP_FILE_CHUNK` packets while hashing, sends `OP_FILE_END` with the final hex digest.
- `handleFileMeta(...)` / `handleFileChunk(...)` / `handleFileEnd(...)`: writes incoming bytes to `.<transferId>.part`, checks SHA-256 on finish, deletes `.part` on mismatch, or moves it to a unique filename in `downloads/`.
- `sanitizeFileName(String rawName)`: strips path separators and illegal filename chars.
- `closeAll()`: cleans up unfinished `.part` files on disconnect.

### `ChatClient.java`
Handles the client TCP socket, background listener/heartbeat threads, and UI callbacks.
- `connect(String host, int port)`: connects with 5s timeout and `TCP_NODELAY`.
- `login(String user, String password)`: sends `OP_LOGIN_REQ`, waits for OK/FAIL, starts listener and 20s heartbeat threads.
- `sendChat(...)` / `sendFileAsync(...)`: sends text DMs or queues file uploads on a background worker thread.
- `sendPacket(...)`: `synchronized` write wrapper.
- `disconnect()` / `closeResources(...)`: sends `OP_LOGOUT`, shuts down pools, cleans up `.part` files, closes socket, notifies listener.

### `ClientUI.java`
Main client entry point for both Swing GUI and `--cli` terminal mode.
- `main(String[] args)`: starts `CliRunner` if `--cli` is set, otherwise sets cross-platform LAF and opens `SwingWindow` on the EDT.
- `Theme`: colors, fonts, field/button styling helpers.
- `LoginDialog`: sign-in modal that connects and returns an authenticated `ChatClient`.
- `SwingWindow`: main chat UI, sidebar roster with `RosterRenderer`, styled `JTextPane`, file progress bar, and EDT-safe callbacks.
- `CliRunner`: reads `--host`, `--port`, `--downloads`, `--user`, `--pass` (or prompts), then loops on stdin commands.
