package element_suppressor.core;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One suppression target, in one of three forms:
 *
 * <ul>
 *   <li>{@code @modid} — every element id in that namespace. The modid is a
 *       literal namespace: glob characters ({@code *}, {@code ?}) and
 *       {@code :} are rejected, so {@code @thaumcraf?} can no longer pass
 *       validation and then match both {@code thaumcraft:x} and
 *       {@code thaumcrafz:x}.</li>
 *   <li>{@code namespace:path} — an exact element id, or a glob when the
 *       path contains {@code *} or {@code ?}. The namespace segment must be
 *       literal: a glob there ({@code *:wand}, {@code thaum*:wand}) is
 *       rejected, so a rule can never silently span namespaces — write
 *       {@code @modid} for a whole namespace. In the path, {@code *}
 *       matches any run of characters except the namespace separator
 *       {@code :} and {@code ?} exactly one character other than
 *       {@code :}, so a glob never crosses the namespace boundary either.
 *       Id targets are lower-cased, matching registry id rules, so an
 *       upper-case target no longer silently matches nothing.</li>
 *   <li>{@code class:fully.qualified.Name} — a GUI screen class, exact or
 *       glob. Class globs keep the historical behaviour: {@code *} matches
 *       any run of characters including {@code .} (so
 *       {@code class:thaumcraft.client.gui.*} covers the whole package),
 *       and {@code ?} matches one character. Class targets are
 *       case-sensitive and never match element ids.</li>
 * </ul>
 *
 * Glob/DISPLAY specification above is from card
 * 0my1pdxsp2t2473700a3l6w2g0t5f (sister-b patch, eldest R1 hold
 * 0my225qx9000g30236d2s304t6y4s), merged into the guest4 tree at 0.1.7;
 * behaviour outside the points above is unchanged.
 */
public final class IdMatcher {
    private final String source;
    private final boolean classTarget;
    private final Pattern pattern;

    private IdMatcher(String source, boolean classTarget, Pattern pattern) {
        this.source = source;
        this.classTarget = classTarget;
        this.pattern = pattern;
    }

    public static IdMatcher of(String target) {
        if (target == null || target.isBlank()) {
            throw new IllegalArgumentException("empty suppression target");
        }
        String trimmed = target.trim();
        if (trimmed.startsWith("class:")) {
            String classGlob = trimmed.substring("class:".length());
            if (classGlob.isEmpty()) {
                throw new IllegalArgumentException("empty class target: " + target);
            }
            return new IdMatcher(trimmed, true, globPattern(classGlob, false));
        }
        // Element ids are lower-case by registry rule; normalize instead of
        // silently never matching an upper-case target.
        String id = trimmed.toLowerCase(Locale.ROOT);
        if (id.startsWith("@")) {
            String modid = id.substring(1);
            if (modid.isEmpty() || modid.contains(":") || modid.contains("*")
                    || modid.contains("?") || !modid.matches("[a-z0-9_.-]+")) {
                throw new IllegalArgumentException(
                        "@modid target must be a literal namespace: " + target);
            }
            return new IdMatcher(id, false, globPattern(modid + ":*", true));
        }
        int colon = id.indexOf(':');
        if (colon <= 0 || colon != id.lastIndexOf(':') || colon == id.length() - 1) {
            throw new IllegalArgumentException(
                    "suppression target must be namespace:path, @modid or class:...: " + target);
        }
        String namespace = id.substring(0, colon);
        if (!namespace.matches("[a-z0-9_.-]+")) {
            throw new IllegalArgumentException(
                    "namespace segment must be literal (no glob); use @modid for a whole namespace: "
                            + target);
        }
        if (id.contains("*") || id.contains("?")) {
            return new IdMatcher(id, false, globPattern(id, true));
        }
        return new IdMatcher(id, false, null);
    }

    /**
     * @param segmentAware for element ids, {@code *}/{@code ?} must not
     *                     match the {@code :} namespace separator; for class
     *                     names they keep matching across {@code .}
     */
    private static Pattern globPattern(String glob, boolean segmentAware) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*' -> regex.append(segmentAware ? "[^:]*" : ".*");
                case '?' -> regex.append(segmentAware ? "[^:]" : ".");
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString());
    }

    public boolean isClassTarget() {
        return classTarget;
    }

    public boolean matchesId(String elementId) {
        if (classTarget || elementId == null) return false;
        if (pattern == null) return source.equals(elementId);
        return pattern.matcher(elementId).matches();
    }

    public boolean matchesClass(String className) {
        return classTarget && className != null
                && pattern.matcher(className).matches();
    }

    public String source() {
        return source;
    }

    @Override
    public String toString() {
        return source;
    }
}
