package com.teamchat.server;

import com.teamchat.common.Packet;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Multi-threaded TCP relay server. Accepts incoming sockets on a thread pool,
 * tracks online sessions in a ConcurrentHashMap, and broadcasts presence updates.
 */
public final class ChatServer {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ServerConfig config;
    private final AuthManager authManager;
    private final ConcurrentMap<String, ClientHandler> activeSessions = new ConcurrentHashMap<>();
    private final MessageRouter router = new MessageRouter(activeSessions);
    private final ExecutorService clientPool = Executors.newCachedThreadPool();

    private volatile ServerSocket serverSocket;
    private volatile boolean running;

    public ChatServer(ServerConfig config, AuthManager authManager) {
        this.config = config;
        this.authManager = authManager;
    }

    public int startAsync() throws IOException {
        serverSocket = new ServerSocket(config.port());
        running = true;
        int boundPort = serverSocket.getLocalPort();
        log("ChatServer listening on port " + boundPort);
        Thread acceptThread = new Thread(this::acceptLoop, "ChatServer-Accept");
        acceptThread.start();
        return boundPort;
    }

    public void startBlocking() throws IOException {
        serverSocket = new ServerSocket(config.port());
        running = true;
        log("ChatServer listening on port " + serverSocket.getLocalPort());
        acceptLoop();
    }

    public boolean registerSession(String username, ClientHandler handler) {
        return activeSessions.putIfAbsent(username, handler) == null;
    }

    public void unregisterSession(String username, ClientHandler handler) {
        boolean removed = activeSessions.remove(username, handler);
        router.cleanupTransfersFor(username);
        if (removed) {
            log("User offline: " + username);
            broadcastRoster();
        }
    }

    public void broadcastRoster() {
        Packet statusPacket = authManager.buildStatusPacket(activeSessions.keySet());
        for (ClientHandler handler : activeSessions.values()) {
            handler.sendPacket(statusPacket);
        }
    }

    public void stop() {
        running = false;
        ServerSocket sock = serverSocket;
        if (sock != null && !sock.isClosed()) {
            try {
                sock.close();
            } catch (IOException ignored) {
                // Closing the accept socket wakes up acceptLoop so it exits cleanly.
            }
        }
        for (ClientHandler handler : activeSessions.values()) {
            handler.close();
        }
        activeSessions.clear();
        clientPool.shutdownNow();
        log("ChatServer stopped.");
    }

    public void log(String message) {
        System.out.println("[" + LocalTime.now().format(TIME_FMT) + "] [SERVER] " + message);
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                clientSocket.setTcpNoDelay(true);
                ClientHandler handler = new ClientHandler(clientSocket, this, authManager, router);
                clientPool.submit(handler);
            } catch (SocketException err) {
                if (running) {
                    log("Accept socket error: " + err.getMessage());
                }
            } catch (IOException err) {
                log("Failed to accept client connection: " + err.getMessage());
            }
        }
    }

    public static void main(String[] args) {
        try {
            ServerConfig config = ServerConfig.fromArgs(args);
            AuthManager auth = AuthManager.loadFromFile(config.usersFile());
            ChatServer server = new ChatServer(config, auth);
            Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "ChatServer-Shutdown"));
            server.startBlocking();
        } catch (IOException | IllegalArgumentException err) {
            System.err.println("Fatal server error: " + err.getMessage());
            System.exit(1);
        }
    }
}
