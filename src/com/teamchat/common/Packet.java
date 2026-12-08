package com.teamchat.common;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Single wire packet holding an opcode and its encoded payload bytes.
 * Both construction and access defensively clone the byte array so packets stay immutable.
 */
public record Packet(byte opcode, byte[] payload) {

    public record LoginRequest(String username, String password) {
    }

    public record UserStatus(String username, boolean online) {
    }

    public record ChatMessage(String sender, String recipient, String text) {
    }

    public record FileMeta(String transferId, String sender, String recipient, String fileName, long fileSize) {
    }

    public record FileChunk(String transferId, String recipient, byte[] data) {
    }

    public record FileEnd(String transferId, String sender, String recipient, String sha256Hex) {
    }

    public Packet {
        payload = payload == null ? new byte[0] : payload.clone();
        if (payload.length > Protocol.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Payload exceeds max limit: " + payload.length);
        }
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }

    public DataInputStream reader() {
        return new DataInputStream(new ByteArrayInputStream(payload));
    }

    public static Packet loginReq(String username, String password) {
        return encode(Protocol.OP_LOGIN_REQ, out -> {
            out.writeUTF(requireNonNull(username, "username"));
            out.writeUTF(requireNonNull(password, "password"));
        });
    }

    public static Packet loginOk(String welcomeMessage) {
        return singleUtf(Protocol.OP_LOGIN_OK, welcomeMessage);
    }

    public static Packet loginFail(String reason) {
        return singleUtf(Protocol.OP_LOGIN_FAIL, reason);
    }

    public static Packet errorMsg(String errorText) {
        return singleUtf(Protocol.OP_ERROR_MSG, errorText);
    }

    public static Packet statusList(Map<String, Boolean> statuses) {
        return encode(Protocol.OP_STATUS_LIST, out -> {
            out.writeInt(statuses.size());
            for (Map.Entry<String, Boolean> entry : statuses.entrySet()) {
                out.writeUTF(entry.getKey());
                out.writeBoolean(entry.getValue());
            }
        });
    }

    public static Packet chatMsg(String sender, String recipient, String text) {
        String safeText = requireNonNull(text, "text");
        // Keep well below DataOutputStream.writeUTF's 65,535-byte cap and the 64 KB frame limit.
        if (safeText.getBytes(StandardCharsets.UTF_8).length > Protocol.MAX_CHAT_TEXT_BYTES) {
            throw new IllegalArgumentException("Chat message exceeds 16 KB limit");
        }
        return encode(Protocol.OP_CHAT_MSG, out -> {
            out.writeUTF(requireNonNull(sender, "sender"));
            out.writeUTF(requireNonNull(recipient, "recipient"));
            out.writeUTF(safeText);
        });
    }

    public static Packet fileMeta(String transferId, String sender, String recipient, String fileName, long fileSize) {
        return encode(Protocol.OP_FILE_META, out -> {
            out.writeUTF(requireNonNull(transferId, "transferId"));
            out.writeUTF(requireNonNull(sender, "sender"));
            out.writeUTF(requireNonNull(recipient, "recipient"));
            out.writeUTF(requireNonNull(fileName, "fileName"));
            out.writeLong(fileSize);
        });
    }

    public static Packet fileChunk(String transferId, String recipient, byte[] data, int length) {
        if (length < 0 || length > data.length) {
            throw new IllegalArgumentException("Invalid chunk length: " + length);
        }
        return encode(Protocol.OP_FILE_CHUNK, out -> {
            out.writeUTF(requireNonNull(transferId, "transferId"));
            out.writeUTF(requireNonNull(recipient, "recipient"));
            out.writeInt(length);
            out.write(data, 0, length);
        });
    }

    public static Packet fileEnd(String transferId, String sender, String recipient, String sha256Hex) {
        return encode(Protocol.OP_FILE_END, out -> {
            out.writeUTF(requireNonNull(transferId, "transferId"));
            out.writeUTF(requireNonNull(sender, "sender"));
            out.writeUTF(requireNonNull(recipient, "recipient"));
            out.writeUTF(requireNonNull(sha256Hex, "sha256Hex"));
        });
    }

    public static Packet ping() {
        return new Packet(Protocol.OP_PING, new byte[0]);
    }

    public static Packet pong() {
        return new Packet(Protocol.OP_PONG, new byte[0]);
    }

    public static Packet logout() {
        return new Packet(Protocol.OP_LOGOUT, new byte[0]);
    }

    public String decodeSingleUtf() throws IOException {
        try (DataInputStream in = reader()) {
            return in.readUTF();
        }
    }

    public LoginRequest decodeLoginReq() throws IOException {
        try (DataInputStream in = reader()) {
            return new LoginRequest(in.readUTF(), in.readUTF());
        }
    }

    public List<UserStatus> decodeStatusList() throws IOException {
        try (DataInputStream in = reader()) {
            int count = in.readInt();
            if (count < 0 || count > 10_000) {
                throw new IOException("Invalid status list count: " + count);
            }
            List<UserStatus> result = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                result.add(new UserStatus(in.readUTF(), in.readBoolean()));
            }
            return result;
        }
    }

    public ChatMessage decodeChatMsg() throws IOException {
        try (DataInputStream in = reader()) {
            return new ChatMessage(in.readUTF(), in.readUTF(), in.readUTF());
        }
    }

    public FileMeta decodeFileMeta() throws IOException {
        try (DataInputStream in = reader()) {
            return new FileMeta(in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF(), in.readLong());
        }
    }

    public FileChunk decodeFileChunk() throws IOException {
        try (DataInputStream in = reader()) {
            String transferId = in.readUTF();
            String recipient = in.readUTF();
            int chunkLen = in.readInt();
            if (chunkLen < 0 || chunkLen > Protocol.MAX_PAYLOAD_BYTES) {
                throw new IOException("Invalid file chunk length: " + chunkLen);
            }
            byte[] data = new byte[chunkLen];
            in.readFully(data);
            return new FileChunk(transferId, recipient, data);
        }
    }

    public FileEnd decodeFileEnd() throws IOException {
        try (DataInputStream in = reader()) {
            return new FileEnd(in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF());
        }
    }

    private static Packet singleUtf(byte opcode, String value) {
        return encode(opcode, out -> out.writeUTF(requireNonNull(value, "value")));
    }

    private static Packet encode(byte opcode, PayloadWriter writer) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (DataOutputStream dos = new DataOutputStream(baos)) {
                writer.write(dos);
            }
            return new Packet(opcode, baos.toByteArray());
        } catch (IOException err) {
            throw new IllegalStateException("Failed to encode packet opcode " + opcode, err);
        }
    }

    private static String requireNonNull(String value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        return value;
    }

    @FunctionalInterface
    private interface PayloadWriter {
        void write(DataOutputStream out) throws IOException;
    }
}
