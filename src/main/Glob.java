package main;
import java.util.HashMap;
import java.util.ArrayList;

public class Glob {
    public static HashMap commandIndex = null;
    public static final HashMap<String, Renderer> renderers = new HashMap<>();

    public interface Renderer {
        public Object exec(String name, ArrayList<Object> args);
    }

    public static void initRenderers() {
        if (renderers.containsKey("MathFraction")) return;
        renderers.put("MathFraction", (name, args) -> {
            if (!"frac".equals(name) && !"dfrac".equals(name) && !"tfrac".equals(name) && !"binom".equals(name))
                return null;
            RenderStyle outer = Convert.mathStyle();
            RenderStyle layout = "dfrac".equals(name) ? RenderStyle.display()
                    : "tfrac".equals(name) ? RenderStyle.text() : outer;
            RenderStyle inner = layout.displayStyle() ? layout : layout.script();
            boolean starred = false;
            int at = 0;
            if (("frac".equals(name) || "dfrac".equals(name))
                    && args != null && !args.isEmpty() && args.get(0) instanceof Boolean star) {
                starred = star;
                at = 1;
            }
            Object top = args != null && at < args.size() ? args.get(at) : null;
            Object bottom = args != null && at + 1 < args.size() ? args.get(at + 1) : null;
            return MathFraction.layout(Convert.mathBoxOf(top, inner),
                    Convert.mathBoxOf(bottom, inner), layout, starred);
        });
        renderers.put("MathRadical", (name, args) -> {
            if (!"sqrt".equals(name)) return null;
            RenderStyle outer = Convert.mathStyle();
            Object index = args != null && !args.isEmpty() ? args.get(0) : null;
            Object body = args != null && args.size() > 1 ? args.get(1) : null;
            MathBox bodyBox = Convert.mathBoxOf(body, outer);
            MathBox indexBox = index == null ? null : Convert.mathBoxOf(index, outer.script());
            double last = 0;
            if (indexBox != null) {
                if (indexBox.children().isEmpty()) last = indexBox.width();
                else {
                    MathBox.Child child = indexBox.children().get(indexBox.children().size() - 1);
                    last = child.box().width();
                }
            }
            return MathRadical.layout(bodyBox, indexBox, outer, last);
        });
        renderers.put("MathScripts", (name, args) -> null);
        renderers.put("MathMisc", new MathMisc());
    }
}
