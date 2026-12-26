package dev.modding.legacyconnector.v1_12_2.entity;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import legacyconnector.v1_12_2.net.minecraft.entity.EntityCreature;
import legacyconnector.v1_12_2.net.minecraft.entity.EntityLiving;
import legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAIAvoidEntity;
import legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAIBase;
import legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAINearestAttackableTarget;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.goal.target.TargetGoal;

/**
 * A vanilla mob's own goals as 1.12.2 task entries. 1.12 mods read {@code mob.tasks.taskEntries} and {@code targetTasks.taskEntries} to
 * find a vanilla task and change it (the class an avoid task runs from, the class a target task attacks) or remove it. On the first read
 * of a vanilla mob view's list, each of the mob's goals gets an entry:
 * <ul>
 * <li>an avoid-entity goal becomes an {@link EntityAIAvoidEntity}, a nearest-attackable-target goal an {@link EntityAINearestAttackableTarget},
 * with the legacy class of the goal's class and its numbers. The goal keeps running as before in a {@link Switch} at its priority; once a
 * mod changes the task's class, the switch runs the legacy task (which follows its field) instead. The goal's own extra filter, if any,
 * does not carry over to the legacy task.</li>
 * <li>any other goal becomes an opaque task ({@link NativeTask}) that answers through the goal; removing it removes the goal.</li>
 * </ul>
 */
public final class NativeGoals1122 {
    private NativeGoals1122() {
    }

    /** One of the mob's goals as a task entry: its priority, the legacy task, and the goal in the selector that stands for it. */
    public record Exposed(int priority, EntityAIBase action, Goal goal) {
    }

    private static final Field AVOID_CLASS = field(AvoidEntityGoal.class, "avoidClass", "f_25020_");
    private static final Field AVOID_DIST = field(AvoidEntityGoal.class, "maxDist", "f_25017_");
    private static final Field AVOID_WALK = field(AvoidEntityGoal.class, "walkSpeedModifier", "f_25023_");
    private static final Field AVOID_SPRINT = field(AvoidEntityGoal.class, "sprintSpeedModifier", "f_25024_");
    private static final Field TARGET_TYPE = field(NearestAttackableTargetGoal.class, "targetType", "f_26048_");
    private static final Field TARGET_INTERVAL = field(NearestAttackableTargetGoal.class, "randomInterval", "f_26049_");
    private static final Field MUST_SEE = field(TargetGoal.class, "mustSee", "f_26136_");
    private static final Field MUST_REACH = field(TargetGoal.class, "mustReach", "f_26131_");
    private static final Field MELEE_SPEED = field(net.minecraft.world.entity.ai.goal.MeleeAttackGoal.class, "speedModifier", "f_25541_");
    private static final Field MELEE_FOLLOW = field(net.minecraft.world.entity.ai.goal.MeleeAttackGoal.class, "followingTargetEvenIfNotSeen", "f_25542_");
    private static final Field BOW_SPEED = field(net.minecraft.world.entity.ai.goal.RangedBowAttackGoal.class, "speedModifier", "f_25783_");
    private static final Field BOW_INTERVAL = field(net.minecraft.world.entity.ai.goal.RangedBowAttackGoal.class, "attackIntervalMin", "f_25784_");
    private static final Field BOW_RADIUS_SQR = field(net.minecraft.world.entity.ai.goal.RangedBowAttackGoal.class, "attackRadiusSqr", "f_25785_");
    private static final Field RANGED_SPEED = field(net.minecraft.world.entity.ai.goal.RangedAttackGoal.class, "speedModifier", "f_25761_");
    private static final Field RANGED_MIN = field(net.minecraft.world.entity.ai.goal.RangedAttackGoal.class, "attackIntervalMin", "f_25763_");
    private static final Field RANGED_MAX = field(net.minecraft.world.entity.ai.goal.RangedAttackGoal.class, "attackIntervalMax", "f_25764_");
    private static final Field RANGED_RADIUS = field(net.minecraft.world.entity.ai.goal.RangedAttackGoal.class, "attackRadius", "f_25765_");
    private static final Field STROLL_SPEED = field(net.minecraft.world.entity.ai.goal.RandomStrollGoal.class, "speedModifier", "f_25729_");
    private static final Field STROLL_INTERVAL = field(net.minecraft.world.entity.ai.goal.RandomStrollGoal.class, "interval", "f_25730_");

    private static Field field(Class<?> owner, String... names) {
        if (names.length > 0) {
            try {
                Field f = dev.modding.legacyconnector.core.util.SrgReflect.field(owner, names[0]);
                f.setAccessible(true);
                return f;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // fall back to explicit candidate names
            }
        }
        for (String name : names) {
            try {
                Field f = owner.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // try next candidate (MCP vs SRG)
            }
        }
        return null;
    }

