package com.teamchat.server;

import com.teamchat.common.Packet;
import com.teamchat.common.Protocol;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Relays 1-to-1 chat messages and file transfer packets between active clients.
 * Always stamps the authenticated sender name so clients cannot spoof each other.
 */
public final class MessageRouter {

    private final ConcurrentMap<String, ClientHandler> activeSessions;
    private final ConcurrentMap<String, TransferOwner> activeTransfers = new ConcurrentHashMap<>();

    private record TransferOwner(String sender, String recipient) {
    }

    public MessageRouter(ConcurrentMap<String, ClientHandler> activeSessions) {
        this.activeSessions = activeSessions;
    }

    public void route(ClientHandler senderHandler, Packet packet) throws IOException {
        switch (packet.opcode()) {
            case Protocol.OP_CHAT_MSG -> routeChat(senderHandler, packet);
            case Protocol.OP_FILE_META -> routeFileMeta(senderHandler, packet);
            case Protocol.OP_FILE_CHUNK -> routeFileChunk(senderHandler, packet);
            case Protocol.OP_FILE_END -> routeFileEnd(senderHandler, packet);
            default -> senderHandler.sendPacket(
                    Packet.errorMsg("Unsupported opcode: " + packet.opcode()));
        }
    }

    public void cleanupTransfersFor(String username) {
        if (username == null) {
            return;
        }
        activeTransfers.entrySet().removeIf(entry ->
                entry.getValue().sender().equals(username)
                        || entry.getValue().recipient().equals(username));
    }

    private void routeChat(ClientHandler senderHandler, Packet packet) throws IOException {
        Packet.ChatMessage msg = packet.decodeChatMsg();
        ClientHandler target = lookupTarget(senderHandler, msg.recipient());
        if (target == null) {
            return;
        }
        try {
            // Overwrite whatever sender string the client sent with their real session username.
            Packet stamped = Packet.chatMsg(senderHandler.getUsername(), msg.recipient(), msg.text());
            target.sendPacket(stamped);
        } catch (IllegalArgumentException err) {
            senderHandler.sendPacket(Packet.errorMsg(err.getMessage()));
        }
    }

    private void routeFileMeta(ClientHandler senderHandler, Packet packet) throws IOException {
        Packet.FileMeta meta = packet.decodeFileMeta();
        if (meta.fileSize() < 0 || meta.transferId().isBlank() || meta.fileName().isBlank()) {
            senderHandler.sendPacket(Packet.errorMsg("Invalid file transfer metadata."));
            return;
        }
        ClientHandler target = lookupTarget(senderHandler, meta.recipient());
        if (target == null) {
            return;
        }
        String sender = senderHandler.getUsername();
        TransferOwner owner = new TransferOwner(sender, meta.recipient());
        if (activeTransfers.putIfAbsent(meta.transferId(), owner) != null) {
            senderHandler.sendPacket(Packet.errorMsg("Duplicate file transfer ID: " + meta.transferId()));
            return;
        }
        Packet stamped = Packet.fileMeta(
                meta.transferId(), sender, meta.recipient(), meta.fileName(), meta.fileSize());
        target.sendPacket(stamped);
    }

    private void routeFileChunk(ClientHandler senderHandler, Packet packet) throws IOException {
        Packet.FileChunk chunk = packet.decodeFileChunk();
        TransferOwner owner = activeTransfers.get(chunk.transferId());
        if (!isValidOwner(owner, senderHandler.getUsername(), chunk.recipient())) {
            senderHandler.sendPacket(Packet.errorMsg("Unknown or unauthorized file transfer: " + chunk.transferId()));
            return;
        }
        ClientHandler target = lookupTarget(senderHandler, chunk.recipient());
        if (target == null) {
            activeTransfers.remove(chunk.transferId(), owner);
            return;
        }
        target.sendPacket(packet);
    }

    private void routeFileEnd(ClientHandler senderHandler, Packet packet) throws IOException {
        Packet.FileEnd end = packet.decodeFileEnd();
        TransferOwner owner = activeTransfers.get(end.transferId());
        if (!isValidOwner(owner, senderHandler.getUsername(), end.recipient())) {
            senderHandler.sendPacket(Packet.errorMsg("Unknown or unauthorized file transfer end: " + end.transferId()));
            return;
        }
        activeTransfers.remove(end.transferId(), owner);
        ClientHandler target = lookupTarget(senderHandler, end.recipient());
        if (target == null) {
            return;
        }
        Packet stamped = Packet.fileEnd(
                end.transferId(), senderHandler.getUsername(), end.recipient(), end.sha256Hex());
        target.sendPacket(stamped);
    }

    private ClientHandler lookupTarget(ClientHandler senderHandler, String recipient) {
        ClientHandler target = activeSessions.get(recipient);
        if (target == null) {
            senderHandler.sendPacket(Packet.errorMsg("User '" + recipient + "' is offline."));
        }
        return target;
    }

    private static boolean isValidOwner(TransferOwner owner, String sender, String recipient) {
        return owner != null
                && owner.sender().equals(sender)
                && owner.recipient().equals(recipient);
    }
}
