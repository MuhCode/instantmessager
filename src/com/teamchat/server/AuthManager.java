package com.teamchat.server;

import com.teamchat.common.Packet;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

/**
 * Loads salted SHA-256 credentials from users.properties, checks logins,
 * and builds the sorted presence roster sent to clients.
 */
public final class AuthManager {

    private static final int SALT_BYTES = 16;
    private static final HexFormat HEX = HexFormat.of();

    private final Map<String, Credential> credentials;

    private record Credential(byte[] salt, byte[] expectedHash) {
    }

    private AuthManager(Map<String, Credential> credentials) {
        this.credentials = Collections.unmodifiableMap(credentials);
    }

    public static AuthManager loadFromFile(Path usersFile) throws IOException {
        if (!Files.isRegularFile(usersFile)) {
            throw new IOException("Credentials file not found: " + usersFile.toAbsolutePath());
        }
        String content = Files.readString(usersFile, StandardCharsets.UTF_8);
        // Strip UTF-8 BOM if the file was saved by Windows Notepad or PowerShell 5.1.
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        Properties props = new Properties();
        try (StringReader reader = new StringReader(content)) {
            props.load(reader);
        }
        Map<String, Credential> loaded = new TreeMap<>();
        for (String username : props.stringPropertyNames()) {
            String raw = props.getProperty(username, "").trim();
            loaded.put(username.trim(), parseCredential(username, raw));
        }
        return new AuthManager(loaded);
    }

    public boolean authenticate(String username, String password) {
        if (username == null || password == null) {
            return false;
        }
        Credential cred = credentials.get(username);
        if (cred == null) {
            return false;
        }
        byte[] computed = sha256(cred.salt(), password);
        return MessageDigest.isEqual(cred.expectedHash(), computed);
    }

    public Packet buildStatusPacket(Set<String> onlineUsers) {
        Map<String, Boolean> statuses = new TreeMap<>();
        for (String user : credentials.keySet()) {
            statuses.put(user, onlineUsers.contains(user));
        }
        return Packet.statusList(statuses);
    }

    public static String createEntry(String password) {
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        byte[] hash = sha256(salt, password);
        return HEX.formatHex(salt) + ":" + HEX.formatHex(hash);
    }

    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("Usage: java com.teamchat.server.AuthManager <username> <password>");
            System.exit(1);
        }
        System.out.println(args[0] + "=" + createEntry(args[1]));
    }

    private static Credential parseCredential(String username, String raw) throws IOException {
        String[] parts = raw.split(":", -1);
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw new IOException("Malformed credential entry for user: " + username);
        }
        try {
            return new Credential(HEX.parseHex(parts[0]), HEX.parseHex(parts[1]));
        } catch (IllegalArgumentException err) {
            throw new IOException("Invalid hex encoding for user: " + username, err);
        }
    }

    private static byte[] sha256(byte[] salt, String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt);
            digest.update(password.getBytes(StandardCharsets.UTF_8));
            return digest.digest();
        } catch (NoSuchAlgorithmException err) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", err);
        }
    }
}
