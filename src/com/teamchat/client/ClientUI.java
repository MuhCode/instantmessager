package com.teamchat.client;

import com.teamchat.common.Packet;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;

/**
 * Client launcher. Opens the Swing desktop GUI by default, or runs in
 * terminal mode when passed --cli (useful for quick local/headless tests).
 */
public final class ClientUI {

    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 8080;
    private static final Path DEFAULT_DOWNLOADS = Path.of("downloads");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private ClientUI() {
    }

    public static void main(String[] args) {
        if (Arrays.asList(args).contains("--cli")) {
            new CliRunner(args).run();
            return;
        }
        SwingUtilities.invokeLater(() -> new SwingWindow().start());
    }

    private static String timestamp() {
        return "[" + LocalTime.now().format(TIME_FMT) + "] ";
    }

    private static final class SwingWindow implements ChatClient.ClientListener {

        private static final Color ONLINE_GREEN = new Color(0, 128, 0);
        private static final Color OFFLINE_GRAY = new Color(120, 120, 120);

        private final JFrame frame = new JFrame("TeamChat Instant Messenger");
        private final DefaultListModel<Packet.UserStatus> rosterModel = new DefaultListModel<>();
        private final JList<Packet.UserStatus> rosterList = new JList<>(rosterModel);
        private final JTextArea chatLog = new JTextArea();
        private final JLabel statusLabel = new JLabel("Connected");
        private final JComboBox<String> recipientBox = new JComboBox<>();
        private final JTextField messageField = new JTextField();
        private ChatClient client;

        void start() {
            if (!promptAndLogin()) {
                return;
            }
            buildFrame();
            frame.setVisible(true);
        }

        private boolean promptAndLogin() {
            JTextField host = new JTextField(DEFAULT_HOST);
            JTextField port = new JTextField(String.valueOf(DEFAULT_PORT));
            JTextField user = new JTextField();
            JPasswordField pass = new JPasswordField();
            JPanel panel = new JPanel(new GridLayout(0, 2, 6, 6));
            panel.add(new JLabel("Server Host:")); panel.add(host);
            panel.add(new JLabel("Port:"));        panel.add(port);
            panel.add(new JLabel("Username:"));    panel.add(user);
            panel.add(new JLabel("Password:"));    panel.add(pass);

            while (JOptionPane.showConfirmDialog(
                    null, panel, "TeamChat Login", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
                    == JOptionPane.OK_OPTION) {
                if (tryConnect(host.getText(), port.getText(), user.getText(), new String(pass.getPassword()))) {
                    return true;
                }
            }
            return false;
        }

        private boolean tryConnect(String host, String rawPort, String user, String pass) {
            try {
                ChatClient candidate = new ChatClient(DEFAULT_DOWNLOADS, this);
                candidate.connect(host.trim(), Integer.parseInt(rawPort.trim()));
                ChatClient.LoginResult result = candidate.login(user.trim(), pass);
                if (!result.success()) {
                    candidate.disconnect();
                    JOptionPane.showMessageDialog(null, result.message(), "Login Failed", JOptionPane.ERROR_MESSAGE);
                    return false;
                }
                client = candidate;
                appendLog(result.message());
                return true;
            } catch (IOException | NumberFormatException err) {
                JOptionPane.showMessageDialog(null, "Connection error: " + err.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                return false;
            }
        }

        private void buildFrame() {
            frame.setTitle("TeamChat - " + client.getUsername());
            frame.setSize(780, 520);
            frame.setMinimumSize(new Dimension(600, 400));
            frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    client.disconnect();
                }
            });
            frame.setLayout(new BorderLayout(8, 8));
            frame.add(buildSidebar(), BorderLayout.WEST);
            frame.add(buildCenterPanel(), BorderLayout.CENTER);
            frame.add(buildBottomBar(), BorderLayout.SOUTH);
            frame.setLocationRelativeTo(null);
        }

