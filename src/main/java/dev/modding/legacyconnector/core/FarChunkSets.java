package dev.modding.legacyconnector.core;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The chunks each player of one level has beyond its own view, without the game: which are held, sent and forgotten, and when. Two kinds, a chunk may be
 * both: tracked ones (1.16) stay until they are untracked, watched ones (1.7.10 to 1.12) also end when the chunk leaves the player's view. A watched chunk
 * is held loaded for each of its watchers, from {@link #watch} to the end of the watch, whichever way that comes. {@link ExtraChunkTracking} is the game's side; server thread only.
 */
public final class FarChunkSets<P> {
    /** What the sets ask of the game. {@code forget} may call {@link #leftView} again, as the game's own drop does. */
    public interface Game<P> {
        boolean inView(P player, long pos);

        /** The player is on its way out of the level, or out already: a watch would never end. */
        boolean gone(P player);

        /** Takes the player's ticket that keeps the chunk loaded. */
        void hold(P player, long pos);

        /** Gives it back. */
        void free(P player, long pos);

        /** Tells the client to keep the chunk outside its range, or no longer. */
        void tell(P player, long pos, boolean keep);

        /** Sends the chunk if it is ready; else {@link #ready} does when it is. */
        void send(P player, long pos);

        void forget(P player, long pos);
    }

    private final Game<P> game;
    private final Map<P, LongSet> tracked = new WeakHashMap<>();
    private final Map<P, LongSet> watched = new WeakHashMap<>();
    private volatile boolean anyWatched;

    public FarChunkSets(Game<P> game) {
        this.game = game;
    }

    /** Lock-free check for hot paths ({@code ChunkMap.getPlayers}) when no far chunks are being watched. */
    public boolean hasWatched() {
        return anyWatched;
    }

    /**
     * Thread-safe lookup for {@code ChunkMap.getPlayers}, which FastChunkGen / HariEntity may invoke from worker threads
     * while the server thread updates watches. Returns an expanded copy of {@code current} or {@code null} if unchanged.
     */
    public synchronized java.util.List<P> appendWatchers(long pos, java.util.List<P> current) {
        if (!anyWatched) return null;
        java.util.List<P> expanded = null;
        for (var entry : watched.entrySet()) {
            if (!entry.getValue().contains(pos) || current.contains(entry.getKey())) continue;
            if (expanded == null) expanded = new ArrayList<>(current);
            expanded.add(entry.getKey());
        }
        return expanded;
    }

    synchronized void track(P player, long pos) {
        if (add(tracked, player, pos) && !game.inView(player, pos)) game.send(player, pos);
    }

    synchronized void untrack(P player, long pos) {
        if (remove(tracked, player, pos)) forgetUnlessKept(player, pos);
    }

    synchronized void watch(P player, long pos) {
        if (game.gone(player) || game.inView(player, pos) || !add(watched, player, pos)) return;
        anyWatched = true;
        game.hold(player, pos);
        game.tell(player, pos, true);
        game.send(player, pos);
    }

    synchronized void unwatch(P player, long pos) {
        if (endWatch(player, pos)) forgetUnlessKept(player, pos);
    }

    /** The game takes a chunk of the view from the player: a watch ends with it. Whether the client keeps the chunk all the same. */
    synchronized boolean leftView(P player, long pos) {
        endWatch(player, pos);
        return contains(player, pos);
    }

    /** The player leaves the level (logout, other level, respawn): nothing stays. */
    synchronized void leave(P player) {
        LongSet all = new LongOpenHashSet();
        LongSet set = watched.get(player);
        if (set != null) {
            all.addAll(set);
            for (long pos : set.toLongArray()) endWatch(player, pos);
        }
        set = tracked.remove(player);
        if (set != null) all.addAll(set);
        for (long pos : all.toLongArray()) forgetUnlessKept(player, pos);
    }

    /** A thread-safe snapshot of the watched chunks per player. */
    public synchronized Map<P, LongSet> watched() {
        if (watched.isEmpty()) return Map.of();
        Map<P, LongSet> snapshot = new java.util.LinkedHashMap<>(watched.size());
        for (var e : watched.entrySet()) {
            snapshot.put(e.getKey(), it.unimi.dsi.fastutil.longs.LongSets.unmodifiable(new LongOpenHashSet(e.getValue())));
        }
        return Collections.unmodifiableMap(snapshot);
    }

    /** A chunk became ready to send: it goes to the players watching it from outside their view (the game sends it to the others). */
    synchronized void ready(long pos) {
        if (watched.isEmpty()) return;
        for (P player : new ArrayList<>(watched.keySet())) {
            if (contains(watched, player, pos) && !game.inView(player, pos)) game.send(player, pos);
        }
    }

    synchronized boolean contains(P player, long pos) {
        return contains(tracked, player, pos) || contains(watched, player, pos);
    }

    private boolean endWatch(P player, long pos) {
        if (!remove(watched, player, pos)) return false;
        anyWatched = !watched.isEmpty();
        game.free(player, pos);
        game.tell(player, pos, false);
        return true;
    }

    private void forgetUnlessKept(P player, long pos) {
        if (!contains(player, pos) && !game.inView(player, pos)) game.forget(player, pos);
    }

    private static <P> boolean contains(Map<P, LongSet> sets, P player, long pos) {
        LongSet set = sets.get(player);
        return set != null && set.contains(pos);
    }

    private static <P> boolean add(Map<P, LongSet> sets, P player, long pos) {
        return sets.computeIfAbsent(player, p -> new LongOpenHashSet()).add(pos);
    }

    private static <P> boolean remove(Map<P, LongSet> sets, P player, long pos) {
        LongSet set = sets.get(player);
        if (set == null || !set.remove(pos)) return false;
        if (set.isEmpty()) sets.remove(player);
        return true;
    }
}
