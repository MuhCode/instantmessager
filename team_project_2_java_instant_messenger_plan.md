# Team Project Assignment #2: Java Instant Messenger

## 1. Project Overview & Goals

* **Objective:** Develop a native Java (`java.net`) TCP-based Instant Messenger supporting client-server authentication, live presence tracking, client-to-client text messaging, and binary file transfers.
* **Deployment Architecture:** A multi-threaded central server (`ChatServer`) hosted on a cloud VM (e.g., AWS EC2 / Lightsail on a firewall-friendly TCP port like `8080` or `443`) so clients on restricted school Wi-Fi or home networks connect outbound without router port forwarding.
* **Grading Breakdown:**
  * **30%** — Project Report (2–3 pages, well-documented)
  * **30%** — In-Class Presentation
  * **40%** — Live In-Class Demonstration & Source Code Submission

---

## 2. System Architecture (Java Native)

### Core Components
1. **Wire Protocol (`Protocol.java`):** Length-prefixed or framed stream protocol over `DataInputStream` / `DataOutputStream` supporting control headers and raw byte payloads (`LOGIN`, `AUTH_OK`/`AUTH_FAIL`, `STATUS`, `MSG`, `FILE_META`, `FILE_CHUNK`, `PING`/`PONG`).
2. **Multi-Threaded Server (`ChatServer.java` & `ClientHandler.java`):** Accepts incoming TCP `Socket` connections via `ServerSocket`, assigns each session a worker thread, maintains thread-safe active user maps (`ConcurrentHashMap`), and relays messages and file chunks between authenticated clients.
3. **Authentication & Presence Manager (`AuthManager.java`):** Validates username/password credentials (using salted SHA-256 hashes stored locally) and broadcasts online/offline/away status changes.
4. **Client Networking & File Transfer Engine (`ChatClient.java` & `FileTransferService.java`):** Runs a dedicated background listener thread for incoming packets while handling non-blocking outgoing text and chunked file streams (`8 KB` buffers) with integrity checks.
5. **Client UI / CLI Interface (`ClientUI.java`):** Clean Swing GUI or structured console interface displaying active users, message history, login prompts, and file transfer progress.

---

## 3. Five-Person Role Division

Each team member owns one distinct technical module, making code walkthroughs, report sections, and presentation slides self-contained and easy to study.

| Member | Primary Engineering Module | Core Java Classes | Key Technical Concepts to Explain |
| :--- | :--- | :--- | :--- |
| **Member 1 (Team Lead)** | **Server Core, Concurrency & Cloud Deployment** | `ChatServer.java`, `ClientHandler.java`, `ServerConfig.java` | `ServerSocket`, `accept()` loop, thread-per-client model, `ConcurrentHashMap`, AWS Security Groups & outbound school Wi-Fi connectivity. |
| **Member 2** | **Application Wire Protocol & Keepalive** | `Protocol.java`, `Packet.java`, `HeartbeatTask.java` | TCP byte-stream framing (solving sticky/split packets), message opcodes, `DataInputStream`/`DataOutputStream`, NAT timeout prevention (`PING`/`PONG`). |
| **Member 3** | **Authentication & Presence Management** | `AuthManager.java`, `UserSession.java`, `users.db` | Credential verification, SHA-256 password hashing, session state transitions (`ONLINE` / `OFFLINE`), broadcasting roster updates. |
| **Member 4** | **Client-to-Client Messaging & File Transfer** | `FileTransferService.java`, `MessageRouter.java` | Relay-based routing through the server, chunking files into `8 KB` byte arrays, `FileInputStream`/`FileOutputStream`, avoiding memory exhaustion on large files. |
| **Member 5** | **Client Application & User Interface** | `ChatClient.java`, `ClientUI.java` | Decoupling UI input from background socket listener threads, user command parsing, error handling on abrupt disconnects (`EOFException` / `SocketException`). |

---

## 4. Project Report Plan (2–3 Pages Total)

Per the assignment rubric, the report must cover: **project introduction, implementation details, achievements, experiences/lessons gained, project organization, and individual contributions.**

### Page & Word Budget (~1,100–1,400 words across 2.5–3 pages)

1. **Section 1: Introduction & System Architecture (~0.5 page — Member 1)**
   * Problem statement, why TCP was chosen over the UDP starter code (reliability, ordered byte delivery for chat and files), and high-level client-server relay topology.
   * Include a clean block diagram showing `Client A <-> Cloud TCP Server <-> Client B`.
