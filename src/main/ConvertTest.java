package main;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;

public class ConvertTest {
	private static int failed;
	private static Path root;

	public static void main(String[] args) throws Exception {
		root = Files.createTempDirectory("convert-test");
		try {
			hello();
			missingDocument();
			removesStaleOutput();
			macroPrefix();
			twoArguments();
			optional();
			environment();
			renewal();
			mathAndUnknown();
			ifff();
			displayMath();
			questionAndRef();
			includeCycle();
			includeMissing();
			includeOutside();
			includeBody();
			dollar();
			symbol();
			preambleAndTrailing();
			par();
			nested();
			missingSvg();
			malformed();
			definitionHidden();
			conditional();
			preprocessPlaceholder();
			counterSnapshot();
			counterDescendants();
			counterFormats();
			renderIgnore();
			directEnvironment();
			groupScope();
			svgSibling();
			projectRenderFile();
			counterContract();
			labelsAndRefs();
			equations();
			descriptionLists();
			sectionNumberOverride();
			ignoredEnvironments();
			figures();
			urls();
			tables();
			boxes();
			fractions();
			shortTitles();
		} finally {
			delete(root);
		}
		if (failed > 0) {
			System.out.println(failed + " failed");
			System.exit(1);
		}
		System.out.println("all passed");
	}

	private static void hello() throws Exception {
		String html = convert("\\begin{document}Hello\\end{document}");
		check(html != null && html.contains("<body>Hello</body>"), "hello");
	}

	private static void missingDocument() throws Exception {
		Path out = work("missing");
		Files.writeString(out.resolve("workarea").resolve("output.html"), "OLD");
		String html = convertIn(out, "Hello");
		check(html == null && !Files.exists(out.resolve("workarea").resolve("output.html")), "missing document removes output");
	}

	private static void removesStaleOutput() throws Exception {
		Path out = work("stale");
		Files.writeString(out.resolve("workarea").resolve("output.html"), "OLD");
		String html = convertIn(out, "no document here");
		check(html == null && !Files.exists(out.resolve("workarea").resolve("output.html")), "stale output removed");
	}

	private static void macroPrefix() throws Exception {
		load();
		HashMap bad = new HashMap();
		bad.put("type", "MACRO");
		bad.put("definition", "[0]");
		Glob.commandIndex.put("\\bad", bad);
		String html = Convert.html(file("prefix", "\\begin{document}x\\end{document}").toString());
		check(html == null, "bare macro rejected");
		bad.put("definition", "[0]{if, and only if}");
		html = Convert.html(file("prefix-ok", "\\begin{document}x\\end{document}").toString());
		check(html != null && html.contains(">x<"), "arity prefix accepted");
	}

	private static void twoArguments() throws Exception {
		String html = convert("\\newcommand{\\bar}[2]{#1}\\begin{document}\\bar{X}{Y}Z\\end{document}");
		check(html != null && html.contains(">XYZ<"), "two arguments, only #1 emitted");
	}

	private static void optional() throws Exception {
		String html = convert("\\newcommand{\\opt}[1][x]{#1}\\begin{document}\\opt \\opt[z]\\end{document}");
		check(html != null && html.contains(">xz<"), "optional default and bracket");
	}

	private static void environment() throws Exception {
		String html = convert("\\newenvironment{baz}{B}{E}\\begin{document}\\begin{baz}Hi\\end{baz}\\end{document}");
		check(html != null && html.contains(">BHiE<"), "environment begin and end");
	}

	private static void renewal() throws Exception {
		String html = convert("\\newcommand{\\foo}{A}\\renewcommand{\\foo}{B}\\begin{document}\\foo\\end{document}");
		check(html != null && html.contains(">B<") && !html.contains(">A<"), "last renewal is used");
		Object value = Glob.commandIndex.get("\\foo");
		String definition = value instanceof HashMap row ? String.valueOf(row.get("definition")) : "";
		check(definition.contains("B") && !definition.contains("{A}"), "renewal list order");
	}

