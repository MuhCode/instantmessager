package com.teamchat.server;

import java.nio.file.Path;

/**
 * Server startup settings loaded from CLI flags (--port, --users),
 * environment variables (CHAT_PORT, CHAT_USERS_FILE), or built-in defaults.
 */
public record ServerConfig(int port, Path usersFile) {

    public static final int DEFAULT_PORT = 8080;
    public static final String DEFAULT_USERS_FILE = "users.properties";
    public static final String ENV_PORT = "CHAT_PORT";
    public static final String ENV_USERS_FILE = "CHAT_USERS_FILE";

    public ServerConfig {
        // Port 0 is allowed here so tests can ask the OS for an ephemeral port.
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("Port must be between 0 and 65535: " + port);
        }
        if (usersFile == null) {
            throw new IllegalArgumentException("usersFile must not be null");
        }
    }

    public static ServerConfig fromArgs(String[] args) {
        int port = parseEnvPort();
        String usersPath = System.getenv(ENV_USERS_FILE);
        if (usersPath == null || usersPath.isBlank()) {
            usersPath = DEFAULT_USERS_FILE;
        }
        for (int i = 0; i < args.length; i++) {
            if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = parsePort(args[++i]);
            } else if ("--users".equals(args[i]) && i + 1 < args.length) {
                usersPath = args[++i];
            }
        }
        return new ServerConfig(port, Path.of(usersPath));
    }

    private static int parseEnvPort() {
        String raw = System.getenv(ENV_PORT);
        if (raw == null || raw.isBlank()) {
            return DEFAULT_PORT;
        }
        return parsePort(raw);
    }

    private static int parsePort(String raw) {
        try {
            int parsed = Integer.parseInt(raw.trim());
            if (parsed < 1 || parsed > 65_535) {
                throw new IllegalArgumentException("Port out of range (1-65535): " + parsed);
            }
            return parsed;
        } catch (NumberFormatException err) {
            throw new IllegalArgumentException("Invalid port value: " + raw, err);
        }
    }
}
