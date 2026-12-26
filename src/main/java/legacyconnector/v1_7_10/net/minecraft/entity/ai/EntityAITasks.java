package legacyconnector.v1_7_10.net.minecraft.entity.ai;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Legacy AI scheduler. Every third tick each task is re-evaluated (start when allowed and wanted, stop when it no
 * longer may continue); in between, running tasks are only checked for continuation. A task may run when every
 * running task of equal or higher priority uses disjoint mutex bits, and no running lower-priority task it would
 * displace is uninterruptible.
 */
public class EntityAITasks {
    public List<EntityAITaskEntry> taskEntries = new TaskList();
    private final List<EntityAITaskEntry> executingTaskEntries = new ArrayList<>();
    private int tickCount;
    private int tickRate = 3;

    public EntityAITasks() {
    }

    public EntityAITasks(Object profiler) {
    }

    /** {@code new EntityAITasks(world.theProfiler)}: the legacy profiler records nothing for the AI (the modern one profiles the goals). */
    public EntityAITasks(legacyconnector.v1_7_10.net.minecraft.profiler.Profiler profiler) {
    }

    /** The tasks of a modern mob's view: added tasks run as goals of the mob (null for a legacy mob, which runs {@link #onUpdateTasks}). */
    private net.minecraft.world.entity.ai.goal.GoalSelector mcc$selector;
    private boolean mcc$target;
    private boolean mcc$exposed;
    private boolean mcc$exposing;
    private final java.util.Map<EntityAIBase, net.minecraft.world.entity.ai.goal.Goal> mcc$goals = new java.util.IdentityHashMap<>();

    /** Makes this the task list of a modern mob ({@code target}: its target tasks). */
    public void mcc$host(net.minecraft.world.entity.ai.goal.GoalSelector selector, boolean target) {
        this.mcc$selector = selector;
        this.mcc$target = target;
    }

    /**
     * Binds a reflectively replaced {@code EntityAITasks} to a modern mob's {@code GoalSelector} and reconciles
     * any tasks copied, removed, or added before assignment.
     */
    public final void mcc$adoptReplacement(net.minecraft.world.entity.ai.goal.GoalSelector selector, boolean target) {
        if (selector == null || this.mcc$selector != null) return;
        mcc$host(selector, target);
        mcc$exposed = true;
        Set<net.minecraft.world.entity.ai.goal.Goal> kept =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<net.minecraft.world.entity.ai.goal.WrappedGoal> existing =
                new ArrayList<>(selector.getAvailableGoals());
        List<EntityAITaskEntry> current = rawEntries();
        for (EntityAITaskEntry entry : current) {
            if (entry == null || entry.action == null) continue;
            if (entry.action instanceof NativeTask nt) {
                entry.mcc$native = nt.goal;
                mcc$goals.put(entry.action, nt.goal);
                kept.add(nt.goal);
                continue;
            }
            net.minecraft.world.entity.ai.goal.Goal matched = null;
            for (var wg : existing) {
                var g = wg.getGoal();
                if (g instanceof dev.modding.legacyconnector.v1_7_10.bridge.LegacyTaskGoal lg && lg.task() == entry.action) {
                    matched = lg;
                    entry.mcc$goal = lg;
                    mcc$goals.put(entry.action, lg);
                    break;
                }
            }
            if (matched != null) {
                kept.add(matched);
            } else {
                var lg = dev.modding.legacyconnector.v1_7_10.bridge.LegacyTaskGoal.of(entry.action, target);
                entry.mcc$goal = lg;
                mcc$goals.put(entry.action, lg);
                kept.add(lg);
                selector.addGoal(entry.priority, lg);
            }
        }
        for (var wg : existing) {
            var g = wg.getGoal();
            if (!kept.contains(g)) selector.removeGoal(g);
        }
    }

    private List<EntityAITaskEntry> rawEntries() {
        return taskEntries instanceof TaskList tl ? tl.rawSnapshot() : new ArrayList<>(taskEntries);
    }

