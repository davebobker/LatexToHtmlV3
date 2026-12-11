package main;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * First-stage conversion. Records are HashMaps. One fatal exception is caught by html.
 */
public class Convert {
	public ArrayList diagnostics = new ArrayList();
	private HashMap S;
	private final MathRender mathrender;
	private final HashMap glob;

	public Convert(MathRender mathrender, HashMap glob) {
		this.mathrender = mathrender;
		this.glob = glob;
	}
	private static final String CITE_NAMESPACE = "\u001F";
	private static final int MACRO_DEPTH = 64;
	private static final int INCLUDE_DEPTH = 32;
	private static final int SCAN_DEPTH = 128;
	private static final long STEP_LIMIT = 10000000L;
	private static final Set<String> CONDITIONALS = Set.of(
			"\\if", "\\ifx", "\\ifnum", "\\ifdim", "\\ifodd", "\\ifdefined",
			"\\ifcsname", "\\iftrue", "\\iffalse", "\\else", "\\fi", "\\newif");
	private static final Set<String> KINDS = Set.of(
			"star", "optional-text", "optional-math", "optional-options",
			"text", "math", "token", "space-delimited", "filename", "identifier", "url",
			"column-spec", "options", "delimiter", "group");

	private final class Fatal extends RuntimeException {
		final String code;
		final String command;
		final String path;
		final Integer offset;
		final String detail;
		final String commandName;
		Fatal(String code, String command, String path, Integer offset, String detail) {
			super(detail);
			this.code = code;
			this.command = command;
			this.path = path;
			this.offset = offset;
			this.detail = detail;
			Object active = S == null ? null : S.get("commandName");
			this.commandName = active == null ? null : String.valueOf(active);
		}
	}

	public String html(String filename) {
		diagnostics = new ArrayList();
		Path output = null;
		Object savedIndex = glob.get("commandIndex");
		HashMap localIndex = new HashMap(savedIndex instanceof HashMap map ? map : new HashMap());
		glob.put("commandIndex", localIndex);
		try {
			S = state();
			diagnostics = (ArrayList) S.get("diagnostics");
			Path file = Path.of(filename).toAbsolutePath();
			Path parent = file.getParent();
			if (parent == null) fail("NO_PARENT", null, "TeX file has no parent");
			S.put("projectRoot", parent.toRealPath());
			output = parent.resolve("workarea").resolve("output.html");
			Files.deleteIfExists(output);
			validate();
			HashMap counters = (HashMap) S.get("counters");
			HashMap commands = glob.get("commandIndex") instanceof HashMap found ? found : new HashMap();
			for (Object item : commands.entrySet()) {
				var entry = (java.util.Map.Entry) item;
				if (entry.getValue() instanceof HashMap row
						&& "counter".equals(String.valueOf(row.get("type")))) {
					int init = row.get("init") instanceof Number n ? n.intValue() : 1;
					counters.put(String.valueOf(entry.getKey()), init - 1);
				}
			}
			if (!Files.isRegularFile(file)) fail("MISSING_FILE", null, "TeX file not found");
			Path real = file.toRealPath();
			String text = readText(real);
			HashMap cursor = cursor(frame(text, 0, text.length(), real, 0, "source", null));
			S.put("cursor", cursor);
			includes().add(real);
			S.put("phase", "PREAMBLE");
			String fragment = paragraphs(scan(cursor, S));
			includes().remove(real);
			if (!Boolean.TRUE.equals(S.get("documentSeen"))) {
				record("error", "MISSING_DOCUMENT", null, "document environment missing");
				return null;
			}
			if (!Boolean.TRUE.equals(S.get("stop")))
				fail("UNCLOSED_DOCUMENT", "\\end", "missing \\end{document}");
			ArrayList pending = S.get("forwardRefs") instanceof ArrayList refs ? refs : null;
			HashMap labels = S.get("labels") instanceof HashMap known ? known : null;
			if (pending != null) {
				for (int n = 0; n < pending.size(); n++) {
					String key = String.valueOf(pending.get(n));
					String token = "data-ref=\"" + n + "\"";
					int at = fragment.indexOf(token);
					if (at < 0) continue;
					int start = fragment.lastIndexOf("<a ", at);
					int end = fragment.indexOf("</a>", at);
					if (start < 0 || end < 0) continue;
					end += 4;
					Object rec = labels == null ? null : labels.get(key);
					boolean cite = key.startsWith(CITE_NAMESPACE);
					String shownKey = cite ? key.substring(CITE_NAMESPACE.length()) : key;
					if (rec instanceof HashMap found) {
						String shown = found.get("html") instanceof String rich
								? rich : escape(String.valueOf(found.get("number")));
						String link = "<a href=\"#" + escape(String.valueOf(found.get("anchor"))) + "\">"
								+ shown + "</a>";
						fragment = fragment.substring(0, start) + link + fragment.substring(end);
					} else record("error", "UNRESOLVED_REF", cite ? "\\cite" : "\\ref", shownKey);
				}
			}
			Files.createDirectories(output.getParent());
			Files.writeString(output, fragment);
			return fragment;
		} catch (Fatal ex) {
			if (S != null && ex.commandName != null) S.put("commandName", ex.commandName);
			record("error", ex.code, ex.command, ex.detail);
			return null;
		} catch (IOException ex) {
			record("error", "IO", null, ex.toString());
			return null;
		} finally {
			glob.put("commandIndex", savedIndex);
		}
	}

	public boolean validate() {
		if (S == null) S = state();
		HashMap commands = glob.get("commandIndex") instanceof HashMap found ? found : null;
		if (commands == null)
			fail("INVALID_CONTRACT", null, "dictionary missing");
		if (glob.get("symbols") instanceof HashMap symbols) {
			for (Object item : symbols.entrySet()) {
				var entry = (java.util.Map.Entry) item;
				String name = String.valueOf(entry.getKey());
				if (!(entry.getValue() instanceof HashMap row)) {
					fail("INVALID_CONTRACT", name, "render row");
					return false;
				}
				Object text = row.get("text");
				Object unicode = row.get("unicode");
				if (!(text instanceof String) && !(unicode instanceof Number) && !(row.get("space") instanceof Number))
					fail("INVALID_CONTRACT", name, "symbol has neither text nor unicode");
			}
		}
		for (Object item : commands.entrySet()) {
			var entry = (java.util.Map.Entry) item;
			String name = String.valueOf(entry.getKey());
			if (!(entry.getValue() instanceof HashMap row)) {
				fail("INVALID_CONTRACT", name, "render row");
				return false;
			}
			ArrayList<HashMap> faces = new ArrayList<>();
			if (row.get("text") instanceof HashMap || row.get("math") instanceof HashMap) {
				if (row.get("type") != null) fail("INVALID_CONTRACT", name, "render type");
				if (row.get("text") instanceof HashMap textSide) faces.add(textSide);
				if (row.get("math") instanceof HashMap mathSide) faces.add(mathSide);
			} else faces.add(row);
			for (HashMap side : faces) {
			String type = String.valueOf(side.get("type"));
			if (type.equals("SYMBOL")) {
				Object text = side.get("text");
				Object unicode = side.get("unicode");
				if (text == null && !(unicode instanceof Integer))
					fail("INVALID_CONTRACT", name, "symbol has neither text nor unicode");
			} else if (type.equals("counter")) {
				if (name.indexOf('\\') >= 0) fail("INVALID_CONTRACT", name, "counter key");
				if (side.get("template") != null) fail("INVALID_CONTRACT", name, "counter template");
				if (side.get("init") != null && !(side.get("init") instanceof Number))
					fail("INVALID_CONTRACT", name, "init");
				if (side.get("format") != null) {
					String format = String.valueOf(side.get("format"));
					if (!format.equals("arabic") && !format.equals("roman") && !format.equals("Roman")
							&& !format.equals("alph") && !format.equals("Alph"))
						fail("INVALID_CONTRACT", name, "format");
				}
				if (side.get("parent") != null) {
					String parent = String.valueOf(side.get("parent"));
					Object target = commands.get(parent);
					if (!(target instanceof HashMap parentRow)
							|| !"counter".equals(String.valueOf(parentRow.get("type"))))
						fail("INVALID_CONTRACT", name, "missing parent");
				}
			} else if (type.equals("HTML") || type.equals("IGNORE") || type.equals("JAVA")
					|| type.equals("TODO") || type.equals("MACRO")) {
				if (!name.startsWith("\\")) fail("INVALID_CONTRACT", name, "command key");
				if (type.equals("HTML")) {
					if (!(side.get("template") instanceof String))
						fail("INVALID_CONTRACT", name, "template");
				} else if (type.equals("JAVA")) {
					if (!(side.get("handler") instanceof String handler) || handler.isBlank())
						fail("INVALID_CONTRACT", name, "handler");
					if (side.get("template") != null)
						fail("INVALID_CONTRACT", name, "template");
				} else if (side.get("template") != null)
					fail("INVALID_CONTRACT", name, "template");
				if (side.get("scope") != null && !"group".equals(String.valueOf(side.get("scope"))))
					fail("INVALID_CONTRACT", name, "scope");
				if (side.get("scope") != null && side.get("body") != null)
					fail("INVALID_CONTRACT", name, "scope");
				if (side.get("step") != null) {
					if (type.equals("IGNORE")) fail("INVALID_CONTRACT", name, "step");
					String step = String.valueOf(side.get("step"));
					Object target = commands.get(step);
					if (!(target instanceof HashMap stepRow)
							|| !"counter".equals(String.valueOf(stepRow.get("type"))))
						fail("INVALID_CONTRACT", name, "missing step");
					if (side.get("args") instanceof ArrayList list) {
						for (Object kind : list)
							if ("star".equals(String.valueOf(kind)))
								fail("INVALID_CONTRACT", name, "step");
					}
				}
				if (side.get("number") != null) {
					if (!type.equals("HTML") || !(side.get("number") instanceof String))
						fail("INVALID_CONTRACT", name, "number");
					String pattern = String.valueOf(side.get("number"));
					for (int i = 0; i < pattern.length(); i++) {
						if (pattern.charAt(i) == '#' || pattern.startsWith("$include", i))
							fail("INVALID_CONTRACT", name, "number");
						if (pattern.charAt(i) != '$') continue;
						int j = i + 1;
						if (j >= pattern.length()) fail("INVALID_CONTRACT", name, "number");
						char first = pattern.charAt(j);
						if (!((first >= 'A' && first <= 'Z') || (first >= 'a' && first <= 'z')))
							fail("INVALID_CONTRACT", name, "number");
						j++;
						while (j < pattern.length()) {
							char c = pattern.charAt(j);
							boolean more = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
									|| (c >= '0' && c <= '9');
							if (!more) break;
							j++;
						}
						String token = pattern.substring(i + 1, j);
						Object target = commands.get(token);
						if (!(target instanceof HashMap counter)
								|| !"counter".equals(String.valueOf(counter.get("type"))))
							fail("INVALID_CONTRACT", name, "number");
						i = j - 1;
					}
				}
				if (side.get("body") != null) {
					String body = String.valueOf(side.get("body"));
					if (!body.equals("environment") && !body.equals("math")
							&& !body.equals("table") && !body.equals("until"))
						fail("INVALID_CONTRACT", name, "body kind");
					if (body.equals("until") && side.get("until") == null)
						fail("INVALID_CONTRACT", name, "until missing");
				}
				checkArgs(side, name);
				if (type.equals("HTML")) checkTemplate(side, name);
				if (type.equals("MACRO")) {
					Object body = side.get("definition");
					try {
						if (body instanceof String text) parseMacro(operative(text));
						else if (body instanceof ArrayList list && !list.isEmpty()) {
							for (Object part : list) parseMacro(operative(part));
						} else fail("INVALID_CONTRACT", name, "macro value");
					} catch (Fatal ex) {
						fail("INVALID_CONTRACT", name, ex.detail);
					}
				}
			} else fail("INVALID_CONTRACT", name, "render type");
			}
		}
		for (Object item : commands.entrySet()) {
			var entry = (java.util.Map.Entry) item;
			if (!(entry.getValue() instanceof HashMap row)
					|| !"counter".equals(String.valueOf(row.get("type")))) continue;
			String name = String.valueOf(entry.getKey());
			HashSet<String> seen = new HashSet<>();
			String at = name;
			while (seen.add(at)) {
				Object next = commands.get(at);
				if (!(next instanceof HashMap map) || map.get("parent") == null) break;
				at = String.valueOf(map.get("parent"));
				if (seen.contains(at)) fail("INVALID_CONTRACT", name, "parent cycle");
			}
		}
		return true;
	}

	public String scan(HashMap cursor, HashMap state) {
		S = state;
		state.put("cursor", cursor);
		int depth = ((Number) state.get("scanDepth")).intValue() + 1;
		state.put("scanDepth", depth);
		if (depth > SCAN_DEPTH) fail("LIMIT_EXCEEDED", null, "scan depth");
		StringBuilder out = new StringBuilder();
		while (!Boolean.TRUE.equals(state.get("stop"))) {
			if (frames(cursor).isEmpty()) break;
			if (exhausted(top(cursor))) {
				pop(cursor);
				continue;
			}
			long before = ((Number) state.get("steps")).longValue();
			char c = peekChar(cursor);
			if (c == '%') { comment(cursor); }
			else if (c == ' ' || c == '\t' || c == '\n') out.append(whitespace(cursor));
			else if (c == '$') out.append(math(cursor, dollar(cursor), state));
			else if (c == '\\') out.append(commandStep(cursor, state));
			else if (c == '{') out.append(groupStep(cursor, state));
			else if (c == '}') { consume(cursor); if (body()) out.append(marker("UNMATCHED_BRACE", "}")); }
			else out.append(run(cursor));
			if (((Number) state.get("steps")).longValue() == before)
				fail("LIMIT_EXCEEDED", null, "scan made no progress");
		}
		state.put("scanDepth", depth - 1);
		return out.toString();
	}


