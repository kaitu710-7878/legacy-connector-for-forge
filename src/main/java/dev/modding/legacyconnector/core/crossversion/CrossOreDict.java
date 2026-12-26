package dev.modding.legacyconnector.core.crossversion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * One ore dictionary for every legacy version. Each version keeps its own registrations (mods read and even edit those lists); a lookup in one
 * version also returns what the other versions registered under the name, as the looking version's stacks. A 1.12.2 machine asking for
 * {@code ingotCopper} gets a 1.7.10 mod's copper ingot, and a 1.7.10 mod asking for the names of a 1.12.2 ingot gets them, from the first
 * registration on: the modern tags the registrations are also exported to only exist once data packs load.
 * <p>
 * Registrations travel as modern stacks: {@link Entry#wildcard} stands for the version's any-metadata value, which each version puts back.
 */
public final class CrossOreDict {
    /** One registration as a modern stack; {@code wildcard} when it was registered for any metadata. */
    public record Entry(net.minecraft.world.item.ItemStack stack, boolean wildcard) {}

    private record Source(String family, java.util.function.BooleanSupplier active, Supplier<Map<String, ? extends List<?>>> registrations, java.util.function.Function<Object, Entry> toEntry) {}

    private static final class Snapshot {
        int stamp = -1;
        long builtAt;
        boolean incomplete;
        Map<String, List<Entry>> byName = Map.of();
        Map<net.minecraft.world.item.Item, Set<String>> byItem = Map.of();
        int entryCount = -1;
    }

    private static final List<Source> SOURCES = new CopyOnWriteArrayList<>();
    private static final Map<String, AtomicInteger> STAMPS = new ConcurrentHashMap<>();
    private static final Map<String, Snapshot> SNAPSHOTS = new ConcurrentHashMap<>();
    /** Counts every change any version's ore dictionary made, and every retried snapshot that came out different (see {@link #stamp}). */
    private static final AtomicInteger ALL = new AtomicInteger();
    /** How long a snapshot with stacks that did not convert yet (items registered later) is kept before trying again. */
    private static final long RETRY_MS = 2000;

    private CrossOreDict() {}

    /**
     * Registers a version's ore dictionary.
     *
     * @param active        whether the version has mods loaded (asked on every lookup: a pack without 1.7.10 mods never starts its ore dictionary)
     * @param registrations the version's live registrations by name (legacy stacks)
     * @param toEntry       one legacy stack as an {@link Entry}, or null when it cannot be converted yet
     */
    public static void register(String family, java.util.function.BooleanSupplier active, Supplier<Map<String, ? extends List<?>>> registrations,
            java.util.function.Function<Object, Entry> toEntry) {
        SOURCES.add(new Source(family, active, registrations, toEntry));
        SHARED.clear(); // a source arriving can change a family's answer
    }

    /** Called by a version's registerOre: the other versions see the new entry on their next lookup. */
    public static void changed(String family) {
        STAMPS.computeIfAbsent(family, f -> new AtomicInteger()).incrementAndGet();
        ALL.incrementAndGet();
    }

    /**
     * A number that grows whenever what a lookup could return may have changed: a registration in any version, or a snapshot that, built
     * again for stacks that could not be converted before, came out with a different number of entries. Callers that keep resolved ore
     * lists compare it to know when to resolve them again.
     */
    public static int stamp() {
        return ALL.get();
    }

    /** Answers of {@link #shared}, invalidated by {@link #register} (asked on every ore lookup; JEI reloads walk thousands). */
    private static final java.util.concurrent.ConcurrentHashMap<String, Boolean> SHARED = new java.util.concurrent.ConcurrentHashMap<>();

    /** True when another version than {@code family} has an ore dictionary (lookups need not ask otherwise). */
    public static boolean shared(String family) {
        if (!CrossVersion.enabled()) return false;
        CrossVersion.installAll();
        return SHARED.computeIfAbsent(family, f -> {
            for (Source s : SOURCES) if (!s.family.equals(f) && s.active.getAsBoolean()) return true;
            return false;
        });
    }

    /** What the other versions registered under {@code name}. */
    public static List<Entry> foreign(String family, String name) {
        List<Entry> out = new ArrayList<>();
        for (Source s : sources(family)) {
            List<Entry> list = snapshot(s).byName.get(name);
            if (list != null) out.addAll(list);
        }
        return out;
    }

    /** The names the other versions registered. */
    public static Set<String> foreignNames(String family) {
        Set<String> out = new LinkedHashSet<>();
        for (Source s : sources(family)) out.addAll(snapshot(s).byName.keySet());
        return out;
    }

    /** The names the other versions registered a modern item under (at any metadata). */
    public static Set<String> foreignNamesOf(String family, net.minecraft.world.item.Item item) {
        Set<String> out = new LinkedHashSet<>();
        if (item == null) return out;
        for (Source s : sources(family)) {
            Set<String> names = snapshot(s).byItem.get(item);
            if (names != null) out.addAll(names);
        }
        return out;
    }

    private static List<Source> sources(String family) {
        CrossVersion.installAll();
        List<Source> out = new ArrayList<>();
        for (Source s : SOURCES) if (!s.family.equals(family) && s.active.getAsBoolean()) out.add(s);
        return out;
    }

    private static Snapshot snapshot(Source s) {
        Snapshot snap = SNAPSHOTS.computeIfAbsent(s.family, f -> new Snapshot());
        int stamp = STAMPS.computeIfAbsent(s.family, f -> new AtomicInteger()).get();
        synchronized (snap) {
            if (snap.stamp == stamp && !(snap.incomplete && System.currentTimeMillis() - snap.builtAt > RETRY_MS)) return snap;
            Map<String, List<Entry>> byName = new HashMap<>();
            Map<net.minecraft.world.item.Item, Set<String>> byItem = new HashMap<>();
            boolean incomplete = false;
            boolean retry = snap.stamp == stamp;
            int count = 0;
            Map<String, ? extends List<?>> regs;
            try {
                regs = s.registrations.get();
            } catch (RuntimeException | LinkageError e) {
                regs = Map.of();
                incomplete = true;
            }
            for (var e : regs.entrySet()) {
                List<Entry> entries = new ArrayList<>();
                for (Object legacy : new ArrayList<>(e.getValue())) {
                    Entry entry;
                    try {
                        entry = legacy == null ? null : s.toEntry.apply(legacy);
                    } catch (RuntimeException | LinkageError ex) {
                        entry = null;
                    }
                    if (entry == null || entry.stack == null || entry.stack.isEmpty()) {
                        incomplete = true;
                        continue;
                    }
                    entries.add(entry);
                    count++;
                    byItem.computeIfAbsent(entry.stack.getItem(), k -> new LinkedHashSet<>()).add(e.getKey());
                }
                if (!entries.isEmpty()) byName.put(e.getKey(), entries);
            }
            snap.byName = byName;
            snap.byItem = byItem;
            snap.stamp = stamp;
            snap.incomplete = incomplete;
            snap.builtAt = System.currentTimeMillis();
            if (retry && count != snap.entryCount) ALL.incrementAndGet();
            snap.entryCount = count;
            return snap;
        }
    }
}
