package com.teamchat.common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

// binary TCP framing: [1B opcode][4B len][payload] (DataStreams avoid newline issues in raw bytes)
public final class Protocol {

    public static final byte OP_LOGIN_REQ = 0x01;
    public static final byte OP_LOGIN_OK = 0x02;
    public static final byte OP_LOGIN_FAIL = 0x03;
    public static final byte OP_STATUS_LIST = 0x04;
    public static final byte OP_CHAT_MSG = 0x05;
    public static final byte OP_FILE_META = 0x06;
    public static final byte OP_FILE_CHUNK = 0x07;
    public static final byte OP_FILE_END = 0x08;
    public static final byte OP_ERROR_MSG = 0x09;
    public static final byte OP_PING = 0x0A;
    public static final byte OP_PONG = 0x0B;
    public static final byte OP_LOGOUT = 0x0C;

    public static final int MAX_PAYLOAD_BYTES = 65_536;
    public static final int MAX_CHAT_TEXT_BYTES = 16_384;
    public static final int FILE_CHUNK_SIZE = 8_192;
    public static final int HEARTBEAT_INTERVAL_MS = 20_000;
    public static final int CONNECT_TIMEOUT_MS = 5_000;

    private Protocol() {
    }

    public static void writePacket(DataOutputStream out, Packet packet) throws IOException {
        byte[] payload = packet.payload();
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IOException("Packet payload exceeds max size: " + payload.length);
        }
        out.writeByte(packet.opcode());
        out.writeInt(payload.length);
        if (payload.length > 0) {
            out.write(payload);
        }
        out.flush();
    }

    public static Packet readPacket(DataInputStream in) throws IOException {
        byte opcode = in.readByte();
        int length = in.readInt();
        if (length < 0 || length > MAX_PAYLOAD_BYTES) {
            throw new IOException("Invalid packet payload length: " + length);
        }
        byte[] buffer = new byte[length];
        if (length > 0) {
            // wait for full payload so split TCP reads don't break framing
            in.readFully(buffer);
        }
        return new Packet(opcode, buffer);
    }
}
