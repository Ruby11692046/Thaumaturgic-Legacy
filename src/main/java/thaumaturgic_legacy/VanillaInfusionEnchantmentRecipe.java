package thaumaturgic_legacy;

import com.leclowndu93150.thaumaturge.api.aspect.AspectInstance;
import com.leclowndu93150.thaumaturge.api.aspect.AspectList;
import com.leclowndu93150.thaumaturge.api.recipe.ResearchGate;
import com.leclowndu93150.thaumaturge.content.infusion.InfusionInput;
import com.leclowndu93150.thaumaturge.content.infusion.InfusionJobRecipe;
import com.leclowndu93150.thaumaturge.registry.TTRecipeTypes;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;

/**
 * Patch candidate (not integrated): TC4 infusion enchantment for vanilla
 * enchantments, which Thaumaturge's closed InfusionEnchantment enum cannot
 * express. Registered under Thaumaturge's INFUSION recipe type because
 * InfusionRecipeMatcher scans only INFUSION / INFUSION_ENCHANTMENT /
 * RUNIC_AUGMENT; a new recipe type would never be found by the matrix.
 *
 * XP cost (recipeXP * nextLevel) is charged by InfusionMatrixXpMixin,
 * since InfusionJobRecipe hooks receive no Player.
 */
public final class VanillaInfusionEnchantmentRecipe implements InfusionJobRecipe {
    private final ResourceLocation enchantmentId;
    private final List<Ingredient> components;
    private final AspectList aspects;
    private final int instability;
    private final int xp;
    private final Ingredient displayCatalyst;
    private final Optional<ResearchGate> research;

    public VanillaInfusionEnchantmentRecipe(ResourceLocation enchantmentId,
            List<Ingredient> components, AspectList aspects, int instability, int xp,
            Ingredient displayCatalyst, Optional<ResearchGate> research) {
        this.enchantmentId = enchantmentId;
        this.components = components;
        this.aspects = aspects;
        this.instability = instability;
        this.xp = xp;
        this.displayCatalyst = displayCatalyst;
        this.research = research;
    }

    private Optional<Holder.Reference<Enchantment>> holder(RegistryAccess access) {
        return access.registryOrThrow(Registries.ENCHANTMENT)
                .getHolder(ResourceKey.create(Registries.ENCHANTMENT, enchantmentId));
    }

    private int currentLevel(ItemStack catalyst, Holder<Enchantment> holder) {
        return EnchantmentHelper.getItemEnchantmentLevel(holder, catalyst);
    }

    private int totalEnchantLevels(ItemStack catalyst) {
        int total = 0;
        ItemEnchantments ench = EnchantmentHelper.getEnchantmentsForCrafting(catalyst);
        for (Holder<Enchantment> h : ench.keySet()) {
            total += ench.getLevel(h);
        }
        return total;
    }

    @Override
    public boolean matches(InfusionInput input, Level level) {
        ItemStack catalyst = input.catalyst();
        // Do NOT gate on catalyst.isEnchantable(): in 1.21.1 it is false for
        // already-enchanted items (and there is no enchantable component in
        // this version), which would reject every level-up / preservation
        // case. canEnchant + max level + compatibility below are the gates,
        // as in TC4's matches().
        if (catalyst.isEmpty()) {
            return false;
        }
        Optional<Holder.Reference<Enchantment>> holder = holder(level.registryAccess());
        if (holder.isEmpty()) {
            return false;
        }
        Enchantment ench = holder.get().value();
        if (!ench.canEnchant(catalyst)) {
            return false;
        }
        if (currentLevel(catalyst, holder.get()) >= ench.getMaxLevel()) {
            return false;
        }
        // TC4 matches(): normal combination rules against existing enchants.
        ItemEnchantments existing = EnchantmentHelper.getEnchantmentsForCrafting(catalyst);
        for (Holder<Enchantment> other : existing.keySet()) {
            if (!other.equals(holder.get())
                    && !Enchantment.areCompatible(holder.get(), other)) {
                return false;
            }
        }
        return matchComponents(input.components()) != null;
    }

    /** TC4 getEssentiaMod: nextLevel + 0.1 * (other enchant levels). */
    @Override
    public AspectList jobEssentia(InfusionInput input) {
        // Registry access is unavailable here; scale by stored levels only
        // via component data, matching TC4's formula shape.
        ItemStack catalyst = input.catalyst();
        int own = 0;
        int other = 0;
        ItemEnchantments ench = EnchantmentHelper.getEnchantmentsForCrafting(catalyst);
        for (Holder<Enchantment> h : ench.keySet()) {
            if (h.unwrapKey().map(k -> k.location().equals(enchantmentId)).orElse(false)) {
                own = ench.getLevel(h);
            } else {
                other += ench.getLevel(h);
            }
        }
        float scale = (own + 1) + 0.1f * other;
        AspectList scaled = AspectList.EMPTY;
        for (AspectInstance e : aspects.entries()) {
            int amount = (int) (e.amount() * scale);
            if (amount > 0) {
                scaled = scaled.add(e.aspect(), amount);
            }
        }
        return scaled;
    }

    /** TC4 calcInstability: base + totalEnchantLevels / 2. */
    @Override
    public int jobInstability(InfusionInput input) {
        return instability + totalEnchantLevels(input.catalyst()) / 2;
    }

