package legacyconnector.v1_12_2.net.minecraft.potion;

import com.google.common.collect.ImmutableList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation;
import legacyconnector.v1_12_2.net.minecraft.util.registry.RegistryNamespacedDefaultedByKey;
import legacyconnector.v1_12_2.net.minecraftforge.registries.IForgeRegistryEntry;
import dev.modding.legacyconnector.v1_12_2.bridge.Registries1122;

/**
 * A brewable potion (water, awkward, long swiftness, ...): a list of effects. The vanilla types carry the effects of the modern potion of
 * the same name; mod types are registered through {@code RegistryEvent.Register<PotionType>}.
 */
public class PotionType extends IForgeRegistryEntry.Impl<PotionType> {
    @SuppressWarnings("unchecked")
    public static final RegistryNamespacedDefaultedByKey<ResourceLocation, PotionType> REGISTRY =
            (RegistryNamespacedDefaultedByKey<ResourceLocation, PotionType>) (RegistryNamespacedDefaultedByKey<?, ?>) Registries1122.view(Registries1122.POTION_TYPES, "empty");
    private static final Map<String, PotionType> VANILLA = new ConcurrentHashMap<>();

    private final String baseName;
    /** Null for a vanilla type until first read: its effects are those of the modern potion of the same name. */
    private List<PotionEffect> effects;

    public PotionType(PotionEffect... effects) {
        this(null, effects);
    }

    public PotionType(String baseName, PotionEffect... effects) {
        this.baseName = baseName;
        this.effects = ImmutableList.copyOf(effects);
    }

    /** The legacy object of a vanilla potion type ("water", "long_swiftness"), the same one PotionTypes and the registry give. */
    public static PotionType mcc$vanilla(String name) {
        return VANILLA.computeIfAbsent(name, n -> {
            PotionType t = new PotionType((String) null);
            t.effects = null;
            t.setRegistryName("minecraft", n);
            return t;
        });
    }

    /** The modern potion of this type, or null (the empty type, mod types that have no modern potion). */
    public net.minecraft.core.Holder<net.minecraft.world.item.alchemy.Potion> mcc$modern() {
        ResourceLocation name = getRegistryName();
        if (name == null) return null;
        var holder = net.minecraft.core.registries.BuiltInRegistries.POTION.getHolder(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.POTION, name.mcc$modern()));
        return holder.isPresent() ? holder.get() : null;
    }

    /** The legacy type of a modern potion: the vanilla type of that name or the registered mod type. */
    public static PotionType mcc$fromModern(net.minecraft.core.Holder<net.minecraft.world.item.alchemy.Potion> potion) {
        var key = potion.unwrapKey();
        if (key.isEmpty()) return null;
        var id = key.get().location();
        PotionType registered = Registries1122.POTION_TYPES.getValue(new ResourceLocation(id.getNamespace(), id.getPath())) instanceof PotionType t ? t : null;
        if (registered != null) return registered;
        return "minecraft".equals(id.getNamespace()) ? mcc$vanilla(id.getPath()) : null;
    }

    /** The type of that name; an unknown or empty name is the empty type, as 1.12's defaulted registry answered (never null). */
    public static PotionType getPotionTypeForName(String name) {
        PotionType t = name == null || name.isEmpty() ? null : REGISTRY.getObject(new ResourceLocation(name));
        return t != null ? t : mcc$vanilla("empty");
    }

    public String getNamePrefixed(String prefix) {
        if (baseName != null) return prefix + baseName;
        ResourceLocation name = REGISTRY.getNameForObject(this);
        if (name == null) name = getRegistryName();
        return prefix + (name == null ? "empty" : name.getPath());
    }

    public synchronized List<PotionEffect> getEffects() {
        if (effects == null) {
            ImmutableList.Builder<PotionEffect> out = ImmutableList.builder();
            var modern = mcc$modern();
            if (modern != null) {
                for (var e : modern.value().getEffects()) {
                    PotionEffect legacy = PotionEffect.mcc$fromModern(e);
                    if (legacy != null) out.add(legacy);
                }
            }
            effects = out.build();
        }
        return effects;
    }

    public static void registerPotionTypes() {
        // the vanilla types are entries of the registry already
    }

    /**
     * Gives a mod potion type its modern {@code Potion} entry (the advancement trigger and item NBT name potions by registry key).
     * Vanilla types already have theirs; the modern potion's effects are the type's effects.
     */
    public static void registerModern(PotionType type) {
        if (type == null) return;
        ResourceLocation name = type.getRegistryName();
        if (name == null || "minecraft".equals(name.getResourceDomain())) return;
        var id = name.mcc$modern();
        var registry = net.minecraft.core.registries.BuiltInRegistries.POTION;
        if (registry.containsKey(id)) return;
        try {
            java.util.List<net.minecraft.world.effect.MobEffectInstance> effects = new java.util.ArrayList<>();
            for (PotionEffect effect : type.getEffects()) {
                if (effect == null || effect.getPotion() == null) continue;
                var holder = dev.modding.legacyconnector.v1_12_2.entity.Effects1122.holder(effect.getPotion());
                if (holder == null) continue;
                effects.add(new net.minecraft.world.effect.MobEffectInstance(holder.value(), effect.getDuration(), effect.getAmplifier(),
                        effect.getIsAmbient(), effect.doesShowParticles()));
            }
            var effectArray = effects.toArray(new net.minecraft.world.effect.MobEffectInstance[0]);
            String modernBaseName = type.baseName == null ? null : sanitizePotionName(type.baseName);
            var modern = modernBaseName != null
                    ? new net.minecraft.world.item.alchemy.Potion(modernBaseName, effectArray)
                    : new net.minecraft.world.item.alchemy.Potion(effectArray);
            dev.modding.legacyconnector.core.registry.LegacyRegistrar.register(registry, id, modern);
            if (type.baseName != null && !type.baseName.equals(modernBaseName)) {
                String orig = type.baseName;
                for (String kind : new String[]{"potion.effect.", "splash_potion.effect.", "lingering_potion.effect.", "tipped_arrow.effect."}) {
                    String legacyKey = kind + orig;
                    dev.modding.legacyconnector.v1_7_10.bridge.LegacyLang.alias("item.minecraft." + kind + modernBaseName,
                            () -> java.util.List.of(legacyKey));
                }
            }
        } catch (RuntimeException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/Potions").warn("Potion type {} could not become a modern potion: {}", name, e.toString());
        }
    }

    /** Makes a 1.12.2 PotionType baseName safe for 1.20.1 ResourceLocation paths (e.g. JEI's TippedArrowRecipe). */
    private static String sanitizePotionName(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = Character.toLowerCase(name.charAt(i));
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '/' || c == '.' || c == '_' || c == '-') {
                sb.append(c);
            } else {
                sb.append('.');
            }
        }
        return sb.toString();
    }

    protected static void registerPotionType(String name, PotionType type) {
        if (type.getRegistryName() == null) type.setRegistryName(new ResourceLocation(name));
        Registries1122.POTION_TYPES.register(type);
    }

    public boolean hasInstantEffect() {
        for (PotionEffect e : getEffects()) if (e.getPotion() != null && e.getPotion().isInstant()) return true;
        return false;
    }
}
