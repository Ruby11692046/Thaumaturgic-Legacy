package element_suppressor.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import element_suppressor.api.Scope;
import element_suppressor.api.TargetRule;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Parses {@code config/element_suppressor.json}:
 * <pre>{@code
 * {"rules":[
 *   {"target":"thaumcraft:thaumonomicon","scopes":["display","use","gui","convert"],
 *    "replacement":"thaumaturge:thaumonomicon"},
 *   {"target":"@thaumcraft","scopes":["display"]},
 *   {"target":"thaumcraft:wand*","scopes":["display","use"]},
 *   {"target":"class:thaumcraft.client.gui.*","scopes":["gui"]},
 *   {"target":"thaumcraft:tc4_only_thing","scopes":["display","use"],"exempt":true}
 * ]}
 * }</pre>
 * {@code scopes} may be omitted (defaults: display/use/gui — convert and
 * acquire must be opted into explicitly because they destroy/deny items).
 * Unknown scope names and malformed targets fail the whole parse so a typo
 * cannot silently leave elements visible.
 *
 * <p>Strictness (card 0my2npypc063y4j0k290e4x220m3h): unknown keys at the
 * root or inside a rule, an explicitly empty {@code scopes} array, a
 * non-string target/scope, a replacement that is not a plain
 * {@code namespace:path} element id, and a non-boolean {@code exempt} all
 * fail the whole parse, for the same reason: each of these previously
 * parsed silently into a rule that did something other than what the
 * config author wrote (a {@code scope} typo fell back to the default
 * scopes, {@code "scopes":[]} expanded to the defaults, a malformed
 * replacement simply never resolved). The caller logs the failure as an
 * ERROR and applies no config rules, so the mistake is loud in
 * {@code latest.log} instead of invisible in game.
 */
public final class ConfigParser {
    private static final Set<String> ROOT_KEYS = Set.of("rules");
    private static final Set<String> RULE_KEYS =
            Set.of("target", "scopes", "replacement", "exempt");
    /** Plain element id, same character set the registries accept. */
    private static final Pattern ELEMENT_ID =
            Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");

    private ConfigParser() {}

    public static List<TargetRule> parse(String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject()) throw new IllegalArgumentException("config root must be an object");
        JsonObject rootObj = root.getAsJsonObject();
        for (String key : rootObj.keySet()) {
            if (!ROOT_KEYS.contains(key)) {
                throw new IllegalArgumentException(
                        "unknown config key \"" + key + "\" (only \"rules\" is read; "
                                + "a typo here would silently load 0 rules)");
            }
        }
        JsonElement rulesEl = rootObj.get("rules");
        List<TargetRule> out = new ArrayList<>();
        if (rulesEl == null) return out;
        if (!rulesEl.isJsonArray()) throw new IllegalArgumentException("\"rules\" must be an array");
        JsonArray rules = rulesEl.getAsJsonArray();
        int index = 0;
        for (JsonElement el : rules) {
            index++;
            if (!el.isJsonObject()) throw new IllegalArgumentException("each rule must be an object");
            JsonObject obj = el.getAsJsonObject();
            for (String key : obj.keySet()) {
                if (!RULE_KEYS.contains(key)) {
                    throw new IllegalArgumentException(
                            "rule #" + index + ": unknown key \"" + key
                                    + "\" (known keys: target, scopes, replacement, exempt; "
                                    + "a typo here would be silently ignored)");
                }
            }
            JsonElement target = obj.get("target");
            if (target == null || !target.isJsonPrimitive()
                    || !target.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(
                        "rule #" + index + ": \"target\" must be a string: " + obj);
            }
            TargetRule.Builder b = TargetRule.of(target.getAsString());
            JsonElement scopes = obj.get("scopes");
            if (scopes != null) {
                if (!scopes.isJsonArray()) throw new IllegalArgumentException("\"scopes\" must be an array");
                JsonArray scopeArray = scopes.getAsJsonArray();
                if (scopeArray.isEmpty()) {
                    throw new IllegalArgumentException(
                            "rule #" + index + ": \"scopes\" is empty; omit the key for the "
                                    + "default scopes (display/use/gui) or name the scopes "
                                    + "explicitly — an empty array does not disable the rule");
                }
                for (JsonElement s : scopeArray) {
                    if (!s.isJsonPrimitive() || !s.getAsJsonPrimitive().isString()) {
                        throw new IllegalArgumentException(
                                "rule #" + index + ": scope names must be strings: " + s);
                    }
                    b.scopes(Scope.parse(s.getAsString()));
                }
            }
            JsonElement replacement = obj.get("replacement");
            if (replacement != null && !replacement.isJsonNull()) {
                if (!replacement.isJsonPrimitive()
                        || !replacement.getAsJsonPrimitive().isString()
                        || !ELEMENT_ID.matcher(replacement.getAsString()).matches()) {
                    throw new IllegalArgumentException(
                            "rule #" + index + ": \"replacement\" must be a plain "
                                    + "namespace:path element id, got: " + replacement);
                }
                b.replacement(replacement.getAsString());
            }
            JsonElement exempt = obj.get("exempt");
            if (exempt != null && !exempt.isJsonNull()) {
                if (!exempt.isJsonPrimitive() || !exempt.getAsJsonPrimitive().isBoolean()) {
                    throw new IllegalArgumentException(
                            "rule #" + index + ": \"exempt\" must be a boolean, got: " + exempt);
                }
                if (exempt.getAsBoolean()) b.exempt(true);
            }
            out.add(b.build());
        }
        return out;
    }
}