	// Paragraphs belong to prose containers, not to inline arguments or list/table structure.
	private static final Set<String> PARAGRAPH_CONTAINERS = Set.of(
			"div", "section", "article", "main", "blockquote", "li", "dd", "figure", "figcaption");
	private static final Set<String> BLOCK_TAGS = Set.of(
			"div", "section", "article", "main", "blockquote", "li", "dd", "dt", "figure", "figcaption",
			"p", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "dl", "table", "thead", "tbody",
			"tfoot", "tr", "td", "th", "caption", "hr", "pre", "address", "header", "footer");
	private static final Set<String> VOID_TAGS = Set.of(
			"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr");
	private static final Pattern HTML_TOKEN = Pattern.compile(
			"<!--[\\s\\S]*?-->|</?[A-Za-z][A-Za-z0-9:_-]*(?:[^<>\"']|\"[^\"]*\"|'[^']*')*>|[^<]+|<");
	private static final Pattern HTML_NAME = Pattern.compile("^</?([A-Za-z][A-Za-z0-9:_-]*)");

	private String paragraphs(String html) {
		StringBuilder out = new StringBuilder();
		int paragraphId = 0;
		ArrayList<String> tags = new ArrayList<>();
		ArrayList<Boolean> prose = new ArrayList<>();
		ArrayList<Boolean> open = new ArrayList<>();
		ArrayList<Boolean> noindent = new ArrayList<>();
		tags.add(""); prose.add(true); open.add(false); noindent.add(false);
		Matcher tokens = HTML_TOKEN.matcher(html);
		while (tokens.find()) {
			String token = tokens.group();
			int level = tags.size() - 1;
			if (token.equals("<p class=\"noindent\">")) {
				if (prose.get(level) && !open.get(level)) noindent.set(level, true);
				continue;
			}
			if (token.equals("</p>") && !tags.get(level).equals("p")) {
				if (prose.get(level) && open.get(level)) { out.append("</p>\n"); open.set(level, false); }
				noindent.set(level, false);
				continue;
			}
			Matcher name = HTML_NAME.matcher(token);
			if (name.find()) {
				String tag = name.group(1).toLowerCase(Locale.ROOT);
				if (token.startsWith("</")) {
					if (level > 0 && tags.get(level).equals(tag)) {
						if (open.get(level)) out.append("</p>");
						tags.remove(level); prose.remove(level); open.remove(level); noindent.remove(level);
					}
					out.append(token);
					continue;
				}
				boolean block = BLOCK_TAGS.contains(tag) || token.contains("class=\"item-marker\"");
				if (prose.get(level)) {
					if (block && open.get(level)) { out.append("</p>"); open.set(level, false); }
					else if (!block && !open.get(level)) { out.append("<p id=\"p").append(++paragraphId).append("\" class=\"").append(noindent.get(level) ? "noindent" : "normal").append("\">"); noindent.set(level, false); open.set(level, true); }
				}
				out.append(token);
				if (!VOID_TAGS.contains(tag) && !token.endsWith("/>")) {
					boolean allow = PARAGRAPH_CONTAINERS.contains(tag)
							&& !token.contains("math-display") && !token.contains("class=\"diagram");
					tags.add(tag); prose.add(allow); open.add(false); noindent.add(false);
				}
			} else if (prose.get(level) && !token.startsWith("<!--")) {
				String[] parts = token.split("\\n[ \\t]*\\n(?:[ \\t]*\\n)*", -1);
				for (int i = 0; i < parts.length; i++) {
					if (i > 0) {
						if (open.get(level)) { out.append("</p>\n"); open.set(level, false); }
						noindent.set(level, false);
					}
					String part = parts[i];
					if (!open.get(level) && !part.isBlank()) { out.append("<p id=\"p").append(++paragraphId).append("\" class=\"").append(noindent.get(level) ? "noindent" : "normal").append("\">"); noindent.set(level, false); open.set(level, true); }
					if (open.get(level)) out.append(part.replace("\u2018\u2018", "\u201C")
							.replace("\u2019\u2019", "\u201D").replace("``", "\u201C").replace("''", "\u201D"));
				}
			} else out.append(token);
		}
		if (open.get(0)) out.append("</p>");
		return out.toString();
	}

	public HashMap readCommand(HashMap cursor) {
		HashMap frame = top(cursor);
		int offset = (Integer) frame.get("index");
		if (peekIn(frame) != '\\') fail("INCOMPLETE_COMMAND", null, "backslash expected");
		consumeIn(frame);
		int cp = peekIn(frame);
		if (cp < 0) {
			if (!moreAfter(cursor)) fail("INCOMPLETE_COMMAND", "\\", "backslash at end of input");
			return token("\\", false, frame, offset);
		}
		boolean word = letter(cp);
		StringBuilder name = new StringBuilder("\\");
		if (word) {
			while (letter(peekIn(frame))) name.appendCodePoint(consumeIn(frame));
		} else name.appendCodePoint(consumeIn(frame));
		return token(name.toString(), word, frame, offset);
	}

	public HashMap lookup(HashMap name, HashMap cursor, HashMap state) {
		S = state;
		String base = String.valueOf(name.get("name"));
		boolean word = Boolean.TRUE.equals(name.get("word"));
		boolean star = word && !frames(cursor).isEmpty() && peekIn(top(cursor)) == '*';
		if (star) {
			HashMap hit = search(base + "*");
			if (hit != null) { consumeIn(top(cursor)); return hit; }
		}
		return search(base);
	}

	public String command(HashMap cursor, HashMap match, HashMap state) {
		S = state;
		HashMap row = match.get("entry") instanceof HashMap found ? found : null;
		if (row != null) {
			Object chosen = row.get("text");
			if (chosen instanceof HashMap side) row = side;
		}
		String type = row == null ? "" : String.valueOf(row.get("type"));
		if (type.equals("SYMBOL")
				|| (type.equals("null") && row != null
						&& (row.get("unicode") instanceof Number
								|| row.get("text") instanceof String
								|| row.get("space") instanceof Number)))
			return symbol(row);
		if (type.equals("MACRO") || (type.equals("TODO") && !operative(row.get("definition")).isEmpty())) {
			expansion(match, cursor, state);
			return "";
		}
		Object priorName = state.get("commandName");
		state.put("commandName", match.get("name"));
		try {
		HashMap collected = arguments(cursor, row == null ? new HashMap() : row, state);
		if (row == null) fail("INVALID_CONTRACT", String.valueOf(match.get("name")), "render row");
		if (type.equals("IGNORE")) return scanSlice(collected.get("body"), state);
			if (type.equals("HTML")) {
				if (row.get("headDefault") instanceof String fallback
						&& collected.get("arguments") instanceof ArrayList heads && !heads.isEmpty()
						&& raw(heads.get(0)).isBlank()) {
					HashMap slice = new HashMap();
					slice.put("text", fallback);
					heads.set(0, slice);
				}
				return template(row, collected, state);
			}
			if (type.equals("JAVA")) {
				String handler = String.valueOf(row.get("handler"));
				ArrayList args = (ArrayList) collected.get("arguments");
				String called = String.valueOf(match.get("name"));
				if ("math".equals(row.get("body")) && row.get("envName") != null) {
					String expression = collectMathBody(collected, state);
					String svg;
					try {
						svg = mathrender.renderEnvironment(called, expression);
					} catch (RuntimeException ex) {
						record("error", "MATH_RENDER", called, expression + ": " + ex.getMessage());
						svg = span("math-placeholder-display conversion-error", escape(expression));
					}
					return "<div class=\"math-display\" style=\"text-align:center\">" + svg + "</div>";
				}
				if ("include".equals(handler)) {
					Object file = args == null || args.isEmpty() ? null : args.get(0);
					if (file instanceof HashMap slice) include(slice, state);
					else fail("INCLUDE_MISSING", called, "filename missing");
					return "";
				}
				if ("CrossRef".equals(handler)) {
					if (called.startsWith("\\")) called = called.substring(1);
					String key = args == null || args.isEmpty() ? "" : raw(args.get(0)).trim();
					if ("label".equals(called)) {
						Object anchor = state.get("anchor");
						Object shown = state.get("anchorNumber");
						if (!(anchor instanceof String id) || id.isEmpty()
								|| !(shown instanceof String text) || text.isEmpty()) {
							record("error", "LABEL_WITHOUT_TARGET", "\\label", key);
							return "";
						}
						HashMap labels = state.get("labels") instanceof HashMap map ? map : new HashMap();
						state.put("labels", labels);
						HashMap rec = new HashMap();
						rec.put("anchor", id);
						rec.put("number", shown);
						labels.put(key, rec);
						return "";
					}
					HashMap labels = state.get("labels") instanceof HashMap map ? map : null;
					Object rec = labels == null ? null : labels.get(key);
					if (rec instanceof HashMap foundRef) {
						String shown = String.valueOf(foundRef.get("number"));

						return "<a href=\"#" + escape(String.valueOf(foundRef.get("anchor"))) + "\">"
								+ escape(shown) + "</a>";
					}
					ArrayList pending = state.get("forwardRefs") instanceof ArrayList list ? list : new ArrayList();
					state.put("forwardRefs", pending);
					pending.add(key);
					return "<a data-ref=\"" + (pending.size() - 1) + "\" class=\"conversion-error\">\\ref</a>";
				}
				if ("Accent".equals(handler)) {
					int mark = row.get("mark") instanceof Number code ? code.intValue() : 0;
					String base = args == null || args.isEmpty() ? "" : raw(args.get(0));
					return accent(base, mark);
				}
				if ("Theorem".equals(handler)) return theoremCommand(called, args, state);
				if ("Cite".equals(handler)) return citeCommand(called, collected, state);
				if ("Title".equals(handler)) return titleCommand(called, args, state);
				record("error", "UNKNOWN_HANDLER", called, handler);
				return span("conversion-error", escape(called));
			}
			if (type.equals("TODO"))
				return span("conversion-error", escape(String.valueOf(match.get("name"))));
			fail("INVALID_CONTRACT", String.valueOf(match.get("name")), "render type");
			return "";
		} finally {
			if (priorName == null) state.remove("commandName");
			else state.put("commandName", priorName);
		}
	}

	public HashMap arguments(HashMap cursor, HashMap specification, HashMap state) {
		S = state;
		ArrayList values = new ArrayList();
		Object args = specification.get("args");
		if (args instanceof ArrayList list) {
			for (Object kind : list) values.add(collect(cursor, String.valueOf(kind), state));
		}
		HashMap collected = new HashMap();
		collected.put("arguments", values);
		collected.put("body", null);
		collected.put("closingArgument", null);
		if (specification.get("body") != null) {
			HashMap body = body(cursor, specification, state);
			collected.put("body", body.get("body"));
			collected.put("closingArgument", body.get("closingArgument"));
		} else if ("group".equals(String.valueOf(specification.get("scope")))) {
			if (!frames(cursor).isEmpty() && "group".equals(String.valueOf(top(cursor).get("kind")))) {
				HashMap frame = top(cursor);
				int index = (Integer) frame.get("index");
				int end = (Integer) frame.get("end");
				String source = String.valueOf(frame.get("source"));
				int stop = Math.min(end, source.length());
				String text = index < stop ? source.substring(index, stop) : "";
				frame.put("index", end);
				HashMap bodySlice = slice(cursor, text);
				bodySlice.put("originOffset", index);
				collected.put("body", bodySlice);
			} else record("warning", "GROUP_SCOPE", null, "group scope outside a group");
		}
		return collected;
	}

