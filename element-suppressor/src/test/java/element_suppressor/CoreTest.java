package element_suppressor;

import element_suppressor.api.Scope;
import element_suppressor.api.SuppressionRegistry;
import element_suppressor.api.TargetRule;
import element_suppressor.core.ConfigParser;
import element_suppressor.core.IdMatcher;
import java.util.List;

/** Plain-main assertions for the pure core (matcher / registry / config). */
public final class CoreTest {
    private static int checks;

    private static void check(boolean cond, String label) {
        checks++;
        if (!cond) throw new AssertionError("FAILED: " + label);
    }

    public static void main(String[] args) {
        // Matcher forms
        check(IdMatcher.of("@thaumcraft").matchesId("thaumcraft:thaumonomicon"), "@modid");
        check(!IdMatcher.of("@thaumcraft").matchesId("thaumaturge:thaumonomicon"), "@modid other");
        check(IdMatcher.of("thaumcraft:thaumonomicon").matchesId("thaumcraft:thaumonomicon"), "exact");
        check(!IdMatcher.of("thaumcraft:thaumonomicon").matchesId("thaumcraft:thaumonomicon2"), "exact no prefix");
        check(IdMatcher.of("thaumcraft:wand*").matchesId("thaumcraft:wandcasting"), "glob *");
        check(IdMatcher.of("thaumcraft:wand*").matchesId("thaumcraft:wandcap_iron"), "glob * suffix");
        check(!IdMatcher.of("thaumcraft:wand*").matchesId("thaumcraft:focus_fire"), "glob no match");
        check(IdMatcher.of("thaumcraft:*").matchesId("thaumcraft:anything"), "namespace glob");
        check(IdMatcher.of("class:thaumcraft.client.gui.*")
                .matchesClass("thaumcraft.client.gui.GuiThaumonomicon"), "class glob");
        check(!IdMatcher.of("class:thaumcraft.client.gui.*")
                .matchesId("thaumcraft:thaumonomicon"), "class target does not match ids");
        boolean threw = false;
        try { IdMatcher.of("nocolon"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "bad target rejected");

        // Glob namespace boundary: @modid is a literal namespace (a "?"
        // there used to pass validation and match thaumcraft:x AND
        // thaumcrafz:x), the namespace segment of an id target must be
        // literal (no *:wand spanning every mod), and path globs never
        // match across ":".
        threw = false;
        try { IdMatcher.of("@thaumcraf?"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "@modid ? rejected");
        threw = false;
        try { IdMatcher.of("@thaum*"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "@modid * rejected");
        threw = false;
        try { IdMatcher.of("*:wand"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "glob namespace rejected");
        threw = false;
        try { IdMatcher.of("thaum*:wand"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "partial glob namespace rejected");
        threw = false;
        try { IdMatcher.of("thaumcraft:a:b"); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "second colon rejected");
        check(IdMatcher.of("thaumcraft:wand?").matchesId("thaumcraft:wandx"), "path ? one char");
        check(!IdMatcher.of("thaumcraft:wand?").matchesId("thaumcraft:wand:"), "path ? not colon");
        check(!IdMatcher.of("thaumcraft:wand*").matchesId("thaumcraft:wand:x"), "path * not colon");
        check(IdMatcher.of("thaumcraft:*").matchesId("thaumcraft:wand/cap"), "path * slash ok");
        check(!IdMatcher.of("@thaumcraft").matchesId("thaumcraftx:wand"), "@modid boundary");
        // Upper-case id targets normalize instead of silently never matching;
        // class targets stay case-sensitive.
        check(IdMatcher.of("THAUMCRAFT:Wand").matchesId("thaumcraft:wand"), "id target lower-cased");
        check(IdMatcher.of("@ThaumCraft").matchesId("thaumcraft:wand"), "@modid lower-cased");
        check(!IdMatcher.of("class:Example.Gui").matchesClass("example.gui"), "class case-sensitive");

        // Two-id DISPLAY decision (item id + block id of a BlockItem stack):
        // either id suppresses, an exempt rule on either id wins, and the
        // replacement prefers the item-id rule with block-id fallback.
        SuppressionRegistry.clear();
        SuppressionRegistry.register(TargetRule.of("example:foo_block")
                .scopes(Scope.DISPLAY).replacement("example:bar").build());
        check(SuppressionRegistry.isSuppressedEither(
                "example:foo", "example:foo_block", Scope.DISPLAY), "block id suppresses stack");
        check(!SuppressionRegistry.isSuppressedEither(
                "example:foo", "example:other_block", Scope.DISPLAY), "unrelated block id untouched");
        check("example:bar".equals(SuppressionRegistry.replacementForEither(
                "example:foo", "example:foo_block", Scope.DISPLAY)), "block id replacement fallback");
        SuppressionRegistry.register(TargetRule.of("example:foo")
                .scopes(Scope.DISPLAY).exempt(true).build());
        check(!SuppressionRegistry.isSuppressedEither(
                "example:foo", "example:foo_block", Scope.DISPLAY), "item exempt beats block rule");
        check(SuppressionRegistry.replacementForEither(
                "example:foo", "example:foo_block", Scope.DISPLAY) == null,
                "item exempt suppresses block replacement");
        SuppressionRegistry.clear();
        SuppressionRegistry.register(TargetRule.of("example:foo")
                .scopes(Scope.DISPLAY).replacement("example:item_repl").build());
        SuppressionRegistry.register(TargetRule.of("example:foo_block")
                .scopes(Scope.DISPLAY).replacement("example:block_repl").build());
        check("example:item_repl".equals(SuppressionRegistry.replacementForEither(
                "example:foo", "example:foo_block", Scope.DISPLAY)), "item replacement preferred");
        check(SuppressionRegistry.isSuppressedEither(null, "example:foo_block", Scope.DISPLAY),
                "null primary id tolerated");

        // Registry semantics: union + exempt carve-out + replacement order
        SuppressionRegistry.clear();
        SuppressionRegistry.register(TargetRule.mod("thaumcraft")
                .scopes(Scope.DISPLAY, Scope.USE).build());
        SuppressionRegistry.register(TargetRule.of("thaumcraft:tc4_only")
                .scopes(Scope.DISPLAY, Scope.USE).exempt(true).build());
        SuppressionRegistry.register(TargetRule.of("thaumcraft:thaumonomicon")
                .scopes(Scope.DISPLAY, Scope.CONVERT)
                .replacement("thaumaturge:thaumonomicon").build());
        check(SuppressionRegistry.isSuppressed("thaumcraft:research_table", Scope.DISPLAY), "union display");
        check(!SuppressionRegistry.isSuppressed("thaumcraft:research_table", Scope.CONVERT), "scope isolation");
        check(!SuppressionRegistry.isSuppressed("thaumcraft:tc4_only", Scope.DISPLAY), "exempt wins");
        check(!SuppressionRegistry.isSuppressed("thaumaturge:thaumonomicon", Scope.DISPLAY), "other mod untouched");
        check("thaumaturge:thaumonomicon".equals(
                SuppressionRegistry.replacementFor("thaumcraft:thaumonomicon", Scope.DISPLAY)),
                "replacement display");
        check("thaumaturge:thaumonomicon".equals(
                SuppressionRegistry.replacementFor("thaumcraft:thaumonomicon", Scope.CONVERT)),
                "replacement convert");
        check(SuppressionRegistry.replacementFor("thaumcraft:research_table", Scope.DISPLAY) == null,
                "no replacement");
        check(SuppressionRegistry.replacementFor("thaumcraft:research_table", Scope.CONVERT) == null,
                "no replacement convert");

        // Replacement scope isolation: a replacement is only offered in the
        // scopes its rule actually carries (no DISPLAY<->CONVERT leak), and
        // an exempt rule for the scope suppresses the replacement as well.
        SuppressionRegistry.clear();
        SuppressionRegistry.register(TargetRule.of("example:convert_only")
                .scopes(Scope.CONVERT).replacement("example:converted").build());
        SuppressionRegistry.register(TargetRule.of("example:display_only")
                .scopes(Scope.DISPLAY).replacement("example:shown").build());
        SuppressionRegistry.register(TargetRule.of("example:exempted")
                .scopes(Scope.DISPLAY, Scope.CONVERT)
                .replacement("example:never").build());
        SuppressionRegistry.register(TargetRule.of("example:exempted")
                .scopes(Scope.DISPLAY).exempt(true).build());
        check("example:converted".equals(
                SuppressionRegistry.replacementFor("example:convert_only", Scope.CONVERT)),
                "convert-only replacement in convert");
        check(SuppressionRegistry.replacementFor("example:convert_only", Scope.DISPLAY) == null,
                "convert-only replacement does not leak to display");
        check("example:shown".equals(
                SuppressionRegistry.replacementFor("example:display_only", Scope.DISPLAY)),
                "display-only replacement in display");
        check(SuppressionRegistry.replacementFor("example:display_only", Scope.CONVERT) == null,
                "display-only replacement does not leak to convert");
        check(SuppressionRegistry.replacementFor("example:exempted", Scope.DISPLAY) == null,
                "exempt display suppresses replacement");
        check("example:never".equals(
                SuppressionRegistry.replacementFor("example:exempted", Scope.CONVERT)),
                "exempt display does not suppress convert replacement");
        // A replacement that is itself DISPLAY-suppressed is detectable by
        // the tab handler's re-check before accepting it into the tab.
        SuppressionRegistry.register(TargetRule.of("example:shown")
                .scopes(Scope.DISPLAY).build());
        check(SuppressionRegistry.isSuppressed("example:shown", Scope.DISPLAY),
                "replacement itself display-suppressed");

        // Default scopes: display/use/gui only
        SuppressionRegistry.clear();
        SuppressionRegistry.register(TargetRule.of("example:thing").build());
        check(SuppressionRegistry.isSuppressed("example:thing", Scope.DISPLAY), "default display");
        check(SuppressionRegistry.isSuppressed("example:thing", Scope.GUI), "default gui");
        check(!SuppressionRegistry.isSuppressed("example:thing", Scope.CONVERT), "default no convert");
        check(!SuppressionRegistry.isSuppressed("example:thing", Scope.ACQUIRE), "default no acquire");

        // Config parsing (the documented example shape)
        String json = "{\"rules\":["
                + "{\"target\":\"thaumcraft:thaumonomicon\",\"scopes\":[\"display\",\"use\",\"gui\",\"convert\"],"
                + "\"replacement\":\"thaumaturge:thaumonomicon\"},"
                + "{\"target\":\"@thaumcraft\",\"scopes\":[\"display\"]},"
                + "{\"target\":\"class:thaumcraft.client.gui.*\",\"scopes\":[\"gui\"]},"
                + "{\"target\":\"thaumcraft:tc4_only\",\"exempt\":true}]}";
        List<TargetRule> rules = ConfigParser.parse(json);
        check(rules.size() == 4, "config rule count");
        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(rules);
        check(SuppressionRegistry.isSuppressed("thaumcraft:thaumonomicon", Scope.CONVERT), "config convert");
        check(SuppressionRegistry.isScreenClassSuppressed("thaumcraft.client.gui.GuiResearch"), "config class gui");
        check(!SuppressionRegistry.isSuppressed("thaumcraft:tc4_only", Scope.DISPLAY), "config exempt");
        check(ConfigParser.parse("{\"rules\":[]}").isEmpty(), "empty config");
        threw = false;
        try { ConfigParser.parse("{\"rules\":[{\"target\":\"a:b\",\"scopes\":[\"bogus\"]}]}"); }
        catch (IllegalArgumentException e) { threw = true; }
        check(threw, "unknown scope rejected");

        // registerAll exact-duplicate dedupe: the same rule set supplied
        // twice (external config + bundled defaults) must not double.
        SuppressionRegistry.clear();
        List<TargetRule> defaults = ConfigParser.parse("{\"rules\":["
                + "{\"target\":\"example:a\",\"scopes\":[\"display\",\"convert\"],"
                + "\"replacement\":\"example:b\"},"
                + "{\"target\":\"example:c\",\"scopes\":[\"use\",\"gui\"]}]}");
        SuppressionRegistry.registerAll(defaults);
        check(SuppressionRegistry.size() == 2, "dedupe first registerAll");
        SuppressionRegistry.registerAll(ConfigParser.parse("{\"rules\":["
                + "{\"target\":\"example:a\",\"scopes\":[\"display\",\"convert\"],"
                + "\"replacement\":\"example:b\"},"
                + "{\"target\":\"example:c\",\"scopes\":[\"use\",\"gui\"]}]}"));
        check(SuppressionRegistry.size() == 2, "dedupe second identical registerAll skipped");
        // Differing in any field is not a duplicate: exempt carve-out and
        // a different replacement both register.
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:a").scopes(Scope.DISPLAY).exempt(true).build(),
                TargetRule.of("example:a").scopes(Scope.DISPLAY, Scope.CONVERT)
                        .replacement("example:other").build()));
        check(SuppressionRegistry.size() == 4, "dedupe keeps exempt/different-replacement");
        check(!SuppressionRegistry.isSuppressed("example:a", Scope.DISPLAY),
                "dedupe exempt still carves out display");
        check(SuppressionRegistry.isSuppressed("example:a", Scope.CONVERT),
                "dedupe convert still suppressed");

        // Config strictness (card 0my2npypc063y4j0k290e4x220m3h): each of
        // these used to parse silently into a rule that did something
        // other than what was written; all must now fail the whole parse.
        String[] badConfigs = {
            "{\"rule\":[]}",                                            // root key typo
            "{\"rules\":[{\"target\":\"a:b\",\"scope\":[\"display\"]}]}", // rule key typo
            "{\"rules\":[{\"target\":\"a:b\",\"replcement\":\"c:d\"}]}",
            "{\"rules\":[{\"target\":\"a:b\",\"exemptt\":true}]}",
            "{\"rules\":[{\"target\":\"a:b\",\"scopes\":[]}]}",          // empty scopes
            "{\"rules\":[{\"target\":\"a:b\",\"replacement\":\"NOT AN ID\"}]}",
            "{\"rules\":[{\"target\":\"a:b\",\"replacement\":\" c:d \"}]}",
            "{\"rules\":[{\"target\":\"a:b\",\"replacement\":123}]}",
            "{\"rules\":[{\"target\":\"a:b\",\"exempt\":\"yes\"}]}",
            "{\"rules\":[{\"target\":\"a:b\",\"exempt\":\"true\"}]}",
            "{\"rules\":[{\"target\":123}]}",
            "{\"rules\":[{\"target\":\"a:b\",\"scopes\":[123]}]}",
        };
        for (String bad : badConfigs) {
            threw = false;
            try { ConfigParser.parse(bad); }
            catch (IllegalArgumentException e) { threw = true; }
            check(threw, "strict config rejected: " + bad);
        }
        // ...while the documented shapes still parse: omitted scopes
        // (defaults), null replacement/exempt, exempt false.
        check(ConfigParser.parse("{\"rules\":[{\"target\":\"a:b\"}]}").size() == 1,
                "omitted scopes still defaults");
        check(ConfigParser.parse("{\"rules\":[{\"target\":\"a:b\",\"replacement\":null,"
                + "\"exempt\":false}]}").size() == 1, "null replacement / exempt false ok");
        // Replacement conflict: same target+scope, different replacements;
        // first registered wins (the WARN itself is log-only).
        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(ConfigParser.parse("{\"rules\":["
                + "{\"target\":\"example:x\",\"scopes\":[\"convert\"],\"replacement\":\"example:first\"},"
                + "{\"target\":\"example:x\",\"scopes\":[\"convert\"],\"replacement\":\"example:second\"}]}"));
        check("example:first".equals(
                SuppressionRegistry.replacementFor("example:x", Scope.CONVERT)),
                "replacement conflict first wins");

        // Replacement validation WARN (card 0my2zrswm4h433y28492e5p385i1e,
        // 案a): self-reference / glob self-match / chain / cycle entry
        // points are reported by replacementWarnings() (registerAll logs
        // each once as WARN); exempt rescue in the same batch silences
        // them; evaluation behaviour is unchanged.
        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:self").scopes(Scope.CONVERT)
                        .replacement("example:self").build()));
        check(SuppressionRegistry.replacementWarnings().size() == 1
                && SuppressionRegistry.replacementWarnings().get(0)
                        .contains("self-reference"),
                "self-reference replacement warned");
        check("example:self".equals(SuppressionRegistry.replacementFor(
                "example:self", Scope.CONVERT)),
                "self-reference behaviour unchanged");

        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:*").scopes(Scope.CONVERT)
                        .replacement("example:a").build()));
        check(SuppressionRegistry.replacementWarnings().size() == 1
                && SuppressionRegistry.replacementWarnings().get(0)
                        .contains("self-reference"),
                "glob self-match replacement warned");

        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("@example").scopes(Scope.DISPLAY)
                        .replacement("example:a").build()));
        check(SuppressionRegistry.replacementWarnings().size() == 1,
                "@modid self-reference replacement warned");

        // Chain A->B->C and cycle A->B->A: both entry points warned,
        // replacementFor still resolves one step only.
        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:a").scopes(Scope.CONVERT)
                        .replacement("example:b").build(),
                TargetRule.of("example:b").scopes(Scope.CONVERT)
                        .replacement("example:c").build()));
        check(SuppressionRegistry.replacementWarnings().size() == 1
                && SuppressionRegistry.replacementWarnings().get(0)
                        .contains("replacement chain"),
                "chain replacement warned once");
        check("example:b".equals(SuppressionRegistry.replacementFor(
                "example:a", Scope.CONVERT)),
                "chain behaviour unchanged (one step)");

        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:a").scopes(Scope.CONVERT)
                        .replacement("example:b").build(),
                TargetRule.of("example:b").scopes(Scope.CONVERT)
                        .replacement("example:a").build()));
        check(SuppressionRegistry.replacementWarnings().size() == 2,
                "cycle replacements warned both ways");

        // Chain split across registerAll batches is still caught when the
        // suppressing rule arrives later.
        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:a").scopes(Scope.CONVERT)
                        .replacement("example:b").build()));
        check(SuppressionRegistry.replacementWarnings().isEmpty(),
                "no warning before chain target registered");
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:b").scopes(Scope.CONVERT).build()));
        check(SuppressionRegistry.replacementWarnings().size() == 1,
                "cross-batch chain warned");

        // Exempt rescue in the same batch: no warning, and the exempt
        // replacement is not suppressed.
        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:a").scopes(Scope.CONVERT)
                        .replacement("example:b").build(),
                TargetRule.of("example:b").scopes(Scope.CONVERT).build(),
                TargetRule.of("example:b").scopes(Scope.CONVERT)
                        .exempt(true).build()));
        check(SuppressionRegistry.replacementWarnings().isEmpty(),
                "exempt-rescued chain not warned");
        check(!SuppressionRegistry.isSuppressed("example:b", Scope.CONVERT),
                "exempt-rescued replacement not suppressed");

        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:*").scopes(Scope.CONVERT)
                        .replacement("example:a").build(),
                TargetRule.of("example:a").scopes(Scope.CONVERT)
                        .exempt(true).build()));
        check(SuppressionRegistry.replacementWarnings().isEmpty(),
                "exempt-rescued glob self-match not warned");

        // Scope isolation: a replacement suppressed only in a scope the
        // source rule does not offer it in (USE/GUI), or in CONVERT while
        // the source offers DISPLAY only, is not a chain.
        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:a").scopes(Scope.DISPLAY)
                        .replacement("example:b").build(),
                TargetRule.of("example:b").scopes(Scope.CONVERT, Scope.USE)
                        .build()));
        check(SuppressionRegistry.replacementWarnings().isEmpty(),
                "other-scope suppression not warned");

        // Ordinary replacement to a non-suppressed id: no warning.
        SuppressionRegistry.clear();
        SuppressionRegistry.registerAll(List.of(
                TargetRule.of("example:a")
                        .scopes(Scope.DISPLAY, Scope.CONVERT)
                        .replacement("example:b").build()));
        check(SuppressionRegistry.replacementWarnings().isEmpty(),
                "ordinary replacement not warned");

        System.out.println("CoreTest OK (" + checks + " checks)");
    }
}