	private static void mathAndUnknown() throws Exception {
		String html = convert("\\begin{document}\\textbf{A $x$} \\alphaBeta\\end{document}");
		check(html != null
				&& html.contains("<strong>A <span class=\"math-inline\">")
				&& html.contains(">x</text>")
				&& html.contains("<span class=\"conversion-error\">\\alphaBeta</span>")
				&& !html.contains("UNKNOWN_COMMAND")
				&& !html.contains(">alpha<"), "textbf math and unknown word");
	}

	private static void ifff() throws Exception {
		String html = convert("\\newcommand{\\ifff}{NO}\\begin{document}\\ifff\\end{document}");
		check(html != null && html.contains("if, and only if") && !html.contains(">NO<"), "ifff selects ldsRender");
	}

	private static void displayMath() throws Exception {
		String html = convert("\\begin{document}$$y$$ \\[z\\]\\end{document}");
		check(html != null && html.contains("class=\"math-display\"")
				&& html.contains(">y</text>") && html.contains(">z</text>"), "display math");
	}

	private static void questionAndRef() throws Exception {
		String html = convert("\\begin{document}\\begin{question}Hello\\end{question}\\ref{x}\\end{document}");
		check(html != null && html.contains("Hello")
				&& html.contains("conversion-error") && html.contains("\\ref"), "question and ref");
	}

	private static void includeCycle() throws Exception {
		Path dir = work("cycle");
		Files.writeString(dir.resolve("a.tex"), "\\begin{document}\\input{b}\\end{document}");
		Files.writeString(dir.resolve("b.tex"), "\\input{a}");
		String html = run(dir.resolve("a.tex"));
		check(html == null && !Files.exists(dir.resolve("workarea").resolve("output.html")), "include cycle");
	}

	private static void includeMissing() throws Exception {
		String html = convert("\\begin{document}\\input{missing}\\end{document}");
		check(html == null, "missing include");
	}

	private static void includeOutside() throws Exception {
		Path dir = work("outside");
		Path other = root.resolve("outside-file.tex");
		Files.writeString(other, "SECRET");
		Files.writeString(dir.resolve("main.tex"),
				"\\begin{document}\\input{../outside-file}\\end{document}");
		String html = run(dir.resolve("main.tex"));
		check(html == null && !htmlOf(dir).contains("SECRET"), "include outside project");
	}

	private static void includeBody() throws Exception {
		Path dir = work("include");
		Files.writeString(dir.resolve("b.tex"), "B");
		Files.writeString(dir.resolve("a.tex"), "\\begin{document}A\\input{b}C\\end{document}");
		String html = run(dir.resolve("a.tex"));
		check(html != null && html.contains(">ABC<"), "include body");
	}

	private static void dollar() throws Exception {
		String html = convert("\\begin{document}\\$\\end{document}");
		check(html != null && html.contains(">$<"), "escaped dollar");
	}

	private static void symbol() throws Exception {
		String html = convert("\\begin{document}\\sin\\end{document}");
		check(html != null && html.contains("<span class=\"mathsymbol\">sin</span>"), "symbol span");
	}

	private static void preambleAndTrailing() throws Exception {
		String html = convert("HIDDEN\\begin{document}Yes\\end{document}AFTER");
		check(html != null && html.contains(">Yes<") && !html.contains("HIDDEN") && !html.contains("AFTER"),
				"preamble and trailing text");
	}

	private static void par() throws Exception {
		String html = convert("\\begin{document}\\par\\end{document}");
		check(html != null && html.contains("<br><br>"), "par breaks");
	}

	private static void nested() throws Exception {
		String html = convert("\\begin{document}\\textbf{A \\textit{B}}\\end{document}");
		check(html != null && html.contains("<strong>A <i>B</i></strong>"), "nested textbf textit");
	}

	private static void missingSvg() throws Exception {
		String html = convert("\\begin{document}\\begin{sidefigure}{missing.svg}T\\end{sidefigure}\\end{document}");
		check(html != null && html.contains("ASSET_ERROR") && html.contains(">T<"), "missing svg marker");
	}

	private static void malformed() throws Exception {
		String html = convert("\\begin{document}{hello\\end{document}");
		check(html == null, "malformed group");
	}

