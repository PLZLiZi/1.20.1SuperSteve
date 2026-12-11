package plz.lizi.supersteve.api;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import plz.lizi.supersteve.client.renderer.gui.SourceOutline;
import plz.lizi.supersteve.network.SSNetworks;
import plz.lizi.supersteve.power.Agt;
import plz.lizi.supersteve.power.HotCplr;
import plz.lizi.supersteve.power.MethodPatcher;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;

public final class LLMBridge {
    private static final Map<String, String> SOURCE_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Class<?>> CLASS_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> SERVER_CLASS_NAMES = ConcurrentHashMap.newKeySet();
    private static final Set<String> JAR_SOURCED = ConcurrentHashMap.newKeySet();
    private static final Set<String> PENDING_FAILED = ConcurrentHashMap.newKeySet();
    private static final Map<String, Integer> REQUEST_COUNT = new ConcurrentHashMap<>();
    private static final Map<String, Object[]> PATCH_HISTORY = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger PROBE_SEQ = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicReference<ProbeRun> PROBE_RUN = new java.util.concurrent.atomic.AtomicReference<>();
    private static final long PROBE_TIMEOUT_MS = 5000L;
    private static final String HINT_RUNTIME = "HINT: classes that only exist at runtime (mod-injected, obfuscated) cannot be imported in compile_run. Reach them with LLMBridge string names instead of importing or naming their types: "
            + "LLMBridge.findMethodAny(\"pkg.Foo\", \"name\") / findFieldAny(\"pkg.Foo\", \"name\") need NO signature - they resolve a unique match and print real signatures when ambiguous; "
            + "use findMethod(cls, name, paramTypes...) only when you already know the parameter types.";
    private static final int MAX_CHARS = 48000;
    private static String pendingRead;
    private static volatile boolean serverMode;
    private static List<String> cachedNames;
    private static long cachedNamesAt;

    private LLMBridge() {}

    private static final class ProbeRun {
        @SuppressWarnings("unused")
        final int id;
        final java.util.concurrent.CompletableFuture<String> future = new java.util.concurrent.CompletableFuture<>();
        final StringBuilder out = new StringBuilder();

        ProbeRun(int id) {
            this.id = id;
        }
    }

    /**
     * Called on the NETWORK thread for every probe line, before the UI work is queued, so a probe
     * waiting on the client thread is released even while that thread is blocked.
     */
    public static void onProbeOutput(String line) {
        ProbeRun run = PROBE_RUN.get();
        if (run == null || line == null)
            return;
        if (line.contains("Server execute finish")) {
            run.future.complete(run.out.toString());
            return;
        }
        if ("\u0001RUN".equals(line))
            return;
        run.out.append(line).append('\n');
    }

    public static void setServerMode(boolean value) {
        serverMode = value;
    }

    public static boolean isServerMode() {
        return serverMode;
    }

    public static String decompile(Class<?> type) {
        return CfrBridge.decompile(type);
    }

    public static String decompile(byte[] classBytes) {
        return CfrBridge.decompile(classBytes);
    }

    public static String decompileSliced(Class<?> type, String needles, int before, int after, int maxChars) {
        return sliceSource(decompile(type), needles, before, after, maxChars);
    }

    public static String decompileSliced(byte[] classBytes, String needles, int before, int after, int maxChars) {
        return sliceSource(decompile(classBytes), needles, before, after, maxChars);
    }

