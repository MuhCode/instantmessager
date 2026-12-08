# TeamChat Codebase Guide

This guide explains how the Java Instant Messenger is structured, how packets move from one client to another, and which files belong to each team member. Everything uses standard-library Java (JDK 17+) with no external dependencies.

## Package Layout

The source tree under `src/com/teamchat/` splits into three packages:

- `common/` holds the binary wire format (`Protocol.java` and `Packet.java`). Both the server and client import these two classes so framing rules stay in one place.
- `server/` runs the central TCP relay (`ServerConfig.java`, `ChatServer.java`, `ClientHandler.java`, `AuthManager.java`, `MessageRouter.java`).
- `client/` runs the user-facing app (`ChatClient.java`, `FileTransferService.java`, `ClientUI.java`).

Outside `src/`, `users.properties` stores the pre-seeded demo accounts (`alice`, `bob`, `charlie`, `dave`, `eve`, all with password `123`), and `downloads/` is where received files land.

## How a Session Works

1. `ChatServer` opens a `ServerSocket` on port `8080` (or whatever `--port` / `CHAT_PORT` specifies) and waits in `acceptLoop()`.
2. When a client connects, `ChatServer` hands the socket to a new `ClientHandler` on a cached thread pool.
3. Before accepting any chat or file commands, `ClientHandler` waits up to 60 seconds for a `LOGIN_REQ` packet (max 5 failed attempts). `AuthManager` verifies the salted SHA-256 hash against `users.properties`.
4. If the credentials match and the username is not already in `activeSessions`, `ChatServer.registerSession()` inserts it atomically with `putIfAbsent()`. The server replies with `LOGIN_OK` and calls `broadcastRoster()` so every connected client gets an updated `STATUS_LIST`.
5. Once logged in, `ChatClient` starts two daemon threads: a reader loop calling `Protocol.readPacket()` and a heartbeat timer sending `PING` every 20 seconds so campus Wi-Fi NAT tables do not drop idle sockets.
6. When the client logs out or the socket drops, `ClientHandler`'s `finally` block removes the user from `activeSessions`, cleans up any unfinished file transfers, closes the socket, and broadcasts the updated roster so everyone sees that user go offline.

## Wire Protocol and Framing

TCP is a raw byte stream with no built-in message boundaries. Using `BufferedReader.readLine()` breaks as soon as you send binary files, because raw image or PDF bytes contain `0x0A` newline characters.

Every message in `Protocol.java` uses a fixed 5-byte header followed by a payload:

```text
[ 1 byte: opcode ] [ 4 bytes: payloadLength ] [ N bytes: payload ]
```

`Protocol.readPacket()` reads the opcode and length, checks that `0 <= length <= 65536`, and calls `DataInputStream.readFully(buffer)` so a partial TCP read never produces a half-built packet. `Packet.java` is a Java `record` that defensively clones its byte array on construction and access, with helper methods to encode and decode each opcode (`0x01` through `0x0C`).

## Text Messaging and File Transfers

All traffic flows through `MessageRouter.java` on the server so two laptops on restricted Wi-Fi never need port forwarding or direct peer-to-peer connections.

For text messages (`CHAT_MSG`), `MessageRouter` looks up the recipient in `activeSessions`. If the recipient is offline, the server replies to the sender with `ERROR_MSG`. If the recipient is online, the server rebuilds the packet using the sender's authenticated session username instead of trusting whatever `sender` string arrived from the client. Chat text is capped at 16 KB so a packet stays safely under the 64 KB frame limit and `DataOutputStream.writeUTF()`'s 65,535-byte ceiling.

For file transfers (`FileTransferService.java`), the sender streams the file on a background worker thread so the Swing UI stays responsive:

1. The client generates a UUID `transferId` and sends `FILE_META` with the filename and total size. `MessageRouter` records `(sender, recipient)` as the owner of that `transferId`.
2. The sender reads the file in 8 KB chunks (`Protocol.FILE_CHUNK_SIZE`), feeding each chunk into a running SHA-256 `MessageDigest` and sending a `FILE_CHUNK` packet.
3. On the receiving end, `FileTransferService` sanitizes the filename (stripping any `../` path segments or Windows-illegal characters) and writes incoming chunks to a hidden `.part` file inside `downloads/`.
4. When the sender finishes reading, it sends `FILE_END` with the final SHA-256 hex digest. The receiver closes the `.part` file and compares digests using `MessageDigest.isEqual()`.
5. If the hash matches, the `.part` file is moved to `downloads/<fileName>` (or `downloads/<name> (1).<ext>` if a file with that name already exists). If the hash does not match or the client disconnects mid-transfer, the `.part` file is deleted.

## Five-Member Walkthrough Map

- Member 1 (Server Core & Deployment): `ServerConfig.java`, `ChatServer.java`, `ClientHandler.java`. Covers the socket accept loop, `ConcurrentHashMap` sessions, synchronized `sendPacket()`, and shutdown cleanup.
- Member 2 (Wire Protocol & Keepalive): `Protocol.java`, `Packet.java`, and the 20-second `PING`/`PONG` heartbeat in `ChatClient.java` and `ClientHandler.java`.
- Member 3 (Auth & Presence): `AuthManager.java`, `users.properties`, and `broadcastRoster()` in `ChatServer.java`. `AuthManager.loadFromFile()` strips any leading UTF-8 BOM (`\uFEFF`) so editing `users.properties` in Windows Notepad or PowerShell does not break parsing.
- Member 4 (Routing & File Transfer): `MessageRouter.java` and `FileTransferService.java`. Covers 8 KB chunking, `transferId` ownership checks, `.part` temp files, and SHA-256 verification.
- Member 5 (Client & UI): `ChatClient.java` and `ClientUI.java`. Covers the background reader thread, `SwingUtilities.invokeLater()` for thread-safe Swing updates, and `--cli` mode for terminal testing.

## Building and Running

Compile with PowerShell on Windows:

```powershell
New-Item -ItemType Directory -Force -Path out | Out-Null
$files = Get-ChildItem -Path src -Filter *.java -Recurse | ForEach-Object { $_.FullName }
javac --release 17 -Xlint:all -d out $files
```

Start the server:

```powershell
java -cp out com.teamchat.server.ChatServer --port 8080
```

Launch the Swing GUI client (run twice in separate terminals to demo two users):

```powershell
java -cp out com.teamchat.client.ClientUI
```

Launch the terminal client for quick headless tests:

```powershell
java -cp out com.teamchat.client.ClientUI --cli --host 127.0.0.1 --port 8080 --user alice --pass 123
```

Generate a new hashed entry for `users.properties`:

```powershell
java -cp out com.teamchat.server.AuthManager frank mypassword
```