	private static void definitionHidden() throws Exception {
		String html = convert("\\newcommand{\\foo}{ZZ}\\begin{document}Hi\\end{document}");
		check(html != null && html.contains(">Hi<") && !html.contains("ZZ") && !html.contains("newcommand"),
				"definition absent from html");
	}

	private static void conditional() throws Exception {
		String html = convert("\\begin{document}\\if yes\\fi\\end{document}");
		boolean logged = false;
		for (Object item : Convert.diagnostics) {
			HashMap row = (HashMap) item;
			if ("UNSUPPORTED_CONDITIONAL".equals(row.get("code"))
					&& "Conditional execution is not supported.".equals(row.get("message")))
				logged = true;
		}
		check(html != null && html.contains("yes") && logged, "conditional text remains");
	}

	private static void preprocessPlaceholder() throws Exception {
		convert("\\newcommand{\\id}[1]{#1}\\newcommand{\\wrap}[1]{\\id#1}\\begin{document}\\wrap{Q}\\end{document}");
		Object wrap = Glob.commandIndex.get("\\wrap");
		String wrapDef = wrap instanceof HashMap row ? String.valueOf(row.get("definition")) : "";
		check(wrapDef.contains("#1"), "bare #1 parameter token");
		check(lastHtmlContains(">Q<"), "wrapped parameter renders");
	}

	private static void counterSnapshot() throws Exception {
		String html = convertWith("""
				\\begin{document}\\begin{hold}\\show\\end{hold}\\end{document}
				""", """
				{
				  n: { type: counter },
				  \\hold: {
				    type: HTML,
				    body: environment,
				    step: n,
				    number: `$n`,
				    template: `[$number|#body]`
				  },
				  \\show: {
				    type: HTML,
				    step: n,
				    template: `$n`
				  }
				}
				""");
		check(html != null && html.contains("[1|2]"), "snapshot stays put while the body steps");
	}

	private static void counterDescendants() throws Exception {
		String html = convertWith("""
				\\begin{document}\\se\\se\\ch\\se\\end{document}
				""", """
				{
				  chapter: { type: counter },
				  section: { type: counter, parent: chapter },
				  \\ch: { type: HTML, step: chapter, template: `C$chapter` },
				  \\se: { type: HTML, step: section, template: `S$section` }
				}
				""");
		check(html != null && html.contains("S1S2C1S1"), "descendant counters reset");
	}

	private static void counterFormats() throws Exception {
		String html = convertWith("""
				\\begin{document}\\rmn\\ab\\ab\\end{document}
				""", """
				{
				  letter: { type: counter, init: 26, format: alph },
				  roman: { type: counter, format: roman },
				  \\ab: { type: HTML, step: letter, template: `$letter` },
				  \\rmn: { type: HTML, step: roman, template: `$roman` }
				}
				""");
		check(html != null && html.contains(">iz<")
				&& html.contains("<span class=\"conversion-error\">letter</span>")
				&& logged("COUNTER_RANGE", "alph or Alph above 26"),
				"roman, alph, and alph overflow");
	}

	private static void renderIgnore() throws Exception {
		String html = convertWith("""
				\\newcommand{\\hid}{NO}\\begin{document}\\hid{YES}Z\\end{document}
				""", """
				{
				  \\hid: { type: IGNORE, args: [text] }
				}
				""");
		check(html != null && html.contains(">Z<") && !html.contains("YES") && !html.contains("NO"),
				"render ignore consumes arguments");
	}

	private static void directEnvironment() throws Exception {
		String html = convertWith("""
				\\newenvironment{solution}{\\soln}{}
				\\begin{document}\\begin{solution}Hi\\end{solution}\\end{document}
				""", """
				{
				  solni: { type: counter },
				  \\solution: {
				    type: HTML,
				    body: environment,
				    step: solni,
				    template: `<div>$solni#body</div>`
				  }
				}
				""");
		check(html != null && html.contains("<div>1Hi</div>") && !PreProcess.logText.contains("\\soln"),
				"render entry is not expanded as a macro");
	}

