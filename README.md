# TeamChat

Java TCP instant messenger built with standard JDK 17+ (no external libs). Supports salted SHA-256 login, live online/offline user status, 1-on-1 DMs, and chunked file transfers (8 KB chunks) with SHA-256 hash checks.

## Requirements

- Java JDK 17 or newer (`java -version` and `javac -version`)
- No Maven, Gradle, or third-party jars needed

## Setup & Running

### Quick Windows Setup (`run.bat`)
Double-click `run.bat` (or run `.\run.bat` in a terminal). It checks for JDK 17+ (and offers to install via `winget` if missing), compiles everything into `out/`, and opens a menu to launch the Client GUI, Local Server + Client, or Server Only. You can also pass `client`, `local`, `server`, or `build` directly.

### 1. Clone the repo
```bash
git clone https://github.com/MuhCode/instantmessager.git
cd instantmessager
```

### 2. Compile

Windows (PowerShell):
```powershell
New-Item -ItemType Directory -Force -Path out | Out-Null
$files = Get-ChildItem -Path src -Filter *.java -Recurse | ForEach-Object { $_.FullName }
javac --release 17 -d out $files
```

macOS / Linux:
```bash
mkdir -p out
javac --release 17 -d out $(find src -name "*.java")
```

### 3. Start the server
```bash
java -cp out com.teamchat.server.ChatServer --port 8080
```
You can change the port with `--port <num>` or the `CHAT_PORT` env var.

### 4. Start a client

Desktop Swing GUI (default):
```bash
java -cp out com.teamchat.client.ClientUI
```

Terminal CLI mode:
```bash
java -cp out com.teamchat.client.ClientUI --cli --host 127.0.0.1 --port 8080 --user alice --pass 123
```

## Test Accounts (`users.properties`)

Five test accounts are already in `users.properties`, all with password `123`:
- `alice`
- `bob`
- `charlie`
- `dave`
- `eve`

To generate a new salted SHA-256 line for `users.properties`:
```bash
java -cp out com.teamchat.server.AuthManager <username> <password>
```

## Hosting on a Cloud VM

1. Install JDK 17 on the VM (Ubuntu/Debian):
   ```bash
   sudo apt update && sudo apt install -y openjdk-17-jdk-headless git
   ```
2. Open TCP port `8080` in your VM firewall / security group.
3. Clone, compile, and run the server:
   ```bash
   git clone https://github.com/MuhCode/instantmessager.git
   cd instantmessager
   mkdir -p out && javac --release 17 -d out $(find src -name "*.java")
   java -cp out com.teamchat.server.ChatServer --port 8080
   ```
4. Launch `ClientUI` on your machine, put in the VM's public IP and port `8080`, and sign in.

## Codebase Overview

Check [CODEBASE_GUIDE.md](CODEBASE_GUIDE.md) for the file layout, packet format, and class notes.
