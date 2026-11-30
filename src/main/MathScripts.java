package main;

import java.util.ArrayList;
import java.util.List;

/** Attaches TeX-style superscripts and subscripts to a mathematical atom. */
public final class MathScripts {
    private MathScripts() { }

    public static MathBox layout(MathBox base, MathBox sup,
                                 MathBox sub, RenderStyle style) {
        double em = style.fontSize();
        double scriptX = base.width() + em * .06;
        double up = Math.max(em * .40, base.height() * .75);
        double down = Math.max(em * .20, base.depth() + em * .12);

        if (sup != null && sub != null) {
            double gap = (down - sub.height()) - (-up + sup.depth());
            double minimum = em * .18;
            if (gap < minimum) {
                double correction = (minimum - gap) / 2;
                up += correction;
                down += correction;
            }
        }

        List<MathBox.Child> children = new ArrayList<>();
        children.add(new MathBox.Child(base, 0, 0));
        double width = base.width();
        double height = base.height();
        double depth = base.depth();
        if (sup != null) {
            children.add(new MathBox.Child(sup, scriptX, -up));
            width = Math.max(width, scriptX + sup.width());
            height = Math.max(height, up + sup.height());
            depth = Math.max(depth, sup.depth() - up);
        }
        if (sub != null) {
            children.add(new MathBox.Child(sub, scriptX, down));
            width = Math.max(width, scriptX + sub.width());
            height = Math.max(height, sub.height() - down);
            depth = Math.max(depth, down + sub.depth());
        }
        return new MathBox(width, height, depth, children, List.of());
    }
}