        private JScrollPane buildSidebar() {
            rosterList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            rosterList.setCellRenderer(new RosterRenderer());
            rosterList.addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting()) {
                    selectClickedRecipient();
                }
            });
            JScrollPane scroll = new JScrollPane(rosterList);
            scroll.setPreferredSize(new Dimension(190, 0));
            scroll.setBorder(BorderFactory.createTitledBorder("Users"));
            return scroll;
        }

        private void selectClickedRecipient() {
            Packet.UserStatus selected = rosterList.getSelectedValue();
            if (selected != null && !selected.username().equals(client.getUsername())) {
                recipientBox.setSelectedItem(selected.username());
            }
        }

        private JPanel buildCenterPanel() {
            chatLog.setEditable(false);
            chatLog.setLineWrap(true);
            chatLog.setWrapStyleWord(true);
            chatLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
            statusLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
            JPanel center = new JPanel(new BorderLayout(4, 4));
            center.add(new JScrollPane(chatLog), BorderLayout.CENTER);
            center.add(statusLabel, BorderLayout.SOUTH);
            return center;
        }

        private JPanel buildBottomBar() {
            JButton sendBtn = new JButton("Send");
            JButton fileBtn = new JButton("Send File...");
            sendBtn.addActionListener(e -> onSendMessage());
            messageField.addActionListener(e -> onSendMessage());
            fileBtn.addActionListener(e -> onSendFile());

            recipientBox.setPreferredSize(new Dimension(120, 28));
            JPanel buttons = new JPanel(new GridLayout(1, 2, 4, 0));
            buttons.add(sendBtn);
            buttons.add(fileBtn);

            JPanel bottom = new JPanel(new BorderLayout(6, 0));
            bottom.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
            bottom.add(recipientBox, BorderLayout.WEST);
            bottom.add(messageField, BorderLayout.CENTER);
            bottom.add(buttons, BorderLayout.EAST);
            return bottom;
        }

        private void onSendMessage() {
            String recipient = (String) recipientBox.getSelectedItem();
            String text = messageField.getText().trim();
            if (recipient == null || text.isEmpty()) {
                return;
            }
            try {
                client.sendChat(recipient, text);
                appendLog("[To " + recipient + "] " + text);
                messageField.setText("");
            } catch (IOException | IllegalArgumentException err) {
                appendLog("[ERROR] " + err.getMessage());
            }
        }

        private void onSendFile() {
            String recipient = (String) recipientBox.getSelectedItem();
            if (recipient == null) {
                JOptionPane.showMessageDialog(frame, "Select a recipient first.");
                return;
            }
            JFileChooser chooser = new JFileChooser();
            if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                Path file = chooser.getSelectedFile().toPath();
                appendLog("[FILE] Sending '" + file.getFileName() + "' to " + recipient + "...");
                client.sendFileAsync(file, recipient);
            }
        }

        private void appendLog(String line) {
            chatLog.append(timestamp() + line + "\n");
            chatLog.setCaretPosition(chatLog.getDocument().getLength());
        }

        @Override
        public void onMessage(String sender, String text) {
            SwingUtilities.invokeLater(() -> appendLog("[From " + sender + "] " + text));
        }

        @Override
        public void onRosterUpdate(List<Packet.UserStatus> users) {
            SwingUtilities.invokeLater(() -> {
                String current = (String) recipientBox.getSelectedItem();
                rosterModel.clear();
                recipientBox.removeAllItems();
                for (Packet.UserStatus user : users) {
                    rosterModel.addElement(user);
                    if (!user.username().equals(client.getUsername())) {
                        recipientBox.addItem(user.username());
                    }
                }
                if (current != null) {
                    recipientBox.setSelectedItem(current);
                }
            });
        }

        @Override
        public void onFileProgress(String id, String name, long transferred, long total, boolean outgoing) {
            int pct = total > 0 ? (int) ((transferred * 100) / total) : 100;
            String dir = outgoing ? "Sending" : "Receiving";
            SwingUtilities.invokeLater(() ->
                    statusLabel.setText(dir + " " + name + ": " + pct + "% (" + transferred + "/" + total + " B)"));
        }

        @Override
        public void onFileReceived(String sender, Path savedFile, long sizeBytes, String sha256Hex) {
            SwingUtilities.invokeLater(() -> {
                statusLabel.setText("Received " + savedFile.getFileName());
                appendLog("[FILE] Received from " + sender + " -> " + savedFile
                        + " (" + sizeBytes + " B, SHA-256: " + sha256Hex.substring(0, 12) + "...)");
            });
        }

        @Override
        public void onFileSent(String recipient, Path sourceFile, long sizeBytes, String sha256Hex) {
            SwingUtilities.invokeLater(() -> {
                statusLabel.setText("Sent " + sourceFile.getFileName());
                appendLog("[FILE] Sent '" + sourceFile.getFileName() + "' to " + recipient
                        + " (" + sizeBytes + " B, SHA-256: " + sha256Hex.substring(0, 12) + "...)");
            });
        }

        @Override
        public void onError(String message) {
            SwingUtilities.invokeLater(() -> appendLog("[SERVER ERROR] " + message));
        }

        @Override
        public void onDisconnect(String reason) {
            SwingUtilities.invokeLater(() -> {
                statusLabel.setText("Disconnected");
                appendLog("[DISCONNECTED] " + reason);
            });
        }

        private static final class RosterRenderer extends DefaultListCellRenderer {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof Packet.UserStatus status) {
                    setText((status.online() ? "[ONLINE]  " : "[OFFLINE] ") + status.username());
                    if (!isSelected) {
                        setForeground(status.online() ? ONLINE_GREEN : OFFLINE_GRAY);
                    }
                }
                return this;
            }
        }
    }

    private static final class CliRunner implements ChatClient.ClientListener {

        private final String[] args;
        private volatile List<Packet.UserStatus> roster = Collections.emptyList();

        CliRunner(String[] args) {
            this.args = args;
        }

        void run() {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(System.in))) {
                String host = getArg("--host", DEFAULT_HOST);
                int port = Integer.parseInt(getArg("--port", String.valueOf(DEFAULT_PORT)));
                Path downloads = Path.of(getArg("--downloads", DEFAULT_DOWNLOADS.toString()));
                ChatClient client = new ChatClient(downloads, this);
                client.connect(host, port);
                ChatClient.LoginResult res = client.login(
                        promptArg("--user", "Username: ", reader),
                        promptArg("--pass", "Password: ", reader));
                if (!res.success()) {
                    System.err.println("Login failed: " + res.message());
                    client.disconnect();
                    return;
                }
                System.out.println(res.message() + "\nCommands: /msg <user> <text> | /send <user> <file> | /users | /quit");
                readCommands(client, reader);
                client.disconnect();
            } catch (IOException | NumberFormatException err) {
                System.err.println("CLI error: " + err.getMessage());
            }
        }

        private void readCommands(ChatClient client, BufferedReader reader) throws IOException {
            String line;
            while (client.isConnected() && (line = reader.readLine()) != null) {
                String cmd = line.trim();
                if ("/quit".equals(cmd)) {
                    return;
                }
                if (!cmd.isEmpty()) {
                    dispatchCommand(client, cmd);
                }
            }
        }

        private void dispatchCommand(ChatClient client, String cmd) throws IOException {
            if ("/users".equals(cmd)) {
                roster.forEach(u -> System.out.println((u.online() ? "[ONLINE]  " : "[OFFLINE] ") + u.username()));
            } else if (cmd.startsWith("/msg ")) {
                String[] p = cmd.split("\\s+", 3);
                if (p.length == 3) client.sendChat(p[1], p[2]);
            } else if (cmd.startsWith("/send ")) {
                String[] p = cmd.split("\\s+", 3);
                if (p.length == 3) client.sendFileAsync(Path.of(p[2]), p[1]);
            } else {
                System.out.println("Unknown command. Use /msg, /send, /users, or /quit.");
            }
        }

        private String getArg(String key, String fallback) {
            for (int i = 0; i < args.length - 1; i++) {
                if (key.equals(args[i])) {
                    return args[i + 1];
                }
            }
            return fallback;
        }

        private String promptArg(String key, String prompt, BufferedReader reader) throws IOException {
            String val = getArg(key, null);
            if (val != null) {
                return val;
            }
            System.out.print(prompt);
            String input = reader.readLine();
            return input == null ? "" : input.trim();
        }

        @Override public void onMessage(String sender, String text) { System.out.println(timestamp() + "[From " + sender + "] " + text); }
        @Override public void onRosterUpdate(List<Packet.UserStatus> users) { roster = users; }
        @Override public void onFileProgress(String id, String name, long t, long tot, boolean out) { }
        @Override public void onFileReceived(String s, Path f, long b, String h) { System.out.println(timestamp() + "[FILE] Received from " + s + " -> " + f + " (" + b + " B)"); }
        @Override public void onFileSent(String r, Path f, long b, String h) { System.out.println(timestamp() + "[FILE] Sent '" + f.getFileName() + "' to " + r + " (" + b + " B)"); }
        @Override public void onError(String msg) { System.err.println(timestamp() + "[ERROR] " + msg); }
        @Override public void onDisconnect(String reason) { System.out.println(timestamp() + "[DISCONNECTED] " + reason); }
    }
}
