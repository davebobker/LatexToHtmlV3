package main;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/** Small math layouts. \left is a body between two fences sized to that body. */
public final class MathMisc implements Glob.Renderer {
	public Object exec(String name, ArrayList<Object> args) {
		if ("mathbf".equals(name) || "mathbb".equals(name) || "mathsf".equals(name) || "overline".equals(name)) {
			Object body = args != null && !args.isEmpty() ? args.get(0) : null;
			return Convert.mathBoxOf(body, Convert.mathStyle());
		}
		if ("quad".equals(name) || "qquad".equals(name)) {
			double em = Convert.mathStyle().fontSize();
			double width = "qquad".equals(name) ? em * 2 : em;
			return new MathBox(width, 0, 0, List.of(), List.of());
		}
		if (!"left".equals(name)) return null;
		String open = textAt(args, 0);
		Object bodySlice = args != null && args.size() > 1 ? args.get(1) : null;
		String close = textAt(args, 2);
		RenderStyle style = Convert.mathStyle();
		MathBox body = Convert.mathBoxOf(bodySlice, style);
		boolean openOn = present(open);
		boolean closeOn = present(close);
		double above = body.height();
		double below = body.depth();
		if (openOn || closeOn) {
			above = Math.max(above, style.fontSize() * 0.7) + style.gap() * 0.25;
			below = Math.max(below, style.fontSize() * 0.2) + style.gap() * 0.25;
		}
		MathBox left = openOn ? fence(open, above, below, style) : null;
		MathBox right = closeOn ? fence(close, above, below, style) : null;
		double gap = style.gap() * 0.35;
		double x = 0;
		double height = body.height();
		double depth = body.depth();
		ArrayList<MathBox.Child> children = new ArrayList<>();
		if (left != null) {
			children.add(new MathBox.Child(left, 0, 0));
			x = left.width() + gap;
			height = Math.max(height, left.height());
			depth = Math.max(depth, left.depth());
		}
		children.add(new MathBox.Child(body, x, 0));
		x += body.width();
		if (right != null) {
			x += gap;
			children.add(new MathBox.Child(right, x, 0));
			x += right.width();
			height = Math.max(height, right.height());
			depth = Math.max(depth, right.depth());
		}
		return new MathBox(x, height, depth, children, List.of());
	}

	private static boolean present(String token) {
		return token != null && !token.isEmpty() && !token.equals(".");
	}

	private static String textAt(ArrayList<Object> args, int index) {
		if (args == null || index < 0 || index >= args.size() || args.get(index) == null) return "";
		Object value = args.get(index);
		if (value instanceof HashMap map && map.get("text") != null) return String.valueOf(map.get("text"));
		return String.valueOf(value);
	}