	private static void groupScope() throws Exception {
		String rules = """
				{
				  \\sffamily: {
				    type: HTML,
				    scope: group,
				    template: `<span class="sf">#body</span>`
				  }
				}
				""";
		String html = convertWith("\\begin{document}{\\sffamily abc}Z\\end{document}", rules);
		check(html != null && html.contains("<span class=\"sf\">abc</span>"), "group scope keeps the rest of the group");
		html = convertWith("\\begin{document}\\sffamily Z\\end{document}", rules);
		check(html != null && html.contains("Z")
				&& logged("GROUP_SCOPE", "group scope outside a group"),
				"group scope outside a group leaves the following text");
	}

	private static void svgSibling() throws Exception {
		Path dir = work("svg");
		Files.createDirectories(dir.resolve("figures"));
		Files.writeString(dir.resolve("figures").resolve("diagram.svg"),
				"<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>");
		Files.writeString(dir.resolve("main.tex"),
				"\\begin{document}\\begin{sidefigure}{figures/diagram.pdf}T\\end{sidefigure}\\end{document}");
		String html = run(dir.resolve("main.tex"));
		lastHtml = html;
		check(html != null && html.contains("<svg") && html.contains(">T<") && !html.contains("ASSET_ERROR"),
				"svg sibling");
	}

	private static void projectRenderFile() throws Exception {
		Path old = work("l2t");
		Files.writeString(old.resolve("ldsRender.l2t"), "{\n\\zz: { type: HTML, template: `OLD` }\n}");
		Files.writeString(old.resolve("main.tex"), "\\begin{document}\\zz\\end{document}");
		String html = run(old.resolve("main.tex"));
		lastHtml = html;
		check(html != null && !html.contains("OLD"), "l2t project file is not loaded");
		Path next = work("qjson");
		Files.writeString(next.resolve("ldsRender.l2t"), "{\n\\zz: { type: HTML, template: `OLD` }\n}");
		Files.writeString(next.resolve("lds-render.qjson"),
				"{\n\\par: { type: HTML, template: `PARK` },\n\\zz: { type: HTML, template: `NEW` }\n}");
		Files.writeString(next.resolve("main.tex"), "\\begin{document}\\par\\zz\\end{document}");
		html = run(next.resolve("main.tex"));
		lastHtml = html;
		check(html != null && html.contains("PARK") && html.contains("NEW")
				&& !html.contains("OLD") && !html.contains("<br><br>"),
				"project qjson replaces the row");
	}

	private static void counterContract() throws Exception {
		String html = convertWith("\\begin{document}x\\end{document}", """
				{ kid: { type: counter, parent: nope } }
				""");
		check(html == null && logged("INVALID_CONTRACT", "missing parent"), "missing parent");
		html = convertWith("\\begin{document}x\\end{document}", """
				{
				  a: { type: counter, parent: b },
				  b: { type: counter, parent: a }
				}
				""");
		check(html == null && logged("INVALID_CONTRACT", "parent cycle"), "parent cycle");
	}

	private static boolean logged(String code, String message) {
		for (Object item : Convert.diagnostics) {
			HashMap row = (HashMap) item;
			if (code.equals(row.get("code")) && message.equals(row.get("message"))) return true;
		}
		return false;
	}

	private static void labelsAndRefs() throws Exception {
		String html = convert("""
				\\begin{document}
				\\label{early}
				\\ref{eq:a}
				\\begin{equation} x \\label{eq:a} \\end{equation}
				\\ref{eq:a}
				\\ref{missing}
				\\end{document}
				""");
		check(html != null && html.contains("href=\"#equation-1\"") && html.contains(">1</a>")
				&& html.indexOf("href=\"#equation-1\"") < html.indexOf("id=\"equation-1\"")
				&& count(html, "href=\"#equation-1\"") == 2
				&& html.contains("conversion-error") && html.contains("\\ref")
				&& diagnostic("UNRESOLVED_REF") && diagnostic("LABEL_WITHOUT_TARGET")
				&& !html.contains("\\label"), "labels and refs");
	}

