package dev.modding.legacyconnector.core.worldgen;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraftforge.fml.ModList;
import dev.modding.legacyconnector.mixin.MultiNoiseBiomeSourceAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Places legacy mod biomes in the overworld by sharing the climate points of their vanilla analogs. TerraBlender is the optional
 * preferred placement path when installed: the biomes join its overworld layout as regions; without TerraBlender (or when the
 * region registration itself fails), the connector-owned multi-noise overlay below places them directly.
 * Each legacy biome is modelled on a vanilla land biome (its "analog", chosen by the legacy family from the
 * legacy climate and type tags) and takes a share of that biome's parameter points, split along the humidity axis in
 * proportion to its legacy weight.
 * The regions use the same weighting algorithm as the safety-net overlay, which transforms the current overworld multi-noise
 * parameter list in place.
 */
public final class BiomePlacement {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector/Biomes");

    /**
     * A legacy biome, the vanilla biome whose climate points it shares, its legacy generation weight (> 0), and its hill variant or null (1.16's hills
     * layer turned the inside of a biome's areas into its hill variant; here the variant takes the biome's points on hilly terrain, {@link #hillyTerrain}).
     */
    public record Entry(ResourceKey<Biome> biome, ResourceKey<Biome> analog, int weight, boolean flat, ResourceKey<Biome> hill) {
        public Entry(ResourceKey<Biome> biome, ResourceKey<Biome> analog, int weight) {
            this(biome, analog, weight, false);
        }

        public Entry(ResourceKey<Biome> biome, ResourceKey<Biome> analog, int weight, boolean flat) {
            this(biome, analog, weight, flat, null);
        }

        /** This entry with a hill variant ({@code null}: none). */
        public Entry withHill(ResourceKey<Biome> variant) {
            return new Entry(biome, analog, weight, flat, variant);
        }
    }

    /** Erosion of vanilla's hilly bands 1 and 2 (-0.78 to -0.2225, quantised): rolling hills to steep slopes, below the peaks of band 0. */
    public static final long HILL_EROSION_MIN = -7800L;
    public static final long HILL_EROSION_MAX = -2225L;

    /**
     * Whether a point lies on hilly terrain (its erosion inside vanilla's bands 1 and 2): there a legacy biome's hill variant takes the point. 1.21's
     * terrain follows the climate point, so the variant gets the hills 1.16 gave it, as a flat biome gets flat ground ({@link #flatTerrain}).
     */
    static boolean hillyTerrain(Climate.ParameterPoint p) {
        return p.erosion().min() >= HILL_EROSION_MIN && p.erosion().max() <= HILL_EROSION_MAX;
    }

    /** A placed entry's biome, or its hill variant where the point is hilly. */
    private static ResourceKey<Biome> onTerrain(Entry e, Climate.ParameterPoint p) {
        return e.hill() != null && hillyTerrain(p) ? e.hill() : e.biome();
    }

    /**
     * A legacy biome with (almost) no relief (root height near sea level, height variation <= 0.1) only takes the analog's points where
     * the modern terrain is flat as well: erosion from 0.05 up (vanilla's erosion bands 4-6, where the terrain spline gives rolling
     * to flat ground). The terrain of 1.21 comes from the climate point, not from the biome, so this is how a legacy biome's own
     * height is honoured; elsewhere the analog keeps the point. Without it a flat "city" biome sat on windswept analog hills and
     * its generator's buildings sank into the mountains (#339).
     */
    public static final long FLAT_EROSION_MIN = 500L; // 0.05 * 10000 (Climate.Parameter quantisation)

    /** Continentalness from 0.03 up (vanilla's mid-inland and far-inland bands): above the sea, not coast, near-inland or ocean floor (a flat city under water, #339). */
    public static final long FLAT_CONTINENTALNESS_MIN = 300L;

    private static boolean flatTerrain(Climate.ParameterPoint p) {
        return p.erosion().min() >= FLAT_EROSION_MIN && p.continentalness().min() >= FLAT_CONTINENTALNESS_MIN;
    }

