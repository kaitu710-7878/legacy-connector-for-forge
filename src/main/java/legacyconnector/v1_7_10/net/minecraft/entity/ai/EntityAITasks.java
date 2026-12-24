package legacyconnector.v1_7_10.net.minecraft.entity.ai;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Legacy AI scheduler. Every third tick each task is re-evaluated (start when allowed and wanted, stop when it no
 * longer may continue); in between, running tasks are only checked for continuation. A task may run when every
 * running task of equal or higher priority uses disjoint mutex bits, and no running lower-priority task it would
 * displace is uninterruptible.
 */
public class EntityAITasks {
    public List<EntityAITaskEntry> taskEntries = new ArrayList<>();
    private final List<EntityAITaskEntry> executingTaskEntries = new ArrayList<>();
    private int tickCount;
    private int tickRate = 3;

    public EntityAITasks() {
    }

    /** {@code new EntityAITasks(world.theProfiler)}: the legacy profiler records nothing for the AI (the modern one profiles the goals). */
    public EntityAITasks(legacyconnector.v1_7_10.net.minecraft.profiler.Profiler profiler) {
    }

    /** The tasks of a modern mob's view: added tasks run as goals of the mob (null for a legacy mob, which runs {@link #onUpdateTasks}). */
    private net.minecraft.world.entity.ai.goal.GoalSelector mcc$selector;
    private boolean mcc$target;
    private final java.util.Map<EntityAIBase, net.minecraft.world.entity.ai.goal.Goal> mcc$goals = new java.util.IdentityHashMap<>();

    /** Makes this the task list of a modern mob ({@code target}: its target tasks). */
    public void mcc$host(net.minecraft.world.entity.ai.goal.GoalSelector selector, boolean target) {
        this.mcc$selector = selector;
        this.mcc$target = target;
    }

    public void addTask(int priority, EntityAIBase task) {
        taskEntries.add(new EntityAITaskEntry(priority, task));
        if (mcc$selector != null && task != null) {
            net.minecraft.world.entity.ai.goal.Goal goal = dev.modding.legacyconnector.v1_7_10.bridge.LegacyTaskGoal.of(task, mcc$target);
            mcc$goals.put(task, goal);
            mcc$selector.addGoal(priority, goal);
        }
    }

    public void removeTask(EntityAIBase task) {
        if (mcc$selector != null) {
            net.minecraft.world.entity.ai.goal.Goal goal = mcc$goals.remove(task);
            if (goal != null) mcc$selector.removeGoal(goal);
        }
        Iterator<EntityAITaskEntry> it = taskEntries.iterator();
        while (it.hasNext()) {
            EntityAITaskEntry e = it.next();
            if (e.action == task) {
                if (executingTaskEntries.remove(e)) e.action.resetTask();
                it.remove();
            }
        }
    }

    public void onUpdateTasks() {
        TaskSnapshot snapshot = takeSnapshotBuffer();
        try {
            if (tickCount++ % tickRate == 0) {
                snapshot.captureTasks(taskEntries);
                for (int i = 0; i < snapshot.taskCount; i++) {
                    EntityAITaskEntry e = snapshot.taskEntries[i];
                    boolean running = executingTaskEntries.contains(e);
                    if (running) {
                        if (canUse(e) && canContinue(e)) continue;
                        e.action.resetTask();
                        executingTaskEntries.remove(e);
                    }
                    if (canUse(e) && e.action.shouldExecute()) {
                        snapshot.addStarting(e);
                        executingTaskEntries.add(e);
                    }
                }
            } else {
                Iterator<EntityAITaskEntry> it = executingTaskEntries.iterator();
                while (it.hasNext()) {
                    EntityAITaskEntry e = it.next();
                    if (!e.action.continueExecuting()) {
                        e.action.resetTask();
                        it.remove();
                    }
                }
            }
            for (int i = 0; i < snapshot.startingCount; i++) snapshot.starting[i].action.startExecuting();
            snapshot.captureExecuting(executingTaskEntries);
            for (int i = 0; i < snapshot.executingCount; i++) snapshot.executingEntries[i].action.updateTask();
        } finally {
            releaseSnapshotBuffer(snapshot);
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
        return e.action.continueExecuting();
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

    public class EntityAITaskEntry {
        public EntityAIBase action;
        public int priority;

        public EntityAITaskEntry(int priority, EntityAIBase action) {
            this.priority = priority;
            this.action = action;
        }
    }
}
