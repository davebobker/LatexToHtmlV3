package main;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Set;

import dsb.io5.Misc;

/**
 * Merges dropped LaTeX sources into latex-definitions.qjson in the data directory.
 * Eligible definitions are copied as written. They are not expanded.
 * definition-index.qjson is left unchanged.
 */
public class CreateDefinitionIndex {
	private static final Set<String> PREFIXES = Set.of(
			"\\long", "\\global", "\\outer", "\\protected");
	private static final Set<String> COMMANDS = Set.of(
			"\\newcommand", "\\renewcommand", "\\providecommand",
			"\\newenvironment", "\\renewenvironment",
			"\\DeclareRobustCommand", "\\DeclareSIUnit",
			"\\siunitx_declare_unit:Nn",
			"\\def", "\\gdef", "\\edef", "\\xdef",
			"\\let");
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
			"reversemarginpar", "normalmarginpar",
			"thepage", "pagenumber");
	private static final Set<String> CONDITIONAL = Set.of(
			"if", "ifx", "ifnum", "ifdim", "ifodd", "ifdefined", "ifcsname",
			"iftrue", "iffalse", "else", "fi", "newif");
	private static final Set<String> STARRED = Set.of(
			"\\newcommand", "\\renewcommand", "\\providecommand",
			"\\newenvironment", "\\renewenvironment",
			"\\DeclareRobustCommand");
	private static final Set<String> PRIMITIVES = Set.of(
			"\\def", "\\gdef", "\\edef", "\\xdef");

	public static String run(Path[] dropped, HashMap glob) {
		StringBuilder report = new StringBuilder();
		StringBuilder unreadable = new StringBuilder();
		StringBuilder syntax = new StringBuilder();
		StringBuilder rejected = new StringBuilder();
		if (dropped == null || dropped.length == 0) {
			return "Drop one or more LaTeX source files first.\n";
		}
		Path home = null;
		for (Path path : dropped) {
			if (path == null || !accepted(path) || !Files.isRegularFile(path)) continue;
			home = path.toAbsolutePath().getParent();
			if (home != null) break;
		}
		if (home == null) {
			for (Path path : dropped) {
				if (path == null) continue;
				if (!accepted(path)) {
					rejected.append(path).append('\n');
					continue;
				}
				unreadable.append(path).append('\n');
			}
			report.append("Files processed: 0\n");
			report.append("New definitions added: 0\n");
			report.append("Existing definitions replaced: 0\n");
			report.append("Total entries: 0\n");
			list(report, "Unreadable files", unreadable);
			list(report, "Unrecognised definition syntax", syntax);
			list(report, "Files not accepted", rejected);
			return report.toString();
		}
		Path indexFile;
		try {
			Path appDir = Path.of(Misc.appDir("LatexToHtml").toString());
			HashMap pointer = Misc.qjsonParse(Files.readString(appDir.resolve("settings.qjson")));
			indexFile = Path.of((String) pointer.get("dataDir")).resolve("latex-definitions.qjson");
		} catch (Exception ex) {
			return "Unreadable files:\nsettings.qjson\n" + ex + "\n";
		}
		HashMap<String, HashMap> index = new HashMap<>();
		if (Files.isRegularFile(indexFile)) {
			try {
				HashMap parsed = Misc.qjsonParse(Files.readString(indexFile));
				if (parsed != null) {
					for (Object key : parsed.keySet()) {
					if (key instanceof String name && parsed.get(key) instanceof HashMap row) {
						Object body = row.get("definition");
						if (body instanceof String text)
							row.put("definition", sanitize(text));
						index.put(name, row);
					}
					}
				}
			} catch (Exception ex) {
				return "Unreadable files:\n" + indexFile + "\n" + ex + "\n";
			}
		}
		int[] counts = new int[12];
		StringBuilder skipped = new StringBuilder();
		for (Path path : dropped) {
			if (path == null) continue;
			if (!accepted(path)) {
				rejected.append(path).append('\n');
				continue;
			}
			if (!Files.isRegularFile(path)) {
				unreadable.append(path).append('\n');
				continue;
			}
			collect(path, index, syntax, unreadable, skipped, counts, true, false, glob);
		}
		int processed = counts[0];
		int added = counts[1];
		int replaced = counts[2];
		try {
			Files.createDirectories(indexFile.getParent());
			Files.writeString(indexFile, Misc.qjsonWrite(index));
		} catch (IOException ex) {
			unreadable.append(indexFile).append('\n');
		}
		report.append("Files processed: ").append(processed).append('\n');
		report.append("New definitions added: ").append(added).append('\n');
		report.append("Existing definitions replaced: ").append(replaced).append('\n');
		report.append("Definitions omitted: ").append(counts[3]).append('\n');
		report.append("  internal name: ").append(counts[4]).append('\n');
		report.append("  layout name: ").append(counts[5]).append('\n');
		report.append("  edef: ").append(counts[6]).append('\n');
		report.append("  let: ").append(counts[7]).append('\n');
		report.append("  conditional: ").append(counts[8]).append('\n');
		report.append("  internal command in body: ").append(counts[9]).append('\n');
		report.append("  layout body: ").append(counts[10]).append('\n');
		report.append("Layout files omitted: ").append(counts[11]).append('\n');
		int todos = 0;
		for (Object value : index.values())
			if (value instanceof HashMap row && "TODO".equals(String.valueOf(row.get("type")))) todos++;
		report.append("Ineligible renewals marked TODO: ").append(todos).append('\n');
		report.append("Total entries: ").append(index.size()).append('\n');
		list(report, "Unreadable files", unreadable);
		list(report, "Unrecognised definition syntax", syntax);
		list(report, "Skipped keys", skipped);
		list(report, "Files not accepted", rejected);
		report.append(indexFile).append('\n');
		return report.toString();
	}

	public static HashMap indexProject(ArrayList<Path> files, Path preambleOnly,
			StringBuilder problems, HashMap glob) throws IOException {
		HashMap index = new HashMap();
		StringBuilder syntax = new StringBuilder();
		StringBuilder unreadable = new StringBuilder();
		StringBuilder skipped = new StringBuilder();
		int[] counts = new int[12];
		if (files != null) {
			Path stop = preambleOnly == null ? null : preambleOnly.toAbsolutePath().normalize();
			for (Path path : files) {
				if (path == null || !Files.isRegularFile(path)) {
					if (path != null) unreadable.append(path).append('\n');
					continue;
				}
				boolean preamble = stop != null && path.toAbsolutePath().normalize().equals(stop);
				collect(path, index, syntax, unreadable, skipped, counts, true, preamble, glob);
			}
		}
		if (!unreadable.isEmpty()) throw new IOException(unreadable.toString());
		if (problems != null) {
			problems.append("Files processed: ").append(counts[0]).append('\n');
			problems.append("Definitions omitted: ").append(counts[3]).append('\n');
			problems.append("  internal name: ").append(counts[4]).append('\n');
			problems.append("  layout name: ").append(counts[5]).append('\n');
			problems.append("  edef: ").append(counts[6]).append('\n');
			problems.append("  let: ").append(counts[7]).append('\n');
			problems.append("  conditional: ").append(counts[8]).append('\n');
			problems.append("  internal command in body: ").append(counts[9]).append('\n');
			problems.append("  layout body: ").append(counts[10]).append('\n');
			problems.append("Layout files omitted: ").append(counts[11]).append('\n');
			int todos = 0;
			for (Object value : index.values())
				if (value instanceof HashMap row && "TODO".equals(String.valueOf(row.get("type")))) todos++;
			problems.append("Ineligible renewals marked TODO: ").append(todos).append('\n');
			problems.append("Total entries: ").append(index.size()).append('\n');
			if (!skipped.isEmpty())
				problems.append("Representation problems:\n").append(skipped);
			if (!syntax.isEmpty())
				problems.append("Unrecognised definition syntax:\n").append(syntax);
		}
		return index;
	}

	private static void collect(Path path, HashMap index,
			StringBuilder syntax, StringBuilder unreadable, StringBuilder skipped, int[] counts,
			boolean commandKeys, boolean preamble, HashMap glob) {
		String fileName = path.getFileName().toString();
		String lower = fileName.toLowerCase();
		if (lower.endsWith(".clo") || lower.endsWith(".fd") || lower.endsWith(".dfu")
				|| lower.endsWith("enc.def")
				|| lower.equals("geometry.sty") || lower.equals("fancyhdr.sty")
				|| lower.startsWith("everypage") || lower.startsWith("atbegshi")
				|| lower.startsWith("microtype") || lower.equals("crop.sty")
				|| lower.startsWith("setspace") || lower.equals("fontenc.sty")
				|| lower.equals("inputenc.sty") || lower.equals("fontspec.sty")
				|| lower.startsWith("textcomp")) {
			counts[11]++;
			return;
		}
		String text;
		try {
			text = Files.readString(path);
		} catch (IOException ex) {
			try {
				text = new String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1);
			} catch (IOException again) {
				unreadable.append(path).append('\n');
				return;
			}
		}
		text = text.replace("\r\n", "\n").replace('\r', '\n');
		if (text.startsWith("\uFEFF")) text = text.substring(1);
		counts[0]++;
		int[] at = new int[] {0};
		int line = 1;
		int walked = 0;
		while (at[0] < text.length()) {
			while (walked < at[0]) {
				if (text.charAt(walked) == '\n') line++;
				walked++;
			}
			char c = text.charAt(at[0]);
			if (c == '%') { skipComment(text, at); continue; }
			if (c != '\\') { at[0]++; continue; }
			int start = at[0];
			String cmd = command(text, at);
			if (preamble && cmd.equals("\\begin")) {
				int mark = at[0];
				skipSpace(text, at);
				if (at[0] < text.length() && text.charAt(at[0]) == '{') {
					String group = delimited(text, at, '{', '}');
					if (group != null && group.substring(1, group.length() - 1).trim().equals("document"))
						return;
				} else at[0] = mark;
				continue;
			}
			if (cmd.length() < 2 || PREFIXES.contains(cmd) || !COMMANDS.contains(cmd)) continue;
			if (STARRED.contains(cmd)) {
				skipSpace(text, at);
				if (at[0] < text.length() && text.charAt(at[0]) == '*') at[0]++;
			}
			String name = definedName(text, at);
			if (name == null) {
				syntax.append(fileName).append(':').append(start).append(' ')
						.append(cmd).append(" name missing\n");
				continue;
			}
			StringBuilder body = new StringBuilder();
			String failure = definition(text, at, cmd, body);
			if (failure != null) {
				syntax.append(fileName).append(':').append(start).append(' ')
						.append(cmd).append(' ').append(failure).append('\n');
				continue;
			}
			String bare = name.endsWith("*") ? name.substring(0, name.length() - 1) : name;
			int reason = 0;
			if (bare.indexOf('@') >= 0) reason = 4;
			else if (LAYOUT.contains(bare) || bare.endsWith("penalty")) reason = 5;
			else if (cmd.equals("\\edef") || cmd.equals("\\xdef")) reason = 6;
			else if (cmd.equals("\\let")) {
				String target = body.toString().trim();
				if (target.startsWith("=")) target = target.substring(1).trim();
				boolean keep = false;
				HashMap commands = glob == null ? null : (HashMap) glob.get("commandIndex");
				HashMap symbols = glob == null ? null : (HashMap) glob.get("symbols");
				if (target.startsWith("\\")
						&& commands != null
						&& commands.get(target) instanceof HashMap targetRow
						&& !"MACRO".equals(String.valueOf(targetRow.get("type")))
						&& !"TODO".equals(String.valueOf(targetRow.get("type"))))
					keep = true;
				if (!keep && target.startsWith("\\") && symbols != null && symbols.containsKey(target))
					keep = true;
				if (!keep) reason = 7;
			} else {
				String b = body.toString();
				boolean conditional = false;
				boolean internal = b.indexOf('@') >= 0;
				int p = 0;
				while (p < b.length()) {
					if (b.charAt(p) != '\\') { p++; continue; }
					int q = p + 1;
					if (q < b.length() && letter(b.charAt(q))) {
						while (q < b.length() && letter(b.charAt(q))) q++;
					} else if (q < b.length()) q++;
					String word = b.substring(p + 1, q);
					if (CONDITIONAL.contains(word)) conditional = true;
					if (word.indexOf('@') >= 0) internal = true;
					p = q;
				}
				if (conditional) reason = 8;
				else if (internal) reason = 9;
				else {
					boolean layoutOnly = true;
					boolean saw = false;
					p = 0;
					while (p < b.length()) {
						char ch = b.charAt(p);
						if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') { p++; continue; }
						if (ch != '\\') {
							if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) { layoutOnly = false; break; }
							p++;
							continue;
						}
						int q = p + 1;
						if (q < b.length() && letter(b.charAt(q))) {
							while (q < b.length() && letter(b.charAt(q))) q++;
						} else if (q < b.length()) q++;
						String word = b.substring(p + 1, q);
						p = q;
						if (!(LAYOUT.contains(word) || word.equals("setlength") || word.equals("addtolength")
								|| word.equals("settowidth") || word.equals("settoheight") || word.equals("settodepth")
								|| word.equals("vspace") || word.equals("hspace") || word.equals("newpage")
								|| word.equals("pagebreak") || word.equals("nopagebreak") || word.equals("clearpage")
								|| word.equals("cleardoublepage") || word.equals("pagestyle")
								|| word.equals("thispagestyle") || word.equals("pagenumbering")
								|| word.equals("geometry") || word.equals("newgeometry")
								|| word.equals("enlargethispage"))) {
							layoutOnly = false;
							break;
						}
						saw = true;
						if (p < b.length() && b.charAt(p) == '*') p++;
						while (p < b.length()) {
							char s = b.charAt(p);
							if (s != ' ' && s != '\t' && s != '\n' && s != '\r') break;
							p++;
						}
						if (p < b.length() && b.charAt(p) == '[') {
							int depth = 0;
							int braces = 0;
							do {
								char s = b.charAt(p);
								if (s == '\\' && p + 1 < b.length()) { p += 2; continue; }
								if (s == '{') braces++;
								else if (s == '}' && braces > 0) braces--;
								else if (braces == 0 && s == '[') depth++;
								else if (braces == 0 && s == ']') depth--;
								p++;
							} while (p < b.length() && depth > 0);
						}
						int groups = (word.equals("setlength") || word.equals("addtolength")
								|| word.equals("settowidth") || word.equals("settoheight")
								|| word.equals("settodepth")) ? 2
								: (word.equals("vspace") || word.equals("hspace") || word.equals("pagestyle")
										|| word.equals("thispagestyle") || word.equals("pagenumbering")
										|| word.equals("geometry") || word.equals("newgeometry")
										|| word.equals("enlargethispage")) ? 1 : 0;
						for (int g = 0; g < groups && p < b.length(); g++) {
							while (p < b.length()) {
								char s = b.charAt(p);
								if (s != ' ' && s != '\t' && s != '\n' && s != '\r') break;
								p++;
							}
							if (p >= b.length() || b.charAt(p) != '{') break;
							int depth = 0;
							do {
								char s = b.charAt(p);
								if (s == '\\' && p + 1 < b.length()) { p += 2; continue; }
								if (s == '{') depth++;
								else if (s == '}') depth--;
								p++;
							} while (p < b.length() && depth > 0);
						}
					}
					if (saw && layoutOnly) reason = 10;
				}
			}
			boolean renew = cmd.equals("\\renewcommand") || cmd.equals("\\renewenvironment");
			String key = commandKeys ? name : fileName + "." + name;
			if (reason != 0) {
				if (counts.length > 3) counts[3]++;
				if (counts.length > reason) counts[reason]++;
				if (renew && reason >= 6 && bareKey(key)) {
					ArrayList drop = new ArrayList();
					for (Object item : new ArrayList(index.keySet()))
						if (item instanceof String stored
								&& (stored.equals(name) || stored.endsWith("." + name)))
							drop.add(stored);
					for (Object item : drop) index.remove(item);
					HashMap todo = new HashMap();
					todo.put("type", "TODO");
					todo.put("source", fileName);
					todo.put("line", line);
					index.put(key, todo);
				} else if (reason <= 5) {
					ArrayList drop = new ArrayList();
					for (Object item : new ArrayList(index.keySet()))
						if (item instanceof String stored
								&& (stored.equals(name) || stored.endsWith("." + name)))
							drop.add(stored);
					for (Object item : drop) index.remove(item);
				}
				continue;
			}
			if (!bareKey(key)) {
				skipped.append(key).append('\n');
				continue;
			}
			boolean replace = renew || cmd.equals("\\def") || cmd.equals("\\gdef");
			boolean provide = cmd.equals("\\providecommand");
			boolean exists = false;
			ArrayList drop = new ArrayList();
			for (Object item : new ArrayList(index.keySet())) {
				if (item instanceof String stored && (stored.equals(name) || stored.endsWith("." + name))) {
					exists = true;
					if (replace && !stored.equals(key)) drop.add(stored);
				}
			}
			if (exists && !replace) continue;
			for (Object item : drop) index.remove(item);
			HashMap row = new HashMap();
			row.put("type", cmd.substring(1));
			row.put("definition", sanitize(body.toString()));
			row.put("source", fileName);
			row.put("line", line);
			if (provide && exists) continue;
			if (exists) counts[2]++;
			else counts[1]++;
			index.put(key, row);
		}
	}

	private static String sanitize(String text) {
		return text.replace("`", "").replace("/*", "/\u200b*");
	}

	private static boolean bareKey(String key) {
		if (key == null || key.isEmpty()) return false;
		char first = key.charAt(0);
		char last = key.charAt(key.length() - 1);
		if (first == ' ' || first == '\t' || first == '\n' || first == '\r') return false;
		if (last == ' ' || last == '\t' || last == '\n' || last == '\r') return false;
		for (int i = 0; i < key.length(); i++) {
			char c = key.charAt(i);
			if (c == ',' || c == ':' || c == '{' || c == '}' || c == '[' || c == ']'
					|| c == '\n' || c == '\r')
				return false;
		}
		return true;
	}

	private static void list(StringBuilder report, String label, StringBuilder items) {
		if (items.isEmpty()) report.append(label).append(": none\n");
		else report.append(label).append(":\n").append(items);
	}

	private static boolean accepted(Path path) {
		Path file = path.getFileName();
		if (file == null) return false;
		String name = file.toString().toLowerCase();
		return name.endsWith(".cls") || name.endsWith(".sty") || name.endsWith(".tex")
				|| name.endsWith(".def") || name.endsWith(".ltx");
	}

	private static String definition(String text, int[] at, String cmd, StringBuilder body) {
		if (cmd.equals("\\let")) {
			copySpace(text, at, body);
			if (at[0] < text.length() && text.charAt(at[0]) == '=') {
				body.append('=');
				at[0]++;
				copySpace(text, at, body);
			}
			String token = token(text, at);
			if (token == null) return "token missing";
			body.append(token);
			return null;
		}
		if (PRIMITIVES.contains(cmd)) {
			body.append(parameter(text, at));
			String group = delimited(text, at, '{', '}');
			if (group == null) return "unclosed definition";
			body.append(group);
			return null;
		}
		copySpace(text, at, body);
		if (at[0] < text.length() && text.charAt(at[0]) == '[') {
			String arity = delimited(text, at, '[', ']');
			if (arity == null) return "unclosed definition";
			body.append(arity);
			copySpace(text, at, body);
			if (at[0] < text.length() && text.charAt(at[0]) == '[') {
				String fallback = delimited(text, at, '[', ']');
				if (fallback == null) return "unclosed definition";
				body.append(fallback);
				copySpace(text, at, body);
			}
		}
		String begin = delimited(text, at, '{', '}');
		if (begin == null) return "unclosed definition";
		body.append(begin);
		if (cmd.equals("\\newenvironment") || cmd.equals("\\renewenvironment")) {
			copySpace(text, at, body);
			String end = delimited(text, at, '{', '}');
			if (end == null) return "unclosed definition";
			body.append(end);
		}
		return null;
	}

	private static String definedName(String text, int[] at) {
		skipSpace(text, at);
		if (at[0] >= text.length()) return null;
		if (text.charAt(at[0]) == '{') {
			String group = delimited(text, at, '{', '}');
			if (group == null) return null;
			String name = group.substring(1, group.length() - 1).trim();
			if (name.startsWith("\\")) name = name.substring(1).trim();
			if (!plainName(name)) return null;
			return name;
		}
		if (text.charAt(at[0]) == '\\') {
			String cmd = command(text, at);
			if (cmd.length() < 2) return null;
			return cmd.substring(1);
		}
		return null;
	}

	private static boolean plainName(String name) {
		if (name.isEmpty()) return false;
		for (int k = 0; k < name.length(); k++) {
			char c = name.charAt(k);
			if (c <= ' ' || c == '{' || c == '}' || c == '%') return false;
		}
		return true;
	}

	private static String parameter(String text, int[] at) {
		StringBuilder out = new StringBuilder();
		while (at[0] < text.length()) {
			char c = text.charAt(at[0]);
			if (c == '%') { skipComment(text, at); continue; }
			if (c == '\\' && at[0] + 1 < text.length()) {
				out.append(c).append(text.charAt(at[0] + 1));
				at[0] += 2;
				continue;
			}
			if (c == '{') break;
			out.append(c);
			at[0]++;
		}
		return out.toString();
	}

	private static String delimited(String text, int[] at, char open, char close) {
		if (at[0] >= text.length() || text.charAt(at[0]) != open) return null;
		int start = at[0];
		boolean brace = open == '{';
		StringBuilder out = new StringBuilder();
		int depth = 0;
		int braces = 0;
		while (at[0] < text.length()) {
			char c = text.charAt(at[0]);
			if (c == '%') { skipComment(text, at); continue; }
			if (c == '\\' && at[0] + 1 < text.length()) {
				out.append(c).append(text.charAt(at[0] + 1));
				at[0] += 2;
				continue;
			}
			if (brace) {
				if (c == open) depth++;
				else if (c == close) depth--;
			} else {
				if (c == '{') braces++;
				else if (c == '}' && braces > 0) braces--;
				else if (braces == 0 && c == open) depth++;
				else if (braces == 0 && c == close) depth--;
			}
			out.append(c);
			at[0]++;
			if (depth == 0) return out.toString();
		}
		at[0] = start;
		return null;
	}

	private static String token(String text, int[] at) {
		if (at[0] >= text.length() || text.charAt(at[0]) == '%') return null;
		if (text.charAt(at[0]) == '\\') {
			String cmd = command(text, at);
			return cmd.length() < 2 ? null : cmd;
		}
		return String.valueOf(text.charAt(at[0]++));
	}

	private static String command(String text, int[] at) {
		if (at[0] >= text.length() || text.charAt(at[0]) != '\\') return "";
		int start = at[0]++;
		if (at[0] >= text.length()) return "\\";
		char n = text.charAt(at[0]);
		if (letter(n)) {
			while (at[0] < text.length() && letter(text.charAt(at[0]))) at[0]++;
		} else at[0]++;
		return text.substring(start, at[0]);
	}

	private static boolean letter(char c) {
		return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '@'
				|| c == '_' || c == ':';
	}

	private static void copySpace(String text, int[] at, StringBuilder out) {
		while (at[0] < text.length()) {
			char c = text.charAt(at[0]);
			if (c == '%') { skipComment(text, at); continue; }
			if (c != ' ' && c != '\t' && c != '\n') break;
			out.append(c);
			at[0]++;
		}
	}

	private static void skipSpace(String text, int[] at) {
		while (at[0] < text.length()) {
			char c = text.charAt(at[0]);
			if (c == '%') { skipComment(text, at); continue; }
			if (c != ' ' && c != '\t' && c != '\n') break;
			at[0]++;
		}
	}

	private static void skipComment(String text, int[] at) {
		if (at[0] >= text.length() || text.charAt(at[0]) != '%') return;
		while (at[0] < text.length() && text.charAt(at[0]) != '\n') at[0]++;
		if (at[0] < text.length()) at[0]++;
	}
}