    private void mcc$exposeNative() {
        if (mcc$exposed || mcc$exposing || mcc$selector == null) return;
        mcc$exposed = true;
        mcc$exposing = true;
        try {
            List<net.minecraft.world.entity.ai.goal.WrappedGoal> goals =
                    new ArrayList<>(mcc$selector.getAvailableGoals());
            if (goals.isEmpty()) return;
            List<EntityAITaskEntry> addedByMods = rawEntries();
            if (taskEntries instanceof TaskList tl) tl.rawClear();
            else taskEntries.clear();
            for (var wg : goals) {
                var g = wg.getGoal();
                if (g instanceof dev.modding.legacyconnector.v1_7_10.bridge.LegacyTaskGoal) continue;
                NativeTask nt = new NativeTask(g);
                EntityAITaskEntry entry = new EntityAITaskEntry(wg.getPriority(), nt);
                entry.mcc$native = g;
                mcc$goals.put(nt, g);
                if (taskEntries instanceof TaskList tl) tl.rawAdd(entry);
                else taskEntries.add(entry);
            }
            for (EntityAITaskEntry e : addedByMods) {
                if (taskEntries instanceof TaskList tl) tl.rawAdd(e);
                else taskEntries.add(e);
            }
        } finally {
            mcc$exposing = false;
        }
    }

    private void unlinkFromSelector(EntityAITaskEntry e) {
        if (mcc$selector == null || e == null) return;
        if (e.action != null) {
            var g = mcc$goals.remove(e.action);
            if (g != null) mcc$selector.removeGoal(g);
        }
        if (e.mcc$goal != null) mcc$selector.removeGoal(e.mcc$goal);
        if (e.mcc$native != null) mcc$selector.removeGoal(e.mcc$native);
    }

    public void addTask(int priority, EntityAIBase task) {
        if (task == null) return;
        EntityAITaskEntry entry = new EntityAITaskEntry(priority, task);
        if (mcc$selector != null) {
            var goal = dev.modding.legacyconnector.v1_7_10.bridge.LegacyTaskGoal.of(task, mcc$target);
            entry.mcc$goal = goal;
            mcc$goals.put(task, goal);
            mcc$selector.addGoal(priority, goal);
        }
        if (taskEntries instanceof TaskList tl) tl.rawAdd(entry);
        else taskEntries.add(entry);
    }

    public void removeTask(EntityAIBase task) {
        if (mcc$selector != null) {
            mcc$exposeNative();
            net.minecraft.world.entity.ai.goal.Goal goal = mcc$goals.remove(task);
            if (goal != null) mcc$selector.removeGoal(goal);
        }
        Iterator<EntityAITaskEntry> it = taskEntries.iterator();
        while (it.hasNext()) {
            EntityAITaskEntry e = it.next();
            if (e.action == task) {
                if (executingTaskEntries.remove(e)) safeReset(e.action, AiCallback.RESET_DURING_REEVALUATION);
                it.remove();
            }
        }
    }

    public void onUpdateTasks() {
        if (mcc$selector != null) return; // modern GoalSelector runs the bound mob's goals
        TaskSnapshot snapshot = takeSnapshotBuffer();
        try {
            if (tickCount++ % tickRate == 0) {
                snapshot.captureTasks(taskEntries);
                for (int i = 0; i < snapshot.taskCount; i++) {
                    EntityAITaskEntry e = snapshot.taskEntries[i];
                    if (e == null || e.action == null) continue;
                    boolean running = executingTaskEntries.contains(e);
                    if (running) {
                        if (canUse(e) && canContinue(e)) continue;
                        safeReset(e.action, AiCallback.RESET_DURING_REEVALUATION);
                        executingTaskEntries.remove(e);
                    }
                    if (canUse(e) && safeShouldExecute(e.action)) {
                        snapshot.addStarting(e);
                        executingTaskEntries.add(e);
                    }
                }
            } else {
                Iterator<EntityAITaskEntry> it = executingTaskEntries.iterator();
                while (it.hasNext()) {
                    EntityAITaskEntry e = it.next();
                    if (e == null || e.action == null || !safeShouldContinue(e.action)) {
                        if (e != null && e.action != null) safeReset(e.action, AiCallback.RESET_DURING_CONTINUATION_CHECK);
                        it.remove();
                    }
                }
            }
            for (int i = 0; i < snapshot.startingCount; i++) safeStart(snapshot.starting[i].action);
            snapshot.captureExecuting(executingTaskEntries);
            for (int i = 0; i < snapshot.executingCount; i++) safeUpdate(snapshot.executingEntries[i].action);
        } finally {
            releaseSnapshotBuffer(snapshot);
        }
    }

    private enum AiCallback {
        SHOULD_EXECUTE, SHOULD_CONTINUE, RESET_DURING_REEVALUATION, RESET_DURING_CONTINUATION_CHECK, START, UPDATE
    }

