package main;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

import dsb.io5.Misc;

/**
 * Prepares the project definition catalogue and the TODO list.
 * {@link #run(String)} writes workarea/project-definitions.qjson,
 * workarea/todo.qjson, and workarea/process.log beside the TeX file.
 * It does not convert the document and does not substitute macros into it.
 * {@link #main(String[])} runs this stage on its own.
 */
public class PreProcess {
	final HashMap glob;
	final HashMap referenceCommandIndex;
	private String sourceFile;
	private final LinkedHashMap<String, HashMap> unresolvedInfo = new LinkedHashMap<>();
	private final LinkedHashSet<String> requiredFiles = new LinkedHashSet<>();
	private final LinkedHashSet<String> inProject = new LinkedHashSet<>();
	private final LinkedHashSet<String> inReference = new LinkedHashSet<>();
	private final LinkedHashSet<String> missingDeps = new LinkedHashSet<>();
	private final LinkedHashSet<String> coveredDeps = new LinkedHashSet<>();
	private final LinkedHashSet<String> seenCommands = new LinkedHashSet<>();
	private final LinkedHashSet<String> conditionalsSeen = new LinkedHashSet<>();
	private final LinkedHashSet<String> structureNotes = new LinkedHashSet<>();
	private final LinkedHashSet<String> cycles = new LinkedHashSet<>();
	private static final Set<String> CONDITIONALS = Set.of(
			"\\if", "\\ifx", "\\ifnum", "\\ifdim", "\\ifodd", "\\ifdefined",
			"\\ifcsname", "\\iftrue", "\\iffalse", "\\else", "\\fi", "\\newif");
	private static final Set<String> LAYOUT = Set.of(
			"oddsidemargin", "evensidemargin", "topmargin", "headheight", "headsep",
			"footskip", "textheight", "textwidth", "paperwidth", "paperheight",
			"columnsep", "columnseprule", "marginparwidth", "marginparsep", "marginparpush",
			"footnotesep", "topskip", "voffset", "hoffset",
			"newpage", "clearpage", "cleardoublepage", "pagebreak", "nopagebreak",
			"enlargethispage", "thispagestyle", "pagestyle", "pagenumbering",
			"newgeometry", "geometry", "suppressfloats", "floatplacement",
			"raggedbottom", "flushbottom", "samepage",
			"topfraction", "bottomfraction", "textfraction", "floatpagefraction",
			"dbltopfraction", "dblfloatpagefraction",
			"floatsep", "textfloatsep", "intextsep", "dblfloatsep", "dbltextfloatsep",
			"@oddhead", "@evenhead", "@oddfoot", "@evenfoot", "@mkboth",
			"@outputpage", "@makecol", "@opcol", "@startcolumn",
			"@mparswitch", "reversemarginpar", "normalmarginpar",
			"thepage", "pagenumber");
	private HashMap projectIndex = new HashMap();
	private HashMap definitions = new HashMap();
	private HashMap sources = new HashMap();
	private int projectDefinitionCount;
	private int referenceDefinitionCount;
	private int requiredMacroCount;
	private int prunedCount;
	private String representationProblems = "";
	public String logText = "";

	public PreProcess(HashMap glob, HashMap referenceCommandIndex) {
		this.glob = glob;
		this.referenceCommandIndex = referenceCommandIndex;
	}

	public static void main(String[] args) {
		System.out.println("Preprocessing runs from LatexToHtml after load.");
	}

