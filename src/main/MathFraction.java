
package main;
import java.util.List;
import java.util.Locale;

/** Layout only: a fraction has two child boxes and one rule. */
public final class MathFraction {
    private MathFraction() { }

    public static MathBox layout(MathBox top, MathBox bottom, RenderStyle s, boolean starred) {
        double line = s.ruleThickness();
        double gap = s.gap() * 0.55 + (starred ? s.fontSize() * .15 : 0);
        double width = Math.max(top.width(), bottom.width());

        double axis = s.fontSize() * 0.25;
        double ty = -gap - line / 2 - top.depth() - axis;
        double by = gap + line / 2 + bottom.height() - axis;
        double height = -ty + top.height(), depth = by + bottom.depth();

        String rule = String.format(Locale.ROOT,
                "<path d=\"M%.3f %.3fH%.3f\" stroke=\"currentColor\" stroke-width=\"%.3f\"/>",
                0.0, -axis, width, line);

        return new MathBox(width, height, depth,
                List.of(new MathBox.Child(top, (width - top.width())/2, ty),
                        new MathBox.Child(bottom, (width - bottom.width())/2, by)),
                List.of(new MathBox.Ink(rule)));
    }
}