	private static void equations() throws Exception {
		String html = convert("""
				\\begin{document}
				\\begin{equation} a \\end{equation}
				\\begin{equation*} b \\end{equation*}
				\\end{document}
				""");
		check(html != null && html.contains("class=\"eqno\">(1)</span>")
				&& count(html, "class=\"eqno\"") == 1
				&& html.contains(">a</text>") && html.contains(">b</text>")
				&& html.contains("id=\"equation-1\""), "equation numbers");
	}

	private static void descriptionLists() throws Exception {
		String html = convert("""
				\\begin{document}
				\\begin{description}
				\\item[Alpha] one
				\\item[Beta] two
				\\begin{itemize}
				\\item inner
				\\end{itemize}
				\\end{description}
				\\begin{itemize}
				\\item plain
				\\item[Mark] tagged
				\\begin{enumerate}
				\\item nested
				\\end{enumerate}
				\\end{itemize}
				\\end{document}
				""");
		int dl = html == null ? -1 : html.indexOf("<dl>");
		int dlEnd = html == null ? -1 : html.indexOf("</dl>");
		String inside = dl < 0 || dlEnd < 0 ? "" : html.substring(dl, dlEnd);
		check(html != null && inside.contains("<dt>Alpha</dt>") && inside.contains("<dd>")
				&& inside.contains("one") && inside.contains("<dt>Beta</dt>")
				&& inside.contains("<ul>") && inside.contains("inner")
				&& !inside.contains("<li>Alpha")
				&& html.indexOf("<ul>", dlEnd) > dlEnd
				&& html.contains("<li>Mark ") && html.contains("<ol>") && html.contains("nested"),
				"description lists");
	}

	private static void sectionNumberOverride() throws Exception {
		String book = convert("\\begin{document}\\section{A}\\end{document}");
		check(book != null && book.contains("id=\"section-0.1\"") && book.contains(">0.1 A</h2>"),
				"book section number");
		Path dir = work("section-override");
		Files.writeString(dir.resolve("main.tex"), "\\begin{document}\\section{A}\\end{document}");
		Files.writeString(dir.resolve("lds-registry.qjson"), """
				{
				  \\section: {
				    type: HTML,
				    args: [optional-text, text],
				    step: section,
				    number: `$section`,
				    template: `<h2 id="$anchor">$number #2</h2>`
				  }
				}
				""");
		String article = run(dir.resolve("main.tex"));
		lastHtml = article;
		check(article != null && article.contains(">1 A</h2>") && !article.contains(">0.1"),
				"section number override");
	}

	private static void ignoredEnvironments() throws Exception {
		String html = convert("""
				\\begin{document}
				\\begin{center}
				\\begin{quote}
				Hello \\textbf{there}
				\\end{quote}
				\\end{center}
				\\end{document}
				""");
		check(html != null && html.contains("Hello") && html.contains("<strong>there</strong>")
				&& !html.contains("<center") && !html.contains("<quote"), "ignore keeps body");
	}

	private static void figures() throws Exception {
		String html = convert("""
				\\begin{document}
				\\begin{figure}
				\\caption[short]{Pic}
				\\label{fig:p}
				\\end{figure}
				\\ref{fig:p}
				\\end{document}
				""");
		check(html != null && html.contains("<figure>") && html.contains("<figcaption id=\"figure-1\">1 Pic</figcaption>")
				&& html.contains("href=\"#figure-1\"") && !html.contains("short"), "figures");
	}

	private static void urls() throws Exception {
		String html = convert("\\begin{document}\\url{https://ex.com/a&b<c}\\end{document}");
		check(html != null && html.contains("<a href=\"https://ex.com/a&amp;b&lt;c\">https://ex.com/a&amp;b&lt;c</a>"),
				"urls");
	}

	private static void tables() throws Exception {
		String html = convert("""
				\\begin{document}
				\\begin{tabular}{cc}
				\\textbf{a} & b \\\\
				\\hline
				c & d \\\\
				\\hline
				\\end{tabular}
				\\end{document}
				""");
		check(html != null && html.contains("<table class=\"hline-bottom\">")
				&& html.contains("<strong>a</strong>") && html.contains("> b <")
				&& html.contains("<tr class=\"hline\">") && html.contains("c") && html.contains("d")
				&& !html.contains("<hr"), "tables");
	}

