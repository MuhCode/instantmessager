package com.teamchat.client;

import com.teamchat.common.Packet;
import com.teamchat.common.Protocol;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Streams outgoing and incoming files in 8 KB chunks with SHA-256 verification.
 * Incoming files write to hidden .part temp files first and only move into
 * downloads/ after the final checksum matches.
 */
public final class FileTransferService {

    private static final HexFormat HEX = HexFormat.of();
    private static final String ILLEGAL_CHARS = "[<>:\"/\\\\|?*\\p{Cntrl}]";

    private final Path downloadDir;
    private final Object renameLock = new Object();
    private final ConcurrentMap<String, IncomingTransfer> incoming = new ConcurrentHashMap<>();

    @FunctionalInterface
    public interface PacketSender {
        void send(Packet packet) throws IOException;
    }

    public interface TransferCallback {
        void onFileProgress(String transferId, String fileName, long transferredBytes, long totalBytes, boolean outgoing);

        void onFileReceived(String sender, Path savedFile, long sizeBytes, String sha256Hex);

        void onFileSent(String recipient, Path sourceFile, long sizeBytes, String sha256Hex);

        void onError(String message);
    }

    private static final class IncomingTransfer {
        final String safeFileName;
        final long expectedSize;
        final Path partPath;
        final OutputStream out;
        final MessageDigest digest;
        long bytesReceived;

        IncomingTransfer(String safeFileName, long expectedSize, Path partPath, OutputStream out) {
            this.safeFileName = safeFileName;
            this.expectedSize = expectedSize;
            this.partPath = partPath;
            this.out = out;
            this.digest = newSha256();
        }
    }

    public FileTransferService(Path downloadDir) {
        this.downloadDir = downloadDir;
    }

    public String sendFile(
            Path sourceFile,
            String sender,
            String recipient,
            PacketSender packetSender,
            TransferCallback callback) throws IOException {
        if (!Files.isRegularFile(sourceFile) || !Files.isReadable(sourceFile)) {
            throw new IOException("File is not readable: " + sourceFile);
        }
        String fileName = sanitizeFileName(sourceFile.getFileName().toString());
        long fileSize = Files.size(sourceFile);
        String transferId = UUID.randomUUID().toString();
        packetSender.send(Packet.fileMeta(transferId, sender, recipient, fileName, fileSize));

        MessageDigest digest = newSha256();
        byte[] buffer = new byte[Protocol.FILE_CHUNK_SIZE];
        long totalSent = 0;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(sourceFile))) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
                packetSender.send(Packet.fileChunk(transferId, recipient, buffer, read));
                totalSent += read;
                callback.onFileProgress(transferId, fileName, totalSent, fileSize, true);
            }
        }
        String sha256Hex = HEX.formatHex(digest.digest());
        packetSender.send(Packet.fileEnd(transferId, sender, recipient, sha256Hex));
        callback.onFileSent(recipient, sourceFile, totalSent, sha256Hex);
        return sha256Hex;
    }

    public void handleFileMeta(Packet.FileMeta meta, TransferCallback callback) {
        try {
            Files.createDirectories(downloadDir);
            String safeName = sanitizeFileName(meta.fileName());
            String safeId = meta.transferId().replaceAll("[^a-zA-Z0-9_-]", "_");
            Path partPath = downloadDir.resolve("." + safeId + ".part");
            OutputStream out = new BufferedOutputStream(Files.newOutputStream(partPath));
            IncomingTransfer state = new IncomingTransfer(safeName, meta.fileSize(), partPath, out);
            if (incoming.putIfAbsent(meta.transferId(), state) != null) {
                closeAndDelete(state);
                callback.onError("Duplicate incoming transfer ID: " + meta.transferId());
            }
        } catch (IOException err) {
            callback.onError("Failed to prepare incoming file: " + err.getMessage());
        }
    }

    public void handleFileChunk(Packet.FileChunk chunk, TransferCallback callback) {
        IncomingTransfer state = incoming.get(chunk.transferId());
        if (state == null) {
            return;
        }
        try {
            byte[] data = chunk.data();
            state.out.write(data);
            state.digest.update(data);
            state.bytesReceived += data.length;
            callback.onFileProgress(
                    chunk.transferId(), state.safeFileName, state.bytesReceived, state.expectedSize, false);
        } catch (IOException err) {
            incoming.remove(chunk.transferId(), state);
            closeAndDelete(state);
            callback.onError("Failed writing incoming file chunk: " + err.getMessage());
        }
    }

    public void handleFileEnd(Packet.FileEnd end, TransferCallback callback) {
        IncomingTransfer state = incoming.remove(end.transferId());
        if (state == null) {
            return;
        }
        try {
            state.out.close();
            String computedHex = HEX.formatHex(state.digest.digest());
            if (!hashesEqual(computedHex, end.sha256Hex())) {
                Files.deleteIfExists(state.partPath);
                callback.onError("SHA-256 mismatch for '" + state.safeFileName + "'; corrupted file discarded.");
                return;
            }
            Path finalPath = commitPartFile(state.partPath, state.safeFileName);
            callback.onFileReceived(end.sender(), finalPath, state.bytesReceived, computedHex);
        } catch (IOException err) {
            closeAndDelete(state);
            callback.onError("Failed finalizing incoming file: " + err.getMessage());
        }
    }

    public void closeAll() {
        for (IncomingTransfer state : incoming.values()) {
            closeAndDelete(state);
        }
        incoming.clear();
    }

    // Strip any directory paths (e.g., ../../) and Windows-illegal filename characters.
    public static String sanitizeFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "unnamed_file";
        }
        String normalized = rawName.replace('\\', '/');
        int lastSlash = normalized.lastIndexOf('/');
        String base = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
        String cleaned = base.replaceAll(ILLEGAL_CHARS, "_").trim();
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "unnamed_file";
        }
        return cleaned;
    }

    private Path commitPartFile(Path partPath, String safeFileName) throws IOException {
        synchronized (renameLock) {
            Path target = resolveUniquePath(safeFileName);
            try {
                Files.move(partPath, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException err) {
                Files.move(partPath, target);
            }
            return target;
        }
    }

    private Path resolveUniquePath(String safeFileName) {
        Path candidate = downloadDir.resolve(safeFileName);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        int dot = safeFileName.lastIndexOf('.');
        String stem = dot > 0 ? safeFileName.substring(0, dot) : safeFileName;
        String ext = dot > 0 ? safeFileName.substring(dot) : "";
        int counter = 1;
        while (Files.exists(candidate)) {
            candidate = downloadDir.resolve(stem + " (" + counter++ + ")" + ext);
        }
        return candidate;
    }

    private static boolean hashesEqual(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
                a.toLowerCase().getBytes(StandardCharsets.UTF_8),
                b.toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    private static void closeAndDelete(IncomingTransfer state) {
        try {
            state.out.close();
        } catch (IOException ignored) {
            // Stream was already closed.
        }
        try {
            Files.deleteIfExists(state.partPath);
        } catch (IOException ignored) {
            // Best-effort cleanup of incomplete .part file.
        }
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException err) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", err);
        }
    }
}
