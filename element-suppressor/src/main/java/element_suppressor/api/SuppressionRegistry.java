package element_suppressor.api;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The rule store. Other mods register rules from their mod constructor
 * (declare {@code ordering="AFTER"} on {@code element_suppressor} in
 * neoforge.mods.toml); the config file's rules are loaded by this mod itself.
 * Evaluation happens later (tab build, JEI runtime, interactions), so
 * constructor-time registration is early enough.
 *
 * <p>Semantics: suppression is the union of matching non-exempt rules;
 * a matching exempt rule for the same scope wins over all of them.
 * Replacement lookup is scoped: it returns the first matching rule that
 * both has the requested scope and names a replacement, in registration
 * order, and an exempt rule for that scope suppresses the replacement too.
 * A CONVERT-only rule's replacement therefore never leaks into DISPLAY tab
 * substitution, and a DISPLAY-only rule's replacement never leaks into
 * CONVERT pickup/inventory conversion.
 */
public final class SuppressionRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger("ElementSuppressor");
    private static final List<TargetRule> RULES = new CopyOnWriteArrayList<>();
    /** Replacement-validation warnings already logged (see registerAll). */
    private static final Set<String> WARNED_REPLACEMENT_ISSUES =
            ConcurrentHashMap.newKeySet();

    private SuppressionRegistry() {}

    public static void register(TargetRule rule) {
        RULES.add(rule);
    }

    /**
     * Registers every rule that is not already present. Exact duplicates
     * (same target, scopes, replacement and exempt flag) are skipped, so
     * the same rule set supplied twice — e.g. a bundle that still ships
     * the external config while the owning mod also registers its bundled
     * defaults — does not double the rule count or change evaluation.
     * Rules that differ in any field (including an exempt carve-out for a
     * suppressed target) are always registered.
     *
     * <p>Skipped duplicates and replacement conflicts are logged as WARN
     * (card 0my2npypc063y4j0k290e4x220m3h): a duplicate supplied twice on
     * purpose (external config + bundled defaults) is harmless but should
     * be visible when the loaded/ready counts are compared, and two rules
     * for the same target with overlapping scopes but different
     * replacements mean the later replacement can never win
     * ({@link #replacementFor} is first-match), which is almost always a
     * config mistake rather than intent.
     *
     * <p>After the batch is registered, replacement chains are validated
     * and logged as WARN (card 0my2zrswm4h433y28492e5p385i1e, "案a"):
     * a replacement that matches its own rule's matcher (exact self
     * reference, glob self-match, or an {@code @modid} rule pointing back
     * into the same namespace) and a replacement that is itself suppressed
     * in the same scope by another rule (the entry point of a chain or
     * cycle) are almost always config typos — in CONVERT they make stacks
     * convert back and forth every pass, or convert into themselves
     * forever, with no other symptom. Validation runs after the whole
     * batch so an exempt carve-out supplied in the same batch rescues the
     * replacement and no warning is emitted for it. Only DISPLAY and
     * CONVERT are checked, the two scopes a replacement is offered in.
     * Behaviour is unchanged: rules register and evaluate exactly as
     * before, and each distinct warning is logged once per registry
     * lifetime so re-supplying the same rule set does not repeat it.
     */
    public static void registerAll(Iterable<TargetRule> rules) {
        for (TargetRule rule : rules) {
            boolean duplicate = false;
            for (TargetRule existing : RULES) {
                if (!existing.matcher().source().equals(rule.matcher().source())) continue;
                if (existing.scopes().equals(rule.scopes())
                        && java.util.Objects.equals(existing.replacement(), rule.replacement())
                        && existing.exempt() == rule.exempt()) {
                    duplicate = true;
                    break;
                }
                if (!existing.exempt() && !rule.exempt()
                        && existing.replacement() != null && rule.replacement() != null
                        && !existing.replacement().equals(rule.replacement())
                        && existing.scopes().stream().anyMatch(rule::hasScope)) {
                    LOGGER.warn("ElementSuppressor replacement conflict for {}: "
                                    + "{} (registered first, wins) vs {} (unreachable "
                                    + "for the overlapping scope(s))",
                            rule.matcher().source(), existing.replacement(),
                            rule.replacement());
                }
            }
            if (duplicate) {
                LOGGER.warn("ElementSuppressor duplicate rule skipped: {}", rule);
            } else {
                register(rule);
            }
        }
        for (String warning : replacementWarnings()) {
            if (WARNED_REPLACEMENT_ISSUES.add(warning)) {
                LOGGER.warn("{}", warning);
            }
        }
    }

    /**
     * Current replacement-validation warnings for the registered rules:
     * self-referencing replacements and replacements that are themselves
     * suppressed in the same DISPLAY/CONVERT scope by another rule, unless
     * an exempt rule rescues the replacement in that scope. This is the
     * same list {@link #registerAll} logs as WARN (each warning once);
     * calling it directly only reads, it logs nothing. An empty list means
     * no chain/cycle/self-reference entry point was found.
     */
    public static List<String> replacementWarnings() {
        List<String> warnings = new ArrayList<>();
        for (TargetRule rule : RULES) {
            String replacement = rule.replacement();
            if (rule.exempt() || replacement == null
                    || rule.matcher().isClassTarget()) {
                continue;
            }
            EnumSet<Scope> selfScopes = EnumSet.noneOf(Scope.class);
            EnumSet<Scope> chainScopes = EnumSet.noneOf(Scope.class);
            Set<String> chainTargets = new LinkedHashSet<>();
            for (Scope scope : new Scope[] {Scope.DISPLAY, Scope.CONVERT}) {
                if (!rule.hasScope(scope) || isExempt(replacement, scope)) {
                    continue;
                }
                if (rule.matcher().matchesId(replacement)) {
                    selfScopes.add(scope);
                }
                for (TargetRule other : RULES) {
                    if (other == rule || other.exempt()
                            || !other.hasScope(scope)
                            || !other.matcher().matchesId(replacement)) {
                        continue;
                    }
                    chainScopes.add(scope);
                    chainTargets.add(other.matcher().source());
                }
            }
            if (!selfScopes.isEmpty()) {
                warnings.add("ElementSuppressor replacement self-reference: "
                        + rule.matcher().source() + " -> " + replacement
                        + " matches its own target in " + selfScopes
                        + "; converted stacks will convert into themselves"
                        + " every pass (behaviour unchanged, likely a"
                        + " config mistake)");
            }
            if (!chainScopes.isEmpty()) {
                warnings.add("ElementSuppressor replacement chain: "
                        + rule.matcher().source() + " -> " + replacement
                        + " is itself suppressed in " + chainScopes
                        + " by " + chainTargets
                        + "; replacement resolves one step only, so this"
                        + " is a chain/cycle entry point (behaviour"
                        + " unchanged, likely a config mistake)");
            }
        }
        return warnings;
    }

    /** Snapshot of all rules, in registration order. */
    public static List<TargetRule> rules() {
        return new ArrayList<>(RULES);
    }

    public static int size() {
        return RULES.size();
    }

    /** Test/embedding hook; normal mods should not clear other mods' rules. */
    public static void clear() {
        RULES.clear();
        WARNED_REPLACEMENT_ISSUES.clear();
    }

    public static boolean isSuppressed(String elementId, Scope scope) {
        boolean suppressed = false;
        for (TargetRule rule : RULES) {
            if (!rule.hasScope(scope) || !rule.matcher().matchesId(elementId)) continue;
            if (rule.exempt()) return false;
            suppressed = true;
        }
        return suppressed;
    }

    /** True when an exempt rule matches this element in this scope. */
    public static boolean isExempt(String elementId, Scope scope) {
        if (elementId == null) return false;
        for (TargetRule rule : RULES) {
            if (rule.exempt() && rule.hasScope(scope)
                    && rule.matcher().matchesId(elementId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Two-id form for elements that carry two registry ids — a creative-tab
     * stack whose item is a BlockItem has an item id and a (possibly
     * different) block id, and a DISPLAY rule may name either. The element
     * is suppressed when either id is suppressed in the scope, unless an
     * exempt rule matches either id in that scope (an explicit carve-out
     * for the item must not be overridden by a block-id rule, or the
     * reverse). Either id may be null, or both may be equal.
     */
    public static boolean isSuppressedEither(String primaryId, String secondaryId, Scope scope) {
        if (isExempt(primaryId, scope) || isExempt(secondaryId, scope)) return false;
        return (primaryId != null && isSuppressed(primaryId, scope))
                || (secondaryId != null && isSuppressed(secondaryId, scope));
    }

    /**
     * Replacement for the two-id form: the primary (item) id's rule wins,
     * falling back to the secondary (block) id's rule. An exempt rule on
     * either id suppresses the replacement, mirroring
     * {@link #isSuppressedEither(String, String, Scope)}.
     */
    public static String replacementForEither(String primaryId, String secondaryId, Scope scope) {
        if (isExempt(primaryId, scope) || isExempt(secondaryId, scope)) return null;
        String replacement = primaryId == null ? null : replacementFor(primaryId, scope);
        if (replacement == null && secondaryId != null) {
            replacement = replacementFor(secondaryId, scope);
        }
        return replacement;
    }

    /** GUI screens without a registry id: matched by {@code class:} rules. */
    public static boolean isScreenClassSuppressed(String className) {
        boolean suppressed = false;
        for (TargetRule rule : RULES) {
            if (!rule.hasScope(Scope.GUI) || !rule.matcher().matchesClass(className)) continue;
            if (rule.exempt()) return false;
            suppressed = true;
        }
        return suppressed;
    }

    /**
     * Replacement element id for one scope, or null if no matching rule
     * with that scope names one. The scope is explicit so a replacement
     * declared for CONVERT is not offered as a DISPLAY tab substitute (or
     * vice versa) when the rule does not carry both scopes. An exempt rule
     * matching the element in this scope wins over any replacement, mirroring
     * {@link #isSuppressed(String, Scope)}. Only meaningful when
     * {@code isSuppressed(id, scope)}; callers pass {@link Scope#DISPLAY}
     * for creative-tab substitution and {@link Scope#CONVERT} for
     * pickup/inventory conversion.
     */
    public static String replacementFor(String elementId, Scope scope) {
        String replacement = null;
        for (TargetRule rule : RULES) {
            if (!rule.hasScope(scope) || !rule.matcher().matchesId(elementId)) continue;
            if (rule.exempt()) return null;
            if (replacement == null && rule.replacement() != null) {
                replacement = rule.replacement();
            }
        }
        return replacement;
    }
}