	public Object collect(HashMap cursor, String kind, HashMap state) {
		S = state;
		if (!KINDS.contains(kind)) fail("BAD_ARGUMENT", kind, "unsupported kind");
		if (kind.equals("star")) {
			if (!frames(cursor).isEmpty() && peekIn(top(cursor)) == '*') {
				consumeIn(top(cursor));
				return Boolean.TRUE;
			}
			return Boolean.FALSE;
		}
		ArrayList saved = snapshot(cursor);
		skip(cursor);
		int origin = frames(cursor).isEmpty() ? -1 : (Integer) top(cursor).get("index");
		if (kind.startsWith("optional")) {
			if (frames(cursor).isEmpty() || peekChar(cursor) != '[') {
				restore(cursor, saved);
				return null;
			}
			consume(cursor);
			HashMap taken = slice(cursor, takeUntil(cursor, ']', '['));
			if (origin >= 0) taken.put("originOffset", origin);
			return taken;
		}
		if (kind.equals("space-delimited")) {
			if (frames(cursor).isEmpty()) return slice(cursor, "");
			StringBuilder out = new StringBuilder();
			int braces = 0;
			int math = 0;
			while (!frames(cursor).isEmpty()) {
				if (exhausted(top(cursor))) { pop(cursor); continue; }
				char c = peekChar(cursor);
				if (c == '%') { comment(cursor); continue; }
				if (c == '\\') {
					HashMap tok = readCommand(cursor);
					String name = String.valueOf(tok.get("name"));
					if (braces == 0 && math == 0 && name.equals("\\ ")) break;
					if (braces == 0) {
						if (math == 0 && name.equals("\\(")) math = 3;
						else if (math == 3 && name.equals("\\)")) math = 0;
						else if (math == 0 && name.equals("\\[")) math = 4;
						else if (math == 4 && name.equals("\\]")) math = 0;
					}
					out.append(name);
					if (Boolean.TRUE.equals(tok.get("word")) && braces == 0 && math == 0
							&& !frames(cursor).isEmpty() && !exhausted(top(cursor))) {
						char n = peekChar(cursor);
						if (n == ' ' || n == '\t' || n == '\n' || n == '\r') consume(cursor);
					}
					continue;
				}
				if (c == '$' && braces == 0) {
					boolean two = peekPair(cursor, '$');
					if (math == 0) {
						math = two ? 2 : 1;
						out.append(two ? "$$" : "$");
						consume(cursor);
						if (two) consume(cursor);
						continue;
					}
					if (math == 1 && !two) { math = 0; out.append('$'); consume(cursor); continue; }
					if (math == 2 && two) {
						math = 0;
						out.append("$$");
						consume(cursor);
						consume(cursor);
						continue;
					}
				}
				if (c == '{') braces++;
				else if (c == '}' && braces > 0) braces--;
				else if (braces == 0 && math == 0
						&& (c == ' ' || c == '\t' || c == '\n' || c == '\r'))
					break;
				out.append(c);
				consume(cursor);
			}
			HashMap taken = slice(cursor, out.toString());
			if (origin >= 0) taken.put("originOffset", origin);
			return taken;
		}
		HashMap taken;
		if (kind.equals("delimiter")) taken = slice(cursor, oneToken(cursor, false));
		else if (kind.equals("filename") || kind.equals("identifier") || kind.equals("url")
				|| kind.equals("column-spec") || kind.equals("options") || kind.equals("group"))
			taken = slice(cursor, braced(cursor));
		else taken = slice(cursor, oneToken(cursor, true));
		if (origin >= 0) taken.put("originOffset", origin);
		return taken;
	}

	public HashMap body(HashMap cursor, HashMap specification, HashMap state) {
		S = state;
		String kind = String.valueOf(specification.get("body"));
		HashMap result = new HashMap();
		if (kind.equals("until")) {
			String open = bare(String.valueOf(specification.get("envName")));
			if (open.isEmpty() || open.equals("null"))
				open = bare(String.valueOf(specification.get("name")));
			if (open.isEmpty() || open.equals("null"))
				open = bare(String.valueOf(state.get("commandName")));
			int origin = frames(cursor).isEmpty() ? -1 : (Integer) top(cursor).get("index");
			HashMap bodySlice = slice(cursor, untilBody(cursor, open, specification));
			if (origin >= 0) bodySlice.put("originOffset", origin);
			result.put("body", bodySlice);
			if ("token".equals(String.valueOf(specification.get("closing")))) {
				int closeAt = frames(cursor).isEmpty() ? -1 : (Integer) top(cursor).get("index");
				HashMap closing = slice(cursor, oneToken(cursor, false));
				if (closeAt >= 0) closing.put("originOffset", closeAt);
				result.put("closingArgument", closing);
			} else result.put("closingArgument", null);
			return result;
		}
		String env = String.valueOf(specification.get("envName"));
		if (env.equals("null") || env.isEmpty())
			fail("BAD_BODY", null, "environment name missing");
		int origin = frames(cursor).isEmpty() ? -1 : (Integer) top(cursor).get("index");
		HashMap bodySlice = slice(cursor, environmentBody(cursor, env));
		if (origin >= 0) bodySlice.put("originOffset", origin);
		result.put("body", bodySlice);
		result.put("closingArgument", null);
		return result;
	}

	public String symbol(HashMap entry) {
		if (entry.get("text") != null) return span("mathsymbol", escape(String.valueOf(entry.get("text"))));
		if (entry.get("unicode") instanceof Number code)
			return span("mathsymbol", "&#" + code.intValue() + ";");
		if (entry.get("space") instanceof Number) return " ";
		record("error", "BAD_SYMBOL", null, "symbol row");
		return marker("BAD_SYMBOL", null);
	}