    private static boolean terrainAllows(Entry e, Climate.ParameterPoint p) {
        return !e.flat() || flatTerrain(p);
    }

    private static final java.util.List<Supplier<List<Entry>>> suppliers = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static boolean terraBlenderRegistered;
    private static volatile MultiNoiseBiomeSource nativeSource;
    private static volatile Climate.ParameterList<Holder<Biome>> nativeParameters;

    private BiomePlacement() {}

    /** Installed by a legacy family once its biomes and their weights are known (after postInit). */
    public static synchronized void setEntries(Supplier<List<Entry>> supplier) {
        if (!suppliers.contains(supplier)) suppliers.add(supplier); // each legacy version adds its own source; entries() concatenates them
    }

    /** The legacy biomes to place in the overworld (empty when there are none or they cannot be read). */
    public static List<Entry> entries() {
        try {
            List<Entry> all = new java.util.ArrayList<>();
            for (Supplier<List<Entry>> supplier : suppliers) {
                List<Entry> list = supplier.get();
                if (list != null) all.addAll(list);
            }
            return all;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Legacy biome placement data could not be read: {}", e.toString());
            return List.of();
        }
    }

    private static boolean commonSetupDone;

    /**
     * TerraBlender's regions may only be registered from common setup (enqueued work): touching {@code terrablender.api.Regions}
     * earlier runs its static setup before TerraBlender's config is loaded, which fails and breaks the class for every mod (the
     * legacy biomes registered it right after legacy loading, during the registry events, and VanillaBackport crashed in ATM10).
     */
    public static void onCommonSetup(net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            synchronized (BiomePlacement.class) {
                commonSetupDone = true;
            }
            registerTerraBlender();
            if (dev.modding.legacyconnector.core.NativeMods.isLoaded("terrablender")) {
                try {
                    // looked up by name, as the region: 1.16 biomes' own surface builders in the overworld
                    Class.forName("dev.modding.legacyconnector.compat.terrablender.LegacySurfaceRules", true, BiomePlacement.class.getClassLoader())
                            .getMethod("register").invoke(null);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    LOG.warn("1.16 surface builders could not join the overworld's surface rules: {}", e.toString());
                }
            }
        });
    }

    /** Registers the TerraBlender regions when TerraBlender is installed. */
    public static synchronized void registerTerraBlender() {
        if (terraBlenderRegistered || !commonSetupDone || !dev.modding.legacyconnector.core.NativeMods.isLoaded("terrablender")) return;
        List<Entry> list = entries();
        if (list.isEmpty() || dev.modding.legacyconnector.core.LegacyConfig.legacyBiomeFrequency() <= 0) return;
        int total = 0;
        for (Entry e : list) total += e.weight();
        // TerraBlender's vanilla region has weight 10 by default: legacy biomes of total weight 30 make a region as common as it.
        int weight = Math.max(1, Math.min(12, Math.round((float) (total / 3.0F * dev.modding.legacyconnector.core.LegacyConfig.legacyBiomeFrequency()))));
        // One region per biome of the most crowded analog (a region's weight is at least 1, so many regions may add up to more).
        int regions = regionCount(list);
        weight = Math.max(weight, regions);
        try {
            // The bridge class is looked up by name so a failure to link TerraBlender's API is caught here instead of failing the mod.
            Class<?> region = Class.forName("dev.modding.legacyconnector.compat.terrablender.LegacyRegion", true,
                    BiomePlacement.class.getClassLoader());
            for (int i = 0; i < regions; i++) {
                region.getMethod("register", int.class, int.class, int.class)
                        .invoke(null, i, regions, weight / regions + (i < weight % regions ? 1 : 0));
                terraBlenderRegistered = true;
            }
            LOG.info("Legacy biomes: TerraBlender region registered (total weight {}, {} biome(s) over {} region(s))", weight, list.size(), regions);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOG.warn("TerraBlender regions could not be registered; the safety-net biome overlay will be used: {}", e.toString());
        }
    }

    public static boolean hasTerraBlenderRegion() {
        return terraBlenderRegistered;
    }

    /**
     * Installs a connector-owned climate overlay on the actual overworld multi-noise source. The source's current entries are the
     * base, so changes already made by other mods are retained. The custom legacy-world-type source uses its own layer stack and
     * must not be bound here.
     */
    public static synchronized boolean bindNative(MinecraftServer server, MultiNoiseBiomeSource source) {
        nativeSource = null;
        nativeParameters = null;
        if (terraBlenderRegistered || source == null) return false;

        double frequency = dev.modding.legacyconnector.core.LegacyConfig.legacyBiomeFrequency();
        List<Entry> available = entries();
        if (frequency <= 0 || available.isEmpty()) return false;

        Registry<Biome> registry = server.registryAccess().registryOrThrow(Registries.BIOME);
        List<Entry> valid = available.stream()
                .filter(e -> registry.containsKey(e.biome()) && registry.containsKey(e.analog()))
                .map(e -> e.hill() == null || registry.containsKey(e.hill()) ? e : e.withHill(null))
                .toList();
        if (valid.isEmpty()) {
            LOG.info("Legacy biome placement: no registered biome/analog pairs are available for the native overworld source");
            return false;
        }

        try {
            Climate.ParameterList<Holder<Biome>> base =
                    ((MultiNoiseBiomeSourceAccessor) (Object) source).legacyconnector$parameters();
            List<Pair<Climate.ParameterPoint, Holder<Biome>>> blended = blend(
                    base.values(), valid,
                    holder -> holder.unwrapKey().orElse(null),
                    key -> registry.getHolder(key).orElseThrow(() -> new IllegalStateException("Missing biome holder " + key)),
                    frequency);
            nativeParameters = new Climate.ParameterList<>(blended);
            nativeSource = source;
            LOG.info("Legacy biomes: native overworld multi-noise overlay installed ({} biome(s), {} climate entries, frequency {})",
                    valid.size(), blended.size(), frequency);
            return true;
        } catch (RuntimeException | LinkageError e) {
            nativeParameters = null;
            nativeSource = null;
            LOG.error("Native legacy biome placement could not be installed; the original overworld biome source is preserved", e);
            return false;
        }
    }

    /** The replacement climate list is returned only for the exact source bound as this server's overworld. */
    public static Climate.ParameterList<Holder<Biome>> nativeParametersFor(MultiNoiseBiomeSource source) {
        return source == nativeSource ? nativeParameters : null;
    }

    public static synchronized void clearNative() {
        nativeSource = null;
        nativeParameters = null;
    }

    /** The vanilla overworld climate layout (parameter points to biome keys), independent of any registry. */
    public static List<Pair<Climate.ParameterPoint, ResourceKey<Biome>>> vanillaOverworld() {
        return MultiNoiseBiomeSourceParameterList.knownPresets().get(MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD).values();
    }

    /**
     * Weight the vanilla analog keeps in each of its parameter points: a vanilla biome is in two of Forge 1.7.10's
     * {@code BiomeManager} climate lists with weight 10 each, so a legacy biome of weight 10 takes a third of its analog's points.
     */
    public static final int ANALOG_WEIGHT = 20;

    /**
     * {@code base} with the points of every analog shared among the legacy biomes modelled on it. The humidity interval of each
     * such point is cut into consecutive pieces: the analog keeps {@code ANALOG_WEIGHT} parts, each legacy biome gets its weight
     * (times {@code frequency}) in parts, and the pieces alternate analog / legacy / analog / legacy... so two legacy biomes of
     * the same analog are never neighbours. Points of other biomes are kept as they are.
     */
    public static <T> List<Pair<Climate.ParameterPoint, T>> blend(List<Pair<Climate.ParameterPoint, T>> base, List<Entry> entries,
            Function<T, ResourceKey<Biome>> keyOf, Function<ResourceKey<Biome>, T> valueOf, double frequency) {
        Map<ResourceKey<Biome>, List<Entry>> byAnalog = new LinkedHashMap<>();
        entries.stream().sorted(Comparator.comparing(e -> e.biome().location()))
                .forEach(e -> byAnalog.computeIfAbsent(e.analog(), k -> new ArrayList<>()).add(e));
        Map<ResourceKey<Biome>, T> values = new HashMap<>();
        List<Pair<Climate.ParameterPoint, T>> out = new ArrayList<>(base.size() + entries.size() * 64);
        for (Pair<Climate.ParameterPoint, T> pair : base) {
            ResourceKey<Biome> key = keyOf.apply(pair.getSecond());
            List<Entry> group = key == null ? null : byAnalog.get(key);
            if (group == null || frequency <= 0) {
                out.add(pair);
                continue;
            }
            Climate.ParameterPoint p = pair.getFirst();
            group = group.stream().filter(e -> terrainAllows(e, p)).toList();
            if (group.isEmpty()) {
                out.add(pair);
                continue;
            }
            long min = p.humidity().min();
            long max = p.humidity().max();
            int n = group.size();
            if (max - min < 2L * n + 1) { // too narrow to cut: the analog keeps it
                out.add(pair);
                continue;
            }
            // the analog's weight is split into n+1 gaps around the legacy pieces
            double legacyTotal = 0;
            for (Entry e : group) legacyTotal += Math.max(1, e.weight()) * frequency;
            double gap = ANALOG_WEIGHT / (double) (n + 1);
            double total = legacyTotal + ANALOG_WEIGHT;
            long span = max - min;
            double cumulative = 0;
            long lo = min;
            for (int i = 0; i <= n; i++) {
                cumulative += gap;
                long hi = i == n ? max : Math.max(lo + 1, min + (long) (span * cumulative / total));
                out.add(Pair.of(withHumidity(p, lo, hi), pair.getSecond()));
                lo = hi;
                if (i == n) break;
                Entry e = group.get(i);
                cumulative += Math.max(1, e.weight()) * frequency;
                hi = Math.max(lo + 1, min + (long) (span * cumulative / total));
                if (hi > max) hi = max;
                out.add(Pair.of(withHumidity(p, lo, hi), values.computeIfAbsent(onTerrain(e, p), valueOf)));
                lo = hi;
            }
        }
        return out;
    }

    /** The most TerraBlender regions the legacy biomes are spread over (each holds a copy of the climate layout). */
    public static final int MAX_REGIONS = 16;

    /** How many TerraBlender regions the legacy biomes need: one per biome of the most crowded analog. */
    public static int regionCount(List<Entry> entries) {
        Map<ResourceKey<Biome>, Integer> sizes = new HashMap<>();
        int max = 1;
        for (Entry e : entries) max = Math.max(max, sizes.merge(e.analog(), 1, Integer::sum));
        return Math.min(MAX_REGIONS, max);
    }

    /**
     * {@code base} as one of {@code count} regions: all points of an analog go to ONE biome in it, so a legacy biome fills a whole
     * area instead of a slice of a climate interval (slices of the humidity axis show in the world as thin contour bands next to
     * each other). Over the regions each biome of an analog gets a number of regions in proportion to its weight (at least one);
     * the analog takes its own share ({@code ANALOG_WEIGHT}) of the regions that are left. With more biomes than regions a
     * region shares the analog's points among several biomes by erosion band.
     */
    public static <T> List<Pair<Climate.ParameterPoint, T>> region(List<Pair<Climate.ParameterPoint, T>> base, List<Entry> entries,
            int index, int count, Function<T, ResourceKey<Biome>> keyOf, Function<ResourceKey<Biome>, T> valueOf, double frequency) {
        if (frequency <= 0 || entries.isEmpty()) return base;
        Map<ResourceKey<Biome>, List<Entry>> byAnalog = new LinkedHashMap<>();
        entries.stream().sorted(Comparator.comparing(e -> e.biome().location()))
                .forEach(e -> byAnalog.computeIfAbsent(e.analog(), k -> new ArrayList<>()).add(e));
        Map<ResourceKey<Biome>, List<ResourceKey<Biome>>> chosen = new HashMap<>();
        java.util.Set<ResourceKey<Biome>> flatBiomes = new java.util.HashSet<>();
        Map<ResourceKey<Biome>, ResourceKey<Biome>> hills = new HashMap<>();
        for (Entry e : entries) {
            if (e.flat()) flatBiomes.add(e.biome());
            if (e.hill() != null) hills.put(e.biome(), e.hill());
        }
        int turn = 0; // analogs start at different regions, so one region is not "everyone's first biome"
        for (var group : byAnalog.entrySet()) {
            List<Entry> list = group.getValue();
            List<ResourceKey<Biome>> here = new ArrayList<>();
            if (list.size() > count) {
                for (int i = index; i < list.size(); i += count) here.add(list.get(i).biome());
            } else {
                ResourceKey<Biome> biome = slots(list, count, frequency).get((index + turn) % count);
                if (biome != null) here.add(biome); // null: the analog keeps its points in this region
            }
            chosen.put(group.getKey(), here);
            turn++;
        }
        Map<ResourceKey<Biome>, T> values = new HashMap<>();
        List<Pair<Climate.ParameterPoint, T>> out = new ArrayList<>(base.size());
        for (Pair<Climate.ParameterPoint, T> pair : base) {
            ResourceKey<Biome> key = keyOf.apply(pair.getSecond());
            List<ResourceKey<Biome>> here = key == null ? null : chosen.get(key);
            if (here == null || here.isEmpty()) {
                out.add(pair);
                continue;
            }
            Climate.Parameter erosion = pair.getFirst().erosion();
            int band = Math.floorMod(Long.hashCode(erosion.min() * 31 + erosion.max()), here.size());
            ResourceKey<Biome> pick = here.get(band);
            if (flatBiomes.contains(pick) && !flatTerrain(pair.getFirst())) { // relief here: a flat legacy biome stays out
                out.add(pair);
                continue;
            }
            ResourceKey<Biome> hill = hills.get(pick);
            if (hill != null && hillyTerrain(pair.getFirst())) pick = hill;
            out.add(Pair.of(pair.getFirst(), values.computeIfAbsent(pick, valueOf)));
        }
        return out;
    }

    /** {@code count} region slots of one analog ({@code null} = the analog itself): every legacy biome at least one, the rest by weight. */
    private static List<ResourceKey<Biome>> slots(List<Entry> list, int count, double frequency) {
        double[] weight = new double[list.size() + 1];
        int[] got = new int[list.size() + 1];
        weight[list.size()] = ANALOG_WEIGHT;
        for (int i = 0; i < list.size(); i++) {
            weight[i] = Math.max(1, list.get(i).weight()) * frequency;
            got[i] = 1;
        }
        for (int left = count - list.size(); left > 0; left--) {
            int best = 0;
            for (int i = 1; i < weight.length; i++) {
                if (weight[i] / (got[i] + 1) > weight[best] / (got[best] + 1)) best = i;
            }
            got[best]++;
        }
        // interleaved, so one biome's regions are spread over the indices
        List<ResourceKey<Biome>> slots = new ArrayList<>(count);
        for (int round = 0; slots.size() < count; round++) {
            for (int i = 0; i < got.length && slots.size() < count; i++) {
                if (got[i] > round) slots.add(i == list.size() ? null : list.get(i).biome());
            }
        }
        return slots;
    }

    private static Climate.ParameterPoint withHumidity(Climate.ParameterPoint p, long min, long max) {
        return new Climate.ParameterPoint(p.temperature(), new Climate.Parameter(min, max), p.continentalness(), p.erosion(), p.depth(),
                p.weirdness(), p.offset());
    }
}
