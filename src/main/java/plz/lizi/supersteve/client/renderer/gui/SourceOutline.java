package plz.lizi.supersteve.client.renderer.gui;

import java.util.List;

public final class SourceOutline {
    private static final int MAX_MEMBER = 320;

    private SourceOutline() {
    }

    public static String of(String className, String source) {
        if (source == null || source.isBlank())
            return "no source available for " + className;
        StringBuilder sb = new StringBuilder("outline: ").append(className).append('\n');
        int depth = 0;
        boolean headerWritten = false;
        List<String> lines = java.util.Arrays.asList(source.split("\n"));
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("//") || line.startsWith("/*") || line.startsWith("*") || line.startsWith("@"))
                continue;
            String clean = stripLiterals(line);
            int opens = count(clean, '{');
            int closes = count(clean, '}');
            if (!headerWritten && depth == 0 && isTypeHeader(clean)) {
                sb.append("  ").append(clip(trimBody(line), MAX_MEMBER)).append('\n');
                headerWritten = true;
            } else if (depth == 1 && !isTypeHeader(clean)) {
                if (isField(clean))
                    sb.append("  ").append(clip(line, MAX_MEMBER)).append('\n');
                else if (isMethod(clean))
                    sb.append("  ").append(clip(trimBody(signature(clean)), MAX_MEMBER)).append(";\n");
            }
            depth += opens - closes;
        }
        if (!headerWritten)
            sb.append("  (class declaration not found)\n");
        return sb.toString();
    }

    private static boolean isTypeHeader(String clean) {
        if (clean.endsWith(";") || clean.contains("("))
            return false;
        return clean.contains(" class ") || clean.startsWith("class ") || clean.contains(" interface ") || clean.startsWith("interface ") || clean.contains(" enum ") || clean.startsWith("enum ") || clean.contains(" record ") || clean.startsWith("record ");
    }

    private static boolean isField(String clean) {
        if (!clean.endsWith(";"))
            return false;
        int paren = clean.indexOf('(');
        if (paren < 0)
            return true;
        int eq = clean.indexOf('=');
        return eq >= 0 && eq < paren;
    }

    private static boolean isMethod(String clean) {
        if (!(clean.endsWith("{") || clean.endsWith(";")))
            return false;
        int paren = clean.indexOf('(');
        if (paren < 0)
            return false;
        int eq = clean.indexOf('=');
        return eq < 0 || eq > paren;
    }

    private static String trimBody(String line) {
        int brace = line.indexOf('{');
        String out = brace >= 0 ? line.substring(0, brace) : line;
        return out.trim();
    }

    private static String signature(String clean) {
        int start = clean.indexOf('(');
        if (start < 0)
            return clean;
        int level = 0;
        int i = start;
        for (; i < clean.length(); i++) {
            char c = clean.charAt(i);
            if (c == '(')
                level++;
            else if (c == ')') {
                level--;
                if (level == 0)
                    break;
            }
        }
        if (i >= clean.length())
            return clean;
        int brace = clean.indexOf('{', i);
        if (brace < 0)
            brace = clean.length();
        return clean.substring(0, brace).trim();
    }

    private static String stripLiterals(String line) {
        StringBuilder sb = new StringBuilder();
        boolean inString = false;
        boolean inChar = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inString) {
                if (c == '\\')
                    i++;
                else if (c == '"')
                    inString = false;
                continue;
            }
            if (inChar) {
                if (c == '\\')
                    i++;
                else if (c == '\'')
                    inChar = false;
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '\'') {
                inChar = true;
                continue;
            }
            if (c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '/')
                break;
            sb.append(c);
        }
        return sb.toString();
    }

    private static int count(String text, char target) {
        int n = 0;
        for (int i = 0; i < text.length(); i++)
            if (text.charAt(i) == target)
                n++;
        return n;
    }

    private static String clip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