	public String template(HashMap entry, HashMap collected, HashMap state) {
		S = state;
		if ("IGNORE".equals(String.valueOf(entry.get("type"))))
			return scanSlice(collected.get("body"), state);
		HashMap counters = (HashMap) state.get("counters");
		HashMap commands = glob.get("commandIndex") instanceof HashMap found ? found : new HashMap();
		String stepped = entry.get("step") == null ? null : String.valueOf(entry.get("step"));
		HashSet<String> reported = new HashSet<>();
		if (stepped != null && counters != null && counters.get(stepped) instanceof Number current) {
			int value = current.intValue() + 1;
			counters.put(stepped, value);
			for (Object key : new ArrayList(commands.keySet())) {
				if (!(key instanceof String name) || name.equals(stepped)) continue;
				Object row = commands.get(name);
				if (!(row instanceof HashMap map) || !"counter".equals(String.valueOf(map.get("type"))))
					continue;
				String at = name;
				HashSet<String> guard = new HashSet<>();
				boolean descendant = false;
				while (guard.add(at)) {
					Object next = commands.get(at);
					if (!(next instanceof HashMap parentRow) || parentRow.get("parent") == null) break;
					String parent = String.valueOf(parentRow.get("parent"));
					if (parent.equals(stepped)) { descendant = true; break; }
					at = parent;
				}
				if (descendant) {
					int init = map.get("init") instanceof Number n ? n.intValue() : 1;
					counters.put(name, init - 1);
				}
			}
			Object stepRow = commands.get(stepped);
			String format = stepRow instanceof HashMap map && map.get("format") != null
					? String.valueOf(map.get("format")) : "arabic";
			if (("alph".equals(format) || "Alph".equals(format)) && value > 26) {
				record("error", "COUNTER_RANGE", stepped, "alph or Alph above 26");
				reported.add(stepped);
			}
		}
		HashMap formatted = new HashMap();
		HashSet<String> overflow = new HashSet<>();
		if (counters != null) {
			for (Object key : counters.keySet()) {
				String name = String.valueOf(key);
				int value = ((Number) counters.get(key)).intValue();
				Object row = commands.get(name);
				String format = row instanceof HashMap map && map.get("format") != null
						? String.valueOf(map.get("format")) : "arabic";
				String rendered;
				if ("roman".equals(format) || "Roman".equals(format)) {
					StringBuilder roman = new StringBuilder();
					int n = value;
					int[] weights = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
					String[] glyphs = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
					for (int k = 0; k < weights.length && n > 0; k++)
						while (n >= weights[k]) { roman.append(glyphs[k]); n -= weights[k]; }
					rendered = "Roman".equals(format) ? roman.toString().toUpperCase() : roman.toString();
				} else if ("alph".equals(format) || "Alph".equals(format)) {
					if (value > 26) { overflow.add(name); rendered = ""; }
					else if (value < 1) rendered = "";
					else rendered = String.valueOf((char) (("Alph".equals(format) ? 'A' : 'a') + value - 1));
				} else rendered = Integer.toString(value);
				formatted.put(name, rendered);
			}
		}
		String number = "";
		if (entry.get("number") instanceof String pattern) {
			StringBuilder built = new StringBuilder();
			boolean omitted = false;
			for (int i = 0; i < pattern.length(); i++) {
				if (pattern.charAt(i) != '$') {
					if (omitted && pattern.charAt(i) == '.') { omitted = false; continue; }
					omitted = false;
					built.append(pattern.charAt(i));
					continue;
				}
				int j = i + 1;
				while (j < pattern.length()) {
					char c = pattern.charAt(j);
					boolean more = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
							|| (j > i + 1 && c >= '0' && c <= '9');
					if (!more) break;
					j++;
				}
				String token = pattern.substring(i + 1, j);
				if (overflow.contains(token)) {
					if (reported.add(token))
						record("error", "COUNTER_RANGE", token, "alph or Alph above 26");
					built.append(span("conversion-error", escape(token)));
					omitted = false;
				} else {
					String value = formatted.get(token) == null ? "" : String.valueOf(formatted.get(token));
					boolean absent = (value.isEmpty() || "0".equals(value)) && !token.equals(stepped);
					if (absent) omitted = true;
					else { built.append(value); omitted = false; }
				}
				i = j - 1;
			}
			number = built.toString();
		}
		String anchorId = "";
		if (!number.isEmpty() && stepped != null) {
			anchorId = stepped + "-" + number.replaceAll("[^A-Za-z0-9._-]", "");
			state.put("anchor", anchorId);
			state.put("anchorNumber", number);
		}
		ArrayList args = (ArrayList) collected.get("arguments");
		ArrayList scanned = new ArrayList();
		if (args != null)
			for (Object value : args) scanned.add(scanSlice(value, state));
		String bodyKind = String.valueOf(entry.get("body"));
		String envName = entry.get("envName") instanceof String name ? name : null;
		boolean pushed = envName != null && !envName.isEmpty();
		if (pushed) envs().add(envName);
		boolean enumerateEnv = pushed && "enumerate".equals(envName);
		if (enumerateEnv) {
			if (!(state.get("enumCounters") instanceof ArrayList))
				state.put("enumCounters", new ArrayList());
			((ArrayList) state.get("enumCounters")).add(0);
		}
		String bodyHtml;
		boolean tableBottom = false;
		try {
			if ("math".equals(bodyKind)) {
				bodyHtml = renderMath(collectMathBody(collected, state), true);
			} else if ("table".equals(bodyKind)) {
				String rawTable = raw(collected.get("body"));
				Path cellPath = collected.get("body") instanceof HashMap src && src.get("path") instanceof Path at
						? at : null;
				StringBuilder rows = new StringBuilder();
				StringBuilder cell = new StringBuilder();
				ArrayList cells = new ArrayList();
				boolean pendingRule = false;
				boolean sawAmp = false;
				for (int t = 0; t <= rawTable.length(); t++) {
					boolean end = t == rawTable.length();
					if (!end && rawTable.startsWith("\\hline", t)) { pendingRule = true; t += 5; continue; }
					boolean rowEnd = !end && t + 1 < rawTable.length()
							&& rawTable.charAt(t) == '\\' && rawTable.charAt(t + 1) == '\\';
					if (!end && !rowEnd && rawTable.charAt(t) == '&') {
						cells.add(cell.toString());
						cell.setLength(0);
						sawAmp = true;
						continue;
					}
					if (end || rowEnd) {
						if (sawAmp || !cell.toString().isBlank()) {
							cells.add(cell.toString());
							rows.append(pendingRule ? "<tr class=\"hline\">" : "<tr>");
							for (Object piece : cells) {
								HashMap cellMap = new HashMap();
								cellMap.put("text", String.valueOf(piece));
								if (cellPath != null) cellMap.put("path", cellPath);
								rows.append("<td>").append(scanSlice(cellMap, state)).append("</td>");
							}
							rows.append("</tr>");
							pendingRule = false;
						}
						cell.setLength(0);
						cells.clear();
						sawAmp = false;
						if (rowEnd) {
							int after = t + 2;
							if (after < rawTable.length() && rawTable.charAt(after) == '[') {
								int close = rawTable.indexOf(']', after);
								if (close > after) { t = close; continue; }
							}
							t++;
							continue;
						}
						tableBottom = pendingRule;
						break;
					}
					cell.append(rawTable.charAt(t));
				}
				bodyHtml = rows.toString();
			} else bodyHtml = scanSlice(collected.get("body"), state);
		} finally {
			if (pushed && !envs().isEmpty()) envs().remove(envs().size() - 1);
			if (enumerateEnv) {
				ArrayList enumCounters = (ArrayList) state.get("enumCounters");
				if (enumCounters != null && !enumCounters.isEmpty())
					enumCounters.remove(enumCounters.size() - 1);
			}
		}
		String text = String.valueOf(entry.get("template"));
		if (tableBottom) text = text.replace("<table>", "<table class=\"hline-bottom\">");
		Object until = entry.get("until");
		boolean item = until instanceof ArrayList stops && stops.contains("item") || "item".equals(String.valueOf(until));
		if (item) {
			String parent = envs().isEmpty() ? "" : String.valueOf(envs().get(envs().size() - 1));
			boolean explicit = args != null && !args.isEmpty() && args.get(0) instanceof HashMap;
			if ("description".equals(parent))
				text = "<dt>#1</dt><dd>#body</dd>";
			else if (explicit) {
				String value = "";
				ArrayList enumCounters = state.get("enumCounters") instanceof ArrayList found ? found : null;
				if ("enumerate".equals(parent) && enumCounters != null && !enumCounters.isEmpty())
					value = " value=\"" + ((Number) enumCounters.get(enumCounters.size() - 1)).intValue() + "\"";
				text = "<li class=\"item-label\"" + value
						+ "><span class=\"item-marker\">#1</span><div class=\"item-body\">#body</div></li>";
			} else if ("enumerate".equals(parent)) {
				ArrayList enumCounters = state.get("enumCounters") instanceof ArrayList found ? found : null;
				if (enumCounters != null && !enumCounters.isEmpty()) {
					int current = ((Number) enumCounters.get(enumCounters.size() - 1)).intValue() + 1;
					enumCounters.set(enumCounters.size() - 1, current);
				}
			}
		}
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			if (text.startsWith("$include(#", i)) {
				int n = text.charAt(i + 10) - '0';
				int end = text.indexOf(')', i);
				out.append(asset(raw(arg(args, n)), pathOf(arg(args, n)), state));
				i = end;
				continue;
			}
			if (text.startsWith("#body", i)) {
				out.append(bodyHtml);
				i += 4;
				continue;
			}
			if (text.charAt(i) == '#' && i + 1 < text.length()
					&& text.charAt(i + 1) >= '1' && text.charAt(i + 1) <= '9') {
				int n = text.charAt(i + 1) - '0';
				if (i >= 6 && text.startsWith("color:", i - 6)) out.append(color(raw(arg(args, n))));
				else out.append(n >= 1 && n <= scanned.size() ? String.valueOf(scanned.get(n - 1)) : "");
				i++;
				continue;
			}
			if (text.charAt(i) == '$') {
				int j = i + 1;
				while (j < text.length()) {
					char c = text.charAt(j);
					boolean more = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
							|| (j > i + 1 && c >= '0' && c <= '9');
					if (!more) break;
					j++;
				}
				String token = text.substring(i + 1, j);
				if ("number".equals(token)) out.append(number);
				else if ("anchor".equals(token)) out.append(escape(anchorId));
				else if (overflow.contains(token)) {
					if (reported.add(token))
						record("error", "COUNTER_RANGE", token, "alph or Alph above 26");
					out.append(span("conversion-error", escape(token)));
				} else out.append(formatted.get(token) == null ? "" : String.valueOf(formatted.get(token)));
				i = j - 1;
				continue;
			}
			out.append(text.charAt(i));
		}
		String rendered = out.toString();
		if (rendered.contains("class=\"qed\"")) {
			String end = bodyHtml.stripTrailing();
			int at = end.lastIndexOf("<div");
			if (at >= 0 && end.substring(at).startsWith("<div class=\"math-display\"") && end.endsWith("</div>"))
				rendered = rendered.replace("class=\"qed\"", "class=\"qed qed-display\"");
		}
		return rendered;
	}

	
	public String asset(String filename, Path path, HashMap state) {
	    S = state;
	    try {
	        if (filename == null) return assetMarker("empty filename");
	        String name = filename.trim().replace('\\', '/');
	        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
	        String folder = slash < 0 ? "" : name.substring(0, slash + 1);
	        String leaf = slash < 0 ? name : name.substring(slash + 1);

	        if (!leaf.toLowerCase().endsWith(".svg")) {
	            int dot = leaf.lastIndexOf('.');
	            leaf = (dot < 0 ? leaf : leaf.substring(0, dot)) + ".svg";
	        }

	        Path root = ((Path) state.get("projectRoot")).toAbsolutePath().normalize();
	        String stagedLeaf = leaf;
	        int stagedSlash = Math.max(stagedLeaf.lastIndexOf('/'), stagedLeaf.lastIndexOf('\\'));

	        if (stagedSlash >= 0)
	            stagedLeaf = stagedLeaf.substring(stagedSlash + 1);

	        Path staged = root.resolve("workarea").resolve("svg").resolve(stagedLeaf).normalize();
	        Path file = staged;

	        if (!staged.startsWith(root) || !Files.isRegularFile(staged)) {
	            Path dir = path == null ? root : path.getParent();
	            if (dir == null) dir = root;
	            file = dir.resolve(folder + leaf).toAbsolutePath().normalize();
	        }

	        if (!file.startsWith(root) || !Files.isRegularFile(file))
	            return assetMarker(String.valueOf(file));

	        Path real = file.toRealPath();
	        if (!real.startsWith(root)) return assetMarker(real.toString());

	        String svg = Files.readString(real);
	        if (!safeSvg(svg)) return assetMarker(real.toString());

	        svg = svg.replaceFirst("<\\?xml[^>]*\\?>", "").trim();

	        // Remove fixed dimensions from the root SVG when it has a valid viewBox.
	        int open = svg.toLowerCase().indexOf("<svg");
	        int gt = open < 0 ? -1 : svg.indexOf('>', open);

	        if (open >= 0 && gt > open) {
	            String openTag = svg.substring(open, gt + 1);

	            Matcher vb = Pattern.compile(
	                    "\\sviewBox\\s*=\\s*([\"'])(.*?)\\1"
	            ).matcher(openTag);

	            if (vb.find()) {
	                String[] parts = vb.group(2).trim().split("[,\\s]+");
	                boolean valid = parts.length == 4;

	                if (valid) {
	                    try {
	                        for (int i = 0; i < 4; i++) {
	                            double n = Double.parseDouble(parts[i]);
	                            if (!Double.isFinite(n) || (i >= 2 && n <= 0))
	                                valid = false;
	                        }
	                    } catch (NumberFormatException ex) {
	                        valid = false;
	                    }
	                }

	                if (valid) {
	                    openTag = openTag.replaceAll(
	                            "\\s+(width|height)\\s*=\\s*([\"']).*?\\2", "");
	                }
	            }

	            int close = svg.toLowerCase().lastIndexOf("</svg>");
	            if (close >= gt)
	                svg = openTag + svg.substring(gt + 1, close + "</svg>".length());
	        }

	        int count = state.get("diagramCount") instanceof Integer n ? n : 0;
	        state.put("diagramCount", count + 1);
	        String prefix = "d" + count + "-";

	        svg = svg.replaceAll("(?<=id=\")[^\"]+", prefix + "$0")
	                .replaceAll("(?<=id=')[^']+", prefix + "$0")
	                .replaceAll("(?<=href=\"#)[^\"]+", prefix + "$0")
	                .replaceAll("(?<=href='#)[^']+", prefix + "$0")
	                .replaceAll("(?<=url\\(#)[^)]+", prefix + "$0")
	                .replaceAll("(?<=url\\(\"#)[^\"]+", prefix + "$0")
	                .replaceAll("(?<=url\\('#)[^']+", prefix + "$0");

	        return svg;

	    } catch (Exception ex) {
	        return assetMarker(filename);
	    }
	}
	
	
	public String registered(HashMap match, HashMap collected, HashMap state) {
		S = state;
		HashMap row = (HashMap) match.get("entry");
		String type = String.valueOf(row.get("type"));
		String name = bare(String.valueOf(match.get("name")));
		ArrayList args = (ArrayList) collected.get("arguments");
		if (type.equals("HTML")) return template(row, collected, state);
		if (type.equals("IGNORE")) return scanSlice(collected.get("body"), state);
		if (type.equals("INCLUDE")) {
			Object file = args.isEmpty() ? null : args.get(0);
			if (file instanceof HashMap slice) include(slice, state);
			else fail("INCLUDE_MISSING", "\\" + name, "filename missing");
			return "";
		}
		if (type.equals("DOCUMENT")) {
			record("warning", "DEFERRED_DOCUMENT", "\\" + name, "not emitted in this phase");
			return "";
		}
		if (type.equals("CLOSE")) {
			record("error", "UNMATCHED_CLOSE", "\\" + name, "close without open");
			return marker("UNMATCHED_CLOSE", "\\" + name);
		}
		if (!type.equals("RENDER")) fail("INVALID_CONTRACT", "\\" + name, "registry type");
		if (name.equals("text")) return scanSlice(firstSlice(args), state);
		if (name.equals("chapter") || name.equals("section")) {
			String tag = name.equals("chapter") ? "h1" : "h2";
			return "<" + tag + ">" + scanSlice(firstSlice(args), state) + "</" + tag + ">";
		}
		if (name.equals("equation"))
			return "<div class=\"math-placeholder-display\">"
					+ escape(raw(collected.get("body"))) + "</div>";
		if (name.equals("url")) return escape(raw(firstSlice(args)));
		record("warning", "DEFERRED_RENDER", "\\" + name, "not rendered in this phase");
		StringBuilder out = new StringBuilder(marker("DEFERRED_RENDER", "\\" + name));
		if (collected.get("body") instanceof HashMap)
			out.append(scanSlice(collected.get("body"), state));
		return out.toString();
	}

	public String include(HashMap filename, HashMap state) {
		S = state;
		Path dir = filename.get("path") instanceof Path path && path.getParent() != null
				? path.getParent() : (Path) state.get("projectRoot");
		Path target = resolveInclude(raw(filename).trim(), dir, "\\input");
		String text = readText(target);
		frames((HashMap) state.get("cursor")).add(frame(text, 0, text.length(), target, 0, "source", null));
		includes().add(target);
		return "";
	}

	public String expansion(HashMap match, HashMap cursor, HashMap state) {
		S = state;
		HashMap macro = parseMacro(operative(match.get("entry")));
		ArrayList<String> values = new ArrayList<>();
		if (macro.get("default") != null) {
			Object got = collect(cursor, "optional-text", state);
			values.add(got == null ? String.valueOf(macro.get("default")) : raw(got));
		}
		int arity = (Integer) macro.get("arity");
		int mandatory = arity - (macro.get("default") != null ? 1 : 0);
		for (int n = 0; n < mandatory; n++) values.add(raw(collect(cursor, "token", state)));
		String begin = fill(String.valueOf(macro.get("begin")), values);
		String queued = begin;
		if (macro.get("end") != null) {
			HashMap spec = new HashMap();
			spec.put("body", "environment");
			spec.put("envName", bare(String.valueOf(match.get("name"))));
			HashMap taken = body(cursor, spec, state);
			queued = begin + raw(taken.get("body")) + fill(String.valueOf(macro.get("end")), values);
		}
		String macroName = String.valueOf(match.get("name"));
		ArrayList active = (ArrayList) state.get("activeMacros");
		if (active.contains(macroName) || active.size() >= MACRO_DEPTH)
			fail("LIMIT_EXCEEDED", macroName, "macro depth");
		active.add(macroName);
		HashMap parent = frames(cursor).isEmpty() ? null : top(cursor);
		Path path = parent != null && parent.get("path") instanceof Path at ? at : null;
		HashMap child = frame(queued, 0, queued.length(), path, null, "expansion", macroName);
		if (parent != null) {
			int base = parent.get("baseLine") instanceof Integer b ? b : 1;
			if (!"expansion".equals(String.valueOf(parent.get("kind")))) {
				String parentSource = parent.get("source") == null ? "" : String.valueOf(parent.get("source"));
				int at = parent.get("index") instanceof Integer n ? n : 0;
				int limit = Math.min(Math.max(at, 0), parentSource.length());
				for (int k = 0; k < limit; k++) if (parentSource.charAt(k) == '\n') base++;
			}
			child.put("baseLine", base);
		}
		frames(cursor).add(child);
		return "";
	}

	public String math(HashMap cursor, String opener, HashMap state) {
		S = state;
		state.put("cursor", cursor);
		String closer = opener.equals("$") || opener.equals("$$") ? opener
				: opener.equals("\\(") ? "\\)" : "\\]";
		boolean display = opener.equals("\\[") || opener.equals("$$");
		String expression = collectMath(cursor, closer, state);
		String tag = display ? "div" : "span";
		return "<" + tag + " class=\"math-" + (display ? "display" : "inline") + "\""
				+ (display ? " style=\"text-align:center\"" : "")
				+ ">" + renderMath(expression, display) + "</" + tag + ">";
	}

	// Collect expanded LaTeX, not mathematical boxes. MathRender owns layout.
	private String collectMath(HashMap cursor, String closer, HashMap state) {
		StringBuilder out = new StringBuilder();
		int braces = 0;
		while (!frames(cursor).isEmpty()) {
			if (exhausted(top(cursor))) {
				if (frames(cursor).size() == 1 && (closer != null || braces != 0))
					fail("UNCLOSED_MATH", closer, "unclosed math");
				pop(cursor);
				continue;
			}
			char c = peekChar(cursor);
			if (c == '%') { comment(cursor); continue; }
			if (c == '$' && closer != null) {
				String end = dollar(cursor);
				if (!end.equals(closer) || braces != 0)
					fail("UNCLOSED_MATH", closer, "mismatched math closer");
				return out.toString();
			}
			if (c == '\\') {
				HashMap tok = readCommand(cursor);
				String name = String.valueOf(tok.get("name"));
				if (name.equals(closer) && braces == 0) return out.toString();
				if (name.equals("\\)") || name.equals("\\]"))
					fail("UNCLOSED_MATH", name, "mismatched math closer");
				// Document-level labels and references remain the converter's responsibility.
				if (name.equals("\\label") || name.equals("\\ref")) {
					String key = raw(collect(cursor, "identifier", state)).trim();
					if (name.equals("\\label")) {
						Object anchor = state.get("anchor"), number = state.get("anchorNumber");
						if (anchor instanceof String id && !id.isEmpty()
								&& number instanceof String shown && !shown.isEmpty()) {
							HashMap rec = new HashMap();
							rec.put("anchor", id); rec.put("number", shown);
							HashMap labels = state.get("labels") instanceof HashMap map ? map : new HashMap();
							state.put("labels", labels);
							labels.put(key, rec);
						} else record("error", "LABEL_WITHOUT_TARGET", name, key);
					} else {
						Object ref = state.get("labels") instanceof HashMap labels ? labels.get(key) : null;
						if (ref instanceof HashMap found) out.append(found.get("number"));
						else { record("error", "UNRESOLVED_REF", name, key); out.append("??"); }
					}
					continue;
				}
				if (!mathrender.isKnownCommand(name)) {
					HashMap match = search(name);
					if (match != null && match.get("entry") instanceof HashMap row) {
						String kind = String.valueOf(row.get("type"));
						boolean expandable = "MACRO".equals(kind)
								|| ("TODO".equals(kind) && !operative(row.get("definition")).isEmpty());
						if (expandable) {
							expansion(match, cursor, state);
							continue;
						}
						if ("TODO".equals(kind)) {
							record("error", "TODO", name, "no expansion");
							continue;
						}
					}
				}
				out.append(name);
				if (Boolean.TRUE.equals(tok.get("word"))) out.append(' ');
				continue;
			}
			if (c == '{') braces++;
			if (c == '}' && --braces < 0) fail("UNCLOSED_MATH", closer, "unmatched brace in math");
			out.appendCodePoint(consume(cursor));
		}
		if (closer != null || braces != 0) fail("UNCLOSED_MATH", closer, "unclosed math");
		return out.toString();
	}

	private String collectMathBody(HashMap collected, HashMap state) {
		Object value = collected.get("body");
		HashMap saved = (HashMap) state.get("cursor");
		if (!(value instanceof HashMap source)) return "";
		String text = raw(source);
		HashMap fresh = cursor(frame(text, 0, text.length(),
				(Path) source.get("path"), (Integer) source.get("originOffset"), "slice", null));
		if (saved != null && !frames(saved).isEmpty()) {
			HashMap parent = top(saved);
			int base = parent.get("baseLine") instanceof Integer b ? b : 1;
			int at = source.get("originOffset") instanceof Integer n ? n : 0;
			String parentSource = parent.get("source") == null ? "" : String.valueOf(parent.get("source"));
			int limit = Math.min(Math.max(at, 0), parentSource.length());
			for (int k = 0; k < limit; k++) if (parentSource.charAt(k) == '\n') base++;
			top(fresh).put("baseLine", base);
			if (parent.get("macroName") != null) top(fresh).put("macroName", parent.get("macroName"));
		}
		state.put("cursor", fresh);
		try {
			return collectMath(fresh, null, state);
		} finally { state.put("cursor", saved); }
	}

	private String renderMath(String expression, boolean display) {
		try {
			return mathrender.render(expression);
		} catch (RuntimeException ex) {
			LinkedHashSet<String> failed = new LinkedHashSet<>();
			String trial = expression;
			RuntimeException current = ex;
			for (int guard = 0; guard < 16; guard++) {
				String cmd = null;
				String message = current.getMessage();
				if (message != null) {
					int slash = message.lastIndexOf('\\');
					if (slash >= 0 && slash + 1 < message.length()) {
						int end = slash + 1;
						if (letter(message.charAt(end))) {
							while (end < message.length() && letter(message.charAt(end))) end++;
						} else end++;
						cmd = message.substring(slash, end);
					}
				}
				record("error", "MATH_RENDER", cmd, expression + ": " + message);
				if (cmd == null || !failed.add(cmd)) break;
				StringBuilder stripped = new StringBuilder();
				for (int i = 0; i < trial.length();) {
					if (trial.startsWith(cmd, i)) {
						int end = i + cmd.length();
						boolean word = cmd.length() > 1 && letter(cmd.charAt(1));
						if (!word || end >= trial.length() || !letter(trial.charAt(end))) {
							i = end;
							continue;
						}
					}
					stripped.append(trial.charAt(i++));
				}
				if (stripped.length() == trial.length()) break;
				trial = stripped.toString();
				try {
					mathrender.render(trial);
					break;
				} catch (RuntimeException again) {
					current = again;
				}
			}
			if (failed.isEmpty())
				return span(display ? "math-placeholder-display conversion-error" : "math-placeholder conversion-error",
						escape(expression));
			ArrayList<String> commands = new ArrayList<>(failed);
			commands.sort((a, b) -> Integer.compare(b.length(), a.length()));
			StringBuilder html = new StringBuilder();
			for (int i = 0; i < expression.length();) {
				String hit = null;
				if (expression.charAt(i) == '\\') {
					for (String cmd : commands) {
						if (!expression.startsWith(cmd, i)) continue;
						int end = i + cmd.length();
						boolean word = cmd.length() > 1 && letter(cmd.charAt(1));
						if (word && end < expression.length() && letter(expression.charAt(end))) continue;
						hit = cmd;
						break;
					}
				}
				if (hit != null) {
					html.append(span("conversion-error", escape(hit)));
					i += hit.length();
				} else html.append(escape(String.valueOf(expression.charAt(i++))));
			}
			return span(display ? "math-placeholder-display" : "math-placeholder", html.toString());
		}
	}

	private String commandStep(HashMap cursor, HashMap state) {
		HashMap tok = readCommand(cursor);
		String name = String.valueOf(tok.get("name"));
		if (name.equals("\\(") || name.equals("\\[")) return math(cursor, name, state);
		if (Boolean.TRUE.equals(tok.get("word"))) consumeWordSeparator(cursor);
		if (name.equals("\\begin")) return begin(cursor, state);
		if (name.equals("\\end")) return end(cursor, state);
		if (name.equals("\\newcommand") || name.equals("\\renewcommand")
				|| name.equals("\\newenvironment") || name.equals("\\renewenvironment")) {
			String defined = definition(cursor, name);
			HashMap commands = glob.get("commandIndex") instanceof HashMap found ? found : null;
			Object stored = commands == null ? null : commands.get(defined);
			if (!(stored instanceof HashMap macro) || !"MACRO".equals(String.valueOf(macro.get("type"))))
				record("warning", "DEFINITION_NOT_STORED", defined, "definition was not stored");
			return "";
		}
		if (CONDITIONALS.contains(name)) {
			record("warning", "UNSUPPORTED_CONDITIONAL", name, "Conditional execution is not supported.");
			return body() ? marker("UNSUPPORTED_CONDITIONAL", name) : "";
		}
		if (structural(name)) {
			if (name.equals("\\)") || name.equals("\\]"))
				fail("UNCLOSED_MATH", name, "math closer outside math");
			return body() ? escape(structuralText(name)) : "";
		}
		HashMap match = lookup(tok, cursor, state);
		if (match == null) {
			record("error", "UNKNOWN_COMMAND", name, "Command not recognised");
			return body() ? span("conversion-error", escape(name)) : "";
		}
		String html = command(cursor, match, state);
		return body() ? html : "";
	}

	private String begin(HashMap cursor, HashMap state) {
		String env = envName(braced(cursor));
		if (env.equals("document")) {
			if (!"PREAMBLE".equals(state.get("phase")))
				fail("DUPLICATE_DOCUMENT", "\\begin", "duplicate document");
			state.put("phase", "BODY");
			state.put("documentSeen", Boolean.TRUE);
			envs().add("document");
			return "";
		}
		HashMap tok = token("\\" + env, true, top(cursor), 0);
		HashMap match = search("\\" + env);
		if (match != null && takesBody(match)) {
			if (match.get("entry") instanceof HashMap row) {
				HashMap copy = new HashMap(row);
				copy.put("envName", env);
				match.put("entry", copy);
			}
			String html = command(cursor, match, state);
			return body() ? html : "";
		}
		record("error", "UNKNOWN_ENV", "\\" + env, "environment not recognised");
		int origin = frames(cursor).isEmpty() ? -1 : (Integer) top(cursor).get("index");
		String interior = environmentBody(cursor, env);
		HashMap bodySlice = slice(cursor, interior);
		if (origin >= 0) bodySlice.put("originOffset", origin);
		String marker = body() ? marker("UNKNOWN_ENV", "\\" + env) : "";
		return marker + scanSlice(bodySlice, state);
	}

	private String end(HashMap cursor, HashMap state) {
		String env = envName(braced(cursor));
		ArrayList stack = envs();
		if (stack.isEmpty()) fail("UNMATCHED_END", "\\end", env);
		String top = String.valueOf(stack.remove(stack.size() - 1));
		if (!top.equals(env)) fail("UNMATCHED_END", "\\end", env);
		if (env.equals("document")) state.put("stop", Boolean.TRUE);
		return "";
	}

	private String groupStep(HashMap cursor, HashMap state) {
		Object taken = collect(cursor, "group", state);
		if (!(taken instanceof HashMap slice) || raw(slice).isEmpty()) return "";
		HashMap saved = (HashMap) state.get("cursor");
		HashMap fresh = cursor(frame(raw(slice), 0, raw(slice).length(),
				(Path) slice.get("path"), (Integer) slice.get("originOffset"), "group", null));
		if (saved != null && !frames(saved).isEmpty()) {
			HashMap parent = top(saved);
			int base = parent.get("baseLine") instanceof Integer b ? b : 1;
			int at = slice.get("originOffset") instanceof Integer n ? n : 0;
			String parentSource = parent.get("source") == null ? "" : String.valueOf(parent.get("source"));
			int limit = Math.min(Math.max(at, 0), parentSource.length());
			for (int k = 0; k < limit; k++) if (parentSource.charAt(k) == '\n') base++;
			top(fresh).put("baseLine", base);
			if (parent.get("macroName") != null) top(fresh).put("macroName", parent.get("macroName"));
		}
		String html = scan(fresh, state);
		state.put("cursor", saved);
		S = state;
		return html;
	}

	private String scanSlice(Object value, HashMap state) {
		if (!(value instanceof HashMap slice) || raw(slice).isEmpty()) return "";
		HashMap saved = (HashMap) state.get("cursor");
		HashMap fresh = cursor(frame(raw(slice), 0, raw(slice).length(),
				(Path) slice.get("path"), (Integer) slice.get("originOffset"), "slice", null));
		if (saved != null && !frames(saved).isEmpty()) {
			HashMap parent = top(saved);
			int base = parent.get("baseLine") instanceof Integer b ? b : 1;
			int at = slice.get("originOffset") instanceof Integer n ? n : 0;
			String parentSource = parent.get("source") == null ? "" : String.valueOf(parent.get("source"));
			int limit = Math.min(Math.max(at, 0), parentSource.length());
			for (int k = 0; k < limit; k++) if (parentSource.charAt(k) == '\n') base++;
			top(fresh).put("baseLine", base);
			if (parent.get("macroName") != null) top(fresh).put("macroName", parent.get("macroName"));
		}
		String html = scan(fresh, state);
		state.put("cursor", saved);
		S = state;
		return html;
	}

	private HashMap search(String name) {
		HashMap row = null;
		if (glob.get("commandIndex") instanceof HashMap commands && commands.get(name) instanceof HashMap command)
			row = command;
		else if (glob.get("symbols") instanceof HashMap symbols && symbols.get(name) instanceof HashMap symbol)
			row = symbol;
		else if (glob.get("alphabets") instanceof HashMap alphabets && alphabets.containsKey(name))
			return null;
		else if (glob.get("definitions") instanceof HashMap reference) {
			Object value = reference.get(name);
			if (value instanceof HashMap definition) row = definition;
			else if (value instanceof ArrayList list && !list.isEmpty()
					&& list.get(list.size() - 1) instanceof HashMap definition) row = definition;
		}
		if (row == null) return null;
		String type = String.valueOf(row.get("type"));
		if ("MACRO".equals(type) || "TODO".equals(type)) {
			if (operative(row.get("definition")).isEmpty())
				return "TODO".equals(type) ? hit(name, "TODO", row) : null;
			return hit(name, "MACRO", row);
		}
		return hit(name, type, row);
	}

	private boolean takesBody(HashMap match) {
		Object entry = match.get("entry");
		if (entry instanceof HashMap row && row.get("body") != null) return true;
		if (entry instanceof HashMap row && "MACRO".equals(String.valueOf(row.get("type"))))
			return parseMacro(operative(row)).get("end") != null;
		return false;
	}

	private String definition(HashMap cursor, String cmd) {
		skip(cursor);
		if (!frames(cursor).isEmpty() && peekChar(cursor) == '*') consume(cursor);
		skip(cursor);
		String name;
		if (!frames(cursor).isEmpty() && peekChar(cursor) == '\\') name = String.valueOf(readCommand(cursor).get("name"));
		else if (!frames(cursor).isEmpty() && peekChar(cursor) == '{') {
			String text = braced(cursor).trim();
			name = text.startsWith("\\") ? text : "\\" + text;
		} else {
			fail("BAD_DEFINITION", cmd, "definition name missing");
			name = "";
		}
		skip(cursor);
		if (!frames(cursor).isEmpty() && peekChar(cursor) == '[') bracedBracket(cursor);
		skip(cursor);
		if (!frames(cursor).isEmpty() && peekChar(cursor) == '[') bracedBracket(cursor);
		skip(cursor);
		braced(cursor);
		if (cmd.contains("environment")) braced(cursor);
		return name;
	}

	private String environmentBody(HashMap cursor, String env) {
		ArrayList<String> stack = new ArrayList<>();
		stack.add(env);
		StringBuilder out = new StringBuilder();
		while (!stack.isEmpty()) {
			if (frames(cursor).isEmpty()) fail("BAD_BODY", "\\begin", env);
			if (exhausted(top(cursor))) { pop(cursor); continue; }
			if (peekChar(cursor) == '%') { comment(cursor); continue; }
			if (peekChar(cursor) != '\\') { out.appendCodePoint(consume(cursor)); continue; }
			HashMap tok = readCommand(cursor);
			String name = String.valueOf(tok.get("name"));
			if (name.equals("\\begin") || name.equals("\\end")) {
				String inner = envName(braced(cursor));
				if (name.equals("\\begin")) {
					stack.add(inner);
					out.append("\\begin{").append(inner).append('}');
				} else if (!inner.equals(stack.get(stack.size() - 1))) {
					fail("UNMATCHED_END", "\\end", inner);
				} else if (stack.size() == 1) {
					stack.remove(0);
				} else {
					stack.remove(stack.size() - 1);
					out.append("\\end{").append(inner).append('}');
				}
			} else out.append(name);
		}
		return out.toString();
	}

	private String untilBody(HashMap cursor, String open, HashMap specification) {
		HashSet<String> stops = new HashSet<>();
		Object until = specification.get("until");
		if (until instanceof ArrayList list) {
			for (Object name : list) stops.add(bare(String.valueOf(name)));
		} else if (until != null) stops.add(bare(String.valueOf(until)));
		boolean leave = "true".equals(String.valueOf(specification.get("leaveUntil")));
		boolean endIsStop = stops.remove("environment-end");
		int pair = 1;
		int env = 0;
		int brace = 0;
		StringBuilder out = new StringBuilder();
		while (pair > 0) {
			if (frames(cursor).isEmpty()) {
				if (endIsStop && env == 0) return out.toString();
				fail("BAD_BODY", "\\" + open, String.valueOf(until));
			}
			if (exhausted(top(cursor))) {
				if (endIsStop && env == 0) return out.toString();
				pop(cursor);
				continue;
			}
			if (peekChar(cursor) == '%') { comment(cursor); continue; }
			if (peekChar(cursor) == '{') { brace++; out.appendCodePoint(consume(cursor)); continue; }
			if (peekChar(cursor) == '}') { if (brace > 0) brace--; out.appendCodePoint(consume(cursor)); continue; }
			if (peekChar(cursor) == '\\' && brace == 0) {
				HashMap tok = readCommand(cursor);
				String name = bare(String.valueOf(tok.get("name")));
				if (name.equals("begin")) {
					env++;
					out.append(tok.get("name"));
					continue;
				}
				if (name.equals("end")) {
					if (env == 0 && endIsStop) {
						if (tok.get("offset") instanceof Integer at) top(cursor).put("index", at);
						return out.toString();
					}
					if (env > 0) env--;
					out.append(tok.get("name"));
					continue;
				}
				if (env == 0 && stops.contains(name)) {
					if (leave) {
						if (tok.get("offset") instanceof Integer at) top(cursor).put("index", at);
						return out.toString();
					}
					pair--;
					if (pair > 0) out.append(tok.get("name"));
					if (pair == 0) break;
					continue;
				}
				if (name.equals(open)) { pair++; out.append(tok.get("name")); continue; }
				out.append(tok.get("name"));
				continue;
			}
			out.appendCodePoint(consume(cursor));
		}
		return out.toString();
	}

	private String dollar(HashMap cursor) {
		consume(cursor);
		if (!frames(cursor).isEmpty() && !exhausted(top(cursor)) && peekIn(top(cursor)) == '$') {
			consumeIn(top(cursor));
			return "$$";
		}
		return "$";
	}

	private String whitespace(HashMap cursor) {
		int lf = 0;
		while (!frames(cursor).isEmpty() && !exhausted(top(cursor))) {
			int cp = peekIn(top(cursor));
			if (cp != ' ' && cp != '\t' && cp != '\n') break;
			consumeIn(top(cursor));
			if (cp == '\n') lf++;
		}
		if (!body()) return "";
		return lf >= 2 ? "</p>" : " ";
	}

	private void consumeWordSeparator(HashMap cursor) {
		ArrayList saved = snapshot(cursor);
		int lf = 0;
		while (!frames(cursor).isEmpty() && !exhausted(top(cursor))) {
			int cp = peekIn(top(cursor));
			if (cp != ' ' && cp != '\t' && cp != '\n') break;
			consumeIn(top(cursor));
			if (cp == '\n') lf++;
		}
		if (lf >= 2) restore(cursor, saved);
	}

	private String run(HashMap cursor) {
		StringBuilder raw = new StringBuilder();
		while (!frames(cursor).isEmpty() && !exhausted(top(cursor))) {
			int cp = peekIn(top(cursor));
			if (cp == ' ' || cp == '\t' || cp == '\n' || cp == '%' || cp == '$'
					|| cp == '\\' || cp == '{' || cp == '}') break;
			raw.appendCodePoint(consumeIn(top(cursor)));
		}
		if (!body()) return "";
		String text = raw.toString()
				.replace("~", "\u00A0")
				.replace("---", "\u2014")
				.replace("--", "\u2013")
				.replace("``", "\u201C")
				.replace("''", "\u201D")
				.replace("`", "\u2018")
				.replace("'", "\u2019");
		return escape(text);
	}

	private void comment(HashMap cursor) {
		while (!frames(cursor).isEmpty() && !exhausted(top(cursor)) && peekIn(top(cursor)) != '\n')
			consumeIn(top(cursor));
		if (!frames(cursor).isEmpty() && !exhausted(top(cursor)) && peekIn(top(cursor)) == '\n')
			consumeIn(top(cursor));
	}

	private void skip(HashMap cursor) {
		while (!frames(cursor).isEmpty()) {
			if (exhausted(top(cursor))) { pop(cursor); continue; }
			int cp = peekIn(top(cursor));
			if (cp == '%') { comment(cursor); continue; }
			if (cp != ' ' && cp != '\t' && cp != '\n') break;
			consumeIn(top(cursor));
		}
	}

	private String braced(HashMap cursor) {
		skip(cursor);
		if (frames(cursor).isEmpty() || peekChar(cursor) != '{')
			fail("BAD_ARGUMENT", null, "expected group");
		consume(cursor);
		StringBuilder out = new StringBuilder();
		int depth = 1;
		while (depth > 0) {
			if (frames(cursor).isEmpty()) fail("BAD_ARGUMENT", null, "unclosed group");
			if (exhausted(top(cursor))) { pop(cursor); continue; }
			int cp = peekIn(top(cursor));
			if (cp == '%') { comment(cursor); continue; }
			if (cp == '\\') {
				out.appendCodePoint(consumeIn(top(cursor)));
				if (!exhausted(top(cursor))) out.appendCodePoint(consumeIn(top(cursor)));
				continue;
			}
			consumeIn(top(cursor));
			if (cp == '{') { depth++; out.append('{'); }
			else if (cp == '}') { depth--; if (depth > 0) out.append('}'); }
			else out.appendCodePoint(cp);
		}
		return out.toString();
	}

	private String bracedBracket(HashMap cursor) {
		if (peekChar(cursor) != '[') fail("BAD_ARGUMENT", null, "expected bracket");
		consume(cursor);
		return takeUntil(cursor, ']', '[');
	}

	private String takeUntil(HashMap cursor, char end, char open) {
		StringBuilder out = new StringBuilder();
		int depth = 1;
		int brace = 0;
		while (depth > 0) {
			if (frames(cursor).isEmpty()) fail("BAD_ARGUMENT", null, "unclosed argument");
			if (exhausted(top(cursor))) { pop(cursor); continue; }
			int cp = consumeIn(top(cursor));
			if (cp == '\\') {
				out.append('\\');
				if (!frames(cursor).isEmpty() && !exhausted(top(cursor)))
					out.appendCodePoint(consumeIn(top(cursor)));
				continue;
			}
			if (cp == '{') brace++;
			else if (cp == '}' && brace > 0) brace--;
			else if (cp == open && brace == 0) depth++;
			else if (cp == end && brace == 0) depth--;
			if (depth > 0) out.appendCodePoint(cp);
		}
		return out.toString();
	}

	private String oneToken(HashMap cursor, boolean group) {
		skip(cursor);
		if (frames(cursor).isEmpty()) fail("BAD_ARGUMENT", null, "missing argument");
		if (group && peekChar(cursor) == '{') return braced(cursor);
		if (peekChar(cursor) == '\\') return String.valueOf(readCommand(cursor).get("name"));
		return new String(Character.toChars(consume(cursor)));
	}

	private String envName(String text) {
		String name = text.trim();
		int star = name.endsWith("*") ? name.length() - 1 : name.length();
		for (int k = 0; k < star; k++) {
			char c = name.charAt(k);
			if (!letter(c)) fail("BAD_BODY", name, "environment name");
		}
		return name;
	}

	private boolean structural(String name) {
		return name.equals("\\%") || name.equals("\\$") || name.equals("\\&") || name.equals("\\#")
				|| name.equals("\\_") || name.equals("\\{") || name.equals("\\}")
				|| name.equals("\\ ") || name.equals("\\)") || name.equals("\\]");
	}

	private String structuralText(String name) {
		if (name.equals("\\ ")) return " ";
		return name.substring(1);
	}

	private boolean mathOpener(String name) {
		return name.equals("\\(") || name.equals("\\[");
	}

	private boolean letter(int cp) {
		return (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') || cp == '@';
	}

	private boolean body() {
		return S != null && "BODY".equals(S.get("phase"));
	}

	private Path resolveInclude(String name, Path dir, String command) {
		if (name == null || name.isEmpty()) fail("INCLUDE_MISSING", command, "Missing include: ");
		Path resolved = dir.resolve(name);
		String leaf = resolved.getFileName() == null ? "" : resolved.getFileName().toString();
		if (!leaf.contains(".")) resolved = resolved.resolveSibling(leaf + ".tex");
		Path abs = resolved.toAbsolutePath().normalize();
		Path root = ((Path) S.get("projectRoot")).toAbsolutePath().normalize();
		if (!abs.startsWith(root)) fail("INCLUDE_OUTSIDE", command, "Include outside project: " + abs);
		if (!Files.isRegularFile(abs)) fail("INCLUDE_MISSING", command, "Missing include: " + abs);
		Path real;
		try { real = abs.toRealPath(); }
		catch (IOException e) { fail("INCLUDE_MISSING", command, "Missing include: " + abs); return abs; }
		if (!real.startsWith(root)) fail("INCLUDE_OUTSIDE", command, "Include outside project: " + real);
		if (includes().contains(real)) fail("INCLUDE_CYCLE", command, "Cyclic include: " + real);
		if (includes().size() >= INCLUDE_DEPTH + 1)
			fail("LIMIT_EXCEEDED", command, "Include depth exceeded");
		return real;
	}

	private HashMap parseMacro(String text) {
		if (text == null || text.isEmpty() || text.charAt(0) != '[')
			fail("INVALID_CONTRACT", null, "macro value has no arity prefix");
		int end = text.indexOf(']');
		if (end < 0) fail("INVALID_CONTRACT", null, "malformed macro");
		String digits = text.substring(1, end);
		if (!digits.matches("0|[1-9]")) fail("INVALID_CONTRACT", null, "bad arity");
		int arity = Integer.parseInt(digits);
		int at = end + 1;
		while (at < text.length() && " \t\n\r".indexOf(text.charAt(at)) >= 0) at++;
		String fallback = null;
		if (at < text.length() && text.charAt(at) == '[') {
			int close = bracketEnd(text, at);
			if (close < 0) fail("INVALID_CONTRACT", null, "malformed default");
			fallback = text.substring(at + 1, close);
			at = close + 1;
			while (at < text.length() && " \t\n\r".indexOf(text.charAt(at)) >= 0) at++;
		}
		int[] pos = new int[] {at};
		String begin = take(text, pos);
		while (pos[0] < text.length() && " \t\n\r".indexOf(text.charAt(pos[0])) >= 0) pos[0]++;
		String ending = pos[0] < text.length() && text.charAt(pos[0]) == '{' ? take(text, pos) : null;
		while (pos[0] < text.length() && " \t\n\r".indexOf(text.charAt(pos[0])) >= 0) pos[0]++;
		if (pos[0] != text.length()) fail("INVALID_CONTRACT", null, "trailing macro text");
		HashMap macro = new HashMap();
		macro.put("arity", arity);
		macro.put("default", fallback);
		macro.put("begin", begin);
		macro.put("end", ending);
		return macro;
	}

	private String take(String text, int[] pos) {
		int k = pos[0];
		if (k >= text.length() || text.charAt(k) != '{')
			fail("INVALID_CONTRACT", null, "macro group missing");
		int depth = 1;
		int start = ++k;
		while (k < text.length() && depth > 0) {
			char c = text.charAt(k);
			if (c == '\\' && k + 1 < text.length()) { k += 2; continue; }
			if (c == '{') depth++;
			else if (c == '}') depth--;
			if (depth > 0) k++;
		}
		if (depth != 0) fail("INVALID_CONTRACT", null, "unclosed macro group");
		pos[0] = k + 1;
		return text.substring(start, k);
	}

	private int bracketEnd(String text, int from) {
		int depth = 1;
		int brace = 0;
		for (int k = from + 1; k < text.length(); k++) {
			char c = text.charAt(k);
			if (c == '\\' && k + 1 < text.length()) { k++; continue; }
			if (c == '{') brace++;
			else if (c == '}' && brace > 0) brace--;
			else if (c == '[' && brace == 0) depth++;
			else if (c == ']' && brace == 0 && --depth == 0) return k;
		}
		return -1;
	}

	private String operative(Object value) {
		if (value instanceof HashMap row) return operative(row.get("definition"));
		if (value instanceof ArrayList list && !list.isEmpty())
			return operative(list.get(list.size() - 1));
		String def = value == null ? "" : String.valueOf(value).replace("\u200b", "");
		String trimmed = def.stripLeading();
		if (trimmed.isEmpty()) return "";
		if (trimmed.startsWith("[")) return trimmed;
		if (trimmed.startsWith("{")) return "[0]" + trimmed;
		if (trimmed.startsWith("="))
			return "[0]{" + trimmed.substring(1).stripLeading() + "}";
		int brace = -1;
		for (int k = 0; k < trimmed.length(); k++) {
			if (trimmed.charAt(k) == '\\' && k + 1 < trimmed.length()) { k++; continue; }
			if (trimmed.charAt(k) == '{') { brace = k; break; }
		}
		if (brace > 0 && trimmed.substring(0, brace).indexOf('#') >= 0) {
			int arity = 0;
			String params = trimmed.substring(0, brace);
			for (int k = 0; k + 1 < params.length(); k++) {
				char n = params.charAt(k + 1);
				if (params.charAt(k) == '#' && n >= '1' && n <= '9')
					arity = Math.max(arity, n - '0');
			}
			int depth = 0;
			int start = brace;
			int end = trimmed.length();
			for (int k = brace; k < trimmed.length(); k++) {
				char c = trimmed.charAt(k);
				if (c == '\\' && k + 1 < trimmed.length()) { k++; continue; }
				if (c == '{') {
					if (depth == 0) start = k + 1;
					depth++;
				} else if (c == '}') {
					depth--;
					if (depth == 0) { end = k; break; }
				}
			}
			return "[" + arity + "]{" + trimmed.substring(start, Math.min(end, trimmed.length())) + "}";
		}
		return "[0]{" + trimmed + "}";
	}

	private String fill(String text, ArrayList<String> args) {
		StringBuilder out = new StringBuilder();
		for (int k = 0; k < text.length(); k++) {
			char c = text.charAt(k);
			if (c == '#' && k + 1 < text.length() && text.charAt(k + 1) >= '1' && text.charAt(k + 1) <= '9') {
				int index = text.charAt(k + 1) - '1';
				String value = index < args.size() ? args.get(index) : "";
				if (k > 0 && letter(text.charAt(k - 1)))
					out.append('{').append(value).append('}');
				else out.append(value);
				k++;
				continue;
			}
			out.append(c);
		}
		return out.toString();
	}

	private void checkArgs(HashMap row, String name) {
		if (row.get("args") == null) return;
		if (row.get("args") instanceof ArrayList list) {
			for (Object kind : list)
				if (!KINDS.contains(String.valueOf(kind)))
					fail("INVALID_CONTRACT", name, "argument kind");
		} else fail("INVALID_CONTRACT", name, "args");
	}

	private void checkTemplate(HashMap row, String name) {
		if (!(row.get("template") instanceof String))
			fail("INVALID_CONTRACT", name, "template");
		String text = String.valueOf(row.get("template"));
		ArrayList args = row.get("args") instanceof ArrayList list ? list : new ArrayList();
		for (int i = 0; i < text.length(); i++) {
			if (text.startsWith("$include(#", i)) {
				int n = text.charAt(i + 10) - '0';
				if (n < 1 || n > args.size() || !String.valueOf(args.get(n - 1)).equals("filename"))
					fail("INVALID_CONTRACT", name, "include argument");
				i = text.indexOf(')', i);
				continue;
			}
			if (text.startsWith("#body", i)) {
				if (row.get("body") == null && !"group".equals(String.valueOf(row.get("scope"))))
					fail("INVALID_CONTRACT", name, "#body");
				i += 4;
				continue;
			}
			if (text.charAt(i) == '#') {
				if (i + 1 >= text.length() || text.charAt(i + 1) < '1' || text.charAt(i + 1) > '9')
					fail("INVALID_CONTRACT", name, "template placeholder");
				int n = text.charAt(i + 1) - '0';
				if (n > args.size()) fail("INVALID_CONTRACT", name, "template placeholder");
				boolean colorArg = text.contains("color:#") && text.startsWith("color:#" + n, i - 6);
				boolean hrefUrl = i >= 6 && text.startsWith("href=\"#", i - 6)
						&& i + 2 < text.length() && text.charAt(i + 2) == '"'
						&& "url".equals(String.valueOf(args.get(n - 1)));
				boolean attribute = insideTag(text, i) && !colorArg && !hrefUrl;
				if (attribute) fail("INVALID_CONTRACT", name, "placeholder in attribute");
				i++;
				continue;
			}
			if (text.charAt(i) == '$') {
				int j = i + 1;
				char first = j < text.length() ? text.charAt(j) : 0;
				if (!((first >= 'A' && first <= 'Z') || (first >= 'a' && first <= 'z')))
					fail("INVALID_CONTRACT", name, "template variable");
				j++;
				while (j < text.length()) {
					char c = text.charAt(j);
					boolean more = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
					if (!more) break;
					j++;
				}
				String token = text.substring(i + 1, j);
				if (insideTag(text, i) && !"anchor".equals(token))
					fail("INVALID_CONTRACT", name, "placeholder in attribute");
				if (!"number".equals(token) && !"anchor".equals(token)) {
					HashMap commands = glob.get("commandIndex") instanceof HashMap found ? found : null;
					Object target = commands == null ? null : commands.get(token);
					if (!(target instanceof HashMap counter)
							|| !"counter".equals(String.valueOf(counter.get("type"))))
						fail("INVALID_CONTRACT", name, "template variable");
				}
				i = j - 1;
			}
		}
	}

	private boolean insideTag(String text, int at) {
		int open = text.lastIndexOf('<', at);
		int close = text.lastIndexOf('>', at);
		return open > close;
	}

	private String color(String raw) {
		boolean ok = raw.matches("[A-Za-z]+") || raw.matches("#[0-9A-Fa-f]{3}") || raw.matches("#[0-9A-Fa-f]{6}");
		if (!ok) {
			record("warning", "COLOR", null, "color is not usable");
			return "inherit";
		}
		return escape(raw);
	}

	private boolean safeSvg(String text) {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setNamespaceAware(true);
			factory.setExpandEntityReferences(false);
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			var builder = factory.newDocumentBuilder();
			builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
			Element root = builder.parse(new InputSource(new StringReader(text))).getDocumentElement();
			String node = root.getLocalName() == null ? root.getNodeName() : root.getLocalName();
			if (!"svg".equals(node)) return false;
			return safeNode(root);
		} catch (Exception ex) {
			return false;
		}
	}

	private boolean safeNode(Node node) {
		String name = node.getLocalName() == null ? node.getNodeName() : node.getLocalName();
		if ("script".equalsIgnoreCase(name) || "foreignObject".equalsIgnoreCase(name)) return false;
		NamedNodeMap attrs = node.getAttributes();
		if (attrs != null) {
			for (int i = 0; i < attrs.getLength(); i++) {
				Node attr = attrs.item(i);
				String attrName = attr.getLocalName() == null ? attr.getNodeName() : attr.getLocalName();
				if (attrName.toLowerCase().startsWith("on")) return false;
				if (attrName.equalsIgnoreCase("href") || attrName.equalsIgnoreCase("src")) {
					String value = attr.getNodeValue() == null ? "" : attr.getNodeValue().trim();
					if (!value.isEmpty() && !value.startsWith("#")) return false;
				}
			}
		}
		for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling())
			if (child.getNodeType() == Node.ELEMENT_NODE && !safeNode(child)) return false;
		return true;
	}

	private String readText(Path path) {
		try {
			return Files.readString(path).replace("\r\n", "\n").replace('\r', '\n');
		} catch (IOException e) {
			fail("IO", null, e.toString());
			return "";
		}
	}

	private HashMap state() {
		HashMap state = new HashMap();
		state.put("phase", "PREAMBLE");
		state.put("documentSeen", Boolean.FALSE);
		state.put("stop", Boolean.FALSE);
		state.put("diagnostics", diagnostics);
		state.put("projectRoot", null);
		state.put("activeIncludes", new LinkedHashSet<Path>());
		state.put("activeMacros", new ArrayList());
		state.put("counters", new HashMap());
		state.put("envs", new ArrayList());
		state.put("steps", 0L);
		state.put("scanDepth", 0);
		state.put("fragment", "");
		return state;
	}

	private HashMap cursor(HashMap frame) {
		HashMap cursor = new HashMap();
		ArrayList frames = new ArrayList();
		frames.add(frame);
		cursor.put("frames", frames);
		return cursor;
	}

	private HashMap frame(String source, int index, int end, Path path, Integer origin, String kind, String macro) {
		HashMap frame = new HashMap();
		frame.put("source", source);
		frame.put("index", index);
		frame.put("end", end);
		frame.put("path", path);
		frame.put("originOffset", origin);
		frame.put("kind", kind);
		frame.put("macroName", macro);
		frame.put("baseLine", 1);
		return frame;
	}

	private HashMap slice(HashMap cursor, String text) {
		HashMap frame = frames(cursor).isEmpty() ? null : top(cursor);
		HashMap slice = new HashMap();
		slice.put("text", text);
		slice.put("path", frame == null ? null : frame.get("path"));
		slice.put("originOffset", frame == null ? null : frame.get("index"));
		return slice;
	}

	@SuppressWarnings("unchecked")
	private ArrayList<HashMap> frames(HashMap cursor) {
		return (ArrayList<HashMap>) cursor.get("frames");
	}

	private HashMap top(HashMap cursor) {
		ArrayList<HashMap> frames = frames(cursor);
		return frames.get(frames.size() - 1);
	}

	private boolean exhausted(HashMap frame) {
		return (Integer) frame.get("index") >= (Integer) frame.get("end");
	}

	private void pop(HashMap cursor) {
		HashMap frame = frames(cursor).remove(frames(cursor).size() - 1);
		if ("source".equals(frame.get("kind")) && frame.get("path") instanceof Path path && S != null)
			includes().remove(path);
		if ("expansion".equals(frame.get("kind")) && S != null)
			((ArrayList) S.get("activeMacros")).remove(frame.get("macroName"));
	}

	private boolean moreAfter(HashMap cursor) {
		ArrayList<HashMap> frames = frames(cursor);
		for (int i = 0; i < frames.size() - 1; i++)
			if (!exhausted(frames.get(i))) return true;
		return false;
	}

	private int peekIn(HashMap frame) {
		int index = (Integer) frame.get("index");
		int end = (Integer) frame.get("end");
		String source = String.valueOf(frame.get("source"));
		if (index >= end || index >= source.length()) return -1;
		return source.codePointAt(index);
	}

	private int consumeIn(HashMap frame) {
		int cp = peekIn(frame);
		if (cp < 0) fail("LIMIT_EXCEEDED", null, "read past frame");
		int index = (Integer) frame.get("index") + Character.charCount(cp);
		frame.put("index", index);
		bump();
		return cp;
	}

	private char peekChar(HashMap cursor) {
		int cp = peekIn(top(cursor));
		return cp < 0 ? '\0' : (char) cp;
	}

	private int consume(HashMap cursor) {
		return consumeIn(top(cursor));
	}

	private boolean peekPair(HashMap cursor, char c) {
		HashMap frame = top(cursor);
		int index = (Integer) frame.get("index");
		String source = String.valueOf(frame.get("source"));
		return index + 1 < (Integer) frame.get("end") && source.charAt(index) == c && source.charAt(index + 1) == c;
	}

	private void bump() {
		if (S == null) return;
		long steps = ((Number) S.get("steps")).longValue() + 1;
		S.put("steps", steps);
		if (steps > STEP_LIMIT) fail("LIMIT_EXCEEDED", null, "input length");
	}

	private ArrayList snapshot(HashMap cursor) {
		ArrayList copy = new ArrayList();
		for (HashMap frame : frames(cursor)) copy.add(new HashMap(frame));
		return copy;
	}

	private void restore(HashMap cursor, ArrayList copy) {
		cursor.put("frames", copy);
	}

	@SuppressWarnings("unchecked")
	private LinkedHashSet <Path> includes() {
		return (LinkedHashSet<Path>) S.get("activeIncludes");
	}

	@SuppressWarnings("unchecked")
	private ArrayList<String> envs() {
		return (ArrayList<String>) S.get("envs");
	}

	private HashMap hit(String name, String dictionary, Object entry) {
		HashMap match = new HashMap();
		match.put("name", name);
		match.put("dictionary", dictionary);
		match.put("entry", entry);
		match.put("offset", 0);
		return match;
	}

	private HashMap token(String name, boolean word, HashMap frame, int offset) {
		HashMap token = new HashMap();
		token.put("name", name);
		token.put("word", word);
		token.put("path", frame.get("path"));
		token.put("offset", offset);
		return token;
	}

	private Object arg(ArrayList args, int n) {
		return args != null && n >= 1 && n <= args.size() ? args.get(n - 1) : null;
	}

	private Object firstSlice(ArrayList args) {
		if (args == null) return null;
		for (Object value : args) if (value instanceof HashMap) return value;
		return null;
	}

	private String raw(Object value) {
		if (value instanceof HashMap map && map.get("text") != null) return String.valueOf(map.get("text"));
		return value == null ? "" : String.valueOf(value);
	}

	private Path pathOf(Object value) {
		return value instanceof HashMap map && map.get("path") instanceof Path path ? path : null;
	}

	private String bare(String name) {
		return name.startsWith("\\") ? name.substring(1) : name;
	}

	private String span(String css, String text) {
		return "<span class=\"" + css + "\">" + text + "</span>";
	}

	private String marker(String code, String name) {
		return "<span class=\"conversion-error\">[" + code + ": " + escape(name == null ? "" : name) + "]</span>";
	}

	private String assetMarker(String name) {
		record("warning", "ASSET_ERROR", name, "SVG was not inserted");
		return marker("ASSET_ERROR", name);
	}

	/** Compose one Unicode accent onto the first character of a braced or single-character argument. */
	private String accent(String base, int mark) {
		if (base == null) base = "";
		base = base.trim();
		if (base.isEmpty() || mark <= 0) return escape(base);
		int cp = base.codePointAt(0);
		int taken = Character.charCount(cp);
		String composed = Normalizer.normalize(base.substring(0, taken)
				+ new String(Character.toChars(mark)) + base.substring(taken), Normalizer.Form.NFC);
		return escape(composed);
	}

	private String renderCollected(Object value, HashMap state) {
		Object phase = state.get("phase");
		state.put("phase", "BODY");
		try {
			if (value instanceof HashMap) return scanSlice(value, state);
			if (value == null) return "";
			HashMap slice = new HashMap();
			slice.put("text", String.valueOf(value));
			return scanSlice(slice, state);
		} finally {
			if (phase == null) state.remove("phase");
			else state.put("phase", phase);
		}
	}

	private String theoremCommand(String called, ArrayList args, HashMap state) {
		if ("\\theoremstyle".equals(called)) {
			String style = args == null || args.isEmpty() ? "" : raw(args.get(0)).trim();
			if (!style.equals("plain") && !style.equals("definition") && !style.equals("remark")) {
				record("error", "THEOREM_STYLE", called, style);
				style = "plain";
			}
			state.put("theoremStyle", style);
			return "";
		}
		boolean starred = called.endsWith("*");
		String env = args == null || args.isEmpty() ? "" : raw(args.get(0)).trim();
		boolean named = !env.isEmpty() && !env.equals("document");
		for (int i = 0; named && i < env.length(); i++) {
			char c = env.charAt(i);
			if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'))) named = false;
		}
		if (!named) {
			record("error", "BAD_THEOREM", called, env);
			return "";
		}
		String shared = null;
		String parent = null;
		String title;
		if (starred) title = args != null && args.size() > 1 ? raw(args.get(1)).trim() : "";
		else {
			shared = args != null && args.size() > 1 && args.get(1) != null ? raw(args.get(1)).trim() : null;
			if (shared != null && shared.isEmpty()) shared = null;
			title = args != null && args.size() > 2 ? raw(args.get(2)).trim() : "";
			parent = args != null && args.size() > 3 && args.get(3) != null ? raw(args.get(3)).trim() : null;
			if (parent != null && parent.isEmpty()) parent = null;
			if (shared != null && parent != null) {
				record("error", "BAD_THEOREM", called, "shared counter and parent");
				parent = null;
			}
		}
		if (title.isEmpty()) {
			record("error", "BAD_THEOREM", called, "name missing");
			return "";
		}
		HashMap commands = glob.get("commandIndex") instanceof HashMap found ? found : null;
		if (commands == null) return "";
		Object prior = commands.get("\\" + env);
		if (prior instanceof HashMap existing && !Boolean.TRUE.equals(existing.get("dynamic"))) {
			record("error", "THEOREM_EXISTS", called, env);
			return "";
		}
		String style = state.get("theoremStyle") instanceof String chosen ? chosen : "plain";
		if (!style.equals("plain") && !style.equals("definition") && !style.equals("remark")) style = "plain";
		String pattern = null;
		if (!starred && shared == null) {
			Object current = commands.get(env);
			if (current instanceof HashMap counter && !Boolean.TRUE.equals(counter.get("dynamic"))) {
				record("error", "THEOREM_EXISTS", called, env);
				return "";
			}
			if (parent != null) {
				Object parentRow = commands.get(parent);
				if (!(parentRow instanceof HashMap parentCounter)
						|| !"counter".equals(String.valueOf(parentCounter.get("type")))) {
					record("error", "UNKNOWN_COUNTER", called, parent);
					parent = null;
				}
			}
			HashMap counter = new HashMap();
			counter.put("type", "counter");
			counter.put("dynamic", Boolean.TRUE);
			pattern = "$" + env;
			if (parent != null) {
				counter.put("parent", parent);
				pattern = "$" + parent + ".$" + env;
			}
			counter.put("pattern", pattern);
			commands.put(env, counter);
			if (state.get("counters") instanceof HashMap counters) counters.put(env, 0);
		} else if (!starred) {
			Object current = commands.get(shared);
			if (!(current instanceof HashMap counter) || !"counter".equals(String.valueOf(counter.get("type")))) {
				record("error", "UNKNOWN_COUNTER", called, shared);
				return "";
			}
			pattern = counter.get("pattern") instanceof String stored ? stored : "$" + shared;
		}
		String head = renderCollected(title, state);
		HashMap row = new HashMap();
		row.put("type", "HTML");
		row.put("dynamic", Boolean.TRUE);
		ArrayList spec = new ArrayList();
		spec.add("optional-text");
		row.put("args", spec);
		row.put("body", "environment");
		String template = "<div class=\"theorem theorem-" + style + "\"";
		if (!starred) {
			row.put("step", shared == null ? env : shared);
			row.put("number", pattern);
			template += " id=\"$anchor\"";
		}
		template += "><div class=\"theorem-body\"><span class=\"theorem-head\">" + head;
		if (!starred) template += " $number";
		template += "</span><span class=\"theorem-title\">#1</span>#body</div></div>";
		row.put("template", template);
		commands.put("\\" + env, row);
		return "";
	}

	private String citeCommand(String called, HashMap collected, HashMap state) {
		ArrayList args = collected.get("arguments") instanceof ArrayList list ? list : new ArrayList();
		HashMap labels = state.get("labels") instanceof HashMap map ? map : new HashMap();
		state.put("labels", labels);
		if ("\\cite".equals(called)) {
			String note = renderCollected(args.isEmpty() ? null : args.get(0), state);
			String keys = args.size() > 1 ? raw(args.get(1)) : "";
			StringBuilder out = new StringBuilder("<span class=\"citation\">[");
			boolean any = false;
			for (String part : keys.split(",")) {
				String key = part.trim();
				if (key.isEmpty()) continue;
				if (any) out.append(", ");
				any = true;
				String namespaced = CITE_NAMESPACE + key;
				Object rec = labels.get(namespaced);
				if (rec instanceof HashMap found) {
					String shown = found.get("html") instanceof String rich
							? rich : escape(String.valueOf(found.get("number")));
					out.append("<a href=\"#").append(escape(String.valueOf(found.get("anchor")))).append("\">")
							.append(shown).append("</a>");
				} else {
					ArrayList pending = state.get("forwardRefs") instanceof ArrayList refs ? refs : new ArrayList();
					state.put("forwardRefs", pending);
					pending.add(namespaced);
					out.append("<a data-ref=\"").append(pending.size() - 1)
							.append("\" class=\"citation-ref\">").append(escape(key)).append("</a>");
				}
			}
			if (!note.isEmpty()) {
				if (any) out.append(", ");
				out.append(note);
			}
			out.append("]</span>");
			if (!any) record("error", "EMPTY_CITE", called, "citation has no key");
			return out.toString();
		}
		if ("\\bibitem".equals(called)) {
			Object label = args.isEmpty() ? null : args.get(0);
			String key = args.size() > 1 ? raw(args.get(1)).trim() : "";
			if (key.isEmpty()) {
				record("error", "BAD_BIBITEM", called, "key missing");
				return renderCollected(collected.get("body"), state);
			}
			String namespaced = CITE_NAMESPACE + key;
			if (labels.containsKey(namespaced)) record("error", "DUPLICATE_CITE", called, key);
			HashMap counters = state.get("counters") instanceof HashMap map ? map : new HashMap();
			state.put("counters", counters);
			int n = counters.get("bibitem") instanceof Number num ? num.intValue() + 1 : 1;
			counters.put("bibitem", n);
			String labelHtml = renderCollected(label, state).trim();
			String plain = labelHtml.isEmpty() ? Integer.toString(n) : raw(label).trim();
			String shown = labelHtml.isEmpty() ? escape(plain) : labelHtml;
			StringBuilder id = new StringBuilder("bib-");
			for (int i = 0; i < key.length();) {
				int cp = key.codePointAt(i);
				i += Character.charCount(cp);
				boolean safe = (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z')
						|| (cp >= '0' && cp <= '9') || cp == '_' || cp == '-' || cp == '.';
				id.appendCodePoint(safe ? cp : '_');
			}
			if (!labels.containsKey(namespaced)) {
				HashMap rec = new HashMap();
				rec.put("anchor", id.toString());
				rec.put("number", plain);
				rec.put("html", shown);
				labels.put(namespaced, rec);
			}
			Object savedAnchor = state.get("anchor");
			Object savedNumber = state.get("anchorNumber");
			state.put("anchor", id.toString());
			state.put("anchorNumber", plain);
			String body;
			try {
				body = renderCollected(collected.get("body"), state);
			} finally {
				if (savedAnchor == null) state.remove("anchor");
				else state.put("anchor", savedAnchor);
				if (savedNumber == null) state.remove("anchorNumber");
				else state.put("anchorNumber", savedNumber);
			}
			return "<div id=\"" + escape(id.toString()) + "\" class=\"bibitem\"><div class=\"bib-body\"><span class=\"bib-label\">["
					+ shown + "]</span>" + body + "</div></div>";
		}
		record("error", "UNKNOWN_HANDLER", called, "Cite");
		return span("conversion-error", escape(called));
	}

	private String titleCommand(String called, ArrayList args, HashMap state) {
		Object value = args == null || args.isEmpty() ? null : args.get(0);
		if ("\\title".equals(called)) {
			state.put("titleHtml", renderCollected(value, state));
			return "";
		}
		if ("\\author".equals(called)) {
			state.put("authorHtml", renderCollected(value, state));
			return "";
		}
		if ("\\thanks".equals(called)) {
			ArrayList notes = state.get("thanksHtml") instanceof ArrayList list ? list : new ArrayList();
			state.put("thanksHtml", notes);
			notes.add(renderCollected(value, state));
			int n = notes.size();
			return "<sup class=\"thanks-mark\"><a href=\"#thanks-" + n + "\">" + n + "</a></sup>";
		}
		if ("\\and".equals(called)) return "<span class=\"and\"> and </span>";
		if ("\\maketitle".equals(called)) {
			String title = state.get("titleHtml") instanceof String text ? text : "";
			String authors = state.get("authorHtml") instanceof String text ? text : "";
			ArrayList notes = state.get("thanksHtml") instanceof ArrayList list ? list : null;
			StringBuilder out = new StringBuilder("<header class=\"title-block\">");
			if (!title.isEmpty()) out.append("<h1 class=\"paper-title\">").append(title).append("</h1>");
			if (!authors.isEmpty()) out.append("<div class=\"authors\">").append(authors).append("</div>");
			if (notes != null && !notes.isEmpty()) {
				out.append("<ol class=\"thanks\">");
				for (int i = 0; i < notes.size(); i++)
					out.append("<li id=\"thanks-").append(i + 1).append("\">").append(notes.get(i)).append("</li>");
				out.append("</ol>");
			}
			out.append("</header>");
			return out.toString();
		}
		record("error", "UNKNOWN_HANDLER", called, "Title");
		return span("conversion-error", escape(called));
	}

	private String escape(String text) {
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '&') out.append("&amp;");
			else if (c == '<') out.append("&lt;");
			else if (c == '>') out.append("&gt;");
			else if (c == '"') out.append("&quot;");
			else if (c == '\'') out.append("&#39;");
			else out.append(c);
		}
		return out.toString();
	}

	private void record(String severity, String code, String command, String message) {
		if (diagnostics == null) diagnostics = new ArrayList();
		HashMap row = new HashMap();
		row.put("severity", severity);
		row.put("code", code);
		row.put("command", command);
		String path = null;
		Integer offset = null;
		if (S != null && S.get("cursor") instanceof HashMap cursor && !frames(cursor).isEmpty()) {
			HashMap frame = top(cursor);
			if (frame.get("path") != null) path = frame.get("path").toString();
			offset = frame.get("index") instanceof Integer n ? n : null;
		}
		row.put("path", path);
		row.put("offset", offset);
		row.put("message", message);
		diagnostics.add(row);
		if (S != null) S.put("diagnostics", diagnostics);
	}

	private void fail(String code, String command, String message) {
		String path = null;
		Integer offset = null;
		if (S != null && S.get("cursor") instanceof HashMap cursor && !frames(cursor).isEmpty()) {
			HashMap frame = top(cursor);
			if (frame.get("path") != null) path = frame.get("path").toString();
			offset = (Integer) frame.get("index");
		}
		throw new Fatal(code, command, path, offset, message);
	}
}
