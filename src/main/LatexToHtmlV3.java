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
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;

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

    private static final String APP_NAME = "LatexToHtml";
    private static LatexToHtmlV3 current;
    private HashMap glob;
    private HashMap referenceCommandIndex;
    private MathRender mathRender;
    private PreProcess preProcess;
    private Convert convert;

    private JFrame frame;
    private JTextArea log;
    private JLabel projectLabel;

    private Path[] files = new Path[0];
    private MethodHandle keyDown;
    private boolean keysUnavailable;
    private Path outputDir;
    private Path configDir;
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
        current.load();
        
        return;
    }
    
    private Path dataDir;
    private void load() throws Exception{
    	glob=new HashMap();
    	
        // Locate appdata directory
        Path appDir = Path.of(Misc.appDir("LatexToHtml").toString());
        Path processLog = appDir.resolve("process.log");
        StringBuilder trace = new StringBuilder();
        Path settings = appDir.resolve("settings.qjson");
        String line = "loading " + settings;
        append(line);
        trace.append(line).append('\n');
        Files.writeString(processLog, trace.toString());
        HashMap pointer = Misc.qjsonParse(
            Files.readString(settings)
        );
        dataDir = Path.of((String) pointer.get("dataDir"));

        // Load configuration and registries
        String[][] registries = {
            {"config",       "config.qjson"},
            {"symbols",      "latex-symbols.qjson"},
            {"alphabets",    "math-alphabets.qjson"},
            {"definitions",  "latex-definitions.qjson"}
        };

        for (String[] r : registries) {
            Path file = dataDir.resolve(r[1]);
            line = "loading " + file;
            append(line);
            trace.append(line).append('\n');
            Files.writeString(processLog, trace.toString());
            glob.put(r[0], Misc.qjsonParse(
                Files.readString(file)
            ));
        }

        // Load all extracted fonts
        HashMap fonts = new HashMap();

        File dir = dataDir.resolve("fonts/qjson").toFile();
        line = "loading " + dir.toPath();
        append(line);
        trace.append(line).append('\n');
        Files.writeString(processLog, trace.toString());

        for (File file : dir.listFiles()) {
            String name = file.getName();
            if (!file.isFile() || !name.endsWith(".qjson")) continue;

            line = "loading " + file.toPath();
            append(line);
            trace.append(line).append('\n');
            Files.writeString(processLog, trace.toString());
            name = name.substring(0, name.length() - 6);
            String text = new String(Files.readAllBytes(file.toPath()),
                                     StandardCharsets.UTF_8);
            HashMap font = Misc.qjsonParse(text);
            Path parameterFile = dataDir.resolve("fonts/parameters").resolve(name + ".qjson");
            HashMap parameters = new HashMap();
            if (Files.exists(parameterFile)) {
                line = "loading " + parameterFile;
                append(line);
                trace.append(line).append('\n');
                Files.writeString(processLog, trace.toString());
                parameters = Misc.qjsonParse(Files.readString(parameterFile));
            }
            font.put("parameters", parameters);
            fonts.put(name, font);
        }

        glob.put("fonts", fonts);
        referenceCommandIndex = (HashMap) glob.get("commandIndex");
        mathRender = new MathRender(glob);
        preProcess = new PreProcess(glob, referenceCommandIndex);
        convert = new Convert(mathRender, glob);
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
        JMenuItem mnuItemCreateDefinitionIndex = new JMenuItem("Create Definition Index");
        mnuItemCreateDefinitionIndex.addActionListener(e -> createDefinitionIndex());
        JMenuItem clearLog = new JMenuItem("Clear log");
        clearLog.addActionListener(e -> clearLog());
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

        try {
            HashMap commandIndex = Misc.qjsonParse(
                Files.readString(dataDir.resolve("latex-registry.qjson"))
            );

            Path overrideFile = parent.resolve("latex-overrides.qjson");

            if (Files.exists(overrideFile)) {
                commandIndex.putAll(Misc.qjsonParse(
                    Files.readString(overrideFile)
                ));
            }

            glob.put("commandIndex", commandIndex);

            mathRender = new MathRender(glob);
            preProcess = new PreProcess(glob, commandIndex);
            convert = new Convert(mathRender, glob);

        } catch (Exception ex) {
            append("Cannot load command registry");
            append(ex.toString());
            return;
        }
        
        
        
        
        
        
        
        
        
        
        
        
        
        
        preProcess.run(main.toString());
        log.setText(preProcess.logText);
        if (preProcess.logText.contains("*** conversion aborted ***")) {
            log.setCaretPosition(log.getDocument().getLength());
            return;
        }

        if(preprocessOnly) return;

        String figures = convertPdfs(parent);
        append(figures);
        String html = convert.html(main.toString());
        LinkedHashSet<String> unknown = new LinkedHashSet<>();
        String failure = null;
        for (Object item : convert.diagnostics) {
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
        StringBuilder file = new StringBuilder(preProcess.logText);
        file.append(figures);
        if (!figures.endsWith("\n")) file.append('\n');
        file.append(listed).append('\n');
        for (Object item : convert.diagnostics) {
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

    /** Incremental pdftocairo conversion from the project's figures folder into workarea/svg. */
    private String convertPdfs(Path project) {
        StringBuilder report = new StringBuilder();
        Path figures = project.resolve("figures");
        if (!Files.isDirectory(figures)) {
            report.append("No figures directory; skipping PDF conversion.\n");
            return report.toString();
        }
        Path svg = project.resolve("workarea").resolve("svg");
        try {
            Files.createDirectories(svg);
            List<Path> pdfs;
            try (var files = Files.list(figures)) {
                pdfs = files
                        .filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().toLowerCase().endsWith(".pdf"))
                        .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                        .toList();
            }
            int converted = 0;
            int skipped = 0;
            int failed = 0;
            for (Path pdf : pdfs) {
                String filename = pdf.getFileName().toString();
                String basename = filename.substring(0, filename.length() - 4);
                Path target = svg.resolve(basename + ".svg");
                if (Files.exists(target)
                        && Files.getLastModifiedTime(target)
                                .compareTo(Files.getLastModifiedTime(pdf)) >= 0) {
                    skipped++;
                    continue;
                }
                report.append("Converting ").append(filename).append('\n');
                try {
                    Process process = new ProcessBuilder(
                            "pdftocairo", "-svg",
                            pdf.toAbsolutePath().toString(),
                            target.toAbsolutePath().toString())
                            .redirectErrorStream(true)
                            .start();
                    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    int exitCode = process.waitFor();
                    if (exitCode != 0 || !Files.isRegularFile(target) || Files.size(target) == 0) {
                        failed++;
                        report.append("FAILED: ").append(filename)
                                .append(" (exit ").append(exitCode).append(") ")
                                .append(output).append('\n');
                    } else converted++;
                } catch (IOException ex) {
                    report.append("pdftocairo: ").append(ex.getMessage()).append('\n');
                    failed = pdfs.size() - skipped - converted;
                    break;
                }
            }
            report.append("PDF files: ").append(pdfs.size()).append('\n');
            report.append("Converted: ").append(converted).append('\n');
            report.append("Up to date: ").append(skipped).append('\n');
            report.append("Failed: ").append(failed).append('\n');
            report.append("SVG directory: ").append(svg.toAbsolutePath()).append('\n');
        } catch (IOException ex) {
            report.append("PDF conversion failed: ").append(ex).append('\n');
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            report.append("PDF conversion interrupted\n");
        }
        return report.toString();
    }

    private void exit() {
        frame.dispose();
    }

    private void createDefinitionIndex() {
        Path[] selected = files.clone();
        try {
            Object saved = glob.get("commandIndex");
            glob.put("commandIndex", referenceCommandIndex);
            try {
                append(CreateDefinitionIndex.run(selected, glob));
            } finally {
                glob.put("commandIndex", saved);
            }
        } catch (Exception ex) {
            report(ex);
        }
    }

    private void clearLog() {
        log.setText("");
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
