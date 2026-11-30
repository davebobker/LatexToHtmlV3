package main;
/**
 * Immutable typographical parameters, in SVG user units.
 * Display and text style share a font size. A fraction in display style
 * keeps that size for its numerator and denominator; a fraction in text
 * style, or any smaller style, uses {@link #script()}.
 */
public record RenderStyle(double fontSize, double ruleThickness, double gap,
                          boolean displayStyle) {
    public static RenderStyle display() { return new RenderStyle(20, 1.1, 4, true); }
    public static RenderStyle text() { return new RenderStyle(20, 1.1, 4, false); }
    /** Text style. Inline mathematics and existing callers use this. */
    public static RenderStyle normal() { return text(); }
    public RenderStyle script() {
        return new RenderStyle(fontSize * .72, ruleThickness * .8, gap * .8, false);
    }
}
