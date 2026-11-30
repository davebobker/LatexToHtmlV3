
package main;

import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.io.*;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;

import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.FontUIResource;

import dsb.io5.*;
import dsb.swing.*;

public final class LatexToHtmlV3 {

    private static final String APP_NAME = "LatexToHtmlV3";
    private static LatexToHtmlV3 current;

    private JFrame frame;
    private JTextArea log;
    private JLabel projectLabel;

    private Path[] files = new Path[0];
    private MethodHandle keyDown;
    private boolean keysUnavailable;
    private Path outputDir;
    private Path configDir;
    private final HashMap<String, String[]> symbolTable = new HashMap<>();
    private String host = "";
    private String fontPath = "";

    private final Path settingsFile = Path.of(
        Misc.getMaiasoftDir(),
        APP_NAME,
        "settings.json"
    );

    private LatexToHtmlV3() { }

    DropAction da = new DropAction() {
        public void post(int code, Object val) {
            File[] dropped = (File[]) val;
            if (dropped == null) return;
            boolean add = false;
            try {
                if (!keysUnavailable && keyDown == null) {
                    keyDown = Linker.nativeLinker().downcallHandle(
                        SymbolLookup.libraryLookup(
                            System.mapLibraryName("user32"), Arena.global())
                            .findOrThrow("GetAsyncKeyState"),
                        FunctionDescriptor.of(
                            ValueLayout.JAVA_SHORT, ValueLayout.JAVA_INT));
                }
                if (!keysUnavailable) {
                    add = ((short) keyDown.invokeExact(Misc.CTRLKEY) & 0x8000) != 0;
                }
            } catch (Throwable ex) {
                keysUnavailable = true;
                report(ex);
            }
            final boolean append = add;
            Path[] incoming = Arrays.stream(dropped)
                .map(File::toPath)
                .toArray(Path[]::new);
            if (append) {
                Path[] combined = Arrays.copyOf(
                    files, files.length + incoming.length);
                System.arraycopy(
                    incoming, 0, combined, files.length, incoming.length);
                files = combined;
            } else {
                files = incoming;
            }
            int count = files.length;

            SwingUtilities.invokeLater(() -> {
                if (!append) log.setText("");
                for (Path path : incoming) append(path.toString());
                projectLabel.setText(
                    " " + count + " item(s) selected"
                );
            });
        }
    };

    public static void main(String[] args) {
        Thread.setDefaultUncaughtExceptionHandler(
            (thread, error) -> report(error)
        );

        try {
            launch();
        } catch (Throwable error) {
            report(error);
        }
    }

    public static void launch() throws Exception {
        current = new LatexToHtmlV3();
        current.uiInit();
    }

    private void start() {
        try {
            String appDir = Misc.getAppdir("LatexToHtml");
        } catch (Exception ex) {
            Misc.alert(ex);
        }

        try {
            readSettings();
        } catch (IOException ex) {
            report(ex);
        }

        String symbolStatus = "Symbol table: config folder is not set.";
        if (configDir != null) {
            Path tableFile = configDir.resolve("symbol-table.tsv");
            try {
                if (!Files.isRegularFile(tableFile)) {
                    symbolStatus = "Symbol table not found: " + tableFile;
                } else {
                    String table = Files.readString(
                        tableFile, StandardCharsets.UTF_8);
                    if (table.startsWith("\uFEFF")) table = table.substring(1);
                    String[] rows = table.split("\\R");
                    for (String row : rows) {
                        if (row.isBlank()) continue;
                        int tab = row.indexOf('\t');
                        if (tab <= 0) continue;
                        String code = row.substring(0, tab).trim();
                        String unicode = row.substring(tab + 1).trim();
                        int extra = unicode.indexOf('\t');
                        if (extra >= 0) unicode = unicode.substring(0, extra).trim();
                        if (unicode.length() > 2
                                && (unicode.charAt(0) == 'U' || unicode.charAt(0) == 'u')
                                && unicode.charAt(1) == '+') {
                            unicode = unicode.substring(2);
                        }
                        boolean hex = !unicode.isEmpty();
                        for (int k = 0; k < unicode.length() && hex; k++) {
                            char ch = unicode.charAt(k);
                            hex = (ch >= '0' && ch <= '9')
                                || (ch >= 'A' && ch <= 'F')
                                || (ch >= 'a' && ch <= 'f');
                        }
                        if (code.isEmpty() || !hex) continue;
                        symbolTable.put(code, new String[] { unicode, "" });
                    }
                    symbolStatus = "Symbol table: "
                        + symbolTable.size() + " commands.";
                }
            } catch (IOException ex) {
                report(ex);
                symbolStatus = "Symbol table: " + ex.getMessage();
            }
        }

        Glob.initRenderers();
        append(
            "LatexToHtmlV3 ready. Select Test > Create Symbol Table."
        );
        append(symbolStatus);
    }

