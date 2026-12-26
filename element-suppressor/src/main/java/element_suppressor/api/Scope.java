package element_suppressor.api;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * What surface of a registered element is suppressed. Registration itself is
 * never touched (registries are frozen after loading); each scope hides or
 * blocks one way the element can surface.
 */
public enum Scope {
    /** Creative tabs, JEI ingredient list, search surfaces. */
    DISPLAY,
    /** Picking the element up (recipe/loot removal itself is out of core; see README). */
    ACQUIRE,
    /** Using the item, placing the block, interacting with the placed block/entity. */
    USE,
    /** Opening its menu/screen (interact block, client screen block, server menu close). */
    GUI,
    /** Inventory stacks are replaced by the rule's replacement, or removed if none. */
    CONVERT;

    /** Scopes applied when a rule does not name any: the non-destructive three. */
    public static final Set<Scope> DEFAULTS = EnumSet.of(DISPLAY, USE, GUI);

    public static Scope parse(String name) {
        return Scope.valueOf(name.trim().toUpperCase(Locale.ROOT));
    }

    public String configName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
