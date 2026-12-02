package main;

import java.util.HashMap;
import java.util.ArrayList;

public class Glob {

    public static HashMap commandIndex = null;

    public static final HashMap<String, Renderer> renderers =
        new HashMap<>();

    public interface Renderer {
        public Object exec(String name, ArrayList<Object> args);
    }

    public static void initRenderers() {
    }
}