	private static void boxes() throws Exception {
		String html = convert("\\begin{document}\\mbox{keep together}\\hbox{also}\\end{document}");
		check(html != null && count(html, "class=\"nowrap\"") == 2
				&& html.contains("keep together") && html.contains("also"), "boxes");
	}

	private static void fractions() throws Exception {
		String html = convert("\\begin{document}$\\frac{1}{2}*$\\dfrac{3}{4}$\\tfrac{5}{6}$\\end{document}");
		check(html != null && html.contains(">1</text>") && html.contains(">2</text>")
				&& html.contains(">*</text>") && html.contains(">3</text>")
				&& html.contains(">5</text>"), "fractions");
	}

	private static void shortTitles() throws Exception {
		String html = convert("""
				\\begin{document}
				\\chapter[short]{Long Title}
				\\chapter*{Star Chapter}
				\\section[brief]{Section Title}
				\\section*{Star Section}
				\\end{document}
				""");
		check(html != null && html.contains("<h1 id=\"chapter-1\">1 Long Title</h1>")
				&& html.contains("<h1>Star Chapter</h1>")
				&& html.contains("<h2 id=\"section-1.1\">1.1 Section Title</h2>")
				&& html.contains("<h2>Star Section</h2>")
				&& !html.contains("short") && !html.contains("brief"), "short titles");
	}

	private static int count(String html, String text) {
		int n = 0;
		int at = 0;
		while (html != null && (at = html.indexOf(text, at)) >= 0) { n++; at += text.length(); }
		return n;
	}

	private static boolean diagnostic(String code) {
		for (Object item : Convert.diagnostics)
			if (item instanceof HashMap row && code.equals(String.valueOf(row.get("code")))) return true;
		return false;
	}

	private static String lastHtml;

	private static boolean lastHtmlContains(String text) {
		return lastHtml != null && lastHtml.contains(text);
	}

	private static String convert(String tex) throws Exception {
		return convertWith(tex, null);
	}

	private static String convertWith(String tex, String rules) throws Exception {
		Path dir = work("case" + failed + "-" + System.nanoTime());
		Files.writeString(dir.resolve("main.tex"), tex);
		if (rules != null) Files.writeString(dir.resolve("lds-render.qjson"), rules);
		lastHtml = run(dir.resolve("main.tex"));
		return lastHtml;
	}

	private static String convertIn(Path dir, String tex) throws Exception {
		Files.writeString(dir.resolve("main.tex"), tex);
		return run(dir.resolve("main.tex"));
	}

	private static String run(Path tex) {
		PreProcess.run(tex.toString());
		if (PreProcess.logText.contains("*** conversion aborted ***")) return null;
		return Convert.html(tex.toString());
	}

	private static void load() {
		PreProcess.loadRegistry();
		PreProcess.run(file("load", "").toString());
	}

	private static Path file(String name, String tex) {
		try {
			Path dir = work(name);
			Path main = dir.resolve("main.tex");
			Files.writeString(main, tex);
			return main;
		} catch (Exception ex) {
			throw new RuntimeException(ex);
		}
	}

	private static Path work(String name) throws Exception {
		Path dir = root.resolve(name);
		Files.createDirectories(dir.resolve("workarea"));
		return dir;
	}

	private static String htmlOf(Path dir) {
		try {
			Path out = dir.resolve("workarea").resolve("output.html");
			return Files.exists(out) ? Files.readString(out) : "";
		} catch (Exception ex) {
			return "";
		}
	}

	private static void check(boolean ok, String name) {
		if (!ok) {
			failed++;
			System.out.println("FAIL " + name);
			System.out.println(PreProcess.logText);
			System.out.println(lastHtml);
			System.out.println(Convert.diagnostics);
		}
	}

	private static void delete(Path dir) throws Exception {
		if (dir == null || !Files.exists(dir)) return;
		try (var stream = Files.walk(dir)) {
			stream.sorted((a, b) -> b.getNameCount() - a.getNameCount()).forEach(path -> {
				try { Files.deleteIfExists(path); } catch (Exception ignored) { }
			});
		}
	}
}
