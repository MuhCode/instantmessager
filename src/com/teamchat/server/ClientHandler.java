package com.teamchat.server;

import com.teamchat.common.Packet;
import com.teamchat.common.Protocol;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;

/**
 * Runs on its own thread for a single connected client: handles login,
 * PING/PONG keepalives, incoming packet dispatch, and cleanup on disconnect.
 */
public final class ClientHandler implements Runnable {

    private static final int PRE_AUTH_TIMEOUT_MS = 60_000;
    private static final int MAX_LOGIN_ATTEMPTS = 5;

    private final Socket socket;
    private final ChatServer server;
    private final AuthManager authManager;
    private final MessageRouter router;
    private final DataInputStream in;
    private final DataOutputStream out;

    private volatile String username;
    private volatile boolean running = true;

    public ClientHandler(
            Socket socket,
            ChatServer server,
            AuthManager authManager,
            MessageRouter router) throws IOException {
        this.socket = socket;
        this.server = server;
        this.authManager = authManager;
        this.router = router;
        this.in = new DataInputStream(socket.getInputStream());
        this.out = new DataOutputStream(socket.getOutputStream());
    }

    public String getUsername() {
        return username;
    }

    // Synchronized so roster broadcasts, chat relays, and PONGs never interleave bytes.
    public synchronized void sendPacket(Packet packet) {
        if (!running || socket.isClosed()) {
            return;
        }
        try {
            Protocol.writePacket(out, packet);
        } catch (IOException err) {
            running = false;
            closeSocketQuietly();
        }
    }

    public void close() {
        running = false;
        closeSocketQuietly();
    }

    @Override
    public void run() {
        try {
            if (!authenticateLoop()) {
                return;
            }
            socket.setSoTimeout(0);
            server.log("User logged in: " + username + " (" + socket.getRemoteSocketAddress() + ")");
            server.broadcastRoster();
            messageLoop();
        } catch (EOFException | SocketException err) {
            server.log("Connection closed for " + displayName());
        } catch (SocketTimeoutException err) {
            server.log("Pre-auth timeout for " + socket.getRemoteSocketAddress());
        } catch (IOException err) {
            server.log("I/O error for " + displayName() + ": " + err.getMessage());
        } finally {
            running = false;
            if (username != null) {
                server.unregisterSession(username, this);
            }
            closeSocketQuietly();
        }
    }

    private boolean authenticateLoop() throws IOException {
        socket.setSoTimeout(PRE_AUTH_TIMEOUT_MS);
        int failedAttempts = 0;
        while (running && failedAttempts < MAX_LOGIN_ATTEMPTS) {
            Packet packet = Protocol.readPacket(in);
            if (packet.opcode() == Protocol.OP_PING) {
                sendPacket(Packet.pong());
                continue;
            }
            if (packet.opcode() == Protocol.OP_LOGOUT) {
                return false;
            }
            if (packet.opcode() != Protocol.OP_LOGIN_REQ) {
                sendPacket(Packet.errorMsg("Authentication required before sending commands."));
                continue;
            }
            if (tryLogin(packet.decodeLoginReq())) {
                return true;
            }
            failedAttempts++;
        }
        return false;
    }

    private boolean tryLogin(Packet.LoginRequest req) {
        String candidate = req.username().trim();
        if (!authManager.authenticate(candidate, req.password())) {
            sendPacket(Packet.loginFail("Invalid username or password."));
            return false;
        }
        if (!server.registerSession(candidate, this)) {
            sendPacket(Packet.loginFail("User '" + candidate + "' is already logged in."));
            return false;
        }
        this.username = candidate;
        sendPacket(Packet.loginOk("Welcome to TeamChat, " + candidate + "!"));
        return true;
    }

    private void messageLoop() throws IOException {
        while (running) {
            Packet packet = Protocol.readPacket(in);
            if (packet.opcode() == Protocol.OP_PING) {
                sendPacket(Packet.pong());
            } else if (packet.opcode() == Protocol.OP_LOGOUT) {
                server.log("User logged out: " + username);
                return;
            } else {
                router.route(this, packet);
            }
        }
    }

    private String displayName() {
        return username != null ? username : String.valueOf(socket.getRemoteSocketAddress());
    }

    private void closeSocketQuietly() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Expected if the socket was already closed during shutdown.
        }
    }
}