    /** TC4 calcXP: recipeXP * nextLevel. No player hook exists to charge it. */
    public int xpCost(ItemStack catalyst) {
        int own = 0;
        ItemEnchantments ench = EnchantmentHelper.getEnchantmentsForCrafting(catalyst);
        for (Holder<Enchantment> h : ench.keySet()) {
            if (h.unwrapKey().map(k -> k.location().equals(enchantmentId)).orElse(false)) {
                own = ench.getLevel(h);
            }
        }
        return xp * (own + 1);
    }

    @Override
    public ItemStack jobResult(InfusionInput input, RandomSource random,
            HolderLookup.Provider registries) {
        ItemStack result = input.catalyst().copyWithCount(1);
        holder((RegistryAccess) registries).ifPresent(h ->
                result.enchant(h, currentLevel(result, h) + 1));
        return result;
    }

    @Override
    public boolean exactResult() {
        return false;
    }

    @Override
    public Ingredient catalyst() {
        return displayCatalyst;
    }

    @Override
    public List<Ingredient> components() {
        return components;
    }

    @Override
    public AspectList aspects() {
        return aspects;
    }

    @Override
    public int instability() {
        return instability;
    }

    @Override
    public ItemStack resultItem() {
        ItemStack[] items = displayCatalyst.getItems();
        return items.length == 0 ? ItemStack.EMPTY : items[0].copy();
    }

    @Override
    public Optional<ResearchGate> researchGate() {
        return research;
    }

    @Override
    public ItemStack assemble(InfusionInput input, HolderLookup.Provider registries) {
        return jobResult(input, RandomSource.create(), registries);
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return true;
    }

    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        return resultItem();
    }

    @Override
    @SuppressWarnings("unchecked")
    public RecipeType<?> getType() {
        // See class javadoc: matcher scans only Thaumaturge's three types.
        return TTRecipeTypes.INFUSION.get();
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return SERIALIZER;
    }

    public static final MapCodec<VanillaInfusionEnchantmentRecipe> MAP_CODEC =
            RecordCodecBuilder.mapCodec(inst -> inst.group(
                    ResourceLocation.CODEC.fieldOf("enchantment")
                            .forGetter(r -> r.enchantmentId),
                    Ingredient.CODEC_NONEMPTY.listOf().fieldOf("components")
                            .forGetter(r -> r.components),
                    AspectList.CODEC.fieldOf("aspects").forGetter(r -> r.aspects),
                    com.mojang.serialization.Codec.INT.fieldOf("instability")
                            .forGetter(r -> r.instability),
                    com.mojang.serialization.Codec.INT.fieldOf("xp").forGetter(r -> r.xp),
                    Ingredient.CODEC_NONEMPTY.fieldOf("display_catalyst")
                            .forGetter(r -> r.displayCatalyst),
                    ResearchGate.CODEC.optionalFieldOf("research")
                            .forGetter(r -> r.research)
            ).apply(inst, VanillaInfusionEnchantmentRecipe::new));

    // 7 fields exceed StreamCodec.composite's 6-field overloads; hand-written.
    public static final StreamCodec<RegistryFriendlyByteBuf, VanillaInfusionEnchantmentRecipe>
            STREAM_CODEC = new StreamCodec<>() {
                @Override
                public VanillaInfusionEnchantmentRecipe decode(RegistryFriendlyByteBuf buf) {
                    return new VanillaInfusionEnchantmentRecipe(
                            ResourceLocation.STREAM_CODEC.decode(buf),
                            Ingredient.CONTENTS_STREAM_CODEC.apply(ByteBufCodecs.list())
                                    .decode(buf),
                            AspectList.STREAM_CODEC.decode(buf),
                            ByteBufCodecs.VAR_INT.decode(buf),
                            ByteBufCodecs.VAR_INT.decode(buf),
                            Ingredient.CONTENTS_STREAM_CODEC.decode(buf),
                            ResearchGate.STREAM_CODEC.apply(ByteBufCodecs::optional)
                                    .decode(buf));
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf,
                        VanillaInfusionEnchantmentRecipe r) {
                    ResourceLocation.STREAM_CODEC.encode(buf, r.enchantmentId);
                    Ingredient.CONTENTS_STREAM_CODEC.apply(ByteBufCodecs.list())
                            .encode(buf, r.components);
                    AspectList.STREAM_CODEC.encode(buf, r.aspects);
                    ByteBufCodecs.VAR_INT.encode(buf, r.instability);
                    ByteBufCodecs.VAR_INT.encode(buf, r.xp);
                    Ingredient.CONTENTS_STREAM_CODEC.encode(buf, r.displayCatalyst);
                    ResearchGate.STREAM_CODEC.apply(ByteBufCodecs::optional)
                            .encode(buf, r.research);
                }
            };

    public static final RecipeSerializer<VanillaInfusionEnchantmentRecipe> SERIALIZER =
            new RecipeSerializer<>() {
                @Override
                public MapCodec<VanillaInfusionEnchantmentRecipe> codec() {
                    return MAP_CODEC;
                }

                @Override
                public StreamCodec<RegistryFriendlyByteBuf, VanillaInfusionEnchantmentRecipe>
                        streamCodec() {
                    return STREAM_CODEC;
                }
            };
}