2. **Section 2: Wire Protocol & Authentication/Presence (~0.6 page — Members 2 & 3)**
   * **Member 2:** Custom packet framing format (`[Opcode | PayloadLength | Payload]`) and heartbeat mechanism.
   * **Member 3:** Login handshake flow, credential validation, and real-time status tracking across connected sessions.
3. **Section 3: Messaging & Chunked File Transfer (~0.6 page — Member 4)**
   * How text messages and binary files are routed between two clients via the server without requiring peer-to-peer port forwarding.
   * Chunked transfer pipeline (`FILE_META` -> `FILE_CHUNK` loop -> `FILE_END`).
4. **Section 4: Client Interface, Testing & Achievements (~0.5 page — Member 5)**
   * Multi-threaded client design (UI thread vs. socket reader thread), edge cases tested (wrong password, mid-transfer disconnect, campus Wi-Fi outbound connection), and achieved feature checklist.
5. **Section 5: Project Organization, Contributions & Lessons Learned (~0.5 page — All / Edited by Member 1)**
   * Contribution matrix summarizing each member's module.
   * Key engineering takeaways: managing shared state across threads, handling TCP stream boundaries, and diagnosing firewall/NAT behavior.

---

## 5. In-Class Presentation Plan (8–10 Minutes + Live Demo)

Divide the deck into **8–10 concise slides** so each person speaks for roughly **1.5–2 minutes** before transitioning into the live demonstration.

* **Slide 1: Title & Agenda (Member 1 — 30 sec)**
  * Project name, team roster, and quick roadmap of architecture + demo.
* **Slide 2: Architecture & TCP vs. UDP Choice (Member 1 — 1 min)**
  * Why we evolved the starter `TCPServer`/`TCPClient` into a multi-threaded relay server hosted in the cloud so clients work seamlessly on campus Wi-Fi.
* **Slide 3: Custom Wire Protocol & Framing (Member 2 — 1.5 min)**
  * Visual breakdown of packet headers (`LOGIN`, `MSG`, `FILE_CHUNK`, `STATUS`) and why raw `readLine()` isn't enough once binary file transfers are added.
* **Slide 4: Authentication & Presence Tracking (Member 3 — 1.5 min)**
  * Sequence diagram of `LOGIN -> AUTH_OK -> STATUS_BROADCAST` and how the server tracks active sockets safely.
* **Slide 5: Client-to-Client Chat & File Transfer Pipeline (Member 4 — 1.5 min)**
  * How two clients exchange text and files through the server relay using fixed-size byte chunks.
* **Slide 6: Client Architecture & Error Handling (Member 5 — 1.5 min)**
  * Screenshot/diagram of the client UI, background listener thread, and graceful disconnect handling.
* **Slide 7: Challenges, Testing & Lessons Learned (Member 5 / All — 1 min)**
  * Concurrency synchronization, binary vs. text stream handling, and campus network testing.
* **Slide 8: Live Demo Walkthrough (All — 3–4 min)**
  * **Member 1:** Shows the cloud server console logs running live.
  * **Member 3:** Logs in as `UserA` (shows valid vs. invalid password) and shows `ONLINE` status update.
  * **Member 5:** Logs in as `UserB` on a second laptop and shows live roster update.
  * **Member 4 & Member 2:** Exchange real-time messages between `UserA` and `UserB`, then transfer a sample file and open it to verify integrity.

---

## 6. Study & Prep Checklist for Teammates

Before presentation day, each member should review their assigned `.java` file(s) and be ready to answer one likely professor question:
* **Member 1:** *"How does your server handle multiple clients at the exact same time?"* (`ServerSocket.accept()` spawns a new `ClientHandler` thread per connection; shared user map uses `ConcurrentHashMap`).
* **Member 2:** *"How does the receiver know where one message or file chunk ends and the next begins?"* (Length-prefixed framing via `DataInputStream.readInt()` + `readFully()`).
* **Member 3:** *"What happens when a client disconnects abruptly—how does the server update their status?"* (`finally` block in `ClientHandler` removes the user from the active map and broadcasts `OFFLINE`).
* **Member 4:** *"Why send files in chunks instead of one giant byte array?"* (Prevents `OutOfMemoryError` on large files and keeps the socket responsive).
* **Member 5:** *"Why does the client need a separate thread to read from the server?"* (So incoming messages/files appear immediately without blocking on user keyboard/UI input).