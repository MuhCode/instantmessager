# TeamChat — Java Instant Messenger

A native Java (JDK 17+, zero external dependencies) TCP instant messenger with salted SHA-256 authentication, live online/offline presence, 1-to-1 text chat, and 8 KB chunked binary file transfers with SHA-256 integrity checks.

## Prerequisites

- **Java JDK 17 or newer** (`java -version` and `javac -version` in your terminal)
- No Maven, Gradle, or third-party libraries needed.

## Quick Setup on Any Device

### One-Click Windows Setup (`run.bat`)
Double-click **`run.bat`** (or run `.\run.bat` in a terminal). It automatically:
1. Checks that **Java JDK 17+** (`javac` + `java`) is installed — and offers a one-key `winget` install or download link if missing.
2. Compiles all sources into `out/`.
3. Opens a quick menu to launch the **Client GUI**, **Local Server + Client GUI**, or **Server Only** (or run directly via `run.bat client`, `run.bat local`, `run.bat server`, or `run.bat build`).

---

### 1. Clone the Repo
```bash
git clone <YOUR_GITHUB_REPO_URL>
cd InstantMessager
```

### 2. Compile

**Windows (PowerShell):**
```powershell
New-Item -ItemType Directory -Force -Path out | Out-Null
$files = Get-ChildItem -Path src -Filter *.java -Recurse | ForEach-Object { $_.FullName }
javac --release 17 -d out $files
```

**macOS / Linux:**
```bash
mkdir -p out
javac --release 17 -d out $(find src -name "*.java")
```

### 3. Run the Server
```bash
java -cp out com.teamchat.server.ChatServer --port 8080
```
*(You can also set the port with `--port <num>` or the `CHAT_PORT` environment variable.)*

### 4. Run the Client

**Desktop Swing GUI (default):**
```bash
java -cp out com.teamchat.client.ClientUI
```

**Terminal / Headless CLI mode:**
```bash
java -cp out com.teamchat.client.ClientUI --cli --host 127.0.0.1 --port 8080 --user alice --pass 123
```

## Demo Accounts (`users.properties`)

All five pre-seeded accounts use the password **`123`**:
- `alice`
- `bob`
- `charlie`
- `dave`
- `eve`

To generate a new salted SHA-256 entry for `users.properties`:
```bash
java -cp out com.teamchat.server.AuthManager <username> <password>
```

## Running on a Cloud VM (AWS / GCP / Azure / Oracle)

1. Install JDK 17 on the VM (Ubuntu/Debian):
   ```bash
   sudo apt update && sudo apt install -y openjdk-17-jdk-headless git
   ```
2. Open **TCP port `8080`** in your cloud firewall / Security Group.
3. Clone, compile, and start the server:
   ```bash
   git clone <YOUR_GITHUB_REPO_URL>
   cd InstantMessager
   mkdir -p out && javac --release 17 -d out $(find src -name "*.java")
   java -cp out com.teamchat.server.ChatServer --port 8080
   ```
4. On each teammate's laptop, launch `ClientUI` and enter the VM's **public IP** as the Server Host and **`8080`** as the Port.

## Project Structure

See [CODEBASE_GUIDE.md](CODEBASE_GUIDE.md) for a walkthrough of every class, the binary packet format, and the 5-member module breakdown.
