package element_suppressor.api;

import element_suppressor.core.IdMatcher;
import java.util.EnumSet;
import java.util.Set;

/**
 * One suppression rule: a target (see {@link IdMatcher} for the forms), the
 * scopes it applies to, an optional replacement element id (for CONVERT and
 * for showing a substitute in creative tabs), and an exempt flag.
 *
 * <p>Exempt rules are carve-outs: if an exempt rule matches an element and
 * scope, the element is NOT suppressed in that scope even if a broader rule
 * (e.g. {@code @thaumcraft}) would suppress it. Use this to keep elements
 * that only exist on the suppressed side.
 */
public final class TargetRule {
    private final IdMatcher matcher;
    private final EnumSet<Scope> scopes;
    private final String replacement; // nullable element id
    private final boolean exempt;

    private TargetRule(Builder b) {
        this.matcher = IdMatcher.of(b.target);
        this.scopes = b.scopes.isEmpty() ? EnumSet.copyOf(Scope.DEFAULTS) : EnumSet.copyOf(b.scopes);
        this.replacement = b.replacement;
        this.exempt = b.exempt;
    }

    public static Builder of(String target) {
        return new Builder(target);
    }

    /** Every element registered by {@code modid}. */
    public static Builder mod(String modid) {
        return new Builder("@" + modid);
    }

    public IdMatcher matcher() { return matcher; }
    public Set<Scope> scopes() { return EnumSet.copyOf(scopes); }
    public boolean hasScope(Scope scope) { return scopes.contains(scope); }
    /** Replacement element id, or null (CONVERT then removes the stack). */
    public String replacement() { return replacement; }
    public boolean exempt() { return exempt; }

    @Override
    public String toString() {
        return "TargetRule[" + matcher + " scopes=" + scopes
                + (replacement != null ? " -> " + replacement : "")
                + (exempt ? " exempt" : "") + "]";
    }

    public static final class Builder {
        private final String target;
        private final EnumSet<Scope> scopes = EnumSet.noneOf(Scope.class);
        private String replacement;
        private boolean exempt;

        private Builder(String target) { this.target = target; }

        public Builder scopes(Scope... scopes) {
            for (Scope s : scopes) this.scopes.add(s);
            return this;
        }

        public Builder allScopes() {
            this.scopes.addAll(EnumSet.allOf(Scope.class));
            return this;
        }

        /** Element id shown/converted to instead, e.g. {@code thaumaturge:thaumonomicon}. */
        public Builder replacement(String replacementId) {
            this.replacement = replacementId;
            return this;
        }

        public Builder exempt(boolean exempt) {
            this.exempt = exempt;
            return this;
        }

        public TargetRule build() { return new TargetRule(this); }
    }
}
