package legacyconnector.v1_7_10.net.minecraft.entity.ai;

import legacyconnector.v1_7_10.net.minecraft.entity.EntityLiving;
import net.minecraft.world.entity.ai.goal.EatBlockGoal;

/** The grazing goal (sheep): the modern {@link EatBlockGoal} does the eating; the timer drives the head animation. */
public class EntityAIEatGrass extends GoalTask {
    public EntityAIEatGrass(EntityLiving entity) {
        super(entity, 7, EatBlockGoal::new);
    }

    /** Phantom: the ticks left of eating (the modern goal's animation tick). */
    @Deprecated
    int eatingGrassTimer;

    public static int mcc$get$eatingGrassTimer(EntityAIEatGrass t) {
        return t.getEatingGrassTimer();
    }

    public static void mcc$set$eatingGrassTimer(EntityAIEatGrass t, int v) {
        if (t.goal() instanceof EatBlockGoal g && EAT_TICK != null) {
            try {
                EAT_TICK.setInt(g, v);
            } catch (IllegalAccessException ignored) {
            }
        }
    }

    private static final java.lang.reflect.Field EAT_TICK = eatTick();

    private static java.lang.reflect.Field eatTick() {
        try {
            var f = dev.modding.legacyconnector.core.util.SrgReflect.field(EatBlockGoal.class, "eatAnimationTick");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Ticks left of the eating animation (40 down to 0; 0 when not eating). */
    public int getEatingGrassTimer() {
        return goal() instanceof EatBlockGoal eat ? eat.getEatAnimationTick() : 0;
    }
}