	public void run(String filename) {
		StringBuilder trace = new StringBuilder();
		StringBuilder unresolvedText = new StringBuilder();
		String status = "complete";
		logText = "";
		try {
			if (filename == null || filename.isBlank())
				throw new IllegalArgumentException("filename required");
			sourceFile = filename;
			unresolvedInfo.clear();
			requiredFiles.clear();
			inProject.clear();
			inReference.clear();
			missingDeps.clear();
			coveredDeps.clear();
			seenCommands.clear();
			conditionalsSeen.clear();
			structureNotes.clear();
			cycles.clear();
			projectIndex = new HashMap();
			definitions = new HashMap();
			sources = new HashMap();
			projectDefinitionCount = 0;
			referenceDefinitionCount = 0;
			requiredMacroCount = 0;
			prunedCount = 0;
			representationProblems = "";
			Path projectDir = Path.of(sourceFile).toAbsolutePath().getParent();
			if (projectDir == null)
				throw new IllegalStateException("TeX file has no parent");
			Files.createDirectories(projectDir.resolve("workarea"));
			trace.append("loading command index\n");
			HashMap effective = new HashMap(referenceCommandIndex);
			HashMap overrides = new HashMap();
			Path overridesFile = projectDir.resolve("latex-overrides.qjson");
			if (Files.isRegularFile(overridesFile)) {
				try {
					Misc.qjsonParse(Files.readString(overridesFile), overrides);
				} catch (RuntimeException ex) {
					throw new IllegalStateException("Cannot parse " + overridesFile, ex);
				}
				trace.append("project latex-overrides.qjson loaded\n");
			}
			effective.putAll(overrides);
			glob.put("commandIndex", effective);
			trace.append("loaded\n");
			int missing = 0;
			HashSet<Integer> seen = new HashSet<>();
			if (glob.get("symbols") instanceof HashMap symbolTable) {
				for (Object value : symbolTable.values()) {
					if (!(value instanceof HashMap row)) continue;
					if (!"SYMBOL".equals(String.valueOf(row.get("type")))) continue;
					Integer code = row.get("unicode") instanceof Integer n ? n : null;
					if (code == null || !seen.add(code)) continue;
					if (row.get("glyphid") == null) missing++;
				}
			}
			trace.append(missing).append(" glyphid's missing\n");
			trace.append("discovering dependencies\n");
			expandMacros();
			if (projectIndex != null) {
				for (Object key : projectIndex.keySet()) {
					String cmd = String.valueOf(key);
					if (!(projectIndex.get(key) instanceof HashMap macro)) continue;
					Object current = effective.get(cmd);
					if (current != referenceCommandIndex.get(cmd)) continue;
					if (current instanceof HashMap row) {
						String kind = String.valueOf(row.get("type"));
						boolean faces = row.get("text") instanceof HashMap
								|| row.get("math") instanceof HashMap;
						boolean open = "MACRO".equals(kind) || "TODO".equals(kind) || "null".equals(kind);
						if (!open || faces) continue;
					} else if (current == null) {
						if (glob.get("symbols") instanceof HashMap symbols && symbols.containsKey(cmd))
							continue;
						if (glob.get("alphabets") instanceof HashMap alphabets && alphabets.containsKey(cmd))
							continue;
					} else continue;
					effective.put(cmd, macro);
				}
			}
			effective.putAll(overrides);
			if (!representationProblems.isEmpty()) trace.append(representationProblems);
			if (!conditionalsSeen.isEmpty()) {
				trace.append("Conditional execution is not supported.\n");
				for (String command : conditionalsSeen)
					trace.append(command).append('\n');
			}
			for (String name : structureNotes)
				trace.append(name).append(" is ignored for page layout. It can affect chapter numbering.\n");
			trace.append("Print-machinery definitions discarded: ").append(prunedCount).append('\n');
			trace.append("In project:\n");
			for (String file : inProject) trace.append(file).append('\n');
			trace.append("In reference:\n");
			for (String file : inReference) trace.append(file).append('\n');
			trace.append("Covered by the symbol table:\n");
			for (String file : coveredDeps) trace.append(file).append('\n');
			trace.append("Missing dependencies:\n");
			for (String file : missingDeps) trace.append(file).append('\n');
			HashMap todos = new HashMap();
			ArrayList todoKeys = new ArrayList();
			for (Object key : projectIndex.keySet()) {
				Object value = projectIndex.get(key);
				if (value instanceof HashMap row && "TODO".equals(String.valueOf(row.get("type"))))
					todoKeys.add(key);
			}
			for (Object key : todoKeys) {
				Object value = projectIndex.remove(key);
				if (value instanceof HashMap row) {
					row.remove("line");
					row.remove("source");
					if (row.get("commandText") == null) {
						String shown = row.get("definition") == null
								? "\\" + key : String.valueOf(row.get("definition"));
						row.put("commandText", shown.replace("`", "").replace("/*", "/\u200b*"));
					}
				}
				todos.put(key, value);
				projectDefinitionCount--;
			}
			trace.append("Unresolved commands:\n");
			for (String command : unresolvedInfo.keySet()) {
				HashMap info = unresolvedInfo.get(command);
				StringBuilder one = new StringBuilder();
				one.append(command)
						.append("  ").append(info.get("count"))
						.append("  ").append(info.get("file")).append(':').append(info.get("line"))
						.append("  ").append(info.get("where"));
				Object origin = info.get("origin");
				if (origin != null && !String.valueOf(origin).isEmpty())
					one.append(' ').append(origin);
				one.append('\n');
				trace.append(one);
				unresolvedText.append(one);
				if (command.equals("\\(") || command.equals("\\)")
						|| command.equals("\\[") || command.equals("\\]")
						|| command.equals("$") || command.equals("$$"))
					continue;
				if (command.length() < 2 || command.charAt(0) != '\\') continue;
				String bare = command.substring(1);
				boolean legal = !bare.isEmpty();
				if (legal) {
					char first = bare.charAt(0);
					char last = bare.charAt(bare.length() - 1);
					if (first == ' ' || first == '\t' || last == ' ' || last == '\t') legal = false;
					for (int k = 0; legal && k < bare.length(); k++) {
						char c = bare.charAt(k);
						if (c == ',' || c == ':' || c == '{' || c == '}' || c == '[' || c == ']'
								|| c == '\n' || c == '\r') legal = false;
					}
				}
				if (!legal) {
					StringBuilder encoded = new StringBuilder("command");
					for (int k = 0; k < command.length(); k++)
						encoded.append('-').append(Integer.toHexString(command.charAt(k)));
					bare = encoded.toString();
				}
				if (todos.containsKey(bare) || projectIndex.containsKey(bare)
						|| projectIndex.containsKey(command)) continue;
				HashMap todo = new HashMap();
				todo.put("type", "TODO");
				todo.put("commandText", info.get("commandText") == null
						? command : String.valueOf(info.get("commandText")));
				if (!legal) todo.put("command", command);
				todos.put(bare, todo);
			}
			if (!cycles.isEmpty()) {
				trace.append("Cyclic macro dependencies:\n");
				for (String command : cycles) trace.append(command).append('\n');
			}
			trace.append("Project definitions indexed: ").append(projectDefinitionCount).append('\n');
			trace.append("Reference definitions available: ").append(referenceDefinitionCount).append('\n');
			trace.append("Required macro definitions: ").append(requiredMacroCount).append('\n');
			Path dir = projectDir.resolve("workarea");
			Files.writeString(dir.resolve("project-definitions.qjson"),
					Misc.qjsonWrite(projectIndex));
			Files.writeString(dir.resolve("todo.qjson"),
					Misc.qjsonWrite(todos));
			trace.append("preprocessing complete\n");
		} catch (Throwable ex) {
			status = "aborted";
			StringWriter stack = new StringWriter();
			ex.printStackTrace(new PrintWriter(stack));
			trace.append(stack);
			trace.append("*** conversion aborted ***\n");
		}
		StringBuilder summary = new StringBuilder();
		Path main = sourceFile == null || sourceFile.isBlank()
				? null : Path.of(sourceFile).toAbsolutePath();
		Path project = main == null ? null : main.getParent();
		summary.append("Main TeX file: ").append(main == null ? "" : main).append('\n');
		summary.append("Project directory: ").append(project == null ? "" : project).append('\n');
		summary.append("Distinct commands encountered: ").append(seenCommands.size()).append('\n');
		summary.append("Required macro definitions: ").append(requiredMacroCount).append('\n');
		summary.append("Unresolved commands: ").append(unresolvedInfo.size()).append('\n');
		summary.append(unresolvedText);
		if (!conditionalsSeen.isEmpty()) {
			summary.append("Conditional execution is not supported.\n");
			for (String command : conditionalsSeen)
				summary.append(command).append('\n');
		}
		for (String name : structureNotes)
			summary.append(name).append(" is ignored for page layout. It can affect chapter numbering.\n");
		summary.append("Cyclic macro dependencies:");
		if (cycles.isEmpty()) summary.append(" none");
		else for (String command : cycles) summary.append(' ').append(command);
		summary.append('\n');
		summary.append("Preprocessing: ").append(status).append('\n');
		if ("aborted".equals(status)) summary.append("*** conversion aborted ***\n");
		logText = summary.toString();
		try {
			Path dir = project == null ? Path.of("workarea") : project.resolve("workarea");
			Files.createDirectories(dir);
			Files.writeString(dir.resolve("preprocess.log"), trace.toString());
			Files.writeString(dir.resolve("process.log"), logText);
		} catch (IOException ex) {
			logText = logText + ex + "\n*** conversion aborted ***\n";
		}
	}