    public static List<Exposed> expose(EntityLiving owner, GoalSelector selector, boolean targets) {
        List<WrappedGoal> goals = new ArrayList<>(selector.getAvailableGoals());
        List<Exposed> out = new ArrayList<>(goals.size());
        for (WrappedGoal wrapped : goals) {
            Goal goal = wrapped.getGoal();
            int priority = wrapped.getPriority();
            if (goal instanceof LegacyGoal1122) continue; // a task a mod added: already an entry
            if (goal instanceof Switch s) {
                out.add(new Exposed(priority, s.view, s));
                continue;
            }
            Switch made = null;
            try {
                made = switchFor(owner, goal, targets);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                made = null;
            }
            if (made != null) {
                selector.removeGoal(goal);
                selector.addGoal(priority, made);
                out.add(new Exposed(priority, made.view, made));
            } else {
                out.add(new Exposed(priority, new NativeTask(goal), goal));
            }
        }
        return out;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Switch switchFor(EntityLiving owner, Goal goal, boolean targets) throws ReflectiveOperationException {
        if (goal instanceof net.minecraft.world.entity.ai.goal.FloatGoal) {
            var view = new legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAISwimming(owner);
            return new Switch(goal, view, Boolean.FALSE, () -> Boolean.FALSE, targets);
        }
        if (goal instanceof net.minecraft.world.entity.ai.goal.SwellGoal
                && owner instanceof legacyconnector.v1_12_2.net.minecraft.entity.monster.EntityCreeper creeper) {
            var view = new legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAICreeperSwell(creeper);
            return new Switch(goal, view, Boolean.FALSE, () -> Boolean.FALSE, targets);
        }
        if (goal instanceof net.minecraft.world.entity.ai.goal.RangedBowAttackGoal<?>
                && owner instanceof legacyconnector.v1_12_2.net.minecraft.entity.monster.EntityMob mob) {
            double speed = BOW_SPEED != null ? BOW_SPEED.getDouble(goal) : 1.0D;
            int interval = BOW_INTERVAL != null ? BOW_INTERVAL.getInt(goal) : 20;
            float radius = BOW_RADIUS_SQR != null ? (float) Math.sqrt(Math.max(0.0F, BOW_RADIUS_SQR.getFloat(goal))) : 15.0F;
            var view = new legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAIAttackRangedBow(mob, speed, interval, radius);
            return new Switch(goal, view, Boolean.FALSE, () -> Boolean.FALSE, targets);
        }
        if (goal instanceof net.minecraft.world.entity.ai.goal.RangedAttackGoal
                && owner instanceof legacyconnector.v1_12_2.net.minecraft.entity.IRangedAttackMob ranged) {
            double speed = RANGED_SPEED != null ? RANGED_SPEED.getDouble(goal) : 1.0D;
            int minT = RANGED_MIN != null ? RANGED_MIN.getInt(goal) : 20;
            int maxT = RANGED_MAX != null ? RANGED_MAX.getInt(goal) : minT;
            float radius = RANGED_RADIUS != null ? RANGED_RADIUS.getFloat(goal) : 15.0F;
            var view = new legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAIAttackRanged(ranged, speed, minT, maxT, radius);
            return new Switch(goal, view, Boolean.FALSE, () -> Boolean.FALSE, targets);
        }
        if (!(owner instanceof EntityCreature creature)) return null;
        if (goal instanceof net.minecraft.world.entity.ai.goal.ZombieAttackGoal
                && owner instanceof legacyconnector.v1_12_2.net.minecraft.entity.monster.EntityZombie zombie) {
            double speed = MELEE_SPEED != null ? MELEE_SPEED.getDouble(goal) : 1.0D;
            boolean longMem = MELEE_FOLLOW != null && MELEE_FOLLOW.getBoolean(goal);
            var view = new legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAIZombieAttack(zombie, speed, longMem);
            return new Switch(goal, view, Boolean.FALSE, () -> Boolean.FALSE, targets);
        }
        if (goal instanceof net.minecraft.world.entity.ai.goal.MeleeAttackGoal) {
            double speed = MELEE_SPEED != null ? MELEE_SPEED.getDouble(goal) : 1.0D;
            boolean longMem = MELEE_FOLLOW != null && MELEE_FOLLOW.getBoolean(goal);
            var view = new legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAIAttackMelee(creature, speed, longMem);
            return new Switch(goal, view, Boolean.FALSE, () -> Boolean.FALSE, targets);
        }
        if (goal instanceof net.minecraft.world.entity.ai.goal.RandomStrollGoal) {
            double speed = STROLL_SPEED != null ? STROLL_SPEED.getDouble(goal) : 1.0D;
            int interval = STROLL_INTERVAL != null ? STROLL_INTERVAL.getInt(goal) : 120;
            var view = new legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityAIWander(creature, speed, interval);
            return new Switch(goal, view, Boolean.FALSE, () -> Boolean.FALSE, targets);
        }
        if (goal instanceof AvoidEntityGoal<?> avoid && AVOID_CLASS != null && AVOID_DIST != null && AVOID_WALK != null && AVOID_SPRINT != null) {
            Class<?> legacy = legacyOf((Class<?>) AVOID_CLASS.get(avoid));
            if (legacy == null) return null;
            EntityAIAvoidEntity view = new EntityAIAvoidEntity(creature, legacy, AVOID_DIST.getFloat(avoid), AVOID_WALK.getDouble(avoid), AVOID_SPRINT.getDouble(avoid));
            return new Switch(goal, view, legacy, view::mcc$classToAvoid, targets);
        }
        if (goal instanceof NearestAttackableTargetGoal<?> target && TARGET_TYPE != null && TARGET_INTERVAL != null && MUST_SEE != null && MUST_REACH != null) {
            Class<?> legacy = legacyOf((Class<?>) TARGET_TYPE.get(target));
            if (legacy == null) return null;
            EntityAINearestAttackableTarget view = new EntityAINearestAttackableTarget(creature, (Class) legacy, TARGET_INTERVAL.getInt(target),
                    MUST_SEE.getBoolean(target), MUST_REACH.getBoolean(target), null);
            return new Switch(goal, view, legacy, view::mcc$targetClass, targets);
        }
        return null;
    }

    private static volatile Map<String, String> legacyNames;

    private static final ClassValue<Class<?>> LEGACY = new ClassValue<>() {
        @Override
        protected Class<?> computeValue(Class<?> modern) {
            if (modern == net.minecraft.world.entity.player.Player.class) return legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer.class;
            if (modern == net.minecraft.server.level.ServerPlayer.class) return legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayerMP.class;
            String name = names().get(normal(modern.getSimpleName()));
            return name == null ? null : VanillaEntities1122.mcc$legacyClass(name);
        }
    };

    /** The legacy class of a vanilla entity class (Ocelot -> EntityOcelot), or null when 1.12 had none. */
    public static Class<?> legacyOf(Class<?> modern) {
        return modern == null ? null : LEGACY.get(modern);
    }

    private static String normal(String s) {
        return s.replace("_", "").toLowerCase(Locale.ROOT);
    }

    /** Normalised modern names (registry path, and the legacy simple name without "Entity") to the legacy names of vanilla types. */
    private static Map<String, String> names() {
        Map<String, String> m = legacyNames;
        if (m != null) return m;
        Map<String, String> made = new HashMap<>();
        for (EntityType<?> type : BuiltInRegistries.ENTITY_TYPE) {
            String legacy = VanillaEntities1122.mcc$legacyNameOf(type);
            if (legacy == null) continue;
            made.putIfAbsent(normal(BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath()), legacy);
            String simple = legacy.substring(legacy.lastIndexOf('.') + 1);
            if (simple.startsWith("Entity")) made.putIfAbsent(normal(simple.substring("Entity".length())), legacy);
        }
        legacyNames = made;
        return made;
    }

    /**
     * A mob's own goal that runs as it was until a mod changes the class of the legacy task standing for it; from then on the legacy
     * task runs (through {@link LegacyGoal1122}). The switch happens only while neither is running.
     */
    public static final class Switch extends Goal {
        private final Goal nativeGoal;
        final EntityAIBase view;
        private final Object original;
        private final Supplier<Object> key;
        private final boolean targets;
        private Goal active;
        private Object activeFor;

        @SuppressWarnings({"unchecked", "rawtypes"})
        Switch(Goal nativeGoal, EntityAIBase view, Object original, Supplier key, boolean targets) {
            this.nativeGoal = nativeGoal;
            this.view = view;
            this.original = original;
            this.key = key;
            this.targets = targets;
            this.active = nativeGoal;
            this.activeFor = original;
            EnumSet<Flag> flags = EnumSet.noneOf(Flag.class);
            flags.addAll(nativeGoal.getFlags());
            setFlags(flags);
        }

        public EntityAIBase view() {
            return view;
        }

        private boolean changed() {
            return key.get() != activeFor;
        }

        @Override
        public boolean canUse() {
            Object now = key.get();
            if (now != activeFor) {
                activeFor = now;
                active = now == original ? nativeGoal : new LegacyGoal1122(view, targets);
            }
            return active.canUse();
        }

        @Override
        public boolean canContinueToUse() {
            return !changed() && active.canContinueToUse();
        }

        @Override
        public boolean isInterruptable() {
            return active.isInterruptable();
        }

        @Override
        public void start() {
            active.start();
        }

        @Override
        public void stop() {
            active.stop();
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return active.requiresUpdateEveryTick();
        }

        @Override
        public void tick() {
            active.tick();
        }
    }

    /** A mob's own goal with no 1.12 task class to stand for it: answers through the goal (the selector runs it). */
    public static final class NativeTask extends EntityAIBase {
        private final Goal goal;

        NativeTask(Goal goal) {
            this.goal = goal;
            int bits = 0;
            if (goal.getFlags().contains(Goal.Flag.MOVE)) bits |= 1;
            if (goal.getFlags().contains(Goal.Flag.LOOK)) bits |= 2;
            if (goal.getFlags().contains(Goal.Flag.JUMP)) bits |= 4;
            setMutexBits(bits);
        }

        public Goal goal() {
            return goal;
        }

        @Override
        public boolean shouldExecute() {
            return goal.canUse();
        }

        @Override
        public boolean shouldContinueExecuting() {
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
}