    private void uiInit() throws Exception {
        if (System.getProperty("sun.java2d.uiScale") == null) {
            String home = Misc.getMaiasoftDir();
            if (home != null && !home.isBlank()) {
                HashMap<?, ?> scaleSettings = Misc.readIni(
                    Path.of(home, "ui.conf").toString(), "\n", "="
                );
                Object scale = scaleSettings.get("dsb.scale");
                if (scale != null && !scale.toString().isBlank()) {
                    System.setProperty(
                        "sun.java2d.uiScale",
                        scale.toString().trim()
                    );
                }
            }
        }

        try {
            String home = Misc.getMaiasoftDir();
            if (home != null && !home.isBlank()) {
                HashMap<?, ?> settings = Misc.readIni(
                    Path.of(home, "ui.conf").toString(), "\n", "="
                );
                Object configuredFace = settings.get("font");
                String face = configuredFace == null
                    ? "Arial" : configuredFace.toString().trim();
                Object configuredSize = settings.get("fontsize");
                int size = configuredSize == null
                    ? 16 : Integer.parseInt(configuredSize.toString().trim());
                if (size <= 0) {
                    throw new IllegalArgumentException("Invalid fontsize: " + size);
                }
                Font uiFont = new FontUIResource(face, Font.PLAIN, size);
                Enumeration<?> keys = UIManager.getDefaults().keys();
                while (keys.hasMoreElements()) {
                    Object key = keys.nextElement();
                    if (UIManager.get(key) instanceof Font) {
                        UIManager.put(key, uiFont);
                    }
                }
            }
        } catch (Exception ex) {
            report(ex);
        }

        frame = new JFrame(APP_NAME);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        JMenuBar bar = new JMenuBar();
        JMenu file = new JMenu("File");
        JMenuItem convert = new JMenuItem("Convert");
        convert.addActionListener(e -> convert(false));
        file.add(convert);

        JMenuItem mnuItmPreproc = new JMenuItem("Preprocess only");
        mnuItmPreproc.addActionListener(e -> convert(true));
        file.add(mnuItmPreproc);

        JMenuItem settings = new JMenuItem("Settings...");
        settings.addActionListener(e -> settings());
        file.add(settings);

        JMenuItem exit = new JMenuItem("Exit");
        exit.addActionListener(e -> exit());
        file.addSeparator();
       
        
        file.add(exit);
        bar.add(file);

        JMenu test = new JMenu("Test");
        JMenuItem mnuItemCreateSymbolTable = new JMenuItem("Create Symbol Table");
        mnuItemCreateSymbolTable.addActionListener(e -> createSymbolTable());
        JMenuItem mnuItemCreateDefinitionIndex = new JMenuItem("Create Definition Index");
        mnuItemCreateDefinitionIndex.addActionListener(e -> createDefinitionIndex());
        JMenuItem clearLog = new JMenuItem("Clear log");
        clearLog.addActionListener(e -> clearLog());
        test.add(mnuItemCreateSymbolTable);
        test.add(mnuItemCreateDefinitionIndex);
        test.add(clearLog);
        bar.add(test);
        frame.setJMenuBar(bar);

        projectLabel = new JLabel(" No project selected");
        log = new JTextArea(24, 80);
        Misc.setDropAction(log, da);
        log.setEditable(false);
        log.setLineWrap(true);
        log.setWrapStyleWord(true);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 16));
        log.setMargin(new Insets(8, 8, 8, 8));
        try {
            readSettings();
        } catch (IOException ex) {
            report(ex);
        }

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(new EmptyBorder(12, 12, 12, 12));
        content.add(projectLabel, BorderLayout.NORTH);
        content.add(new JScrollPane(log), BorderLayout.CENTER);
        frame.add(content);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private void convert(boolean preprocessOnly) {
        if (files.length != 1 || !Files.isRegularFile(files[0])) {
            append("Drop the main TeX file first.");
            return;
        }
        log.setText("");
        Path main = files[0].toAbsolutePath();
        Path parent = main.getParent();
        if (parent == null) {
            append("TeX file has no parent");
            return;
        }
        try {
            Files.deleteIfExists(parent.resolve("workarea").resolve("output.html"));
        } catch (IOException ex) {
            append("Cannot delete output.html");
            append(ex.toString());
            return;
        }
        PreProcess.run(main.toString());
        log.setText(PreProcess.logText);
        if (PreProcess.logText.contains("*** conversion aborted ***")) {
            log.setCaretPosition(log.getDocument().getLength());
            return;
        }

        if(preprocessOnly) return;

        String html = Convert.html(main.toString());
        LinkedHashSet<String> unknown = new LinkedHashSet<>();
        String failure = null;
        for (Object item : Convert.diagnostics) {
            HashMap row = (HashMap) item;
            String code = String.valueOf(row.get("code"));
            if ("UNKNOWN_COMMAND".equals(code) || "UNKNOWN_ENV".equals(code)) {
                Object command = row.get("command");
                if (command != null) unknown.add(String.valueOf(command));
            } else if (html == null && failure == null
                    && "error".equals(String.valueOf(row.get("severity"))))
                failure = String.valueOf(row.get("message"));
        }
        StringBuilder listed = new StringBuilder("unknown commands:");
        for (String command : unknown) listed.append(' ').append(command);
        append(listed.toString());
        StringBuilder file = new StringBuilder(PreProcess.logText);
        file.append(listed).append('\n');
        for (Object item : Convert.diagnostics) {
            HashMap row = (HashMap) item;
            String line = row.get("severity") + " " + row.get("code") + " "
                    + row.get("command") + " " + row.get("message");
            append(line);
            file.append(line).append('\n');
        }
        if (html != null) {
            String output = parent.resolve("workarea").resolve("output.html").toAbsolutePath().toString();
            append(output);
            file.append(output).append('\n');
        } else {
            if (failure != null) {
                append(failure);
                file.append(failure).append('\n');
            }
            append("conversion failed");
            file.append("conversion failed\n");
        }
        try {
            Files.writeString(parent.resolve("workarea").resolve("process.log"), file.toString());
        } catch (IOException ex) {
            append("Cannot write process.log");
            append(ex.toString());
        }
        log.setCaretPosition(log.getDocument().getLength());
    }

    private void exit() {
        frame.dispose();
    }

    private void createDefinitionIndex() {
        Path[] selected = files.clone();
        try {
            append(CreateDefinitionIndex.run(selected));
        } catch (Exception ex) {
            report(ex);
        }
    }

    private void createSymbolTable() {
        String dsl = "txt:tex:Tex symbol table;txt:fontpath:Path to maths font";
        try {
            HashMap input = InputBox.getInput(dsl, null, null);
            if (input == null) return;
            Path texFile = pathOrNull((String) input.get("tex"));
            Path fontFile = pathOrNull((String) input.get("fontpath"));
            CreateSymbolTable.run(texFile, fontFile, outputDir);
        } catch (Exception ex) {
            report(ex);
        }
    }

    private void clearLog() {
        log.setText("");
    }

    private void chooseProject() {

    }

    private void settings() {
        HashMap def = new HashMap();

        def.put(
            "outdir",
            outputDir == null ? "" : outputDir.toString()
        );
        def.put(
            "configdir",
            configDir == null ? "" : configDir.toString()
        );
        def.put("host", host);
        def.put("fontpath", fontPath);

        String dsl = "txt:outdir:Output folder;"
            + "txt: configdir:Config folder;"
            + "txt:host:Host;"
            + "txt:fontpath:Font path";

        try {
            HashMap input = InputBox.getInput(
                dsl, def, null
            );
            if(input==null)return;
            outputDir = pathOrNull(
                (String) input.get("outdir")
            );
            configDir = pathOrNull(
                (String) input.get("configdir")
            );
            host = (String) input.get("host");
            fontPath = (String) input.get("fontpath");

            writeSettings();
            append("Settings saved: " + settingsFile);

        } catch (Exception ex) {
            report(ex);
        }
    }

    private static Path pathOrNull(String value) {
        return value == null || value.isBlank()
            ? null
            : Path.of(value.trim())
                .toAbsolutePath()
                .normalize();
    }

    private void readSettings() throws IOException {
        if (!Files.isRegularFile(settingsFile)) return;

        String json = Files.readString(
            settingsFile,
            StandardCharsets.UTF_8
        );

        outputDir = pathOrNull(
            jsonString(json, "outputDir")
        );
        configDir = pathOrNull(
            jsonString(json, "configDir")
        );
        host = jsonString(json, "host");
        fontPath = jsonString(json, "fontPath");
    }

    private void writeSettings() throws IOException {
        Files.createDirectories(
            settingsFile.getParent()
        );

        String json = "{\n"
            + "  \"outputDir\": \""
            + escape(
                outputDir == null
                    ? "" : outputDir.toString()
            )
            + "\",\n"
            + "  \"configDir\": \""
            + escape(
                configDir == null
                    ? "" : configDir.toString()
            )
            + "\",\n"
            + "  \"host\": \""
            + escape(host)
            + "\",\n"
            + "  \"fontPath\": \""
            + escape(fontPath)
            + "\"\n"
            + "}";

        Files.writeString(
            settingsFile,
            json,
            StandardCharsets.UTF_8
        );
    }

    private static String escape(String value) {
        return value==null?"":value.replace("\\", "\\\\")
            .replace("\"", "\\\"");
    }

    private static String jsonString(
        String json, String key
    ) {
        String marker = "\"" + key + "\"";
        int at = json.indexOf(marker);

        if (at < 0) return "";

        int colon = json.indexOf(
            ':', at + marker.length()
        );
        int quote = colon < 0
            ? -1
            : json.indexOf('"', colon + 1);

        if (quote < 0) return "";

        StringBuilder result = new StringBuilder();

        for (int i = quote + 1;
             i < json.length(); i++) {

            char c = json.charAt(i);

            if (c == '"') return result.toString();

            if (c == '\\'
                && i + 1 < json.length()) {

                char next = json.charAt(++i);

                if (next == '"' || next == '\\') {
                    result.append(next);
                } else {
                    result.append('\\');
                    result.append(next);
                }
            } else {
                result.append(c);
            }
        }

        return "";
    }

    private void append(String line) {
        Runnable action = () -> {
            log.append(
                line + System.lineSeparator()
            );
            log.setCaretPosition(
                log.getDocument().getLength()
            );
        };

        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeLater(action);
        }
    }

    public static void report(Throwable error) {
        if (error == null) return;

        StringWriter buffer = new StringWriter();
        error.printStackTrace(
            new PrintWriter(buffer)
        );

        Runnable action = () -> {
            LatexToHtmlV3 app = current;

            if (app != null && app.log != null) {
                app.append(buffer.toString());
            } else {
                System.err.print(buffer);
            }

            if (!GraphicsEnvironment.isHeadless()) {
                JOptionPane.showMessageDialog(
                    app == null ? null : app.frame,
                    error.toString(),
                    APP_NAME,
                    JOptionPane.ERROR_MESSAGE
                );
            }
        };

        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeLater(action);
        }
    }
}
