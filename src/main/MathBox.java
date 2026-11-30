package main;
import java.util.List;
/** Immutable geometry in SVG units; origin at left edge of baseline. */
public record MathBox(double width, double height, double depth,
                      List<Child> children, List<Ink> ink) {
    public record Child(MathBox box, double x, double y) { } // y is baseline offset, down positive
    public record Ink(String svg) { } // local coordinates, baseline at y=0
    public MathBox { children = List.copyOf(children); ink = List.copyOf(ink); }
    public static MathBox empty() { return new MathBox(0, 0, 0, List.of(), List.of()); }
}