	private static MathBox fence(String token, double above, double below, RenderStyle style) {
		String kind = kind(token);
		if (kind.equals("unknown")) return glyph(token, style);
		double em = style.fontSize();
		double rule = style.ruleThickness();
		double total = above + below;
		double width = switch (kind) {
			case "bar" -> Math.max(rule * 3, em * 0.22);
			case "double" -> Math.max(rule * 6, em * 0.42);
			case "bracket", "floor", "ceil" -> Math.max(em * 0.35, total * 0.08);
			case "brace" -> Math.max(em * 0.55, total * 0.12);
			default -> Math.max(em * 0.42, total * 0.11);
		};
		boolean right = facesRight(token);
		double a = rule;
		double xTip = right ? a : width - a;
		double xWall = right ? width - a : a;
		double mid = (below - above) / 2;
		String ink;
		if (kind.equals("bar") || kind.equals("double")) {
			double t = rule * 1.35;
			double y = -above;
			double h = above + below;
			if (kind.equals("bar")) {
				ink = rect((width - t) / 2, y, t, h);
			} else {
				double x1 = width * 0.16;
				double x2 = width - width * 0.16 - t;
				ink = rect(x1, y, t, h) + rect(x2, y, t, h);
			}
		} else if (kind.equals("slash")) {
			boolean back = token.equals("\\backslash");
			double x0 = back ? width - a : a;
			double x1 = back ? a : width - a;
			ink = stroke(String.format(Locale.ROOT, "M%.3f %.3f L%.3f %.3f", x0, below, x1, -above), rule);
		} else if (kind.equals("angle")) {
			ink = stroke(String.format(Locale.ROOT, "M%.3f %.3f L%.3f %.3f L%.3f %.3f",
					xTip, -above, xWall, mid, xTip, below), rule);
		} else if (kind.equals("brace")) {
			double xMid = (xTip + xWall) / 2;
			double y1 = (-above + mid) / 2;
			double y2 = (below + mid) / 2;
			ink = stroke(String.format(Locale.ROOT,
					"M%.3f %.3f C%.3f %.3f %.3f %.3f %.3f %.3f L%.3f %.3f L%.3f %.3f C%.3f %.3f %.3f %.3f %.3f %.3f",
					xTip, -above, xMid, -above, xMid, y1, xMid, mid,
					xWall, mid, xMid, mid,
					xMid, y2, xMid, below, xTip, below), rule);
		} else if (kind.equals("floor")) {
			ink = stroke(String.format(Locale.ROOT, "M%.3f %.3f V%.3f H%.3f", xWall, -above, below, xTip), rule);
		} else if (kind.equals("ceil")) {
			ink = stroke(String.format(Locale.ROOT, "M%.3f %.3f H%.3f V%.3f", xTip, -above, xWall, below), rule);
		} else if (kind.equals("bracket")) {
			ink = stroke(String.format(Locale.ROOT, "M%.3f %.3f H%.3f V%.3f H%.3f",
					xTip, -above, xWall, below, xTip), rule);
		} else {
			ink = stroke(String.format(Locale.ROOT, "M%.3f %.3f C%.3f %.3f %.3f %.3f %.3f %.3f",
					xTip, -above, xWall, -above * 0.55, xWall, below * 0.55, xTip, below), rule);
		}
		return new MathBox(width, above, below, List.of(), List.of(new MathBox.Ink(ink)));
	}

	private static String kind(String token) {
		return switch (token) {
			case "(", ")" -> "paren";
			case "[", "]", "\\lbrack", "\\rbrack" -> "bracket";
			case "\\{", "\\}", "{", "}", "\\lbrace", "\\rbrace" -> "brace";
			case "|", "\\vert", "\\lvert", "\\rvert" -> "bar";
			case "\\|", "\\Vert", "\\lVert", "\\rVert" -> "double";
			case "\\langle", "\\rangle", "<", ">" -> "angle";
			case "/", "\\backslash" -> "slash";
			case "\\lfloor", "\\rfloor" -> "floor";
			case "\\lceil", "\\rceil" -> "ceil";
			default -> "unknown";
		};
	}

	private static boolean facesRight(String token) {
		return token.equals(")") || token.equals("]") || token.equals("\\}") || token.equals("}")
				|| token.equals("\\rbrace") || token.equals("\\rbrack")
				|| token.equals("\\rangle") || token.equals(">")
				|| token.equals("\\rfloor") || token.equals("\\rceil")
				|| token.equals("\\rvert") || token.equals("\\rVert");
	}

	private static MathBox glyph(String token, RenderStyle style) {
		double em = style.fontSize();
		double width = token.length() * em * 0.5;
		String ink = "<text x=\"0\" y=\"0\" font-size=\"" + num(em)
				+ "\" fill=\"currentColor\">" + escape(token) + "</text>";
		return new MathBox(width, em * 0.7, em * 0.2, List.of(), List.of(new MathBox.Ink(ink)));
	}

	private static String stroke(String d, double rule) {
		return "<path d=\"" + d + "\" fill=\"none\" stroke=\"currentColor\" stroke-width=\""
				+ num(rule) + "\"/>";
	}

	private static String rect(double x, double y, double w, double h) {
		return "<rect x=\"" + num(x) + "\" y=\"" + num(y) + "\" width=\"" + num(w)
				+ "\" height=\"" + num(h) + "\" fill=\"currentColor\"/>";
	}

	private static String num(double value) {
		return String.format(Locale.ROOT, "%.3f", value);
	}

	private static String escape(String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}
}
