
package main;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Radical assembled from the five filled shapes exported from PowerPoint. */
public final class MathRadical {
    private MathRadical() { }

    public static MathBox layout(MathBox body, MathBox index,
            RenderStyle s, double lastCharWidth){
        double h = Math.max(body.height() + s.gap() + s.ruleThickness(),
                            s.fontSize() * .9);
        double d = Math.max(body.depth(), s.fontSize() * .12);
        double foot = d * .5;
        double pad = s.fontSize() * .10;

        // Fixed scale determines stroke thickness and horizontal geometry.
        // Tall expressions extend the radical vertically, not uniformly.
        double baseHeight = s.fontSize() * 0.75
                          + s.gap() + s.ruleThickness()
                          + s.fontSize() * .06;
        
        double scale = baseHeight / 930.01;
        double extension = h + foot - 930.01 * scale;

        double ix = index == null ? 0 : index.width() * .65;
        double ox = ix;
        double oy = -h;

        double bodyX = ox + 610 * scale;
        double right = Math.max(1149 * scale,
                                bodyX - ox + body.width() + pad);
        double width = ox + right;

        StringBuilder svg = new StringBuilder();

        // Lower hook: original geometry, shifted down when extended.
        polygon(svg, ox, oy, scale, extension, new double[]{
            91.30,376.915, 177.2372,334.99704,
            382.2764,755.3756, 296.33,797.30
        });

        // Rising stroke: upper end fixed, lower end extended.
        // Its horizontal thickness remains unchanged.
        polygon(svg, ox, oy, scale, 0, new double[]{
            558.99,0.013,
            608.94,14.337,
            383.33,801.13 + extension / scale,
            333.38,786.81 + extension / scale
        });

        // Overbar: fixed thickness, variable length.
        svg.append(String.format(Locale.ROOT,
            "<rect x=\"%.3f\" y=\"%.3f\" width=\"%.3f\" height=\"%.3f\" fill=\"currentColor\"/>",
            ox + 564 * scale,
            oy + 2 * scale,
            right - 564 * scale,
            40 * scale));

        // Lower V closure: fixed shape, shifted down.
        polygon(svg, ox, oy, scale, extension, new double[]{
            286.41,778.12, 390.96,770.72,
            342.42,930.01, 286.41,778.12
        });

        // Projecting serif: fixed shape, shifted down.
        polygon(svg, ox, oy, scale, extension, new double[]{
            0.03,416.658, 166.26,346.095,
            182.56,384.488, 16.33,455.05
        });

        List<MathBox.Child> kids = new ArrayList<>();
        kids.add(new MathBox.Child(body, bodyX, 0));

        if (index != null)
            kids.add(new MathBox.Child(index,
            		ox + 240 * scale+ lastCharWidth - index.width(), -h * .67));
        
        

        double actualHeight = index == null
                ? h : Math.max(h, h * .73 + index.height());

        return new MathBox(width, actualHeight, d,
                kids, List.of(new MathBox.Ink(svg.toString())));
    }

    private static void polygon(StringBuilder svg,
                                double ox, double oy,
                                double scale, double shift,
                                double[] xy) {
        svg.append("<path d=\"M");
        for (int i = 0; i < xy.length; i += 2) {
            if (i > 0) svg.append(" L");
            svg.append(String.format(Locale.ROOT, "%.3f %.3f",
                    ox + xy[i] * scale,
                    oy + xy[i + 1] * scale + shift));
        }
        svg.append(" Z\" fill=\"currentColor\"/>");
    }
}