    public static String sliceSource(String src, String needlesRaw, int before, int after, int maxChars) {
        if (src == null || src.isBlank())
            return "no source available";
        String[] needles = needlesRaw == null ? new String[0] : java.util.Arrays.stream(needlesRaw.split("\\|")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
        if (needles.length == 0)
            return "needles required: pass 1+ target substrings separated by | (e.g. \"hurt|ssHealth\"); source has " + src.length() + " chars";
        String[] lines = src.replace("\r", "").split("\n", -1);
        before = Math.max(0, Math.min(before, 200));
        after = Math.max(0, Math.min(after, 400));
        int cap = Math.max(500, Math.min(maxChars, MAX_CHARS));
        java.util.TreeSet<Integer> hits = new java.util.TreeSet<>();
        for (int i = 0; i < lines.length; i++)
            for (String n : needles)
                if (lines[i].contains(n)) {
                    hits.add(i);
                    break;
                }
        StringBuilder sb = new StringBuilder();
        sb.append("lines=").append(lines.length).append(" needles=").append(String.join("|", needles)).append(" hits=").append(hits.size()).append('\n');
        if (hits.isEmpty())
            return sb.append("no line contains those needles; try a shorter substring").toString();
        int printed = 0;
        int lastEnd = -1;
        for (int hit : hits) {
            int start = Math.max(0, hit - before);
            int end = Math.min(lines.length - 1, hit + after);
            if (start <= lastEnd)
                start = lastEnd + 1;
            if (start > end)
                continue;
            if (sb.length() > cap) {
                sb.append("...truncated; raise maxChars or narrow the needles\n");
                break;
            }
            sb.append("--- lines ").append(start + 1).append('-').append(end + 1).append(" ---\n");
            for (int i = start; i <= end; i++) {
                sb.append(String.format("%5d | ", i + 1)).append(lines[i]).append('\n');
                if (sb.length() > cap) {
                    sb.append("(cut at maxChars)\n");
                    break;
                }
            }
            lastEnd = end;
            if (++printed >= 12) {
                sb.append("...").append(hits.size() - printed).append(" more hit(s) not shown\n");
                break;
            }
        }
        return sb.toString();
    }

    public static String searchSource(String src, String needlesRaw, boolean regex, boolean ignoreCase, int before, int after) {
        if (src == null || src.isBlank())
            return "no source available";
        String[] needles = needlesRaw == null ? new String[0] : java.util.Arrays.stream(needlesRaw.split("\\|")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
        if (needles.length == 0)
            return "needles required: pass 1+ substrings separated by | (e.g. \"hurt|ssHealth\"); source has " + src.length() + " chars";
        java.util.regex.Pattern[] patterns = new java.util.regex.Pattern[needles.length];
        for (int i = 0; i < needles.length; i++) {
            int flags = ignoreCase ? java.util.regex.Pattern.CASE_INSENSITIVE : 0;
            patterns[i] = regex ? java.util.regex.Pattern.compile(needles[i], flags) : java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(needles[i]), flags);
        }
        String[] lines = src.replace("\r", "").split("\n", -1);
        before = Math.max(0, before);
        after = Math.max(0, after);
        java.util.TreeSet<Integer> hits = new java.util.TreeSet<>();
        for (int i = 0; i < lines.length; i++)
            for (java.util.regex.Pattern p : patterns)
                if (p.matcher(lines[i]).find()) {
                    hits.add(i);
                    break;
                }
        StringBuilder sb = new StringBuilder();
        sb.append("lines=").append(lines.length).append(" needles=").append(String.join("|", needles)).append(" regex=").append(regex).append(" hits=").append(hits.size()).append('\n');
        if (hits.isEmpty())
            return sb.append("no line matches those needles; try a shorter substring").toString();
        if (anyArtifact(lines))
            sb.append("note: lines ending in a [...] mark are mixin-rewriter/decompiler artifacts; read them as hints, verify behaviour at runtime.\n");
        int lastEnd = -1;
        for (int hit : hits) {
            int start = Math.max(0, hit - before);
            int end = Math.min(lines.length - 1, hit + after);
            if (start <= lastEnd)
                start = lastEnd + 1;
            if (start > end)
                continue;
            if (before > 0 || after > 0)
                sb.append("--- lines ").append(start + 1).append('-').append(end + 1).append(" ---\n");
            for (int i = start; i <= end; i++)
                sb.append(String.format("%5d | ", i + 1)).append(markArtifact(lines[i])).append('\n');
            lastEnd = end;
        }
        return sb.toString();
    }

    public static String search(Class<?> type, String needles, boolean regex, boolean ignoreCase, int before, int after) {
        return searchSource(decompile(type), needles, regex, ignoreCase, before, after);
    }

    public static String searchClass(String classNamesRaw, String needles, boolean regex, boolean ignoreCase, int before, int after) {
        if (classNamesRaw == null || classNamesRaw.isBlank())
            return "empty class name";
        String[] classNames = java.util.Arrays.stream(classNamesRaw.split("[,;\\n]")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        for (String className : classNames) {
            String src = sourceOf(className);
            if (src == null || src.isBlank()) {
                sb.append("=== ").append(className).append(" ===\n").append(explainMissing(className)).append('\n');
                continue;
            }
            any = true;
            if (classNames.length > 1)
                sb.append("=== ").append(className).append(" (source: ").append(sourceOrigin(className)).append(") ===\n");
            sb.append(searchSource(src, needles, regex, ignoreCase, before, after));
            if (!sb.toString().endsWith("\n"))
                sb.append('\n');
        }
        if (!any)
            sb.append("no class could be read; fix the class names above instead of retrying");
        return sb.toString();
    }

    public static List<String> classNames() {
        long now = System.currentTimeMillis();
        if (cachedNames == null || now - cachedNamesAt > 60000) {
            Set<Class<?>> classes = new HashSet<>();
            for (ClassLoader cl = Minecraft.class.getClassLoader(); cl != null; cl = cl.getParent())
                classes.addAll(PLZBase.loadedClasses(cl));
            for (ClassLoader cl = ILaunchPluginService.class.getClassLoader(); cl != null; cl = cl.getParent())
                classes.addAll(PLZBase.loadedClasses(cl));
            List<String> out = new ArrayList<>();
            for (Class<?> clazz : classes) {
                if (clazz == null || clazz.getName().isEmpty())
                    continue;
                out.add(clazz.getName());
            }
            out.addAll(SERVER_CLASS_NAMES);
            java.util.TreeSet<String> merged = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            merged.addAll(out);
            cachedNames = new ArrayList<>(merged);
            cachedNamesAt = now;
        }
        return cachedNames;
    }

    public static String sourceOf(String className) {
        if (className == null || className.isBlank())
            return null;
        String cached = SOURCE_CACHE.get(className);
        if (cached != null)
            return cached.isEmpty() ? null : cached;
        Class<?> clazz = CLASS_CACHE.get(className);
        if (clazz == null) {
            try {
                clazz = Class.forName(className, false, Minecraft.getInstance().getClass().getClassLoader());
            } catch (Throwable ignored) {
            }
        }
        if (clazz != null) {
            try {
                byte[] bytes = Agt.getClassBytes(clazz);
                if (bytes == null)
                    bytes = PLZBase.getClassBytes(clazz, false);
                if (bytes == null)
                    return null;
                String src = CfrBridge.decompile(SSUtil.MC_OBF_UTIL.deobfB(bytes));
                if (src != null) {
                    SOURCE_CACHE.put(className, src);
                    return src;
                }
            } catch (Throwable ignored) {
            }
        }
        byte[] resource = classResourceBytes(className);
        if (resource != null && resource.length > 0) {
            try {
                String src = CfrBridge.decompile(SSUtil.MC_OBF_UTIL.deobfB(resource));
                if (src != null && !src.isBlank()) {
                    SOURCE_CACHE.put(className, src);
                    JAR_SOURCED.add(className);
                    return src;
                }
            } catch (Throwable ignored) {
            }
        }
        if (serverMode) {
            int tries = REQUEST_COUNT.merge(className, 1, Integer::sum);
            if (tries <= 1) {
                SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MGetBytes(className));
                pendingRead = className;
            } else {
                PENDING_FAILED.add(className);
            }
        }
        SOURCE_CACHE.put(className, "");
        return null;
    }

    private static String explainMissing(String className) {
        if (className == null || className.isBlank())
            return "empty class name";
        String shortName = className.substring(className.lastIndexOf('.') + 1);
        boolean mixinLike = className.contains(".mixin.") || shortName.endsWith("Mixin") || shortName.startsWith("Mixin");
        StringBuilder sb = new StringBuilder("cannot read ").append(className).append(": ");
        sb.append("no runtime class is loaded and no .class resource exists in any jar on the classpath.");
        if (mixinLike)
            sb.append(" This is a MIXIN class - mixin classes are never loaded as runtime classes, so a byte request can never answer for it. STOP retrying it.");
        if (PENDING_FAILED.contains(className) || !serverMode || mixinLike) {
            sb.append(" It is bytecode-only here, so it is a TERMINAL failure - do not call again.");
            sb.append(" Instead: (a) read the mod's mixins.json / *.mixin.json and target the class it injects INTO, then class_outline/source_slice that class (injected members are visible there);")
                    .append(" (b) work against a runtime class that does exist and reach the member with LLMBridge.findMethod / findField;")
                    .append(" (c) if you only need behaviour, probe at runtime instead of reading the mixin source.");
        } else {
            sb.append(" A byte request was sent to the server: call this once more shortly. If it still cannot be read, treat it as terminal and use the alternatives above.");
        }
        return sb.toString();
    }

    public static Class<?> findClass(String className) {
        Class<?> clazz = CLASS_CACHE.get(className);
        if (clazz != null)
            return clazz;
        try {
            clazz = Class.forName(className, false, Minecraft.getInstance().getClass().getClassLoader());
        } catch (Throwable ignored) {
        }
        return clazz;
    }

    public static String obfMember(String className, String symbolName) {
        if (className == null || className.isBlank())
            return symbolName;
        MCObfUtil util = SSUtil.MC_OBF_UTIL;
        if (util == null)
            return symbolName;
        String internal = className.replace('.', '/');
        String mapped = symbolName == null ? util.obfV(internal, null) : util.obfV(internal, symbolName);
        if (symbolName != null && (mapped == null || mapped.isBlank() || mapped.equals(symbolName))) {
            String deobfOwner = util.deobfV(internal, null);
            if (deobfOwner != null && !deobfOwner.equals(internal)) {
                String alt = util.obfV(deobfOwner, symbolName);
                if (alt != null && !alt.isBlank())
                    mapped = alt;
            }
        }
        return mapped == null || mapped.isBlank() ? symbolName : mapped;
    }

    public static String deobfMember(String className, String symbolName) {
        if (className == null || className.isBlank())
            return symbolName;
        MCObfUtil util = SSUtil.MC_OBF_UTIL;
        if (util == null)
            return symbolName;
        String internal = className.replace('.', '/');
        String mapped = symbolName == null ? util.deobfV(internal, null) : util.deobfV(internal, symbolName);
        if (symbolName != null && (mapped == null || mapped.isBlank() || mapped.equals(symbolName))) {
            String obfOwner = util.obfV(internal, null);
            if (obfOwner != null && !obfOwner.equals(internal)) {
                String alt = util.deobfV(obfOwner, symbolName);
                if (alt != null && !alt.isBlank())
                    mapped = alt;
            }
        }
        return mapped == null || mapped.isBlank() ? symbolName : mapped;
    }

    public static java.lang.invoke.MethodHandle findMethodObf(String className, String deobfName, String... paramTypeNames) {
        if (deobfName == null || deobfName.isBlank())
            throw new IllegalArgumentException("empty method name");
        String obfName = obfMember(className, deobfName);
        try {
            return findMethod(className, obfName, paramTypeNames);
        } catch (Throwable e) {
            throw new NoSuchMethodError("could not resolve readable method '" + deobfName + "' (mapped to '" + obfName + "') in " + className + ": " + e.getMessage());
        }
    }

    public static java.lang.invoke.VarHandle findFieldObf(String className, String deobfName) {
        if (deobfName == null || deobfName.isBlank())
            throw new IllegalArgumentException("empty field name");
        String obfName = obfMember(className, deobfName);
        try {
            return findField(className, obfName);
        } catch (Throwable e) {
            throw new NoSuchFieldError("could not resolve readable field '" + deobfName + "' (mapped to '" + obfName + "') in " + className + ": " + e.getMessage());
        }
    }

    public static java.lang.invoke.MethodHandle findMethod(String className, String name, String... paramTypeNames) {
        Class<?> clazz = findClass(className);
        if (clazz == null)
            throw new IllegalArgumentException("class not loaded: " + className);
        if (name == null || name.isBlank())
            throw new IllegalArgumentException("empty method name");
        Class<?>[] wanted = new Class<?>[paramTypeNames == null ? 0 : paramTypeNames.length];
        for (int i = 0; i < wanted.length; i++)
            wanted[i] = resolveType(paramTypeNames[i]);
        java.lang.reflect.Method exact = null;
        java.util.List<java.lang.reflect.Method> byName = new java.util.ArrayList<>();
        java.util.LinkedHashSet<String> candidates = new java.util.LinkedHashSet<>();
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Method m : safeMethods(c)) {
                if (!m.getName().equals(name))
                    continue;
                byName.add(m);
                candidates.add(describeMethod(c, m) + " (declared in " + c.getName() + ")");
                if (java.util.Arrays.equals(m.getParameterTypes(), wanted))
                    exact = m;
            }
            if (exact != null)
                break;
        }
        if (exact == null && byName.size() == 1)
            exact = byName.get(0);
        if (exact == null) {
            if (byName.isEmpty()) {
                java.util.LinkedHashSet<String> near = new java.util.LinkedHashSet<>();
                String lower = name.toLowerCase(java.util.Locale.ROOT);
                for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass())
                    for (java.lang.reflect.Method m : safeMethods(c))
                        if (m.getName().toLowerCase(java.util.Locale.ROOT).contains(lower) || lower.contains(m.getName().toLowerCase(java.util.Locale.ROOT)))
                            near.add(describeMethod(c, m) + " (declared in " + c.getName() + ")");
                throw new NoSuchMethodError("no method named '" + name + "' in " + className
                        + (near.isEmpty() ? "; pass exact runtime names from class_outline" : "; did you mean: " + String.join(" | ", near)));
            }
            throw new NoSuchMethodError("ambiguous '" + name + "' in " + className + " - pass parameter type names: " + String.join(" | ", candidates));
        }
        try {
            return PLZBase.LOOKUP.unreflect(exact);
        } catch (Throwable e) {
            throw new IllegalStateException("cannot unreflect " + describeMethod(clazz, exact) + ": " + e);
        }
    }

    public static java.lang.invoke.VarHandle findField(String className, String name) {
        Class<?> clazz = findClass(className);
        if (clazz == null)
            throw new IllegalArgumentException("class not loaded: " + className);
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : safeFields(c)) {
                if (!f.getName().equals(name))
                    continue;
                try {
                    return PLZBase.LOOKUP.unreflectVarHandle(f);
                } catch (Throwable e) {
                    throw new IllegalStateException("cannot unreflect field " + f.getName() + ": " + e);
                }
            }
        }
        java.util.LinkedHashSet<String> near = new java.util.LinkedHashSet<>();
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass())
            for (java.lang.reflect.Field f : safeFields(c))
                if (f.getName().toLowerCase(java.util.Locale.ROOT).contains(lower) || lower.contains(f.getName().toLowerCase(java.util.Locale.ROOT)))
                    near.add(describeField(c, f) + " (declared in " + c.getName() + ")");
        throw new NoSuchFieldError("no field named '" + name + "' in " + className
                + (near.isEmpty() ? "; pass exact runtime names from class_outline" : "; did you mean: " + String.join(" | ", near)));
    }

    /**
     * Lenient, name-only member lookup: never throws for a bad guess. Resolves a method whose name
     * matches exactly, then by substring/regex, returning the handle only when exactly one candidate
     * remains; otherwise prints the real signatures of every candidate and returns null.
     */
    public static java.lang.invoke.MethodHandle findMethodAny(String className, String name) {
        Class<?> clazz = findClass(className);
        if (clazz == null) {
            System.out.println("[findMethodAny] class not loaded: " + className);
            return null;
        }
        if (name == null || name.isBlank()) {
            System.out.println("[findMethodAny] empty method name");
            return null;
        }
        java.util.List<java.lang.reflect.Method> exact = new java.util.ArrayList<>();
        java.util.List<java.lang.reflect.Method> loose = new java.util.ArrayList<>();
        java.util.regex.Pattern rx = tryPattern(name);
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Method m : safeMethods(c)) {
                String mn = m.getName();
                if (mn.equals(name))
                    exact.add(m);
                else if (rx != null ? rx.matcher(mn).find() : mn.toLowerCase(java.util.Locale.ROOT).contains(lower))
                    loose.add(m);
            }
        }
        java.util.List<java.lang.reflect.Method> use = exact.isEmpty() ? loose : exact;
        if (use.size() == 1) {
            try {
                return PLZBase.LOOKUP.unreflect(use.get(0));
            } catch (Throwable e) {
                System.out.println("[findMethodAny] cannot unreflect " + describeMethod(clazz, use.get(0)) + ": " + e);
                return null;
            }
        }
        if (use.isEmpty()) {
            System.out.println("[findMethodAny] no method matches '" + name + "' in " + className + " -- available methods:");
            printMethodCandidates(clazz, null, 60);
        } else {
            System.out.println("[findMethodAny] " + use.size() + " candidates for '" + name + "' in " + className
                    + " -- pick one by its exact name or pass the full parameter list to findMethod:");
            for (java.lang.reflect.Method m : use)
                System.out.println("  " + describeMethod(m.getDeclaringClass(), m));
        }
        return null;
    }

    public static java.lang.invoke.VarHandle findFieldAny(String className, String name) {
        Class<?> clazz = findClass(className);
        if (clazz == null) {
            System.out.println("[findFieldAny] class not loaded: " + className);
            return null;
        }
        if (name == null || name.isBlank()) {
            System.out.println("[findFieldAny] empty field name");
            return null;
        }
        java.util.List<java.lang.reflect.Field> exact = new java.util.ArrayList<>();
        java.util.List<java.lang.reflect.Field> loose = new java.util.ArrayList<>();
        java.util.regex.Pattern rx = tryPattern(name);
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : safeFields(c)) {
                String fn = f.getName();
                if (fn.equals(name))
                    exact.add(f);
                else if (rx != null ? rx.matcher(fn).find() : fn.toLowerCase(java.util.Locale.ROOT).contains(lower))
                    loose.add(f);
            }
        }
        java.util.List<java.lang.reflect.Field> use = exact.isEmpty() ? loose : exact;
        if (use.size() == 1) {
            try {
                return PLZBase.LOOKUP.unreflectVarHandle(use.get(0));
            } catch (Throwable e) {
                System.out.println("[findFieldAny] cannot unreflect " + use.get(0).getName() + ": " + e);
                return null;
            }
        }
        if (use.isEmpty()) {
            System.out.println("[findFieldAny] no field matches '" + name + "' in " + className + " -- available fields:");
            for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass())
                for (java.lang.reflect.Field f : safeFields(c))
                    System.out.println("  " + describeField(c, f) + " (declared in " + c.getName() + ")");
        } else {
            System.out.println("[findFieldAny] " + use.size() + " candidates for '" + name + "' in " + className + ":");
            for (java.lang.reflect.Field f : use)
                System.out.println("  " + describeField(f.getDeclaringClass(), f));
        }
        return null;
    }

    private static void printMethodCandidates(Class<?> clazz, String filter, int limit) {
        int n = 0;
        String lower = filter == null ? null : filter.toLowerCase(java.util.Locale.ROOT);
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Method m : safeMethods(c)) {
                if (lower != null && !m.getName().toLowerCase(java.util.Locale.ROOT).contains(lower))
                    continue;
                System.out.println("  " + describeMethod(c, m));
                if (++n >= limit) {
                    System.out.println("  ... (list truncated at " + limit + ")");
                    return;
                }
            }
        }
    }

    /**
     * Regex only when the caller wraps the name in /slashes/ - a bare name is matched literally so
     * that member names containing $ or . are never misread as regex syntax.
     */
    private static java.util.regex.Pattern tryPattern(String name) {
        if (name.length() < 3 || !name.startsWith("/") || !name.endsWith("/"))
            return null;
        try {
            return java.util.regex.Pattern.compile(name.substring(1, name.length() - 1));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Class<?> resolveType(String typeName) {
        if (typeName == null)
            return null;
        String n = typeName.trim();
        int dims = 0;
        while (n.endsWith("[]")) {
            dims++;
            n = n.substring(0, n.length() - 2).trim();
        }
        Class<?> base = switch (n) {
            case "boolean" -> boolean.class;
            case "byte" -> byte.class;
            case "char" -> char.class;
            case "short" -> short.class;
            case "int" -> int.class;
            case "long" -> long.class;
            case "float" -> float.class;
            case "double" -> double.class;
            case "void" -> void.class;
            default -> findClass(n);
        };
        if (base == null) {
            String mapped = obfMember(n, null);
            if (mapped != null && !mapped.equals(n))
                base = findClass(mapped.replace('/', '.'));
        }
        if (base == null)
            throw new IllegalArgumentException("unknown parameter type: " + typeName);
        for (int i = 0; i < dims; i++)
            base = java.lang.reflect.Array.newInstance(base, 0).getClass();
        return base;
    }

    private static byte[] classResourceBytes(String className) {
        String path = className.replace('.', '/') + ".class";
        try (java.io.InputStream is = Minecraft.getInstance().getClass().getClassLoader().getResourceAsStream(path)) {
            if (is == null)
                return null;
            return PLZBase.readAllBytes(is);
        } catch (Throwable e) {
            return null;
        }
    }

    public static String outline(String className) {
        if (className == null || className.isBlank())
            return "empty class name";
        StringBuilder sb = new StringBuilder();
        Class<?> clazz = findClass(className);
        String source = sourceOf(className);
        String origin = sourceOrigin(className);
        sb.append("source: ").append(origin).append('\n');
        if (clazz != null)
            sb.append(runtimeMembers(className, clazz));
        if (source != null) {
            sb.append("\n--- source structure ---\n");
            sb.append(SourceOutline.of(className, source));
        } else if (clazz == null) {
            sb.append(explainMissing(className));
        }
        return sb.toString();
    }

    public static String members(String className) {
        if (className == null || className.isBlank())
            return "empty class name";
        Class<?> clazz = findClass(className);
        if (clazz == null)
            return "class not loaded locally: " + className;
        return runtimeMembers(className, clazz);
    }

    private static String runtimeMembers(String className, Class<?> clazz) {
        StringBuilder sb = new StringBuilder();
        sb.append("runtime members: ").append(className).append('\n');
        sb.append("  [class chain]");
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass())
            sb.append(' ').append(c.getName());
        sb.append('\n');
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass())
            appendMembers(sb, c, c == clazz);
        for (Class<?> iface : collectInterfaces(clazz)) {
            sb.append("  [interface] ").append(iface.getName()).append('\n');
            for (java.lang.reflect.Method m : safeMethods(iface))
                sb.append("    M ").append(describeMethod(iface, m)).append('\n');
        }
        return sb.toString();
    }

    private static java.util.Set<Class<?>> collectInterfaces(Class<?> clazz) {
        java.util.LinkedHashSet<Class<?>> out = new java.util.LinkedHashSet<>();
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass())
            for (Class<?> i : c.getInterfaces())
                collectInterface(out, i);
        return out;
    }

    private static void collectInterface(java.util.Set<Class<?>> out, Class<?> iface) {
        if (iface == null || iface.getName().startsWith("java.") || !out.add(iface))
            return;
        for (Class<?> parent : iface.getInterfaces())
            collectInterface(out, parent);
    }

    private static void appendMembers(StringBuilder sb, Class<?> owner, boolean isTarget) {
        String tag = isTarget ? "" : " (inherited from " + owner.getName() + ")";
        for (java.lang.reflect.Field f : safeFields(owner))
            sb.append("  F ").append(describeField(owner, f)).append(tag).append('\n');
        for (java.lang.reflect.Constructor<?> c : safeConstructors(owner))
            sb.append("  C ").append(owner.getSimpleName()).append(java.util.Arrays.toString(c.getParameterTypes())).append(annotations(c)).append(tag).append('\n');
        for (java.lang.reflect.Method m : safeMethods(owner))
            sb.append("  M ").append(describeMethod(owner, m)).append(tag).append('\n');
    }

    private static java.lang.reflect.Field[] safeFields(Class<?> c) {
        try {
            return c.getDeclaredFields();
        } catch (Throwable e) {
            return new java.lang.reflect.Field[0];
        }
    }

    private static java.lang.reflect.Method[] safeMethods(Class<?> c) {
        try {
            return c.getDeclaredMethods();
        } catch (Throwable e) {
            return new java.lang.reflect.Method[0];
        }
    }

    private static java.lang.reflect.Constructor<?>[] safeConstructors(Class<?> c) {
        try {
            return c.getDeclaredConstructors();
        } catch (Throwable e) {
            return new java.lang.reflect.Constructor<?>[0];
        }
    }

    private static String describeField(Class<?> owner, java.lang.reflect.Field f) {
        return java.lang.reflect.Modifier.toString(f.getModifiers()) + " " + typeName(f.getType()) + " " + f.getName() + annotations(f);
    }

    private static String describeMethod(Class<?> owner, java.lang.reflect.Method m) {
        StringBuilder sb = new StringBuilder();
        sb.append(java.lang.reflect.Modifier.toString(m.getModifiers())).append(' ');
        sb.append(typeName(m.getReturnType())).append(' ').append(m.getName()).append('(');
        Class<?>[] params = m.getParameterTypes();
        for (int i = 0; i < params.length; i++) {
            if (i > 0)
                sb.append(", ");
            sb.append(typeName(params[i]));
        }
        sb.append(')');
        if (m.getExceptionTypes().length > 0)
            sb.append(" throws ").append(java.util.Arrays.toString(m.getExceptionTypes()));
        sb.append(annotations(m));
        if (owner != null && !m.getDeclaringClass().equals(owner))
            sb.append(" (declared in ").append(m.getDeclaringClass().getName()).append(')');
        return sb.toString();
    }

    private static String annotations(java.lang.reflect.AnnotatedElement e) {
        try {
            java.lang.annotation.Annotation[] anns = e.getAnnotations();
            if (anns.length == 0)
                return "";
            StringBuilder sb = new StringBuilder(" @");
            for (int i = 0; i < anns.length; i++) {
                if (i > 0)
                    sb.append(',');
                sb.append(anns[i].annotationType().getName().substring(anns[i].annotationType().getName().lastIndexOf('.') + 1));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String typeName(Class<?> type) {
        if (type == null)
            return "?";
        if (!type.isArray())
            return type.getName();
        return typeName(type.getComponentType()) + "[]";
    }

    private static final String[] MIXIN_ARTIFACTS = {
            "wrapOperation$", "wrapWithCondition$", "modifyReturnValue$", "modifyExpressionValue$",
            "redirect$", "handler$", "objectArray ->", "void pCompound", "WARNING - void declaration",
            "AssertionError(\"\")", "ci.cancel()", "ci.setReturnValue", "mixin.", "$mixin$"
    };
    private static final String ARTIFACT_MARK = "  // [mixin-rewriter artifact: literal semantics differ from runtime - verify at runtime]";

    private static boolean looksLikeArtifact(String line) {
        for (String a : MIXIN_ARTIFACTS)
            if (line.contains(a))
                return true;
        return false;
    }

    private static String markArtifact(String line) {
        return looksLikeArtifact(line) ? line + ARTIFACT_MARK : line;
    }

    private static boolean anyArtifact(String[] lines) {
        for (String l : lines)
            if (looksLikeArtifact(l))
                return true;
        return false;
    }

    public static String readLines(String className, int from, int to) {
        if (className == null || className.isBlank())
            return "empty class name";
        String src = sourceOf(className);
        if (src == null || src.isBlank())
            return explainMissing(className);
        String[] lines = src.replace("\r", "").split("\n", -1);
        int total = lines.length;
        if (from < 1)
            from = 1;
        if (to < from)
            to = from;
        if (to > total)
            to = total;
        StringBuilder sb = new StringBuilder();
        sb.append(className).append(" lines ").append(from).append('-').append(to).append(" of ").append(total).append('\n');
        if (anyArtifact(lines))
            sb.append("note: lines ending in a [...] mark are mixin-rewriter/decompiler artifacts; read them as hints, verify behaviour at runtime.\n");
        for (int i = from; i <= to; i++)
            sb.append(String.format("%5d | ", i)).append(markArtifact(lines[i - 1])).append('\n');
        if (to < total)
            sb.append("(more below: call readLines with from=").append(to + 1).append(" to continue)");
        return sb.toString();
    }

    public static String patchPreview(String className, String methodName, String methodCode) {
        if (className == null || className.isBlank() || methodName == null || methodName.isBlank() || methodCode == null || methodCode.isBlank())
            return "need class name, method name and code";
        String rejected = checkReflection(methodCode);
        if (rejected != null)
            return rejected;
        if (sourceOf(className) == null && findClass(className) == null)
            return explainMissing(className);
        String original = sourceOf(className);
        if (original == null)
            return "cannot read source of " + className;
        int[] pos = MethodPatcher.locateMethod(original, methodName);
        if (pos == null)
            return "method not found in original source: " + methodName;
        if (pos[0] < 0)
            return "ambiguous: " + pos[1] + " overloads named " + methodName + "; use the exact signature or patch the whole class";
        String oldCode = original.substring(pos[0], pos[0] + pos[1]);
        StringBuilder sb = new StringBuilder();
        sb.append("PREVIEW ONLY - nothing applied. ").append(className).append('#').append(methodName).append('\n');
        sb.append("--- current (").append(countLines(oldCode)).append(" lines) ---\n").append(limited(oldCode, 60));
        sb.append("\n--- replacement (").append(countLines(methodCode)).append(" lines) ---\n").append(limited(methodCode, 60));
        sb.append("\nCall patch_method with the same arguments (preview=false) to apply, or patch_undo to revert after applying.");
        return sb.toString();
    }

    private static int countLines(String text) {
        if (text == null || text.isEmpty())
            return 0;
        int n = 1;
        for (int i = 0; i < text.length(); i++)
            if (text.charAt(i) == '\n')
                n++;
        return n;
    }

    private static String limited(String text, int maxLines) {
        String[] lines = text.replace("\r", "").split("\n", -1);
        StringBuilder sb = new StringBuilder();
        int n = Math.min(lines.length, maxLines);
        for (int i = 0; i < n; i++)
            sb.append(lines[i]).append('\n');
        if (lines.length > n)
            sb.append("... (").append(lines.length - n).append(" more lines)\n");
        return sb.toString();
    }

    public static String undoPatch(String className) {
        if (className == null || className.isBlank())
            return "empty class name";
        Object[] stamp = PATCH_HISTORY.remove(className);
        if (stamp == null)
            return "no patch applied by me for " + className + " to undo";
        Class<?> target = findClass(className);
        if (target == null)
            return explainMissing(className);
        String originalSource = (String) stamp[0];
        String previousContent = (String) stamp[1];
        try {
            String report = MethodPatcher.patchAndApply(originalSource, previousContent, target, serverMode ? (name, bytes) -> SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MPatch(name, bytes)) : null);
            return "undo " + className + " -> restored previous revision\n" + report;
        } catch (Throwable e) {
            return "undo failed: " + e;
        }
    }

    public static String patchMethod(String className, String methodName, String methodCode) {
        if (className == null || className.isBlank() || methodName == null || methodName.isBlank() || methodCode == null || methodCode.isBlank())
            return "need class name, method name and code";
        String rejected = checkReflection(methodCode);
        if (rejected != null)
            return rejected;
        Class<?> target = findClass(className);
        if (target == null)
            return explainMissing(className);
        String original = sourceOf(className);
        if (original == null)
            return "cannot read source of " + className + "\n" + explainMissing(className);
        int[] pos = MethodPatcher.locateMethod(original, methodName);
        if (pos == null)
            return "method not found in original source: " + methodName;
        if (pos[0] < 0)
            return "ambiguous: " + pos[1] + " overloads named " + methodName;
        String edited = original.substring(0, pos[0]) + methodCode + original.substring(pos[0] + pos[1]);
        PATCH_HISTORY.put(className, new Object[] { original, original });
        long ms = System.currentTimeMillis();
        String report;
        try {
            report = MethodPatcher.patchAndApply(original, edited, target, serverMode ? (name, bytes) -> SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.MPatch(name, bytes)) : null);
        } catch (Throwable e) {
            String m = e.getMessage();
            report = m != null && !m.isEmpty() ? m : e.toString();
        }
        return "method-patch " + target.getName() + "#" + methodName + "\n" + report + "\nfinished in " + ((float) ((System.currentTimeMillis() - ms) / 1000F)) + "s"
                + "\ncompile success is not proof of behaviour - confirm once with a probe. Use patch_undo to revert this class if the change was wrong.";
    }

    private static final String[] BANNED_REFLECTION = {
            "java.lang.reflect",
            "setAccessible",
            "getDeclaredField", "getDeclaredMethod", "getDeclaredConstructor", "getDeclaredClasses",
            "getDeclaredFields", "getDeclaredMethods", "getDeclaredConstructors",
            "Class.forName", "MethodHandles", "sun.misc.Unsafe", ".unreflect(", ".getMethod(", ".getField("
    };

    /** 反射被禁用：探针/补丁只能用 LLMBridge 的成员工具。返回 null 表示通过。 */
    public static String checkReflection(String code) {
        if (code == null || code.isBlank())
            return null;
        String hit = null;
        for (String token : BANNED_REFLECTION) {
            if (code.contains(token)) {
                hit = token;
                break;
            }
        }
        if (hit == null)
            return null;
        StringBuilder sb = new StringBuilder();
        sb.append("REJECTED: plain reflection is disabled here (found \"").append(hit).append("\").\n");
        sb.append("Do NOT use java.lang.reflect, setAccessible, getDeclared*, Class.forName, MethodHandles or Unsafe in probe/patch code.\n");
        sb.append("Use the provided tools instead - they already handle access and module boundaries:\n");
        sb.append("  - get a class:            LLMBridge.findClass(\"pkg.Foo\")\n");
        sb.append("  - call a method:          LLMBridge.findMethod(\"pkg.Foo\", \"name\", \"paramType\"...).invoke(obj, args...)\n");
        sb.append("  - read/write a field:     LLMBridge.findField(\"pkg.Foo\", \"name\").get(obj) / .set(obj, value)\n");
        sb.append("  - readable/vanilla name:  LLMBridge.findMethodObf / findFieldObf(\"pkg.Foo\", \"getX\")\n");
        sb.append("Rewrite the code with these and call again.");
        return sb.toString();
    }

    public static String compileAndRun(String code) {
        if (code == null || code.isBlank())
            return "empty code";
        String rejected = checkReflection(code);
        if (rejected != null)
            return rejected;
        byte[] buf;
        try {
            buf = SSUtil.MC_OBF_UTIL.obfB(HotCplr.compileToClassfile(code, LLMBridge.class.getClassLoader()));
            if (buf == null)
                return "compile FAILED: compiler produced no classfile\n" + HINT_RUNTIME;
        } catch (Throwable e) {
            return "compile FAILED: " + e.getMessage() + "\n" + HINT_RUNTIME;
        }
        int id = PROBE_SEQ.incrementAndGet();
        ProbeRun run = new ProbeRun(id);
        PROBE_RUN.set(run);
        long ms = System.currentTimeMillis();
        SSNetworks.PACKET_HANDLER.sendToServer(new SSNetworks.JCplrMsg(buf, true));
        String output;
        try {
            output = run.future.get(PROBE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            PROBE_RUN.compareAndSet(run, null);
            return "probe #" + id + " got NO reply within " + (PROBE_TIMEOUT_MS / 1000) + "s. The probe may still be running, or the server side is missing this mod build. "
                    + "Do not resend the same probe; check state with a cheap probe instead.";
        } catch (Throwable e) {
            PROBE_RUN.compareAndSet(run, null);
            return "probe #" + id + " interrupted: " + e;
        } finally {
            PROBE_RUN.compareAndSet(run, null);
        }
        float secs = (System.currentTimeMillis() - ms) / 1000F;
        if (output.isBlank())
            return "probe #" + id + " output (finished in " + secs + "s):\n(no output was printed - the [probe] trailer above tells you whether main returned or threw)";
        return "probe #" + id + " output (finished in " + secs + "s):\n" + output;
    }

    public static void onServerClassBytes(String className, byte[] bytes) {
        if (className == null || bytes == null || bytes.length == 0)
            return;
        try {
            String source = CfrBridge.decompile(SSUtil.MC_OBF_UTIL.deobfB(bytes));
            if (source != null && !source.isBlank())
                SOURCE_CACHE.put(className, source);
            Class<?> clazz = Class.forName(className, false, Minecraft.getInstance().getClass().getClassLoader());
            CLASS_CACHE.put(className, clazz);
            PENDING_FAILED.remove(className);
            REQUEST_COUNT.remove(className);
            if (className.equals(pendingRead))
                pendingRead = null;
        } catch (Throwable ignored) {
        }
    }

    public static boolean consumePendingRead(String className, String source, Class<?> clazz) {
        if (className == null || !className.equals(pendingRead))
            return false;
        if (source != null && !source.isBlank())
            SOURCE_CACHE.put(className, source);
        if (clazz != null)
            CLASS_CACHE.put(className, clazz);
        PENDING_FAILED.remove(className);
        REQUEST_COUNT.remove(className);
        pendingRead = null;
        return true;
    }

    public static void onServerClassList(String[] names) {
        if (names == null)
            return;
        for (String name : names)
            if (name != null && !name.isEmpty())
                SERVER_CLASS_NAMES.add(name);
        cachedNames = null;
    }

    public static void clearCaches() {
        SOURCE_CACHE.clear();
        CLASS_CACHE.clear();
        SERVER_CLASS_NAMES.clear();
        JAR_SOURCED.clear();
        PENDING_FAILED.clear();
        REQUEST_COUNT.clear();
        cachedNames = null;
        pendingRead = null;
    }

    public static String sourceOrigin(String className) {
        if (className == null)
            return "none";
        if (JAR_SOURCED.contains(className))
            return "jar";
        if (findClass(className) != null)
            return "runtime";
        return "none";
    }

}