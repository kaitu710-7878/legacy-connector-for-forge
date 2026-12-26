package dev.modding.legacyconnector.v1_7_10.bridge;

import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import legacyconnector.v1_7_10.net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.world.entity.ai.goal.Goal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A legacy AI task ({@code tasks.addTask} on the view of a modern mob, as 1.7.10 mods did for vanilla mobs in a join event or a coremod) run as a goal
 * of that mob. Mutex bits become flags (1 move, 2 look, 4 jump; target tasks: target); a task that throws stops and is left out from then on.
 */
public final class LegacyTaskGoal extends Goal {
    private static final Logger LOG = LoggerFactory.getLogger("LegacyConnector");
    private static final Set<Class<?>> REPORTED = ConcurrentHashMap.newKeySet();

    final EntityAIBase task;
    private boolean broken;

    LegacyTaskGoal(EntityAIBase task, boolean target) {
        this.task = task;
        EnumSet<Flag> flags = EnumSet.noneOf(Flag.class);
        int bits = task.getMutexBits();
        if (target) {
            if (bits != 0) flags.add(Flag.TARGET);
        } else {
            if ((bits & 1) != 0) flags.add(Flag.MOVE);
            if ((bits & 2) != 0) flags.add(Flag.LOOK);
            if ((bits & 4) != 0) flags.add(Flag.JUMP);
        }
        setFlags(flags);
    }

    /** The goal for a task of a mob's tasks ({@code target}: of its target tasks). */
    public static LegacyTaskGoal of(EntityAIBase task, boolean target) {
        return new LegacyTaskGoal(task, target);
    }

    public EntityAIBase task() {
        return task;
    }

    private boolean failed(Throwable e) {
        broken = true;
        if (REPORTED.add(task.getClass())) LOG.warn("A legacy AI task failed and is left out from now on ({})", task.getClass().getName(), e);
        return false;
    }

    @Override
    public boolean canUse() {
        if (broken) return false;
        try {
            return task.shouldExecute();
        } catch (RuntimeException | LinkageError e) {
            return failed(e);
        }
    }

    @Override
    public boolean canContinueToUse() {
        if (broken) return false;
        try {
            return task.continueExecuting();
        } catch (RuntimeException | LinkageError e) {
            return failed(e);
        }
    }

    @Override
    public boolean isInterruptable() {
        return task.isInterruptible();
    }

    @Override
    public void start() {
        try {
            task.startExecuting();
        } catch (RuntimeException | LinkageError e) {
            failed(e);
        }
    }

    @Override
    public void stop() {
        try {
            task.resetTask();
        } catch (RuntimeException | LinkageError e) {
            failed(e);
        }
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true; // 1.7.10 updated running tasks every tick
    }

    @Override
    public void tick() {
        if (broken) return;
        try {
            task.updateTask();
        } catch (RuntimeException | LinkageError e) {
            failed(e);
        }
    }
}
