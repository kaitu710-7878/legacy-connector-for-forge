package legacyconnector.v1_12_2.net.minecraft.entity.ai;

/** Eats grass (the modern eat-block goal). */
public class EntityAIEatGrass extends GoalTask1122 {
    private final legacyconnector.v1_12_2.net.minecraft.entity.EntityLiving grassEaterEntity;

    public EntityAIEatGrass(legacyconnector.v1_12_2.net.minecraft.entity.EntityLiving entity) {
        super(entity, 7, net.minecraft.world.entity.ai.goal.EatBlockGoal::new);
        this.grassEaterEntity = entity;
    }

    /** Phantom: the ticks left of eating (the modern goal's animation tick). */
    @Deprecated
    private int eatingGrassTimer;

    public static int mcc$get$eatingGrassTimer(EntityAIEatGrass t) {
        return t.getEatingGrassTimer();
    }

    public static void mcc$set$eatingGrassTimer(EntityAIEatGrass t, int v) {
        if (t.mcc$goal() instanceof net.minecraft.world.entity.ai.goal.EatBlockGoal g && EAT_TICK != null) {
            try {
                EAT_TICK.setInt(g, v);
            } catch (IllegalAccessException e) {
                // left as it is
            }
        }
    }

    private static final java.lang.reflect.Field EAT_TICK = eatTick();

    private static java.lang.reflect.Field eatTick() {
        try {
            var f = dev.modding.legacyconnector.core.util.SrgReflect.field(
                    net.minecraft.world.entity.ai.goal.EatBlockGoal.class, "eatAnimationTick");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    public int getEatingGrassTimer() {
        return mcc$goal() instanceof net.minecraft.world.entity.ai.goal.EatBlockGoal g ? g.getEatAnimationTick() : 0;
    }

}
