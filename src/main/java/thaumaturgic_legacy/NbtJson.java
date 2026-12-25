package thaumaturgic_legacy;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import org.kylepitcock.legacyconnector.api.LegacyAccess;

/**
 * Converts legacy NBT (SNBT strings and TC4 NBT-flag values) into JSON values suitable
 * for {@code minecraft:custom_data} components in generated recipe JSON. The modern
 * custom-data codec parses JSON numbers as int/double tags; legacy readers cast numeric
 * tags, so byte flags survive as ints.
 */
final class NbtJson {
    private NbtJson() {}

    /** SNBT compound string -> JSON object (Map), or null when unparseable/empty. */
    static Map<String, Object> snbtToJsonMap(String snbt) {
        return snbtToJsonMap(snbt, "unknown");
    }

    /**
     * As above, with a caller context (item/recipe id) so dropped NBT is never silent:
     * parse failures and non-compound roots are logged once per context, and array tags
     * (byte/int/long arrays) are warned about because the custom_data JSON round trip
     * restores them as ListTag, losing the array type (getByteArray etc. will not match).
     * The data itself is still carried; only the type fidelity is lost.
     */
    static Map<String, Object> snbtToJsonMap(String snbt, String context) {
        if (snbt == null || snbt.isBlank() || snbt.equals("{}")) return null;
        try {
            Tag tag = TagParser.parseTag(snbt);
            if (!(tag instanceof CompoundTag compound) || compound.isEmpty()) {
                Mappings.logOnce("nbtDrop:" + context,
                        "Legacy NBT for {} is not a non-empty compound ({} chars); custom_data dropped",
                        context, snbt.length());
                return null;
            }
            warnArrayTags(compound, context, "");
            JsonElement json = NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, compound);
            Object converted = gsonToPlain(json);
            return converted instanceof Map<?, ?> map ? castMap(map) : null;
        } catch (Throwable t) {
            Mappings.logOnce("nbtParse:" + context,
                    "Legacy NBT for {} failed to parse ({} chars, {}); custom_data dropped",
                    context, snbt.length(), t.toString());
            return null;
        }
    }

    /** Warns (once per context+path) about array tags whose type JSON cannot preserve. */
    private static void warnArrayTags(Tag tag, String context, String path) {
        if (tag instanceof ByteArrayTag || tag instanceof IntArrayTag || tag instanceof LongArrayTag) {
            Mappings.logOnce("nbtArray:" + context + ":" + path,
                    "Legacy NBT for {} has array tag at '{}' ({}); custom_data JSON restores it as a list, array type is not preserved",
                    context, path, tag.getClass().getSimpleName());
        } else if (tag instanceof CompoundTag compound) {
            for (String key : compound.getAllKeys()) {
                warnArrayTags(compound.get(key), context, path.isEmpty() ? key : path + "." + key);
            }
        } else if (tag instanceof ListTag list) {
            for (int i = 0; i < list.size(); i++) warnArrayTags(list.get(i), context, path + "[" + i + "]");
        }
    }

    /** Merges two SNBT compounds (second wins per key); returns SNBT or null. */
    static String mergeSnbt(String first, String second) {
        try {
            CompoundTag merged = new CompoundTag();
            if (first != null && !first.isBlank()) {
                Tag tag = TagParser.parseTag(first);
                if (tag instanceof CompoundTag compound) merged.merge(compound);
            }
            if (second != null && !second.isBlank()) {
                Tag tag = TagParser.parseTag(second);
                if (tag instanceof CompoundTag compound) merged.merge(compound);
            }
            return merged.isEmpty() ? null : merged.toString();
        } catch (Throwable t) {
            return first;
        }
    }

    /** A TC4 NBT-flag value (boxed primitive, String, or legacy NBT object) -> JSON value. */
    static Object legacyValueToJson(Object value) {
        if (value == null) return null;
        if (value instanceof Boolean || value instanceof String) return value;
        if (value instanceof Byte || value instanceof Short || value instanceof Integer) {
            return ((Number) value).intValue();
        }
        if (value instanceof Long) return ((Number) value).longValue();
        if (value instanceof Float || value instanceof Double) return ((Number) value).doubleValue();
        String type = value.getClass().getSimpleName();
        if (type.startsWith("NBTTag") || type.startsWith("NBT")) {
            try {
                String snbt = String.valueOf(LegacyAccess.invoke(value, "toString"));
                Tag tag = TagParser.parseTag(snbt);
                warnArrayTags(tag, "legacyValue", type);
                return gsonToPlain(NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag));
            } catch (Throwable t) {
                return String.valueOf(value);
            }
        }
        return String.valueOf(value);
    }

    private static Object gsonToPlain(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        if (element.isJsonPrimitive()) {
            var primitive = element.getAsJsonPrimitive();
            if (primitive.isBoolean()) return primitive.getAsBoolean();
            if (primitive.isNumber()) {
                double d = primitive.getAsDouble();
                long l = primitive.getAsLong();
                return d == l ? (Object) l : (Object) d;
            }
            return primitive.getAsString();
        }
        if (element.isJsonArray()) {
            List<Object> out = new ArrayList<>();
            element.getAsJsonArray().forEach(e -> out.add(gsonToPlain(e)));
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        element.getAsJsonObject().entrySet().forEach(e -> out.put(e.getKey(), gsonToPlain(e.getValue())));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
