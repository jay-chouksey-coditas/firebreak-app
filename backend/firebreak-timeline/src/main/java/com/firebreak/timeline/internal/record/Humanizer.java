package com.firebreak.timeline.internal.record;

import java.util.regex.Pattern;

/** Turns a class name such as {@code IncidentResourceStatusChanged} into a sentence: "Incident resource status changed". */
public final class Humanizer {

    // split before an upper-case letter that follows a lower-case letter or digit, and before the last capital of an acronym
    private static final Pattern WORD_BOUNDARY = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])");

    private Humanizer() {}

    public static String sentence(String className) {
        if (className == null || className.isBlank()) {
            return "Unknown event";
        }
        String simple = className.substring(className.lastIndexOf('.') + 1);
        simple = simple.substring(simple.lastIndexOf('$') + 1);
        String[] words = WORD_BOUNDARY.split(simple);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (w.isEmpty()) {
                continue;
            }
            boolean acronym = w.length() > 1 && w.equals(w.toUpperCase());
            String word = acronym ? w : i == 0 ? capitalise(w) : w.toLowerCase();
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(word);
        }
        return out.length() == 0 ? "Unknown event" : out.toString();
    }

    private static String capitalise(String w) {
        return Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase();
    }
}