	void expandMacros() {
		final class Scan {
			String s = "";
			int i;
			Path file;
			Path projectRoot;
			boolean dependencyPass;
			boolean fromPackage;
			String macroOrigin;
			final HashMap commandTexts = new HashMap();
			MathRender mathKnown;
			final LinkedHashSet<Path> stack = new LinkedHashSet<>();
			final HashSet<String> activeMacros = new HashSet<>();
			final HashSet<String> scanned = new HashSet<>();
			final HashSet<String> declaredEnvs = new HashSet<>();
			final LinkedHashSet<Path> discovered = new LinkedHashSet<>();
			final ArrayList<Path> texPaths = new ArrayList<>();
			HashMap<String, Path> present = new HashMap<>();
			HashMap bySource = new HashMap();

			void load() {
				Path path = Path.of(sourceFile).toAbsolutePath();
				if (!Files.isRegularFile(path))
					throw new IllegalStateException("TeX file not found: " + path);
				Path parent = path.getParent();
				if (parent == null)
					throw new IllegalStateException("TeX file has no parent");
				try {
					projectRoot = parent.toRealPath();
					path = path.toRealPath();
				} catch (IOException e) {
					throw new IllegalStateException("Cannot read " + path, e);
				}
				try (var walked = Files.walk(projectRoot)) {
					for (Path item : walked.toList()) {
						if (!Files.isRegularFile(item) || item.getFileName() == null) continue;
						boolean inWorkarea = false;
						for (Path part : item) {
							if ("workarea".equalsIgnoreCase(part.toString())) inWorkarea = true;
						}
						if (inWorkarea) continue;
						present.putIfAbsent(item.getFileName().toString().toLowerCase(), item);
					}
				} catch (IOException e) {
					throw new IllegalStateException("Cannot list project files", e);
				}
				loadReference();
				discover(path);
				referenceDefinitionCount = 0;
				StringBuilder problems = new StringBuilder();
				ArrayList<HashMap> layers = new ArrayList<>();
				ArrayList<Boolean> referenceLayer = new ArrayList<>();
				for (String base : new String[] { "latex.ltx", "fonttext.ltx", "fontmath.ltx" }) {
					if (bySource.get(base) instanceof HashMap bucket) {
						layers.add(bucket);
						referenceLayer.add(Boolean.TRUE);
						for (Object value : bucket.values())
							referenceDefinitionCount += value instanceof ArrayList list ? list.size() : 1;
					}
				}
				for (String name : requiredFiles) {
					Object bucket = bySource.get(name);
					if (!(bucket instanceof HashMap map)) continue;
					for (Object value : map.values())
						referenceDefinitionCount += value instanceof ArrayList list ? list.size() : 1;
				}
				for (String name : requiredFiles) {
					if (inProject.contains(name)) {
						Path src = present.get(name.toLowerCase());
						ArrayList<Path> one = new ArrayList<>();
						one.add(src);
						try {
							HashMap indexed = CreateDefinitionIndex.indexProject(one, null, problems, glob);
							merge(projectIndex, indexed);
							layers.add(indexed);
							referenceLayer.add(Boolean.FALSE);
						} catch (IOException e) {
							throw new IllegalStateException("Cannot index " + src, e);
						}
					} else if (bySource.get(name) instanceof HashMap bucket) {
						layers.add(bucket);
						referenceLayer.add(Boolean.TRUE);
					}
				}
				for (Path tex : texPaths) {
					ArrayList<Path> one = new ArrayList<>();
					one.add(tex);
					try {
						HashMap indexed = CreateDefinitionIndex.indexProject(
								one, tex.equals(path) ? path : null, problems, glob);
						merge(projectIndex, indexed);
						layers.add(indexed);
						referenceLayer.add(Boolean.FALSE);
					} catch (IOException e) {
						throw new IllegalStateException("Cannot index " + tex, e);
					}
				}
				ArrayList drop = new ArrayList();
				for (Object key : projectIndex.keySet())
					if (layout(String.valueOf(key))) drop.add(key);
				for (Object key : drop) {
					projectIndex.remove(key);
					prunedCount++;
				}
				projectDefinitionCount = 0;
				for (Object value : projectIndex.values())
					projectDefinitionCount += value instanceof ArrayList list ? list.size() : 1;
				representationProblems = representationProblems + problems.toString();
				for (int n = 0; n < layers.size(); n++)
					apply(layers.get(n), Boolean.TRUE.equals(referenceLayer.get(n)));
				dependencyPass = false;
				fromPackage = false;
				macroOrigin = null;
				stack.clear();
				stack.add(path);
				try {
					scan(read(path), path);
				} finally {
					stack.remove(path);
				}
				ArrayList<String> queue = new ArrayList<>();
				HashSet<String> queued = new HashSet<>();
				for (String seen : seenCommands)
					if (queued.add(seen)) queue.add(seen);
				HashMap state = new HashMap();
				HashMap chosen = new HashMap();
				HashMap projectOwned = new HashMap();
				HashMap refs = new HashMap();
				HashMap originOf = new HashMap();
				for (int q = 0; q < queue.size(); q++) {
					String cmd = queue.get(q);
					if (state.containsKey(cmd)) continue;
					if (cmd.equals("\\begin") || cmd.equals("\\end") || cmd.equals("\\document")) {
						state.put(cmd, "registry");
						continue;
					}
					if (cmd.length() < 2 || cmd.charAt(0) != '\\') {
						state.put(cmd, "renderable");
						continue;
					}
					HashMap registered = row(cmd);
					if (registered != null && !"MACRO".equals(String.valueOf(registered.get("type")))) {
						String kind = String.valueOf(registered.get("type"));
						if (kind.equals("HTML") || kind.equals("JAVA") || kind.equals("IGNORE")
								|| kind.equals("SYMBOL") || kind.equals("RENDER")
								|| kind.equals("CLOSE") || kind.equals("DOCUMENT")
								|| kind.equals("INCLUDE")
								|| registered.get("text") instanceof HashMap
								|| registered.get("math") instanceof HashMap)
							state.put(cmd, "registry");
						else state.put(cmd, "registry-todo");
						continue;
					}
					String bare = cmd.substring(1);
					HashMap defRow = null;
					boolean owned = false;
					for (int n = layers.size() - 1; n >= 0; n--) {
						Object value = layers.get(n).get(cmd);
						if (value == null) value = layers.get(n).get(bare);
						HashMap found = null;
						if (value instanceof HashMap row) found = row;
						else if (value instanceof ArrayList list && !list.isEmpty()
								&& list.get(list.size() - 1) instanceof HashMap row) found = row;
						if (found == null) continue;
						defRow = found;
						owned = !Boolean.TRUE.equals(referenceLayer.get(n));
						break;
					}
					if (defRow == null) {
						if (declaredEnvs.contains(cmd)) {
							state.put(cmd, "renderable");
							continue;
						}
						if (mathKnown == null) mathKnown = new MathRender(glob);
						if (mathKnown.isKnownCommand(cmd)) state.put(cmd, "renderable");
						else state.put(cmd, "todo");
						continue;
					}
					chosen.put(cmd, defRow);
					projectOwned.put(cmd, owned);
					String type = defRow.get("form") instanceof String declared
							? declared : String.valueOf(defRow.get("type"));
					String body = defRow.get("definition") == null
							? "" : String.valueOf(defRow.get("definition"));
					boolean conditional = false;
					int p = 0;
					while (p < body.length()) {
						if (body.charAt(p) != '\\') { p++; continue; }
						int r = p + 1;
						if (r < body.length() && letter(body.charAt(r))) {
							while (r < body.length() && letter(body.charAt(r))) r++;
						} else if (r < body.length()) r++;
						if (CONDITIONALS.contains(body.substring(p, r))) conditional = true;
						p = r;
					}
					boolean letKept = false;
					if (type.equals("let")) {
						String target = body.trim();
						if (target.startsWith("=")) target = target.substring(1).trim();
						if (target.startsWith("\\")) {
							HashMap targetRow = row(target);
							if (targetRow != null) {
								String kind = String.valueOf(targetRow.get("type"));
								if (kind.equals("HTML") || kind.equals("JAVA") || kind.equals("IGNORE")
										|| kind.equals("SYMBOL") || kind.equals("RENDER")
										|| kind.equals("CLOSE") || kind.equals("DOCUMENT"))
									letKept = true;
							}
						}
					}
					if (type.equals("let")) {
						state.put(cmd, letKept ? "renderable" : "todo");
						continue;
					}
					if (type.equals("edef") || type.equals("xdef") || type.equals("TODO")
							|| bare.indexOf('@') >= 0 || body.indexOf('@') >= 0
							|| conditional || layout(bare)) {
						state.put(cmd, "todo");
						continue;
					}
					String savedS = s;
					int savedI = i;
					s = body;
					i = 0;
					ArrayList children = new ArrayList();
					boolean abort = false;
					while (!abort && i < s.length()) {
						char c = s.charAt(i);
						if (c == '%') { comment(); continue; }
						if (c == '$') {
							i++;
							if (i < s.length() && s.charAt(i) == '$') i++;
							continue;
						}
						if (c != '\\') { i++; continue; }
						String child = command();
						if (child.length() < 2) continue;
						if (child.equals("\\(") || child.equals("\\)")
								|| child.equals("\\[") || child.equals("\\]"))
							continue;
						if (child.equals("\\begin") || child.equals("\\end")) {
							skip();
							if (i >= s.length() || s.charAt(i) != '{') continue;
							int depth = 1;
							i++;
							int start = i;
							while (i < s.length() && depth > 0) {
								char g = s.charAt(i);
								if (g == '%') { comment(); continue; }
								if (g == '\\' && i + 1 < s.length()) { i += 2; continue; }
								if (g == '{') depth++;
								else if (g == '}') depth--;
								if (depth > 0) i++;
							}
							if (depth != 0) { abort = true; break; }
							String env = s.substring(start, Math.min(i, s.length())).trim();
							if (i < s.length() && s.charAt(i) == '}') i++;
							if (env.isEmpty() || env.indexOf('#') >= 0 || env.indexOf('\\') >= 0) {
								abort = true;
								break;
							}
							children.add("\\" + env);
							commandTexts.putIfAbsent("\\" + env, "\\begin{" + env + "}");
							continue;
						}
						if (!seenCommands.contains(child) && !definitions.containsKey(child)
								&& !unresolvedInfo.containsKey(child))
							recordUnresolved(child);
						children.add(child);
					}
					s = savedS;
					i = savedI;
					if (abort) {
						state.put(cmd, "todo");
						continue;
					}
					state.put(cmd, "pending");
					refs.put(cmd, children);
					for (Object childObj : children) {
						String child = String.valueOf(childObj);
						if (queued.add(child)) queue.add(child);
						if (!seenCommands.contains(child)) originOf.putIfAbsent(child, cmd);
					}
				}
				boolean changed = true;
				while (changed) {
					changed = false;
					for (Object key : new ArrayList(refs.keySet())) {
						String command = String.valueOf(key);
						if (!"pending".equals(state.get(command))) continue;
						Object listed = refs.get(command);
						boolean waiting = false;
						boolean bad = false;
						if (listed instanceof ArrayList children) {
							for (Object childObj : children) {
								String st = String.valueOf(state.get(String.valueOf(childObj)));
								if (st.equals("todo") || st.equals("registry-todo")) bad = true;
								else if (st.equals("renderable") || st.equals("registry")) continue;
								else waiting = true;
							}
						}
						if (bad) {
							state.put(command, "todo");
							changed = true;
						} else if (!waiting) {
							state.put(command, "renderable");
							changed = true;
						}
					}
				}
				for (Object key : new ArrayList(state.keySet())) {
					String command = String.valueOf(key);
					if (!"pending".equals(state.get(command))) continue;
					state.put(command, "todo");
					cycles.add(command);
				}
				for (Object key : new ArrayList(unresolvedInfo.keySet())) {
					String st = String.valueOf(state.get(String.valueOf(key)));
					if (st.equals("renderable") || st.equals("registry") || st.equals("registry-todo"))
						unresolvedInfo.remove(key);
				}
				for (Object key : state.keySet()) {
					String command = String.valueOf(key);
					if (!"todo".equals(state.get(command))) continue;
					String origin = originOf.get(command) instanceof String text ? text : "";
					HashMap row = chosen.get(command) instanceof HashMap found ? found : null;
					if (row == null && !origin.isEmpty()
							&& chosen.get(origin) instanceof HashMap parentRow) row = parentRow;
					if (unresolvedInfo.containsKey(command)) {
						if (!seenCommands.contains(command)) {
							HashMap info = unresolvedInfo.get(command);
							info.put("file", row == null || row.get("source") == null
									? "" : String.valueOf(row.get("source")));
							info.put("line", row == null || row.get("line") == null ? "" : row.get("line"));
							info.put("where", origin.isEmpty() ? "document" : "macro");
							info.put("origin", origin);
						}
						continue;
					}
					HashMap info = new HashMap();
					info.put("count", 1);
					info.put("file", row == null || row.get("source") == null
							? "" : String.valueOf(row.get("source")));
					info.put("line", row == null || row.get("line") == null ? "" : row.get("line"));
					info.put("where", origin.isEmpty() ? "document" : "macro");
					info.put("origin", origin);
					String shown = commandTexts.get(command) instanceof String prior ? prior : "";
					if (shown.isEmpty() && row != null && row.get("definition") != null)
						shown = String.valueOf(row.get("definition"));
					if (shown.isEmpty()) shown = command;
					info.put("commandText", shown.replace("`", "").replace("/*", "/\u200b*"));
					unresolvedInfo.put(command, info);
				}
				HashMap kept = new HashMap();
				for (Object key : state.keySet()) {
					String command = String.valueOf(key);
					if (!"renderable".equals(state.get(command))) continue;
					if (!Boolean.TRUE.equals(projectOwned.get(command))) continue;
					if (!(chosen.get(command) instanceof HashMap row)) continue;
					if (command.length() < 2 || command.charAt(0) != '\\') continue;
					HashMap out = new HashMap(row);
					String kind = String.valueOf(out.get("type"));
					if (!"MACRO".equals(kind)) {
						if (out.get("form") == null) out.put("form", kind);
						out.put("type", "MACRO");
					}
					kept.put(command, out);
				}
				requiredMacroCount = chosen.size();
				projectIndex = kept;
				projectDefinitionCount = kept.size();
			}

			void loadReference() {
				if (!(glob.get("definitions") instanceof HashMap parsed)) return;
				for (Object key : parsed.keySet()) {
					if (!(key instanceof String name)) continue;
					Object value = parsed.get(key);
					if (value instanceof ArrayList list) {
						for (Object item : list)
							if (item instanceof HashMap row) place(name, row);
					} else if (value instanceof HashMap row) place(name, row);
				}
			}

			void place(String key, HashMap row) {
				String source = "";
				String command = key;
				int cut = splitKey(key);
				if (cut >= 0) {
					source = key.substring(0, cut);
					command = key.substring(cut + 1);
				} else if (row.get("source") instanceof String filed) source = filed;
				if (source.isEmpty() || command.isEmpty()) return;
				if (row.get("source") == null) row.put("source", source);
				HashMap bucket = bySource.get(source) instanceof HashMap found
						? found : new HashMap();
				bySource.put(source, bucket);
				Object existing = bucket.get(command);
				if (existing == null) bucket.put(command, row);
				else if (renewal(row)) {
					ArrayList list = new ArrayList();
					if (existing instanceof ArrayList prior) list.addAll(prior);
					else list.add(existing);
					list.add(row);
					bucket.put(command, list);
				} else bucket.put(command, row);
			}

			int splitKey(String key) {
				int best = -1;
				int length = 0;
				for (String ext : new String[] {".sty.", ".cls.", ".def.", ".clo.", ".ltx.", ".tex."}) {
					int at = key.indexOf(ext);
					if (at >= 0 && (best < 0 || at < best)) {
						best = at;
						length = ext.length();
					}
				}
				if (best < 0) return -1;
				return best + length - 1;
			}

			void discover(Path path) {
				Path real;
				try { real = path.toRealPath(); }
				catch (IOException e) {
					throw new IllegalStateException("Cannot read " + path, e);
				}
				if (!discovered.add(real)) return;
				String leaf = real.getFileName() == null ? "" : real.getFileName().toString();
				String lower = leaf.toLowerCase();
				boolean pkg = lower.endsWith(".sty") || lower.endsWith(".cls")
						|| lower.endsWith(".def") || lower.endsWith(".clo") || lower.endsWith(".ltx");
				if (!pkg) texPaths.add(real);
				stack.add(real);
				try {
					String saved = s;
					int savedI = i;
					Path savedFile = file;
					boolean savedPass = dependencyPass;
					boolean savedPkg = fromPackage;
					s = read(real);
					i = 0;
					file = real;
					dependencyPass = true;
					fromPackage = pkg;
					while (i < s.length()) step();
					s = saved;
					i = savedI;
					file = savedFile;
					dependencyPass = savedPass;
					fromPackage = savedPkg;
				} finally {
					stack.remove(real);
				}
			}

			void require(String fileName) {
				requiredFiles.add(fileName);
				Path found = present.get(fileName.toLowerCase());
				if (found != null) {
					inProject.add(fileName);
					discover(found);
					return;
				}
				if (bySource.containsKey(fileName)) inReference.add(fileName);
				else if (fileName.equalsIgnoreCase("amssymb.sty")) coveredDeps.add(fileName);
				else missingDeps.add(fileName);
			}

			void merge(HashMap into, HashMap from) {
				for (Object key : from.keySet()) {
					Object value = from.get(key);
					Object existing = into.get(key);
					if (existing == null || !renewal(value)) {
						into.put(key, value);
						continue;
					}
					ArrayList list = new ArrayList();
					if (existing instanceof ArrayList prior) list.addAll(prior);
					else list.add(existing);
					if (value instanceof ArrayList more) list.addAll(more);
					else list.add(value);
					into.put(key, list);
				}
			}

			void apply(HashMap layer, boolean fromReference) {
				for (Object key : layer.keySet()) {
					String command = String.valueOf(key);
					if (layout(command)) {
						if (fromReference) prunedCount++;
						continue;
					}
					Object value = layer.get(key);
					String lookupKey = command.startsWith("\\") ? command : "\\" + command;
					Object operative = operative(value);
					if (operative == null) continue;
					Object existing = definitions.get(lookupKey);
					if (existing != null && renewal(value)) {
						ArrayList list = new ArrayList();
						if (existing instanceof ArrayList prior) list.addAll(prior);
						else list.add(existing);
						if (operative instanceof ArrayList more) list.addAll(more);
						else list.add(operative);
						definitions.put(lookupKey, list);
					} else definitions.put(lookupKey, operative);
					HashMap row = lastRow(value);
					if (row != null) {
						String filed = row.get("source") == null ? "" : String.valueOf(row.get("source"));
						Object line = row.get("line");
						sources.put(lookupKey, filed + ":" + (line == null ? "" : line));
					}
				}
			}

			boolean renewal(Object value) {
				HashMap row = lastRow(value);
				if (row == null) return false;
				String type = String.valueOf(row.get("type"));
				String form = row.get("form") instanceof String text ? text : type;
				return form.equals("renewcommand") || form.equals("renewenvironment");
			}

			HashMap lastRow(Object value) {
				if (value instanceof ArrayList list) {
					if (list.isEmpty()) return null;
					Object last = list.get(list.size() - 1);
					return last instanceof HashMap row ? row : null;
				}
				return value instanceof HashMap row ? row : null;
			}

			Object operative(Object value) {
				if (value instanceof ArrayList list) {
					ArrayList out = new ArrayList();
					for (Object item : list) {
						if (item instanceof HashMap row) out.add(operativeRow(row));
					}
					return out;
				}
				if (value instanceof HashMap row) return operativeRow(row);
				return null;
			}

			String operativeRow(HashMap row) {
				String def = row.get("definition") == null ? "" : String.valueOf(row.get("definition"));
				def = def.replace("\u200b", "");
				String trimmed = def.stripLeading();
				if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
					if (trimmed.startsWith("{")) return "[0]" + trimmed;
					return trimmed;
				}
				if (trimmed.startsWith("="))
					return "[0]{" + trimmed.substring(1).stripLeading() + "}";
				int brace = groupAt(trimmed);
				if (brace > 0 && trimmed.substring(0, brace).indexOf('#') >= 0) {
					int arity = 0;
					String params = trimmed.substring(0, brace);
					for (int k = 0; k + 1 < params.length(); k++) {
						char n = params.charAt(k + 1);
						if (params.charAt(k) == '#' && n >= '1' && n <= '9')
							arity = Math.max(arity, n - '0');
					}
					return "[" + arity + "]{" + groupBody(trimmed, brace) + "}";
				}
				return "[0]{" + trimmed + "}";
			}

			int groupAt(String text) {
				for (int k = 0; k < text.length(); k++) {
					if (text.charAt(k) == '\\' && k + 1 < text.length()) { k++; continue; }
					if (text.charAt(k) == '{') return k;
				}
				return -1;
			}

			String groupBody(String text, int open) {
				int depth = 0;
				int start = open;
				for (int k = open; k < text.length(); k++) {
					char c = text.charAt(k);
					if (c == '\\' && k + 1 < text.length()) { k++; continue; }
					if (c == '{') {
						if (depth == 0) start = k + 1;
						depth++;
					} else if (c == '}') {
						depth--;
						if (depth == 0) return text.substring(start, k);
					}
				}
				return text.substring(Math.min(start, text.length()));
			}

			boolean layout(String name) {
				String n = name.startsWith("\\") ? name.substring(1) : name;
				if (n.endsWith("*")) n = n.substring(0, n.length() - 1);
				if (LAYOUT.contains(n)) return true;
				if (n.startsWith("ps@") || n.startsWith("@output") || n.startsWith("@makecol")
						|| n.startsWith("@float") || n.startsWith("fps@") || n.startsWith("ftype@"))
					return true;
				return n.endsWith("penalty");
			}

			void scan(String text, Path path) {
				String savedS = s;
				int savedI = i;
				Path savedFile = file;
				s = text;
				i = 0;
				file = path;
				while (i < s.length()) step();
				s = savedS;
				i = savedI;
				file = savedFile;
			}

			void step() {
				char c = s.charAt(i);
				if (c == '%') { comment(); return; }
				if (c == '$') {
					i++;
					if (i < s.length() && s.charAt(i) == '$') i++;
					return;
				}
				if (c != '\\') { i++; return; }
				String cmd = command();
				if (cmd.length() < 2) return;
				if (cmd.equals("\\(") || cmd.equals("\\)") || cmd.equals("\\[") || cmd.equals("\\]"))
					return;
				if (isDefinition(cmd)) {
					int mark = i;
					try {
						define(cmd);
					} catch (IllegalStateException ex) {
						representationProblems += (file == null ? "" : file.getFileName())
								+ " " + cmd + " " + ex.getMessage() + "\n";
						i = mark;
						while (i < s.length() && s.charAt(i) != '\n') i++;
						if (i < s.length()) i++;
					}
					return;
				}
				if (CONDITIONALS.contains(cmd)) {
					if (!dependencyPass) conditionalsSeen.add(cmd);
					return;
				}
				if (i < s.length() && s.charAt(i) == '*' && known(cmd + "*")) {
					cmd = cmd + "*";
					i++;
				}
				if (dependencyPass) {
					if (isPackage(cmd)) { takePackages(cmd); return; }
					if (cmd.equals("\\input") || cmd.equals("\\include")) { takeInput(); return; }
					return;
				}
				if (cmd.equals("\\newtheorem") || cmd.equals("\\newtheorem*")) {
					skip();
					if (i < s.length() && s.charAt(i) == '{') {
						String name = group().trim();
						if (!name.isEmpty()) declaredEnvs.add("\\" + name);
					}
				}
				seenCommands.add(cmd);
				if (cmd.equals("\\begin") || cmd.equals("\\end")) { environment(cmd); return; }
				String type = typeOf(cmd);
				HashMap registered = row(cmd);
				if ("INCLUDE".equals(type) || (registered != null && "JAVA".equals(type)
						&& "include".equals(String.valueOf(registered.get("handler"))))) {
					if (macroOrigin == null) splice(cmd);
					return;
				}
				if (type.equals("HTML") || type.equals("JAVA") || type.equals("IGNORE")
						|| type.equals("SYMBOL") || type.equals("TODO")
						|| type.equals("RENDER") || type.equals("CLOSE") || type.equals("DOCUMENT")
						|| type.equals("INCLUDE")) {
					String bare = cmd.substring(1);
					if (bare.equals("frontmatter") || bare.equals("mainmatter")) structureNotes.add(bare);
					return;
				}
				recordUnresolved(cmd);
			}

			void environment(String cmd) {
				skip();
				if (i >= s.length() || s.charAt(i) != '{') return;
				String name = group().trim();
				if (name.isEmpty()) return;
				seenCommands.add("\\" + name);
				if (name.equals("document")) return;
				if (name.equals("frontmatter") || name.equals("mainmatter")) structureNotes.add(name);
				if (!cmd.equals("\\begin")) return;
				String env = "\\" + name;
				String kind = typeOf(env);
				if (kind.equals("HTML") || kind.equals("JAVA") || kind.equals("IGNORE")
						|| kind.equals("SYMBOL") || kind.equals("TODO")
						|| kind.equals("RENDER") || kind.equals("CLOSE") || kind.equals("DOCUMENT")
						|| kind.equals("INCLUDE"))
					return;
				commandTexts.putIfAbsent(env, "\\begin{" + name + "}");
				recordUnresolved(env);
			}

			void use(String cmd) {
				if (!activeMacros.add(cmd)) {
					cycles.add(cmd);
					return;
				}
				boolean already = !scanned.add(cmd);
				if (!already) {
					String saved = macroOrigin;
					macroOrigin = cmd;
					String savedS = s;
					int savedI = i;
					s = active(definitions.get(cmd));
					i = 0;
					while (i < s.length()) step();
					s = savedS;
					i = savedI;
					macroOrigin = saved;
				}
				activeMacros.remove(cmd);
			}

			void recordUnresolved(String cmd) {
				if (CONDITIONALS.contains(cmd)) {
					conditionalsSeen.add(cmd);
					return;
				}
				HashMap info = unresolvedInfo.get(cmd);
				if (info == null) {
					info = new HashMap();
					info.put("count", 0);
					if (macroOrigin == null) {
						info.put("file", file == null || file.getFileName() == null
								? "" : file.getFileName().toString());
						info.put("line", lineNumber());
						info.put("where", "document");
						info.put("origin", "");
					} else {
						String loc = sources.get(macroOrigin) instanceof String text ? text : "";
						int colon = loc.lastIndexOf(':');
						info.put("file", colon < 0 ? loc : loc.substring(0, colon));
						info.put("line", colon < 0 ? "" : loc.substring(colon + 1));
						info.put("where", "macro");
						info.put("origin", macroOrigin);
					}
					String shown = commandTexts.get(cmd) instanceof String prior ? prior : "";
					if (shown.isEmpty() && i >= cmd.length()
							&& s.regionMatches(i - cmd.length(), cmd, 0, cmd.length())) {
						int end = i;
						int k = i;
						while (k < s.length()) {
							int p = k;
							while (p < s.length()) {
								char ch = s.charAt(p);
								if (ch == '%') {
									while (p < s.length() && s.charAt(p) != '\n') p++;
									if (p < s.length()) p++;
									continue;
								}
								if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') { p++; continue; }
								break;
							}
							if (p >= s.length()) break;
							char open = s.charAt(p);
							if (open != '[' && open != '{') break;
							int depth = 0;
							int brace = 0;
							int q = p;
							boolean closed = false;
							while (q < s.length()) {
								char d = s.charAt(q);
								if (d == '\\' && q + 1 < s.length()) { q += 2; continue; }
								if (open == '[') {
									if (d == '{') brace++;
									else if (d == '}' && brace > 0) brace--;
									else if (d == '[' && brace == 0) depth++;
									else if (d == ']' && brace == 0) depth--;
								} else {
									if (d == '{') depth++;
									else if (d == '}') depth--;
								}
								q++;
								if (depth == 0) { closed = true; break; }
							}
							if (!closed) break;
							end = q;
							k = q;
						}
						shown = s.substring(i - cmd.length(), end);
					}
					if (shown.isEmpty()) shown = cmd;
					shown = shown.replace("`", "").replace("/*", "/\u200b*");
					info.put("commandText", shown);
					commandTexts.put(cmd, shown);
					unresolvedInfo.put(cmd, info);
				}
				info.put("count", ((Integer) info.get("count")) + 1);
			}

			int lineNumber() {
				int n = 1;
				int end = Math.min(i, s.length());
				for (int k = 0; k < end; k++) if (s.charAt(k) == '\n') n++;
				return n;
			}

			boolean isPackage(String cmd) {
				return cmd.equals("\\documentclass") || cmd.equals("\\usepackage")
						|| cmd.equals("\\RequirePackage") || cmd.equals("\\LoadClass")
						|| cmd.equals("\\LoadClassWithOptions")
						|| cmd.equals("\\RequirePackageWithOptions");
			}

			void takePackages(String cmd) {
				boolean cls = cmd.equals("\\documentclass") || cmd.equals("\\LoadClass")
						|| cmd.equals("\\LoadClassWithOptions");
				skip();
				if (i < s.length() && s.charAt(i) == '[') brackets();
				skip();
				if (i >= s.length() || s.charAt(i) != '{') return;
				String suffix = cls ? ".cls" : ".sty";
				for (String part : group().split(",")) {
					String name = part.trim();
					if (name.isEmpty()) continue;
					String lower = name.toLowerCase();
					String fileName = lower.endsWith(".cls") || lower.endsWith(".sty")
							? name : name + suffix;
					require(fileName);
				}
			}

			void takeInput() {
				skip();
				String name;
				if (i < s.length() && s.charAt(i) == '{') name = group().trim();
				else if (i < s.length() && s.charAt(i) == '\\') {
					command();
					return;
				} else {
					int start = i;
					while (i < s.length() && s.charAt(i) > ' ' && s.charAt(i) != '{'
							&& s.charAt(i) != '\\' && s.charAt(i) != '}')
						i++;
					name = s.substring(start, i).trim();
				}
				if (name.isEmpty() || name.indexOf('#') >= 0 || name.indexOf('\\') >= 0) return;
				Path dir = file == null || file.getParent() == null ? projectRoot : file.getParent();
				Path target;
				try {
					target = resolveInclude(name, dir);
				} catch (IllegalStateException ex) {
					String message = ex.getMessage() == null ? "" : ex.getMessage();
					if (fromPackage && message.startsWith("Missing include:")) {
						missingDeps.add(name.indexOf('.') < 0 ? name + ".tex" : name);
						return;
					}
					throw ex;
				}
				discover(target);
			}

			void define(String cmd) {
				boolean let = cmd.equals("\\let");
				boolean primitive = cmd.equals("\\def") || cmd.equals("\\gdef")
						|| cmd.equals("\\edef") || cmd.equals("\\xdef");
				boolean environment = cmd.contains("environment");
				skip();
				if (i < s.length() && s.charAt(i) == '*') { i++; skip(); }
				defName();
				if (let) {
					skip();
					if (i < s.length() && s.charAt(i) == '=') i++;
					skip();
					if (i < s.length() && s.charAt(i) == '\\') command();
					else if (i < s.length()) i++;
					return;
				}
				if (primitive) {
					while (i < s.length() && s.charAt(i) != '{') {
						if (s.charAt(i) == '%') { comment(); continue; }
						if (s.charAt(i) == '\\' && i + 1 < s.length()) { i += 2; continue; }
						i++;
					}
					if (i < s.length() && s.charAt(i) == '{') group();
					return;
				}
				skip();
				if (i < s.length() && s.charAt(i) == '[') {
					brackets();
					skip();
					if (i < s.length() && s.charAt(i) == '[') brackets();
				}
				skip();
				if (i < s.length() && s.charAt(i) == '{') group();
				if (environment) {
					skip();
					if (i < s.length() && s.charAt(i) == '{') group();
				}
			}

			String active(Object value) {
				if (value instanceof ArrayList list && !list.isEmpty())
					return String.valueOf(list.get(list.size() - 1));
				return value == null ? "" : String.valueOf(value);
			}

			void splice(String cmd) {
				skip();
				String name;
				if (i < s.length() && s.charAt(i) == '{') name = group().trim();
				else {
					int start = i;
					while (i < s.length() && s.charAt(i) > ' ' && s.charAt(i) != '{' && s.charAt(i) != '\\')
						i++;
					name = s.substring(start, i).trim();
				}
				Path dir = file == null || file.getParent() == null ? projectRoot : file.getParent();
				Path target = resolveInclude(name, dir);
				stack.add(target);
				try {
					scan(read(target), target);
				} finally {
					stack.remove(target);
				}
			}

			Path resolveInclude(String name, Path dir) {
				if (name == null || name.isEmpty())
					throw new IllegalStateException("Missing include: ");
				Path resolved = dir.resolve(name);
				Path segment = resolved.getFileName();
				String leaf = segment == null ? "" : segment.toString();
				if (!leaf.contains("."))
					resolved = resolved.resolveSibling(leaf + ".tex");
				Path abs = resolved.toAbsolutePath().normalize();
				if (!abs.startsWith(projectRoot))
					throw new IllegalStateException("Include outside project: " + abs);
				if (!Files.isRegularFile(abs))
					throw new IllegalStateException("Missing include: " + abs);
				Path real;
				try {
					real = abs.toRealPath();
				} catch (IOException e) {
					throw new IllegalStateException("Missing include: " + abs, e);
				}
				if (!real.startsWith(projectRoot))
					throw new IllegalStateException("Include outside project: " + real);
				if (stack.contains(real))
					throw new IllegalStateException("Cyclic include: " + real);
				if (stack.size() >= 33)
					throw new IllegalStateException("Include depth exceeded");
				return real;
			}

			boolean isDefinition(String cmd) {
				return cmd.equals("\\newcommand") || cmd.equals("\\renewcommand")
						|| cmd.equals("\\providecommand")
						|| cmd.equals("\\newenvironment") || cmd.equals("\\renewenvironment")
						|| cmd.equals("\\DeclareRobustCommand")
						|| cmd.equals("\\def") || cmd.equals("\\gdef")
						|| cmd.equals("\\edef") || cmd.equals("\\xdef")
						|| cmd.equals("\\let");
			}

			String typeOf(String cmd) {
				HashMap row = row(cmd);
				if (row == null) {
					if (glob.get("alphabets") instanceof HashMap alphabets && alphabets.containsKey(cmd))
						return "IGNORE";
					return "";
				}
				if (row.get("type") != null) return String.valueOf(row.get("type"));
				if (row.get("text") instanceof HashMap text) return String.valueOf(text.get("type"));
				if (row.get("math") instanceof HashMap math) return String.valueOf(math.get("type"));
				return "";
			}

			HashMap row(String cmd) {
				if (cmd.length() < 2 || cmd.charAt(0) != '\\') return null;
				if (glob.get("commandIndex") instanceof HashMap commands
						&& commands.get(cmd) instanceof HashMap command) return command;
				if (glob.get("symbols") instanceof HashMap symbols
						&& symbols.get(cmd) instanceof HashMap symbol) return symbol;
				if (glob.get("definitions") instanceof HashMap reference) {
					Object value = reference.get(cmd);
					if (value instanceof HashMap definition) return definition;
					if (value instanceof ArrayList list && !list.isEmpty()
							&& list.get(list.size() - 1) instanceof HashMap definition) return definition;
				}
				return null;
			}

			boolean known(String cmd) {
				if (row(cmd) != null) return true;
				if (glob.get("alphabets") instanceof HashMap alphabets && alphabets.containsKey(cmd))
					return true;
				return definitions.containsKey(cmd);
			}

			String defName() {
				skip();
				if (i < s.length() && s.charAt(i) == '\\') return command();
				if (i < s.length() && s.charAt(i) == '{') {
					String name = group().trim();
					return name.startsWith("\\") ? name : "\\" + name;
				}
				throw new IllegalStateException("definition name missing at " + i);
			}

			String command() {
				if (i >= s.length() || s.charAt(i) != '\\') return "";
				int start = i++;
				if (i >= s.length()) return "\\";
				char n = s.charAt(i);
				if (letter(n)) {
					while (i < s.length() && letter(s.charAt(i))) i++;
				} else i++;
				return s.substring(start, i);
			}

			boolean letter(char c) {
				return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '@';
			}

			void skip() {
				while (i < s.length()) {
					char c = s.charAt(i);
					if (c == '%') { comment(); continue; }
					if (c != ' ' && c != '\t' && c != '\n' && c != '\r') break;
					i++;
				}
			}

			void comment() {
				while (i < s.length() && s.charAt(i) != '\n') i++;
				if (i < s.length()) i++;
			}

			String group() {
				skip();
				if (i >= s.length() || s.charAt(i) != '{')
					throw new IllegalStateException("expected { at " + i);
				i++;
				int start = i;
				int depth = 1;
				while (i < s.length() && depth > 0) {
					char c = s.charAt(i);
					if (c == '%') { comment(); continue; }
					if (c == '\\' && i + 1 < s.length()) { i += 2; continue; }
					if (c == '{') depth++;
					else if (c == '}') depth--;
					if (depth > 0) i++;
				}
				if (depth != 0) throw new IllegalStateException("unclosed { at " + start);
				String text = s.substring(start, i);
				if (i < s.length() && s.charAt(i) == '}') i++;
				return text;
			}

			String brackets() {
				if (i >= s.length() || s.charAt(i) != '[') return "";
				i++;
				int start = i;
				int depth = 1;
				int brace = 0;
				while (i < s.length() && depth > 0) {
					char c = s.charAt(i);
					if (c == '\\' && i + 1 < s.length()) { i += 2; continue; }
					if (c == '{') brace++;
					else if (c == '}' && brace > 0) brace--;
					else if (c == '[' && brace == 0) depth++;
					else if (c == ']' && brace == 0) depth--;
					if (depth > 0) i++;
				}
				String text = s.substring(start, i);
				if (i < s.length() && s.charAt(i) == ']') i++;
				return text;
			}

			String read(Path path) {
				try {
					return Files.readString(path).replace("\r\n", "\n").replace('\r', '\n');
				} catch (IOException e) {
					throw new IllegalStateException("Cannot read " + path, e);
				}
			}
		}
		new Scan().load();
	}
}
