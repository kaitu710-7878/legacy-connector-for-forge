package dev.modding.legacyconnector.core;

import com.mojang.serialization.Dynamic;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The dimensions a world's level.dat lists. The game does not open a world, not even in safe mode, when the type of one of them is gone, and a
 * legacy mod's dimension goes when the mod fails to load or its dimension gets another name. Such an entry is left out: the dimensions of the
 * mods that are there come from the generated data pack anyway. No file of the dimension is touched.
 *
 * <p>The same goes for the biomes a legacy dimension lists: one that is gone (a mod's biome another mod's id took) made the whole world unreadable.
 */
public final class SavedDimensions {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/Dimensions");

    private SavedDimensions() {}

    /** {@code settings}: the world's WorldGenSettings, about to be decoded. */
    public static Dynamic<?> withoutMissing(Dynamic<?> settings) {
        if (!(settings.getOps() instanceof RegistryOps<?> ops)) return settings;
        var types = ops.getter(Registries.DIMENSION_TYPE).orElse(null);
        if (types == null) return settings;
        Set<String> legacy = new HashSet<>(Set.of("legacyconnector"));
        for (LegacyModRecord record : LegacyMods.all()) {
            legacy.add(record.modernId);
            if (record.legacyId != null) legacy.add(record.legacyId.toLowerCase(Locale.ROOT));
        }
        Dynamic<?> result = without(settings, legacy, type -> types.get(ResourceKey.create(Registries.DIMENSION_TYPE, type)).isPresent());
        var biomes = ops.getter(Registries.BIOME).orElse(null);
        if (biomes == null) return result;
        return withoutBiomes(result, legacy, biome -> biomes.get(ResourceKey.create(Registries.BIOME, biome)).isPresent());
    }

    static Dynamic<?> withoutBiomes(Dynamic<?> settings, Set<String> legacy, Predicate<ResourceLocation> biomeExists) {
        Set<String> gone = new java.util.TreeSet<>();
        Dynamic<?> result = settings.update("dimensions", dimensions -> dimensions.updateMapValues(entry -> entry.mapSecond(stem ->
                stem.update("generator", generator -> generator.update("biome_source", source -> {
                    // a legacy biome source (the connector's own) lists every legacy biome, including those of mods that are not loaded now
                    boolean legacySource = source.get("type").asString("").startsWith("legacyconnector:");
                    return source.update("biomes", biomes -> {
                        var listed = biomes.asStreamOpt().result().orElse(null);
                        if (listed == null) return biomes; // one biome or a tag
                        return biomes.createList(listed.filter(biome -> {
                            ResourceLocation name = ResourceLocation.tryParse(biome.asString(""));
                            if (name == null || (!legacySource && !legacy.contains(name.getNamespace())) || biomeExists.test(name)) return true;
                            gone.add(name.toString());
                            return false;
                        }).map(biome -> (Dynamic<?>) biome));
                    });
                })))));
        if (gone.isEmpty()) return settings;
        LOG.warn("The world's dimensions list {} biome(s) of legacy mods that do not exist now; it opens without them: {}", gone.size(), gone);
        return result;
    }

    static Dynamic<?> without(Dynamic<?> settings, Set<String> legacy, Predicate<ResourceLocation> typeExists) {
        List<String> gone = new ArrayList<>();
        settings.get("dimensions").orElseEmptyMap().getMapValues().result().ifPresent(map -> map.forEach((key, stem) -> {
            ResourceLocation name = ResourceLocation.tryParse(key.asString(""));
            ResourceLocation type = ResourceLocation.tryParse(stem.get("type").asString(""));
            if (name == null || type == null || type.getPath().isEmpty()) return; // a type written out in place needs no registry
            if (legacy.contains(name.getNamespace()) && legacy.contains(type.getNamespace()) && !typeExists.test(type)) gone.add(name.toString());
        }));
        if (gone.isEmpty()) return settings;
        LOG.warn("The world lists {} dimension(s) of legacy mods that do not exist now (renamed, or their mod did not load); it opens without them: {}",
                gone.size(), gone);
        return settings.update("dimensions", dimensions -> {
            Dynamic<?> rest = dimensions;
            for (String name : gone) rest = rest.remove(name);
            return rest;
        });
    }
}
