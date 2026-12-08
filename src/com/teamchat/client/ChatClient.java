package com.teamchat.client;

import com.teamchat.common.Packet;
import com.teamchat.common.Protocol;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * TCP client engine: handles login, a background reader thread, a 20-second
 * PING heartbeat to keep NAT mappings open, and async file sending.
 */
public final class ChatClient {

    public record LoginResult(boolean success, String message) {
    }

    public interface ClientListener extends FileTransferService.TransferCallback {
        void onMessage(String sender, String text);

        void onRosterUpdate(List<Packet.UserStatus> users);

        void onDisconnect(String reason);
    }

    private final ClientListener listener;
    private final FileTransferService fileService;
    private final ExecutorService fileSendPool;
    private final ScheduledExecutorService heartbeatPool;

    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;
    private volatile String username;
    private volatile boolean connected;

    public ChatClient(Path downloadDir, ClientListener listener) {
        this.listener = listener;
        this.fileService = new FileTransferService(downloadDir);
        this.fileSendPool = Executors.newSingleThreadExecutor(r -> daemonThread(r, "FileSend-Worker"));
        this.heartbeatPool = Executors.newSingleThreadScheduledExecutor(r -> daemonThread(r, "Heartbeat-Thread"));
    }

    public void connect(String host, int port) throws IOException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), Protocol.CONNECT_TIMEOUT_MS);
        socket.setTcpNoDelay(true);
        in = new DataInputStream(socket.getInputStream());
        out = new DataOutputStream(socket.getOutputStream());
        connected = true;
    }

    public LoginResult login(String user, String password) throws IOException {
        sendPacket(Packet.loginReq(user, password));
        Packet reply = Protocol.readPacket(in);
        if (reply.opcode() == Protocol.OP_LOGIN_OK) {
            this.username = user.trim();
            startBackgroundThreads();
            return new LoginResult(true, reply.decodeSingleUtf());
        }
        if (reply.opcode() == Protocol.OP_LOGIN_FAIL) {
            return new LoginResult(false, reply.decodeSingleUtf());
        }
        return new LoginResult(false, "Unexpected server response: opcode " + reply.opcode());
    }

    public String getUsername() {
        return username;
    }

    public boolean isConnected() {
        return connected;
    }

    public void sendChat(String recipient, String text) throws IOException {
        sendPacket(Packet.chatMsg(username, recipient, text));
    }

    // Runs on a worker thread so large file uploads never freeze the Swing UI.
    public void sendFileAsync(Path file, String recipient) {
        fileSendPool.submit(() -> {
            try {
                fileService.sendFile(file, username, recipient, this::sendPacket, listener);
            } catch (IOException err) {
                listener.onError("File send failed: " + err.getMessage());
            }
        });
    }

    // Synchronized so heartbeats, chat messages, and file chunks never interleave on the wire.
    public synchronized void sendPacket(Packet packet) throws IOException {
        if (!connected || socket == null || socket.isClosed()) {
            throw new IOException("Client is not connected.");
        }
        Protocol.writePacket(out, packet);
    }

    public void disconnect() {
        if (!connected) {
            return;
        }
        try {
            sendPacket(Packet.logout());
        } catch (IOException ignored) {
            // Best-effort logout packet before closing the socket.
        }
        closeResources(null);
    }

    private void startBackgroundThreads() {
        daemonThread(this::listenLoop, "ServerListener-Thread").start();
        heartbeatPool.scheduleAtFixedRate(
                this::sendHeartbeat,
                Protocol.HEARTBEAT_INTERVAL_MS,
                Protocol.HEARTBEAT_INTERVAL_MS,
                TimeUnit.MILLISECONDS);
    }

    private void sendHeartbeat() {
        if (!connected) {
            return;
        }
        try {
            sendPacket(Packet.ping());
        } catch (IOException err) {
            closeResources("Lost connection during heartbeat: " + err.getMessage());
        }
    }

    private void listenLoop() {
        try {
            while (connected) {
                dispatchIncoming(Protocol.readPacket(in));
            }
        } catch (EOFException | SocketException err) {
            closeResources("Server closed the connection.");
        } catch (IOException err) {
            closeResources("Connection error: " + err.getMessage());
        }
    }

    private void dispatchIncoming(Packet packet) throws IOException {
        switch (packet.opcode()) {
            case Protocol.OP_STATUS_LIST -> listener.onRosterUpdate(packet.decodeStatusList());
            case Protocol.OP_CHAT_MSG -> {
                Packet.ChatMessage msg = packet.decodeChatMsg();
                listener.onMessage(msg.sender(), msg.text());
            }
            case Protocol.OP_FILE_META -> fileService.handleFileMeta(packet.decodeFileMeta(), listener);
            case Protocol.OP_FILE_CHUNK -> fileService.handleFileChunk(packet.decodeFileChunk(), listener);
            case Protocol.OP_FILE_END -> fileService.handleFileEnd(packet.decodeFileEnd(), listener);
            case Protocol.OP_ERROR_MSG -> listener.onError(packet.decodeSingleUtf());
            case Protocol.OP_PONG -> {
                // Keepalive acknowledged by server.
            }
            default -> listener.onError("Unknown packet opcode from server: " + packet.opcode());
        }
    }

    private synchronized void closeResources(String disconnectReason) {
        boolean wasConnected = connected;
        connected = false;
        heartbeatPool.shutdownNow();
        fileSendPool.shutdownNow();
        fileService.closeAll();
        if (socket != null && !socket.isClosed()) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // Socket already closing.
            }
        }
        if (wasConnected && disconnectReason != null) {
            listener.onDisconnect(disconnectReason);
        }
    }

    private static Thread daemonThread(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }
}
