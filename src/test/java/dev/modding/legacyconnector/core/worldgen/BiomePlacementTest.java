package dev.modding.legacyconnector.core.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.datafixers.util.Pair;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import org.junit.jupiter.api.Test;

class BiomePlacementTest {
    static {
        try {
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (Throwable ignored) {
            // Forge's Bootstrap also initialises NetworkHooks, which needs FML; the registries are bootstrapped before that.
        }
    }

    private static final ResourceKey<net.minecraft.core.Registry<Biome>> BIOME_REGISTRY =
            ResourceKey.createRegistryKey(new ResourceLocation("minecraft", "biome"));
    private static final ResourceKey<Biome> PLAINS =
            ResourceKey.create(BIOME_REGISTRY, new ResourceLocation("minecraft", "plains"));
    private static final ResourceKey<Biome> FOREST =
            ResourceKey.create(BIOME_REGISTRY, new ResourceLocation("minecraft", "forest"));
    private static final ResourceKey<Biome> LEGACY_PLAINS =
            ResourceKey.create(BIOME_REGISTRY, new ResourceLocation("test", "legacy_plains"));

    private static Climate.ParameterPoint point(long humidityMin, long humidityMax) {
        Climate.Parameter zero = new Climate.Parameter(0, 0);
        return new Climate.ParameterPoint(zero, new Climate.Parameter(humidityMin, humidityMax),
                zero, zero, zero, zero, 0L);
    }

    private static List<Pair<Climate.ParameterPoint, String>> base() {
        return List.of(
                Pair.of(point(-100, 100), "minecraft:plains"),
                Pair.of(point(-100, 100), "minecraft:forest"));
    }

    private static Map<String, ResourceKey<Biome>> keyMap() {
        return Map.of("minecraft:plains", PLAINS, "minecraft:forest", FOREST);
    }

    @Test
    void overlaysLegacyBiomeOnItsAnalogAndPreservesUnrelatedEntries() {
        List<Pair<Climate.ParameterPoint, String>> base = base();
        var blended = BiomePlacement.blend(base, List.of(new BiomePlacement.Entry(LEGACY_PLAINS, PLAINS, 10)),
                keyMap()::get, key -> key.location().toString(), 1.0);

        assertEquals(4, blended.size());
        assertEquals(2, blended.stream().filter(p -> p.getSecond().equals("minecraft:plains")).count());
        assertEquals(1, blended.stream().filter(p -> p.getSecond().equals("test:legacy_plains")).count());
        assertSame(base.get(1), blended.get(3), "unrelated biome entries should be preserved without rewriting");
        assertEquals("minecraft:forest", blended.get(3).getSecond());
    }

    @Test
    void zeroFrequencyLeavesTheNativeClimateListUnchanged() {
        List<Pair<Climate.ParameterPoint, String>> base = base();
        var blended = BiomePlacement.blend(base, List.of(new BiomePlacement.Entry(LEGACY_PLAINS, PLAINS, 10)),
                keyMap()::get, key -> key.location().toString(), 0.0);

        assertEquals(base, blended);
        assertSame(base.get(0), blended.get(0));
        assertSame(base.get(1), blended.get(1));
    }

    @Test
    void narrowClimateIntervalsRemainUntouchedWhenTheyCannotBeSplitSafely() {
        var narrow = List.of(Pair.of(point(0, 2), "minecraft:plains"));
        var blended = BiomePlacement.blend(narrow, List.of(new BiomePlacement.Entry(LEGACY_PLAINS, PLAINS, 10)),
                keyMap()::get, key -> key.location().toString(), 1.0);

        assertEquals(narrow, blended);
        assertSame(narrow.get(0), blended.get(0));
        assertTrue(blended.stream().noneMatch(p -> p.getSecond().equals("test:legacy_plains")));
    }

    @Test
    void regionsGiveEveryBiomeOfAnAnalogWholeParameterPoints() {
        var a = ResourceKey.create(BIOME_REGISTRY, new ResourceLocation("test", "a"));
        var b = ResourceKey.create(BIOME_REGISTRY, new ResourceLocation("test", "b"));
        var entries = List.of(new BiomePlacement.Entry(a, PLAINS, 10), new BiomePlacement.Entry(b, PLAINS, 10));
        int count = BiomePlacement.regionCount(entries);
        assertEquals(2, count);
        var seen = new java.util.HashSet<String>();
        for (int i = 0; i < count; i++) {
            var region = BiomePlacement.region(base(), entries, i, count, keyMap()::get, key -> key.location().toString(), 1.0);
            assertEquals(2, region.size());
            assertEquals(base().get(0).getFirst(), region.get(0).getFirst(), "climate intervals are not cut");
            assertEquals("minecraft:forest", region.get(1).getSecond());
            seen.add(region.get(0).getSecond());
        }
        assertEquals(java.util.Set.of("test:a", "test:b"), seen);
    }

    private static Climate.ParameterPoint eroded(long erosionMin, long erosionMax) {
        Climate.Parameter zero = new Climate.Parameter(0, 0);
        return new Climate.ParameterPoint(zero, new Climate.Parameter(-100, 100), zero, new Climate.Parameter(erosionMin, erosionMax), zero, zero, 0L);
    }

    /** Loss row 103: a legacy biome's hill variant takes the biome's points on hilly terrain (erosion bands 1 and 2), the biome keeps the rest. */
    @Test
    void aHillVariantTakesTheHillyPointsOfItsBiome() {
        var hill = ResourceKey.create(BIOME_REGISTRY, new ResourceLocation("test", "legacy_hills"));
        List<Pair<Climate.ParameterPoint, String>> base = List.of(
                Pair.of(eroded(-7800, -3750), "minecraft:plains"),  // band 1
                Pair.of(eroded(-3750, -2225), "minecraft:plains"),  // band 2
                Pair.of(eroded(-10000, -7800), "minecraft:plains"), // band 0: peaks
                Pair.of(eroded(500, 4500), "minecraft:plains"));    // band 4: flat
        var entries = List.of(new BiomePlacement.Entry(LEGACY_PLAINS, PLAINS, 10).withHill(hill));
        var region = BiomePlacement.region(base, entries, 0, 1, keyMap()::get, key -> key.location().toString(), 1.0);
        assertEquals(List.of("test:legacy_hills", "test:legacy_hills", "test:legacy_plains", "test:legacy_plains"),
                region.stream().map(Pair::getSecond).toList());
        var plain = BiomePlacement.region(base, List.of(new BiomePlacement.Entry(LEGACY_PLAINS, PLAINS, 10)), 0, 1, keyMap()::get,
                key -> key.location().toString(), 1.0);
        assertTrue(plain.stream().allMatch(p -> p.getSecond().equals("test:legacy_plains")), "no variant: the biome keeps every point");
        // the safety-net overlay: the biome's humidity pieces on hilly points are the variant's
        var blended = BiomePlacement.blend(base, entries, keyMap()::get, key -> key.location().toString(), 1.0);
        assertEquals(2, blended.stream().filter(p -> p.getSecond().equals("test:legacy_hills")).count());
        assertEquals(2, blended.stream().filter(p -> p.getSecond().equals("test:legacy_plains")).count());
    }

    /** Flat legacy biomes stay out of hilly climate points (#339). */
    @Test
    void aFlatLegacyBiomeTakesOnlyFlatTerrainPoints() {
        var flat = ResourceKey.create(BIOME_REGISTRY, new ResourceLocation("test", "legacy_city"));
        Climate.Parameter zero = new Climate.Parameter(0, 0);
        Climate.Parameter inland = new Climate.Parameter(300, 10000);
        List<Pair<Climate.ParameterPoint, String>> base = List.of(
                Pair.of(new Climate.ParameterPoint(zero, new Climate.Parameter(-100, 100), inland, new Climate.Parameter(-10000, -7800), zero, zero, 0L), "minecraft:plains"),
                Pair.of(new Climate.ParameterPoint(zero, new Climate.Parameter(-100, 100), inland, new Climate.Parameter(500, 4500), zero, zero, 0L), "minecraft:plains"));
        var entries = List.of(new BiomePlacement.Entry(flat, PLAINS, 10, true));
        var region = BiomePlacement.region(base, entries, 0, 1, keyMap()::get, key -> key.location().toString(), 1.0);
        assertEquals(List.of("minecraft:plains", "test:legacy_city"), region.stream().map(Pair::getSecond).toList());
        var blended = BiomePlacement.blend(base, entries, keyMap()::get, key -> key.location().toString(), 1.0);
        assertEquals(1, blended.stream().filter(p -> p.getSecond().equals("test:legacy_city")).count());
    }
}
