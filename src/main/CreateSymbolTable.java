package main;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.geom.PathIterator;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.io.IOException;

public class CreateSymbolTable {


    public static void run(Path texFile, Path fontFile, Path outputDir) throws Exception {
        Files.createDirectories(outputDir);
        Font font = Font.createFont(Font.TRUETYPE_FONT, fontFile.toFile()).deriveFont(40f);
        FontRenderContext frc = new FontRenderContext(null, true, true);
        Map<Integer, Integer> cmap = new TreeMap<>();
        Map<Integer, List<Integer>> reverse = new TreeMap<>();
        for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
            if (cp >= 0xD800 && cp <= 0xDFFF || !font.canDisplay(cp)) continue;
            var gv = font.createGlyphVector(frc, new String(Character.toChars(cp)));
            int gid = gv.getGlyphCode(0);
            if (gid == font.getMissingGlyphCode() || gid >= font.getNumGlyphs()) continue;
            cmap.put(cp, gid);
            reverse.computeIfAbsent(gid, k -> new ArrayList<>()).add(cp);
        }
        // Export every Unicode-to-glyph mapping, independently of the TeX list.
        Map<String,String> unicodeGlyphs = new LinkedHashMap<>();
        cmap.forEach((cp, gid) -> unicodeGlyphs.put(String.format(Locale.ROOT, "U+%04X", cp), Integer.toString(gid)));
        writeTable(outputDir.resolve("unicode-glyphs.qjson"), unicodeGlyphs);
        System.out.printf("Unicode-to-glyph mappings: %d%n", cmap.size());
        Map<String,String> resolved = new LinkedHashMap<>(), unresolved = new LinkedHashMap<>();
        String source = Files.readString(texFile).replaceAll("(?m)(?<!\\\\)%[^\\r\\n]*", "");
        Pattern pattern = Pattern.compile("\\\\UnicodeMathSymbol\\s*\\{\\s*\"([0-9A-Fa-f]+)\\s*}\\s*\\{\\s*(\\\\[^}\\s]+)\\s*}\\s*\\{\\s*\\\\(\\w+)\\s*}");
        Matcher m = pattern.matcher(source);
        int count = 0;
        int expected = 0;
        Matcher declarations = Pattern.compile("\\\\UnicodeMathSymbol\\s*\\{").matcher(source);
        while (declarations.find()) expected++;
        Map<Integer,String> atoms = new HashMap<>();
        while (m.find()) {
            count++;
            int cp = Integer.parseInt(m.group(1), 16);
            String name = m.group(2), atom = atom(m.group(3));
            Integer gid = cmap.get(cp);
            String entry = "{unicode:" + cp + (gid == null ? "" : ", glyphid:" + gid) + ", atom:" + atom + "}";
            (gid == null ? unresolved : resolved).put(name, entry);
            if (gid != null) atoms.putIfAbsent(cp, atom);
        }
        if (count != expected) throw new IOException("Parsed " + count + " of " + expected + " declarations; inspect source syntax");
        if (count == 0) throw new IOException("No UnicodeMathSymbol declarations recognised; check input format");
        int resolvedCommands = resolved.size();
        for (String name : "sin cos tan cot sec csc sinh cosh tanh coth log ln lg exp lim limsup liminf max min sup inf det gcd arg ker dim hom Pr deg mod".split(" ")) {
            String text = switch (name) { case "limsup" -> "lim sup"; case "liminf" -> "lim inf"; default -> name; };
            resolved.putIfAbsent("\\" + name, "{text:" + text + "}");
        }
        // Every mapped code point gets a direct entry, even if it also has a command.
        for (var e : cmap.entrySet()) {
            int cp = e.getKey();
            resolved.put(String.format(Locale.ROOT, "U+%04X", cp),
                "{unicode:" + cp + ", glyphid:" + e.getValue()
                + ", atom:" + atoms.getOrDefault(cp, directAtom(cp)) + "}");
        }
        System.out.printf("Resolved commands: %d; direct Unicode entries: %d; missing command mappings: %d%n",
            resolvedCommands, cmap.size(), unresolved.size());
        writeTable(outputDir.resolve("math-symbols.qjson"), resolved);
        writeTable(outputDir.resolve("unresolved-symbols.qjson"), unresolved);
        StringBuilder html = new StringBuilder("<!doctype html><meta charset='utf-8'><title>Glyph catalogue</title><style>body{font:14px sans-serif}section{display:grid;grid-template-columns:repeat(auto-fill,minmax(140px,1fr));gap:8px}article{border:1px solid #bbb;padding:8px;text-align:center;overflow-wrap:anywhere}svg{width:50%;height:40px}</style>");
        for (boolean mapped : new boolean[]{false,true}) {
            html.append(mapped ? "<h2>Mapped glyphs</h2>" : "<h2>Unmapped glyphs</h2>").append("<section>");
            for (int gid=0; gid<font.getNumGlyphs(); gid++) {
                if (reverse.containsKey(gid) != mapped) continue;
                var shape = font.createGlyphVector(frc,new int[]{gid}).getGlyphOutline(0);
                var b = shape.getBounds2D();
                html.append("<article><svg viewBox='").append(b.getX()-3).append(' ').append(b.getY()-3).append(' ').append(Math.max(6,b.getWidth()+6)).append(' ').append(Math.max(6,b.getHeight()+6)).append("'><path d='");
                double[] p = new double[6];
                for (PathIterator it=shape.getPathIterator(null); !it.isDone(); it.next()) {
                    int t=it.currentSegment(p);
                    html.append("MLQCZ".charAt(t));
                    int n=switch(t){case 0,1 -> 2; case 2 -> 4; case 3 -> 6; default -> 0;};
                    for(int i=0;i<n;i++) html.append(p[i]).append(' ');
                }
                html.append("'/></svg><div>GID ").append(gid).append("</div>");
                for(int cp:reverse.getOrDefault(gid,List.of())) html.append(String.format("U+%04X ",cp));
                html.append("</article>");
            }
            html.append("</section>");
        }
        Files.writeString(outputDir.resolve("glyph-catalogue.html"),html);
        System.out.printf("Declarations: %d; resolved entries: %d; unresolved: %d; glyphs: %d%n",count,resolved.size(),unresolved.size(),font.getNumGlyphs());
    }
    private static void writeTable(Path path, Map<String,String> entries) throws IOException {
        StringJoiner j=new StringJoiner(",\n  ","{\n  ","\n}\n");
        entries.forEach((k,v)->j.add(k+": "+v));
        Files.writeString(path,j.toString());
    }
    private static String atom(String cls) {
        return switch(cls) {
            case "mathord", "mathalpha", "mathaccent", "mathaccentwide", "mathbotaccent", "mathbotaccentwide", "mathover", "mathunder" -> "ORD";
            case "mathop" -> "OP";
            case "mathbin" -> "BIN";
            case "mathrel" -> "REL";
            case "mathopen" -> "OPEN";
            case "mathclose" -> "CLOSE";
            case "mathpunct" -> "PUNCT";
            case "mathinner" -> "INNER";
            default -> "UNCLASSIFIED";
        };
    }
    private static String directAtom(int cp) {
        return switch(cp) {
            case '+','-','*',0x2212,0x00d7,0x00f7 -> "BIN";
            case '=','<','>' -> "REL";
            case '(','[','{' -> "OPEN";
            case ')',']','}' -> "CLOSE";
            case ',', ';' -> "PUNCT";
            default -> Character.isLetterOrDigit(cp) ? "ORD" : "UNCLASSIFIED";
        };
    }
}
