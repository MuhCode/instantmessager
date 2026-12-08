package com.teamchat.client;

import com.teamchat.common.Packet;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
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
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;
import javax.swing.border.Border;
import javax.swing.text.BadLocationException;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

/**
 * Client launcher. Opens the dark-mode Swing desktop GUI by default, or runs
 * in terminal mode when passed --cli (useful for quick local/headless tests).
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
        SwingUtilities.invokeLater(() -> {
            applyCrossPlatformLaf();
            new SwingWindow().start();
        });
    }

    // Cross-platform Metal LAF lets custom dark button/bar colors render consistently on Windows & macOS.
    private static void applyCrossPlatformLaf() {
        try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (ClassNotFoundException | InstantiationException
                | IllegalAccessException | UnsupportedLookAndFeelException ignored) {
            // Fall back to default look-and-feel if unavailable.
        }
    }

    private static String timestamp() {
        return "[" + LocalTime.now().format(TIME_FMT) + "] ";
    }

    private static final class Theme {
        static final Color BG_DARKEST = new Color(30, 31, 34);
        static final Color BG_DARK = new Color(43, 45, 49);
        static final Color BG_MAIN = new Color(49, 51, 56);
        static final Color BG_SELECT = new Color(64, 66, 73);
        static final Color BORDER = new Color(63, 65, 71);
        static final Color TEXT_PRIMARY = new Color(242, 243, 245);
        static final Color TEXT_MUTED = new Color(148, 155, 164);
        static final Color ACCENT_BLUE = new Color(88, 101, 242);
        static final Color ACCENT_GREEN = new Color(35, 165, 90);
        static final Color ACCENT_AMBER = new Color(240, 178, 50);
        static final Color ACCENT_RED = new Color(242, 63, 66);

        static final Font UI_FONT = new Font("SansSerif", Font.PLAIN, 13);
        static final Font UI_BOLD = new Font("SansSerif", Font.BOLD, 13);
        static final Font TITLE_FONT = new Font("SansSerif", Font.BOLD, 17);
        static final Font SMALL_BOLD = new Font("SansSerif", Font.BOLD, 11);

        static Border inputBorder() {
            return BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(BORDER, 1),
                    BorderFactory.createEmptyBorder(6, 10, 6, 10));
        }

        static void styleField(JTextField field) {
            field.setBackground(BG_DARKEST);
            field.setForeground(TEXT_PRIMARY);
            field.setCaretColor(TEXT_PRIMARY);
            field.setFont(UI_FONT);
            field.setBorder(inputBorder());
        }

        static JButton createButton(String text, Color bg) {
            JButton btn = new JButton(text);
            btn.setBackground(bg);
            btn.setForeground(TEXT_PRIMARY);
            btn.setFont(UI_BOLD);
            btn.setFocusPainted(false);
            btn.setBorderPainted(false);
            btn.setOpaque(true);
            btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            btn.setBorder(BorderFactory.createEmptyBorder(8, 14, 8, 14));
            return btn;
        }
    }

    private static final class SwingWindow implements ChatClient.ClientListener {

        private final JFrame frame = new JFrame("TeamChat");
        private final DefaultListModel<Packet.UserStatus> rosterModel = new DefaultListModel<>();
        private final JList<Packet.UserStatus> rosterList = new JList<>(rosterModel);
        private final JTextPane chatPane = new JTextPane();
        private final JLabel headerUserLabel = new JLabel();
        private final JLabel headerServerLabel = new JLabel();
        private final JLabel headerOnlineLabel = new JLabel("0 online");
        private final JLabel statusLabel = new JLabel("Ready");
        private final JProgressBar transferBar = new JProgressBar(0, 100);
        private final JComboBox<String> recipientBox = new JComboBox<>();
        private final JTextField messageField = new JTextField();

        private ChatClient client;
        private String connectedEndpoint = "";

        void start() {
            LoginDialog dialog = new LoginDialog(this);
            dialog.setVisible(true);
            if (dialog.authenticatedClient == null) {
                return;
            }
            this.client = dialog.authenticatedClient;
            this.connectedEndpoint = dialog.endpoint;
            initStyles();
            buildFrame();
            appendStyled("SYSTEM", dialog.welcomeMessage, Theme.TEXT_MUTED, true);
            frame.setVisible(true);
            messageField.requestFocusInWindow();
        }

        private void initStyles() {
            StyledDocument doc = chatPane.getStyledDocument();
            addStyle(doc, "TIME", Theme.TEXT_MUTED, false, false);
            addStyle(doc, "TEXT", Theme.TEXT_PRIMARY, false, false);
            addStyle(doc, "OUT", Theme.ACCENT_BLUE, true, false);
            addStyle(doc, "IN", Theme.ACCENT_GREEN, true, false);
            addStyle(doc, "FILE", Theme.ACCENT_AMBER, true, false);
            addStyle(doc, "ERR", Theme.ACCENT_RED, true, false);
            addStyle(doc, "SYS", Theme.TEXT_MUTED, false, true);
        }

        private void addStyle(StyledDocument doc, String name, Color color, boolean bold, boolean italic) {
            Style style = doc.addStyle(name, null);
            StyleConstants.setForeground(style, color);
            StyleConstants.setBold(style, bold);
            StyleConstants.setItalic(style, italic);
            StyleConstants.setFontFamily(style, "SansSerif");
            StyleConstants.setFontSize(style, 13);
        }

        private void buildFrame() {
            frame.setTitle("TeamChat — " + client.getUsername());
            frame.setSize(860, 560);
            frame.setMinimumSize(new Dimension(660, 440));
            frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            frame.getContentPane().setBackground(Theme.BG_DARKEST);
            frame.setLayout(new BorderLayout());
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    client.disconnect();
                }
            });
            frame.add(buildHeaderBar(), BorderLayout.NORTH);
            frame.add(buildSidebar(), BorderLayout.WEST);
            frame.add(buildCenterPanel(), BorderLayout.CENTER);
            frame.setLocationRelativeTo(null);
        }

        private JPanel buildHeaderBar() {
            JPanel header = new JPanel(new BorderLayout(12, 0));
            header.setBackground(Theme.BG_DARKEST);
            header.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER),
                    BorderFactory.createEmptyBorder(10, 16, 10, 16)));

            JLabel title = new JLabel("TeamChat");
            title.setFont(Theme.TITLE_FONT);
            title.setForeground(Theme.TEXT_PRIMARY);

            headerUserLabel.setText("● " + client.getUsername());
            headerUserLabel.setFont(Theme.UI_BOLD);
            headerUserLabel.setForeground(Theme.ACCENT_GREEN);

            headerServerLabel.setText("Server: " + connectedEndpoint);
            headerServerLabel.setFont(Theme.UI_FONT);
            headerServerLabel.setForeground(Theme.TEXT_MUTED);

            headerOnlineLabel.setFont(Theme.UI_BOLD);
            headerOnlineLabel.setForeground(Theme.TEXT_PRIMARY);

            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 0));
            right.setOpaque(false);
            right.add(headerServerLabel);
            right.add(headerOnlineLabel);
            right.add(headerUserLabel);

            header.add(title, BorderLayout.WEST);
            header.add(right, BorderLayout.EAST);
            return header;
        }

        private JPanel buildSidebar() {
            JPanel sidebar = new JPanel(new BorderLayout(0, 6));
            sidebar.setPreferredSize(new Dimension(210, 0));
            sidebar.setBackground(Theme.BG_DARK);
            sidebar.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.BORDER));

            JLabel label = new JLabel("DIRECT MESSAGES");
            label.setFont(Theme.SMALL_BOLD);
            label.setForeground(Theme.TEXT_MUTED);
            label.setBorder(BorderFactory.createEmptyBorder(12, 14, 4, 14));

            rosterList.setBackground(Theme.BG_DARK);
            rosterList.setSelectionBackground(Theme.BG_SELECT);
            rosterList.setSelectionForeground(Theme.TEXT_PRIMARY);
            rosterList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            rosterList.setCellRenderer(new RosterRenderer(client.getUsername()));
            rosterList.addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting()) {
                    selectClickedRecipient();
                }
            });

            JScrollPane scroll = new JScrollPane(rosterList);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getViewport().setBackground(Theme.BG_DARK);

            sidebar.add(label, BorderLayout.NORTH);
            sidebar.add(scroll, BorderLayout.CENTER);
            return sidebar;
        }

        private void selectClickedRecipient() {
            Packet.UserStatus selected = rosterList.getSelectedValue();
            if (selected != null && !selected.username().equals(client.getUsername())) {
                recipientBox.setSelectedItem(selected.username());
            }
        }

        private JPanel buildCenterPanel() {
            chatPane.setEditable(false);
            chatPane.setBackground(Theme.BG_MAIN);
            chatPane.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));

            JScrollPane scroll = new JScrollPane(chatPane);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getViewport().setBackground(Theme.BG_MAIN);

            JPanel southStack = new JPanel(new BorderLayout());
            southStack.setBackground(Theme.BG_DARK);
            southStack.add(buildStatusBar(), BorderLayout.NORTH);
            southStack.add(buildInputBar(), BorderLayout.SOUTH);

            JPanel center = new JPanel(new BorderLayout());
            center.setBackground(Theme.BG_MAIN);
            center.add(scroll, BorderLayout.CENTER);
            center.add(southStack, BorderLayout.SOUTH);
            return center;
        }

        private JPanel buildStatusBar() {
            JPanel bar = new JPanel(new BorderLayout(10, 0));
            bar.setBackground(Theme.BG_DARK);
            bar.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER),
                    BorderFactory.createEmptyBorder(6, 12, 4, 12)));

            statusLabel.setFont(Theme.SMALL_BOLD);
            statusLabel.setForeground(Theme.TEXT_MUTED);

            transferBar.setPreferredSize(new Dimension(180, 16));
            transferBar.setBackground(Theme.BG_DARKEST);
            transferBar.setForeground(Theme.ACCENT_BLUE);
            transferBar.setBorder(BorderFactory.createLineBorder(Theme.BORDER, 1));
            transferBar.setStringPainted(true);
            transferBar.setString("");
            transferBar.setVisible(false);

            bar.add(statusLabel, BorderLayout.WEST);
            bar.add(transferBar, BorderLayout.EAST);
            return bar;
        }

        private JPanel buildInputBar() {
            recipientBox.setPreferredSize(new Dimension(125, 34));
            recipientBox.setBackground(Theme.BG_DARKEST);
            recipientBox.setForeground(Theme.TEXT_PRIMARY);
            recipientBox.setFont(Theme.UI_BOLD);

            Theme.styleField(messageField);
            messageField.addActionListener(e -> onSendMessage());

            JButton sendBtn = Theme.createButton("Send", Theme.ACCENT_BLUE);
            JButton fileBtn = Theme.createButton("Send File", Theme.BG_SELECT);
            sendBtn.addActionListener(e -> onSendMessage());
            fileBtn.addActionListener(e -> onSendFile());

            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            buttons.setOpaque(false);
            buttons.add(sendBtn);
            buttons.add(fileBtn);

            JPanel bar = new JPanel(new BorderLayout(8, 0));
            bar.setBackground(Theme.BG_DARK);
            bar.setBorder(BorderFactory.createEmptyBorder(6, 12, 12, 12));
            bar.add(recipientBox, BorderLayout.WEST);
            bar.add(messageField, BorderLayout.CENTER);
            bar.add(buttons, BorderLayout.EAST);
            return bar;
        }

        private void onSendMessage() {
            String recipient = (String) recipientBox.getSelectedItem();
            String text = messageField.getText().trim();
            if (recipient == null || text.isEmpty()) {
                return;
            }
            try {
                client.sendChat(recipient, text);
                appendTagLine("OUT", "You -> " + recipient + ": ", text);
                messageField.setText("");
            } catch (IOException | IllegalArgumentException err) {
                appendTagLine("ERR", "[ERROR] ", err.getMessage());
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
                appendTagLine("FILE", "[FILE] ", "Sending '" + file.getFileName() + "' to " + recipient + "...");
                client.sendFileAsync(file, recipient);
            }
        }

        private void appendTagLine(String tagStyle, String tag, String body) {
            StyledDocument doc = chatPane.getStyledDocument();
            try {
                doc.insertString(doc.getLength(), timestamp(), doc.getStyle("TIME"));
                doc.insertString(doc.getLength(), tag, doc.getStyle(tagStyle));
                doc.insertString(doc.getLength(), body + "\n", doc.getStyle("TEXT"));
                chatPane.setCaretPosition(doc.getLength());
            } catch (BadLocationException ignored) {
                // Inserting at doc.getLength() is always a valid offset.
            }
        }

        private void appendStyled(String tag, String text, Color ignoredColor, boolean system) {
            StyledDocument doc = chatPane.getStyledDocument();
            try {
                doc.insertString(doc.getLength(), timestamp(), doc.getStyle("TIME"));
                doc.insertString(doc.getLength(), text + "\n", doc.getStyle(system ? "SYS" : tag));
                chatPane.setCaretPosition(doc.getLength());
            } catch (BadLocationException ignored) {
                // Inserting at doc.getLength() is always a valid offset.
            }
        }

        @Override
        public void onMessage(String sender, String text) {
            SwingUtilities.invokeLater(() -> appendTagLine("IN", sender + ": ", text));
        }

        @Override
        public void onRosterUpdate(List<Packet.UserStatus> users) {
            SwingUtilities.invokeLater(() -> {
                String current = (String) recipientBox.getSelectedItem();
                rosterModel.clear();
                recipientBox.removeAllItems();
                int onlineCount = 0;
                for (Packet.UserStatus user : users) {
                    if (user.online()) {
                        onlineCount++;
                    }
                    rosterModel.addElement(user);
                    if (!user.username().equals(client.getUsername())) {
                        recipientBox.addItem(user.username());
                    }
                }
                headerOnlineLabel.setText(onlineCount + " / " + users.size() + " online");
                if (current != null) {
                    recipientBox.setSelectedItem(current);
                }
            });
        }

        @Override
        public void onFileProgress(String id, String name, long transferred, long total, boolean outgoing) {
            int pct = total > 0 ? (int) ((transferred * 100) / total) : 100;
            String dir = outgoing ? "Sending " : "Receiving ";
            SwingUtilities.invokeLater(() -> {
                statusLabel.setText(dir + name + " (" + transferred + "/" + total + " B)");
                transferBar.setVisible(true);
                transferBar.setValue(pct);
                transferBar.setString(pct + "%");
            });
        }

        @Override
        public void onFileReceived(String sender, Path savedFile, long sizeBytes, String sha256Hex) {
            SwingUtilities.invokeLater(() -> {
                transferBar.setValue(100);
                transferBar.setString("Verified");
                statusLabel.setText("Saved " + savedFile.getFileName());
                appendTagLine("FILE", "[FILE] ", "Received from " + sender + " -> " + savedFile
                        + " (" + sizeBytes + " B, SHA-256: " + sha256Hex.substring(0, 12) + "...)");
            });
        }

        @Override
        public void onFileSent(String recipient, Path sourceFile, long sizeBytes, String sha256Hex) {
            SwingUtilities.invokeLater(() -> {
                transferBar.setValue(100);
                transferBar.setString("Sent");
                statusLabel.setText("Sent " + sourceFile.getFileName());
                appendTagLine("FILE", "[FILE] ", "Sent '" + sourceFile.getFileName() + "' to " + recipient
                        + " (" + sizeBytes + " B, SHA-256: " + sha256Hex.substring(0, 12) + "...)");
            });
        }

        @Override
        public void onError(String message) {
            SwingUtilities.invokeLater(() -> {
                transferBar.setVisible(false);
                appendTagLine("ERR", "[SERVER ERROR] ", message);
            });
        }

        @Override
        public void onDisconnect(String reason) {
            SwingUtilities.invokeLater(() -> {
                headerUserLabel.setForeground(Theme.ACCENT_RED);
                statusLabel.setText("Disconnected");
                transferBar.setVisible(false);
                appendTagLine("ERR", "[DISCONNECTED] ", reason);
            });
        }

        private static final class RosterRenderer extends DefaultListCellRenderer {
            private static final long serialVersionUID = 1L;
            private final String selfUsername;

            RosterRenderer(String selfUsername) {
                this.selfUsername = selfUsername;
            }

            @Override
            public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                setBorder(BorderFactory.createEmptyBorder(7, 14, 7, 10));
                setFont(Theme.UI_BOLD);
                if (value instanceof Packet.UserStatus status) {
                    String dot = status.online() ? "●  " : "○  ";
                    String suffix = status.username().equals(selfUsername) ? " (you)" : "";
                    setText(dot + status.username() + suffix);
                    setForeground(status.online() ? Theme.ACCENT_GREEN : Theme.TEXT_MUTED);
                    setBackground(isSelected ? Theme.BG_SELECT : Theme.BG_DARK);
                }
                return this;
            }
        }
    }

    private static final class LoginDialog extends JDialog {
        private static final long serialVersionUID = 1L;

        private final transient ChatClient.ClientListener listener;
        private final JTextField hostField = new JTextField(DEFAULT_HOST);
        private final JTextField portField = new JTextField(String.valueOf(DEFAULT_PORT));
        private final JTextField userField = new JTextField();
        private final JPasswordField passField = new JPasswordField();
        private final JLabel errorLabel = new JLabel(" ");

        transient ChatClient authenticatedClient;
        String welcomeMessage = "";
        String endpoint = "";

        LoginDialog(ChatClient.ClientListener listener) {
            super((JFrame) null, "TeamChat — Sign In", true);
            this.listener = listener;
            buildUi();
        }

        private void buildUi() {
            setSize(390, 390);
            setResizable(false);
            setLocationRelativeTo(null);
            setDefaultCloseOperation(DISPOSE_ON_CLOSE);

            JPanel root = new JPanel(new GridBagLayout());
            root.setBackground(Theme.BG_DARKEST);
            root.setBorder(BorderFactory.createEmptyBorder(22, 26, 22, 26));
            GridBagConstraints g = new GridBagConstraints();
            g.fill = GridBagConstraints.HORIZONTAL;
            g.weightx = 1.0;
            g.gridx = 0;

            JLabel title = new JLabel("TeamChat");
            title.setFont(new Font("SansSerif", Font.BOLD, 22));
            title.setForeground(Theme.TEXT_PRIMARY);
            g.gridy = 0;
            g.insets = new Insets(0, 0, 2, 0);
            root.add(title, g);

            JLabel subtitle = new JLabel("Connect to your Java Instant Messenger server");
            subtitle.setFont(Theme.UI_FONT);
            subtitle.setForeground(Theme.TEXT_MUTED);
            g.gridy = 1;
            g.insets = new Insets(0, 0, 14, 0);
            root.add(subtitle, g);

            addLabeledField(root, g, 2, "SERVER HOST", hostField);
            addLabeledField(root, g, 4, "PORT", portField);
            addLabeledField(root, g, 6, "USERNAME", userField);
            addLabeledField(root, g, 8, "PASSWORD", passField);

            errorLabel.setFont(Theme.SMALL_BOLD);
            errorLabel.setForeground(Theme.ACCENT_RED);
            g.gridy = 10;
            g.insets = new Insets(4, 0, 8, 0);
            root.add(errorLabel, g);

            JButton loginBtn = Theme.createButton("Connect & Sign In", Theme.ACCENT_BLUE);
            loginBtn.addActionListener(e -> attemptLogin());
            getRootPane().setDefaultButton(loginBtn);
            g.gridy = 11;
            g.insets = new Insets(2, 0, 0, 0);
            root.add(loginBtn, g);

            setContentPane(root);
        }

        private void addLabeledField(JPanel root, GridBagConstraints g, int row, String labelText, JTextField field) {
            JLabel label = new JLabel(labelText);
            label.setFont(Theme.SMALL_BOLD);
            label.setForeground(Theme.TEXT_MUTED);
            g.gridy = row;
            g.insets = new Insets(4, 0, 2, 0);
            root.add(label, g);

            Theme.styleField(field);
            g.gridy = row + 1;
            g.insets = new Insets(0, 0, 4, 0);
            root.add(field, g);
        }

        private void attemptLogin() {
            String host = hostField.getText().trim();
            String user = userField.getText().trim();
            String pass = new String(passField.getPassword());
            try {
                int port = Integer.parseInt(portField.getText().trim());
                ChatClient candidate = new ChatClient(DEFAULT_DOWNLOADS, listener);
                candidate.connect(host, port);
                ChatClient.LoginResult result = candidate.login(user, pass);
                if (!result.success()) {
                    candidate.disconnect();
                    errorLabel.setText(result.message());
                    return;
                }
                authenticatedClient = candidate;
                welcomeMessage = result.message();
                endpoint = host + ":" + port;
                dispose();
            } catch (IOException | NumberFormatException err) {
                errorLabel.setText("Connection error: " + err.getMessage());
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