    private static final Set<AiCallback> FAILED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void failed(AiCallback callback, Throwable e) {
        if (FAILED.add(callback)) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/Entities").warn("A 1.7.10 AI task failed: {}", e.toString());
        }
    }

    private static boolean safeShouldExecute(EntityAIBase task) {
        try {
            return task.shouldExecute();
        } catch (RuntimeException | LinkageError e) {
            failed(AiCallback.SHOULD_EXECUTE, e);
            return false;
        }
    }

    private static boolean safeShouldContinue(EntityAIBase task) {
        try {
            return task.continueExecuting();
        } catch (RuntimeException | LinkageError e) {
            failed(AiCallback.SHOULD_CONTINUE, e);
            return false;
        }
    }

    private static void safeReset(EntityAIBase task, AiCallback callback) {
        try {
            task.resetTask();
        } catch (RuntimeException | LinkageError e) {
            failed(callback, e);
        }
    }

    private static void safeStart(EntityAIBase task) {
        try {
            task.startExecuting();
        } catch (RuntimeException | LinkageError e) {
            failed(AiCallback.START, e);
        }
    }

    private static void safeUpdate(EntityAIBase task) {
        try {
            task.updateTask();
        } catch (RuntimeException | LinkageError e) {
            failed(AiCallback.UPDATE, e);
        }
    }

    /** Reused on each game thread instead of allocating collection snapshots for every hosted mob tick. */
    private static final ThreadLocal<TaskSnapshot> SNAPSHOTS = ThreadLocal.withInitial(TaskSnapshot::new);

    private static TaskSnapshot takeSnapshotBuffer() {
        TaskSnapshot snapshot = SNAPSHOTS.get();
        if (snapshot.inUse) return new TaskSnapshot(); // keep re-entrant callbacks isolated
        snapshot.inUse = true;
        return snapshot;
    }

    private static void releaseSnapshotBuffer(TaskSnapshot snapshot) {
        snapshot.clear();
        if (snapshot == SNAPSHOTS.get()) snapshot.inUse = false;
    }

    private static final class TaskSnapshot {
        private static final int MAX_RETAINED_CAPACITY = 1024;
        private EntityAITaskEntry[] taskEntries = new EntityAITaskEntry[8];
        private EntityAITaskEntry[] executingEntries = new EntityAITaskEntry[8];
        private EntityAITaskEntry[] starting = new EntityAITaskEntry[8];
        private int taskCount;
        private int executingCount;
        private int startingCount;
        private boolean inUse;

        private void captureTasks(List<EntityAITaskEntry> source) {
            taskCount = 0;
            for (EntityAITaskEntry e : source) {
                if (taskCount == taskEntries.length) taskEntries = java.util.Arrays.copyOf(taskEntries, taskEntries.length * 2);
                taskEntries[taskCount++] = e;
            }
        }

        private void captureExecuting(List<EntityAITaskEntry> source) {
            executingCount = 0;
            for (EntityAITaskEntry e : source) {
                if (executingCount == executingEntries.length) executingEntries = java.util.Arrays.copyOf(executingEntries, executingEntries.length * 2);
                executingEntries[executingCount++] = e;
            }
        }

        private void addStarting(EntityAITaskEntry entry) {
            if (startingCount == starting.length) starting = java.util.Arrays.copyOf(starting, starting.length * 2);
            starting[startingCount++] = entry;
        }

        private void clear() {
            java.util.Arrays.fill(taskEntries, 0, taskCount, null);
            java.util.Arrays.fill(executingEntries, 0, executingCount, null);
            java.util.Arrays.fill(starting, 0, startingCount, null);
            taskCount = 0;
            executingCount = 0;
            startingCount = 0;
            if (taskEntries.length > MAX_RETAINED_CAPACITY) taskEntries = new EntityAITaskEntry[8];
            if (executingEntries.length > MAX_RETAINED_CAPACITY) executingEntries = new EntityAITaskEntry[8];
            if (starting.length > MAX_RETAINED_CAPACITY) starting = new EntityAITaskEntry[8];
        }
    }

    private boolean canContinue(EntityAITaskEntry e) {
        return safeShouldContinue(e.action);
    }

    private boolean canUse(EntityAITaskEntry e) {
        for (EntityAITaskEntry other : taskEntries) {
            if (other == e || !executingTaskEntries.contains(other)) continue;
            if (e.priority >= other.priority) {
                if (!areTasksCompatible(e, other)) return false;
            } else if (!other.action.isInterruptible()) {
                return false;
            }
        }
        return true;
    }

    private boolean areTasksCompatible(EntityAITaskEntry a, EntityAITaskEntry b) {
        return (a.action.getMutexBits() & b.action.getMutexBits()) == 0;
    }

    /** Opaque 1.7.10 task standing in for a modern mob's own vanilla goal in {@link #taskEntries}. */
    public static final class NativeTask extends EntityAIBase {
        final net.minecraft.world.entity.ai.goal.Goal goal;

        NativeTask(net.minecraft.world.entity.ai.goal.Goal goal) {
            this.goal = goal;
        }

        public net.minecraft.world.entity.ai.goal.Goal mcc$goal() {
            return goal;
        }

        @Override
        public boolean shouldExecute() {
            return goal.canUse();
        }

        @Override
        public boolean continueExecuting() {
            return goal.canContinueToUse();
        }

        @Override
        public boolean isInterruptible() {
            return goal.isInterruptable();
        }

        @Override
        public void startExecuting() {
            goal.start();
        }

        @Override
        public void resetTask() {
            goal.stop();
        }

        @Override
        public void updateTask() {
            goal.tick();
        }
    }

    /**
     * {@link ArrayList} backing {@link #taskEntries} that lazily exposes native goals on first inspection and
     * synchronizes direct list removals ({@code taskEntries.clear()}, {@code it.remove()}) with {@code GoalSelector}.
     */
    private final class TaskList extends ArrayList<EntityAITaskEntry> {
        void rawAdd(EntityAITaskEntry e) {
            super.add(e);
        }

        void rawClear() {
            super.clear();
        }

        List<EntityAITaskEntry> rawSnapshot() {
            return new ArrayList<>(super.subList(0, super.size()));
        }

        @Override
        public int size() {
            mcc$exposeNative();
            return super.size();
        }

        @Override
        public boolean isEmpty() {
            mcc$exposeNative();
            return super.isEmpty();
        }

        @Override
        public EntityAITaskEntry get(int index) {
            mcc$exposeNative();
            return super.get(index);
        }

        @Override
        public boolean contains(Object o) {
            mcc$exposeNative();
            return super.contains(o);
        }

        @Override
        public int indexOf(Object o) {
            mcc$exposeNative();
            return super.indexOf(o);
        }

        @Override
        public Object[] toArray() {
            mcc$exposeNative();
            return super.toArray();
        }

        @Override
        public <T> T[] toArray(T[] a) {
            mcc$exposeNative();
            return super.toArray(a);
        }

        @Override
        public void forEach(Consumer<? super EntityAITaskEntry> action) {
            mcc$exposeNative();
            super.forEach(action);
        }

        @Override
        public EntityAITaskEntry remove(int index) {
            mcc$exposeNative();
            EntityAITaskEntry removed = super.remove(index);
            unlinkFromSelector(removed);
            return removed;
        }

        @Override
        public boolean remove(Object o) {
            mcc$exposeNative();
            int idx = super.indexOf(o);
            if (idx < 0) return false;
            EntityAITaskEntry removed = super.remove(idx);
            unlinkFromSelector(removed);
            return true;
        }

        @Override
        public boolean removeIf(Predicate<? super EntityAITaskEntry> filter) {
            mcc$exposeNative();
            boolean changed = false;
            Iterator<EntityAITaskEntry> it = iterator();
            while (it.hasNext()) {
                if (filter.test(it.next())) {
                    it.remove();
                    changed = true;
                }
            }
            return changed;
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            mcc$exposeNative();
            boolean changed = false;
            Iterator<EntityAITaskEntry> it = iterator();
            while (it.hasNext()) {
                if (c.contains(it.next())) {
                    it.remove();
                    changed = true;
                }
            }
            return changed;
        }

        @Override
        public void clear() {
            mcc$exposeNative();
            for (int i = 0; i < super.size(); i++) {
                unlinkFromSelector(super.get(i));
            }
            super.clear();
        }

        @Override
        public Iterator<EntityAITaskEntry> iterator() {
            mcc$exposeNative();
            Iterator<EntityAITaskEntry> base = super.iterator();
            return new Iterator<>() {
                private EntityAITaskEntry last;

                @Override
                public boolean hasNext() {
                    return base.hasNext();
                }

                @Override
                public EntityAITaskEntry next() {
                    last = base.next();
                    return last;
                }

                @Override
                public void remove() {
                    base.remove();
                    unlinkFromSelector(last);
                    last = null;
                }
            };
        }
    }

    public class EntityAITaskEntry {
        public EntityAIBase action;
        public int priority;
        dev.modding.legacyconnector.v1_7_10.bridge.LegacyTaskGoal mcc$goal;
        net.minecraft.world.entity.ai.goal.Goal mcc$native;

        public EntityAITaskEntry(int priority, EntityAIBase action) {
            this.priority = priority;
            this.action = action;
        }
    }
}
