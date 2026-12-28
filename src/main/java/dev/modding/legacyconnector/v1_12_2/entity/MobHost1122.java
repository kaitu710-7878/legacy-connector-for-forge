package dev.modding.legacyconnector.v1_12_2.entity;

import java.util.UUID;
import legacyconnector.v1_12_2.net.minecraft.entity.Entity;
import legacyconnector.v1_12_2.net.minecraft.entity.EntityLiving;
import legacyconnector.v1_12_2.net.minecraft.entity.EntityLivingBase;
import legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraftforge.entity.IEntityAdditionalSpawnData;
import dev.modding.legacyconnector.v1_12_2.bridge.EntityBridge1122;
import dev.modding.legacyconnector.v1_12_2.compat.srparasites.SrpStationary1122;

/**
 * Host of a 1.12.2 living entity. Being a vanilla {@link PathfinderMob} gives the legacy entity real navigation, movement, look and
 * jump control, attributes, equipment, combat and despawning; the legacy object's overrides run in their place (tick -> onUpdate,
 * aiStep -> onLivingUpdate, the server AI step -> the legacy task lists and updateAITasks, ...).
 */
public class MobHost1122 extends PathfinderMob implements dev.modding.legacyconnector.util.TravelSide.Hosted, LivingHost1122, dev.modding.legacyconnector.core.LimbSwing.Touch, IEntityAdditionalSpawnData, net.minecraft.world.entity.monster.RangedAttackMob,
        net.minecraft.world.entity.PlayerRideableJumping, net.minecraft.world.entity.OwnableEntity {
    static final EntityDataAccessor<CompoundTag> DATA = SynchedEntityData.defineId(MobHost1122.class, EntityDataSerializers.COMPOUND_TAG);

    private Entity legacy;
    private boolean srpStationary;
    private float width = -1.0F;
    private float height = -1.0F;
    private int failedTicks;
    private final HookState1122 hooks = new HookState1122();
    private ServerLevel dropLevel;
    private DamageSource dropSource;
    private boolean dropRecentlyHit;

    public MobHost1122(EntityType<? extends MobHost1122> type, Level level, Entity adopted) {
        super(type, level);
        // Run replacement helpers in the native control phase, after the mob's AI and navigation.
        moveControl = new net.minecraft.world.entity.ai.control.MoveControl(this) {
            @Override
            public void setWantedPosition(double x, double y, double z, double speed) {
                super.setWantedPosition(x, y, z, speed);
                if (legacy instanceof EntityLiving l && l.getMoveHelper() != null
                        && l.getMoveHelper().getClass() != legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityMoveHelper.class) {
                    l.getMoveHelper().setMoveTo(x, y, z, speed);
                }
            }

            @Override
            public void strafe(float forward, float strafe) {
                super.strafe(forward, strafe);
                if (legacy instanceof EntityLiving l && l.getMoveHelper() != null
                        && l.getMoveHelper().getClass() != legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityMoveHelper.class) {
                    l.getMoveHelper().strafe(forward, strafe);
                }
            }

            @Override
            public void tick() {
                if (legacy instanceof EntityLiving l && l.getMoveHelper() != null
                        && l.getMoveHelper().getClass() != legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityMoveHelper.class) {
                    try {
                        l.getMoveHelper().onUpdateMoveHelper();
                    } finally {
                        LiveStacks1122.flushAll();
                    }
                } else super.tick();
            }
        };
        lookControl = new net.minecraft.world.entity.ai.control.LookControl(this) {
            @Override
            public void setLookAt(double x, double y, double z, float yaw, float pitch) {
                super.setLookAt(x, y, z, yaw, pitch);
                if (legacy instanceof EntityLiving l && l.getLookHelper() != null
                        && l.getLookHelper().getClass() != legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityLookHelper.class) {
                    l.getLookHelper().setLookPosition(x, y, z, yaw, pitch);
                }
            }

            @Override
            public void tick() {
                if (legacy instanceof EntityLiving l && l.getLookHelper() != null
                        && l.getLookHelper().getClass() != legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityLookHelper.class) {
                    try {
                        l.getLookHelper().onUpdateLook();
                    } finally {
                        LiveStacks1122.flushAll();
                    }
                } else super.tick();
            }
        };
        jumpControl = new net.minecraft.world.entity.ai.control.JumpControl(this) {
            @Override
            public void jump() {
                super.jump();
                if (legacy instanceof EntityLiving l && l.getJumpHelper() != null
                        && l.getJumpHelper().getClass() != legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityJumpHelper.class) {
                    l.getJumpHelper().setJumping();
                }
            }

            @Override
            public void tick() {
                if (legacy instanceof EntityLiving l && l.getJumpHelper() != null
                        && l.getJumpHelper().getClass() != legacyconnector.v1_12_2.net.minecraft.entity.ai.EntityJumpHelper.class) {
                    try {
                        l.getJumpHelper().doJump();
                    } finally {
                        LiveStacks1122.flushAll();
                    }
                } else super.tick();
            }
        };
        if (adopted != null) {
            legacy = adopted;
        } else {
            Class<?> cls = Hosts1122.classFor(type);
            if (cls != null) legacy = Hosts1122.construct(cls, this, level);
        }
        if (legacy != null) EntityBridge1122.bind(legacy, this);
        syncNavigation();
    }

    /** The legacy navigator the modern navigation was last chosen for. */
    private Object boundNavigator;

    /**
     * Chooses the modern navigation for the legacy navigator, again whenever the mob replaces it (a mob that swaps between a ground and a
     * swimming navigator as it enters and leaves water assigns {@code navigator} at runtime).
     */
    private void syncNavigation() {
        if (!(legacy instanceof EntityLiving l)) return;
        var legacyNav = l.getNavigator();
        if (legacyNav == null || legacyNav == boundNavigator) return;
        boolean first = boundNavigator == null;
        boundNavigator = legacyNav;
        var processor = legacyNav.getNodeProcessor();
        var current = navigation;
        switch (navigationKind(legacyNav, legacy)) {
            case FLYING -> {
                if (current instanceof net.minecraft.world.entity.ai.navigation.FlyingPathNavigation) return;
                var control = new net.minecraft.world.entity.ai.navigation.FlyingPathNavigation(this, level());
                if (processor != null) {
                    control.setCanFloat(processor.getCanSwim());
                    control.setCanOpenDoors(processor.getCanOpenDoors());
                    control.setCanPassDoors(processor.getCanEnterDoors());
                }
                navigation = control;
            }
            case WATER -> {
                if (!(current instanceof net.minecraft.world.entity.ai.navigation.WaterBoundPathNavigation)) {
                    navigation = new net.minecraft.world.entity.ai.navigation.WaterBoundPathNavigation(this, level());
                }
            }
            default -> {
                if (!first && !(current instanceof net.minecraft.world.entity.ai.navigation.GroundPathNavigation)) navigation = createNavigation(level());
            }
        }
        if (current != navigation && current != null) current.stop();
    }

    private enum NavigationKind { GROUND, FLYING, WATER }

    /**
     * The modern navigation that moves the mob like its 1.12 navigator: a swimmer's stays in water (a ground navigation clamps
     * targets to the floor and refuses water nodes, so fish lay still on the bottom), a flyer's flies. A mod's own navigator that
     * extends PathNavigate directly (not the ground one) is a swimmer when its node processor is, and otherwise a flyer when the mob
     * floats (no gravity) or finds its nodes with a processor of its own: 1.12's ground walking lives in PathNavigateGround.
     */
    private static NavigationKind navigationKind(legacyconnector.v1_12_2.net.minecraft.pathfinding.PathNavigate nav, Entity legacy) {
        if (nav instanceof legacyconnector.v1_12_2.net.minecraft.pathfinding.PathNavigateFlying) return NavigationKind.FLYING;
        if (nav instanceof legacyconnector.v1_12_2.net.minecraft.pathfinding.PathNavigateSwimmer) return NavigationKind.WATER;
        if (nav instanceof legacyconnector.v1_12_2.net.minecraft.pathfinding.PathNavigateGround) return NavigationKind.GROUND;
        var processor = nav.getNodeProcessor();
        if (processor instanceof legacyconnector.v1_12_2.net.minecraft.pathfinding.SwimNodeProcessor) return NavigationKind.WATER;
        boolean floats;
        try {
            floats = legacy.hasNoGravity();
        } catch (RuntimeException | LinkageError e) {
            floats = false;
        }
        if (floats) return NavigationKind.FLYING;
        if (processor != null && !(processor instanceof legacyconnector.v1_12_2.net.minecraft.pathfinding.WalkNodeProcessor)) return NavigationKind.FLYING;
        return NavigationKind.GROUND;
    }

    /**
     * Modern random strolls and spawn placement rate positions with this; 1.12 mobs rated them with {@code getBlockPathWeight} (fish
     * prefer water, many mobs grass or darkness). Without this every water position of a fish scored 0 and was never picked.
     */
    @Override
    public float getWalkTargetValue(net.minecraft.core.BlockPos pos, net.minecraft.world.level.LevelReader reader) {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.EntityCreature creature
                && Hosts1122.overrides(legacy.getClass(), "getBlockPathWeight", legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.class)) {
            try {
                return creature.getBlockPathWeight(legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.mcc$of(pos));
            } catch (RuntimeException | LinkageError e) {
                Hosts1122.failed(legacy.getClass(), "getBlockPathWeight", e);
            }
        }
        return super.getWalkTargetValue(pos, reader);
    }

    @Override
    public Entity mcc$legacy() {
        return legacy;
    }

    private EntityLivingBase living() {
        return legacy instanceof EntityLivingBase l ? l : null;
    }

    private static legacyconnector.v1_12_2.net.minecraft.util.DamageSource legacySource(DamageSource source) {
        return legacyconnector.v1_12_2.net.minecraft.util.DamageSource.mcc$of(source);
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        this.entityData.define(DATA, new CompoundTag());
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (accessor == DATA && legacy != null && level().isClientSide()) DataSync1122.apply(legacy, entityData.get(DATA));
    }

    @Override
    protected void registerGoals() {
        // the legacy entity schedules its own AI tasks (EntityAITasks)
    }

    // ------------------------------------------------------------------ ticking

    private final dev.modding.legacyconnector.core.host.LegacyPartEntity.Parts parts = new dev.modding.legacyconnector.core.host.LegacyPartEntity.Parts();

    @Override
    public boolean isMultipartEntity() {
        return getParts().length > 0;
    }

    /** The legacy entity's hit boxes (see {@link dev.modding.legacyconnector.core.host.LegacyPartEntity}). */
    @Override
    public net.minecraftforge.entity.PartEntity<?>[] getParts() {
        // on a client whose spawn data has not arrived there is no legacy entity to ask yet
        if (legacy == null) return new net.minecraftforge.entity.PartEntity<?>[0];
        return parts.get(this, () -> Hosts1122.parts(legacy));
    }

    @Override
    public void tick() {
        if (legacy == null) {
            if (!level().isClientSide()) discard();
            return;
        }
        var ticking = legacy;
        dev.modding.legacyconnector.core.LegacyOffThread.runEntity(level(), ticking, () -> {
            ticking.mcc$beginTick();
            try {
                ticking.onUpdate();
                failedTicks = 0;
            } catch (RuntimeException | LinkageError e) {
                if (Hosts1122.tickFailed(this, ticking.getClass(), e, ++failedTicks)) discard();
            } finally {
                ticking.mcc$endTick();
            }
            parts.follow();
            if (!level().isClientSide()) {
                CompoundTag changed = DataSync1122.changed(ticking);
                if (changed != null) entityData.set(DATA, changed);
            }
        });
    }

    @Override
    public void mcc$superTick() {
        super.tick();
    }

    @Override
    public void baseTick() {
        var current = legacy;
        if (current == null) super.baseTick();
        else dev.modding.legacyconnector.core.LegacyOffThread.runEntity(level(), current, current::onEntityUpdate);
    }

    @Override
    public void mcc$superBaseTick() {
        super.baseTick();
    }

    @Override
    public void aiStep() {
        EntityLivingBase l = living();
        if (l == null) super.aiStep();
        else {
            dev.modding.legacyconnector.core.LegacyOffThread.runEntity(level(), l, () -> {
                boolean anchorStationary = srpStationary && !level().isClientSide();
                double anchorX = anchorStationary ? Entity.mcc$get$prevPosX(l) : 0.0D;
                double anchorZ = anchorStationary ? Entity.mcc$get$prevPosZ(l) : 0.0D;
                l.onLivingUpdate();
                if (anchorStationary) SrpStationary1122.restoreHorizontalPosition(l, anchorX, anchorZ);
            });
        }
    }

    @Override
    public void mcc$superAiStep() {
        super.aiStep();
        // 1.12 counted the interpolation steps down in onLivingUpdate; the modern entity counts its own
        if (legacy instanceof EntityLiving l && !HookState1122.customLerp(legacy)) l.newPosRotationIncrements = lerpSteps;
    }

    @Override
    protected void customServerAiStep() {
        dev.modding.legacyconnector.core.LegacyOffThread.runEntity(level(), legacy, () -> {
            syncNavigation();
            if (legacy instanceof EntityLiving l) l.mcc$serverAiStep();
        });
    }

    @Override
    protected net.minecraft.network.chat.Component getTypeName() {
        var name = Hosts1122.displayName(getType());
        return name != null ? name : super.getTypeName();
    }

    // ------------------------------------------------------------------ damage, death, drops

    @Override
    public boolean skipAttackInteraction(net.minecraft.world.entity.Entity attacker) {
        return legacy != null ? legacy.hitByEntity(EntityBridge1122.wrap(attacker)) : super.skipAttackInteraction(attacker);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (legacy == null) return super.hurt(source, amount);
        if (HookState1122.ownFireDamage(legacy, source, amount)) return false;
        return legacy.attackEntityFrom(legacySource(source), amount);
    }

    @Override
    public void lavaHurt() {
        if (!HookState1122.ownLavaDamage(legacy)) super.lavaHurt();
    }

    @Override
    public boolean mcc$superHurt(DamageSource source, float amount) {
        return super.hurt(source, amount);
    }

    @Override
    protected void actuallyHurt(DamageSource source, float amount) {
        EntityLivingBase l = living();
        if (l == null || !Hosts1122.overrides(legacy.getClass(), "damageEntity", legacyconnector.v1_12_2.net.minecraft.util.DamageSource.class, float.class)) {
            super.actuallyHurt(source, amount);
        } else {
            l.mcc$damageEntity(legacySource(source), amount);
        }
    }

    @Override
    public void mcc$superActuallyHurt(DamageSource source, float amount) {
        // legacy code calls damageEntity directly: NeoForge's actuallyHurt reads the damage container that only hurt() pushes
        super.actuallyHurt(source, amount);
    }

    /**
     * The /kill command (and anything else calling {@code kill()}): genericKill damage first, through the legacy attackEntityFrom. A legacy mob
     * that refuses direct damage (bosses taking damage only through their parts) is still killed, as the command promises: health 0 and the
     * mob's own death, so its death animation, drops and death hooks run as they would after a fatal hit.
     */
    @Override
    public void kill() {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "onKillCommand")) {
            legacy.onKillCommand();
            return;
        }
        super.kill();
        if (legacy == null || isRemoved() || isDeadOrDying()) return;
        setHealth(0.0F);
        die(damageSources().genericKill());
        if (!isDeadOrDying() && !isRemoved()) discard();
    }

    @Override
    public void die(DamageSource source) {
        EntityLivingBase l = living();
        if (l == null) super.die(source);
        else l.onDeath(legacySource(source));
    }

    @Override
    public void mcc$superDie(DamageSource source) {
        super.die(source);
    }

    @Override
    protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
        EntityLivingBase l = living();
        if (l == null) {
            super.dropCustomDeathLoot(source, looting, recentlyHit);
            return;
        }
        dropLevel = level() instanceof ServerLevel sl ? sl : null;
        dropSource = source;
        dropRecentlyHit = recentlyHit;
        try {
            var legacySource = legacySource(source);
            int adjLooting = ForgeEvents1122.lootingLevel(l, legacySource, looting);
            l.mcc$dropLoot(recentlyHit, adjLooting, legacySource);
        } catch (RuntimeException | LinkageError e) {
            Hosts1122.failed(legacy.getClass(), "dropping its loot", e);
        } finally {
            dropLevel = null;
            dropSource = null;
        }
    }

    @Override
    public void mcc$superDropEquipment() {
        if (dropSource != null) super.dropCustomDeathLoot(dropSource, 0, dropRecentlyHit);
    }

    @Override
    protected net.minecraft.resources.ResourceLocation getDefaultLootTable() {
        if (legacy instanceof EntityLiving l) {
            var table = l.mcc$lootTable();
            if (table != null) {
                return new net.minecraft.resources.ResourceLocation(dev.modding.legacyconnector.core.Ids.modernModId(table.getNamespace()),
                        table.getPath());
            }
        }
        return super.getDefaultLootTable();
    }

    @Override
    public int getExperienceReward() {
        EntityLivingBase l = living();
        return l != null ? l.mcc$experience() : super.getExperienceReward();
    }

    @Override
    public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "attackEntityAsMob", Entity.class)) {
            Entity t = EntityBridge1122.wrap(target);
            return t != null && l.attackEntityAsMob(t);
        }
        return super.doHurtTarget(target);
    }

    @Override
    public boolean mcc$superDoHurtTarget(net.minecraft.world.entity.Entity target) {
        return super.doHurtTarget(target);
    }

    @Override
    public void travel(net.minecraft.world.phys.Vec3 input) {
        EntityLivingBase l = living();
        if (l == null || inTravel || !Hosts1122.overrides(legacy.getClass(), "travel", float.class, float.class, float.class)) {
            super.travel(input);
            return;
        }
        limbTouched = false;
        l.travel((float) input.x, (float) input.y, (float) input.z);
        // a client copy whose override neither reached the base nor wrote the limb fields still walks from its position deltas
        if (!limbTouched && level().isClientSide()) calculateEntityAnimation(false);
    }

    private boolean inTravel;
    private boolean limbTouched;

    @Override
    public void mcc$limbTouched() {
        limbTouched = true;
    }

    @Override
    public void calculateEntityAnimation(boolean flying) {
        limbTouched = true;
        super.calculateEntityAnimation(flying);
    }

    @Override
    public void mcc$superTravel(float strafe, float vertical, float forward) {
        inTravel = true;
        try {
            super.travel(new net.minecraft.world.phys.Vec3(strafe, vertical, forward));
        } finally {
            inTravel = false;
        }
    }

    @Override
    public void jumpFromGround() {
        EntityLivingBase l = living();
        if (l != null && !inJump && Hosts1122.overrides(legacy.getClass(), "jump")) {
            inJump = true;
            try {
                l.mcc$jump();
            } finally {
                inJump = false;
            }
        } else {
            super.jumpFromGround();
        }
    }

    private boolean inJump;

    @Override
    public void mcc$superJump() {
        super.jumpFromGround();
    }

    @Override
    public void performRangedAttack(LivingEntity target, float power) {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.IRangedAttackMob r
                && EntityBridge1122.wrap(target) instanceof EntityLivingBase t) {
            r.attackEntityWithRangedAttack(t, power);
        }
    }

    @Override
    public void setTarget(LivingEntity target) {
        if (legacy instanceof EntityLiving l && !inSetTarget && Hosts1122.overrides(legacy.getClass(), "setAttackTarget", EntityLivingBase.class)) {
            inSetTarget = true;
            try {
                l.setAttackTarget(target == null ? null : (EntityLivingBase) EntityBridge1122.wrap(target));
            } finally {
                inSetTarget = false;
            }
        } else {
            super.setTarget(target);
        }
    }

    private boolean inSetTarget;

    @Override
    public void mcc$superSetTarget(LivingEntity target) {
        super.setTarget(target);
    }

    // ------------------------------------------------------------------ falling, the void, lightning, riding

    @Override
    public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
        if (legacy == null || hooks.inFall) return super.causeFallDamage(distance, multiplier, source);
        return hooks.fall(legacy, distance, multiplier, source);
    }

    @Override
    public void mcc$superFall(float distance, float multiplier) {
        hooks.superFall(distance, multiplier, (d, m, s) -> super.causeFallDamage(d, m, s), damageSources().fall());
    }

    @Override
    protected void onBelowWorld() {
        if (legacy == null) super.onBelowWorld();
        else legacy.mcc$outOfWorld();
    }

    @Override
    public void mcc$superOutOfWorld() {
        super.onBelowWorld();
    }

    @Override
    public void thunderHit(ServerLevel level, net.minecraft.world.entity.LightningBolt bolt) {
        if (legacy == null) super.thunderHit(level, bolt);
        else legacy.onStruckByLightning(HookState1122.wrapBolt(bolt));
    }

    @Override
    public void mcc$superThunderHit(ServerLevel level, net.minecraft.world.entity.LightningBolt bolt) {
        super.thunderHit(level, bolt);
    }

    /** 1.12 mounts name their steering rider through {@code getControllingPassenger} (horses: the first passenger; mods: any); modern steering follows it. */
    @Override
    public LivingEntity getControllingPassenger() {
        if (legacy != null && (legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.passive.AbstractHorse
                || Hosts1122.overrides(legacy.getClass(), "getControllingPassenger"))) {
            Entity rider = legacy.getControllingPassenger();
            if (rider != null && rider.mcc$entity instanceof LivingEntity living) return living;
            return null;
        }
        return super.getControllingPassenger();
    }

    // IJumpingMount (1.12): the rider's jump key charges the mount's jump power; the modern client shows the jump bar for canJump()
    @Override
    public void onPlayerJump(int power) {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.IJumpingMount m) m.setJumpPower(power);
    }

    @Override
    public boolean canJump() {
        return legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.IJumpingMount m && m.canJump();
    }

    @Override
    public void handleStartJump(int power) {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.IJumpingMount m) m.handleStartJump(power);
    }

    @Override
    public void handleStopJump() {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.IJumpingMount m) m.handleStopJump();
    }

    @Override
    protected void positionRider(net.minecraft.world.entity.Entity passenger, net.minecraft.world.entity.Entity.MoveFunction callback) {
        if (legacy != null && HookState1122.customRider(legacy)) legacy.updatePassenger(EntityBridge1122.wrap(passenger));
        else super.positionRider(passenger, callback);
    }

    @Override
    public void mcc$superPositionRider(net.minecraft.world.entity.Entity passenger) {
        super.positionRider(passenger, net.minecraft.world.entity.Entity::setPos);
    }

    @Override
    public void rideTick() {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "updateRidden")) legacy.updateRidden();
        else super.rideTick();
    }

    @Override
    public void mcc$superRideTick() {
        super.rideTick();
    }

    /**
     * Client: the server's velocity packet. 1.12 delivered it through setVelocity, which projectiles that move themselves override (they keep
     * the packet's velocity next to the interpolated position).
     */
    @Override
    public void lerpMotion(double x, double y, double z) {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "setVelocity", double.class, double.class, double.class)) legacy.setVelocity(x, y, z);
        else super.lerpMotion(x, y, z);
    }

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int steps, boolean teleport) {
        if (legacy != null && HookState1122.customLerp(legacy)) legacy.setPositionAndRotationDirect(x, y, z, yaw, pitch, steps, false);
        else {
            if (legacy instanceof EntityLiving l) l.mcc$interpolateTo(x, y, z, yaw, pitch, steps);
            super.lerpTo(x, y, z, yaw, pitch, steps, true);
        }
    }

    @Override
    public void mcc$superLerpTo(double x, double y, double z, float yaw, float pitch, int steps) {
        super.lerpTo(x, y, z, yaw, pitch, steps, true);
    }

    @Override
    public void handleEntityEvent(byte id) {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "handleStatusUpdate", byte.class)) legacy.handleStatusUpdate(id);
        else super.handleEntityEvent(id);
    }

    @Override
    public void mcc$superHandleEntityEvent(byte id) {
        super.handleEntityEvent(id);
    }

    @Override
    public boolean isPushedByFluid() {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "isPushedByWater")) return legacy.isPushedByWater();
        return super.isPushedByFluid();
    }

    @Override
    public void startSeenByPlayer(net.minecraft.server.level.ServerPlayer player) {
        super.startSeenByPlayer(player);
        if (legacy != null) HookState1122.startTracking(legacy, player);
    }

    @Override
    public void stopSeenByPlayer(net.minecraft.server.level.ServerPlayer player) {
        super.stopSeenByPlayer(player);
        if (legacy != null) HookState1122.stopTracking(legacy, player);
    }

    // ------------------------------------------------------------------ collisions, effects, kills

    private static final Class<?>[] DAMAGE_PARAMS = {legacyconnector.v1_12_2.net.minecraft.util.DamageSource.class, float.class};

    @Override
    protected void doPush(net.minecraft.world.entity.Entity other) {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "collideWithEntity", Entity.class)) l.mcc$collideWithEntity(EntityBridge1122.wrap(other));
        else super.doPush(other);
    }

    @Override
    public void mcc$superDoPush(net.minecraft.world.entity.Entity other) {
        super.doPush(other);
    }

    @Override
    protected float getDamageAfterMagicAbsorb(DamageSource source, float amount) {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "applyPotionDamageCalculations", DAMAGE_PARAMS)) {
            return l.mcc$applyPotionDamageCalculations(legacySource(source), amount);
        }
        return super.getDamageAfterMagicAbsorb(source, amount);
    }

    @Override
    public float mcc$superMagicAbsorb(DamageSource source, float amount) {
        return super.getDamageAfterMagicAbsorb(source, amount);
    }

    @Override
    protected float getDamageAfterArmorAbsorb(DamageSource source, float amount) {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "applyArmorCalculations", DAMAGE_PARAMS)) {
            return l.mcc$applyArmorCalculations(legacySource(source), amount);
        }
        return super.getDamageAfterArmorAbsorb(source, amount);
    }

    @Override
    public float mcc$superArmorAbsorb(DamageSource source, float amount) {
        return super.getDamageAfterArmorAbsorb(source, amount);
    }

    /** A legacy getTotalArmorValue override (a fixed armour value instead of the ARMOR attribute) is the armour the damage formula and the HUD read. */
    @Override
    public int getArmorValue() {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "getTotalArmorValue")) return l.getTotalArmorValue();
        return super.getArmorValue();
    }

    @Override
    public int mcc$superArmorValue() {
        return super.getArmorValue();
    }

    /**
     * A legacy entity that keeps its equipment itself (overrides {@code getItemStackFromSlot}, e.g. a mannequin holding a suit in its own
     * list) answers for its slots: vanilla's equipment sync to the clients, the armour value and the armour layers read getItemBySlot,
     * as 1.12's EntityLivingBase.onUpdate read getItemStackFromSlot to send SPacketEntityEquipment. Without this the client copy never
     * got the stacks and drew the entity bare.
     */
    @Override
    public net.minecraft.world.item.ItemStack getItemBySlot(net.minecraft.world.entity.EquipmentSlot slot) {
        EntityLivingBase l = living();
        if (l != null && !inEquipment
                && Hosts1122.overrides(legacy.getClass(), "getItemStackFromSlot", legacyconnector.v1_12_2.net.minecraft.inventory.EntityEquipmentSlot.class)) {
            inEquipment = true;
            try {
                return dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.toModernLive(l.getItemStackFromSlot(EntityLivingBase.mcc$slot(slot)));
            } catch (RuntimeException e) {
                Hosts1122.failed(legacy.getClass(), "getItemStackFromSlot", e);
            } finally {
                inEquipment = false;
            }
        }
        return super.getItemBySlot(slot);
    }

    /** The other half: equipment set by vanilla (the client's equipment packet, commands, dispensers) goes to a legacy setItemStackToSlot override. */
    @Override
    public void setItemSlot(net.minecraft.world.entity.EquipmentSlot slot, net.minecraft.world.item.ItemStack stack) {
        EntityLivingBase l = living();
        if (l != null && !inEquipment
                && Hosts1122.overrides(legacy.getClass(), "setItemStackToSlot", legacyconnector.v1_12_2.net.minecraft.inventory.EntityEquipmentSlot.class,
                        legacyconnector.v1_12_2.net.minecraft.item.ItemStack.class)) {
            inEquipment = true;
            try {
                l.setItemStackToSlot(EntityLivingBase.mcc$slot(slot), dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.fromModern(stack));
                return;
            } catch (RuntimeException e) {
                Hosts1122.failed(legacy.getClass(), "setItemStackToSlot", e);
            } finally {
                inEquipment = false;
            }
        }
        super.setItemSlot(slot, stack);
    }

    /** Set while a legacy equipment override runs: its super call (the shim's slot view) reaches the host's own slots. */
    private boolean inEquipment;

    @Override
    protected int decreaseAirSupply(int air) {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "decreaseAirSupply", int.class)) return l.mcc$decreaseAirSupply(air);
        return super.decreaseAirSupply(air);
    }

    @Override
    public int mcc$superDecreaseAirSupply(int air) {
        return super.decreaseAirSupply(air);
    }

    @Override
    public boolean canDrownInFluidType(net.minecraftforge.fluids.FluidType type) {
        EntityLivingBase l = living();
        // any water of 1.12 (a mod's own water fluid too, see FluidBridge1122.isWaterType)
        if (l != null && dev.modding.legacyconnector.v1_12_2.bridge.FluidBridge1122.isWaterType(type) && l.canBreatheUnderwater()) return false;
        return super.canDrownInFluidType(type);
    }

    @Override
    protected void tickDeath() {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "onDeathUpdate")) l.mcc$onDeathUpdate();
        else super.tickDeath();
    }

    private boolean inLegacySetDead;
    /** LC_DEBUG=removal in the client/server test scripts logs a stack trace for every hosted mob removal (finds who discards an entity). */
    private static final boolean TRACE_REMOVAL = String.valueOf(System.getenv("LC_DEBUG")).contains("removal");

    /**
     * 1.12's death animation ends in {@code setDead()}, which mods override to do their last act (Kindred Legacy hands the owner the
     * tameable's summon item). The modern game removes a killed mob without it, so the mod's override runs here, once, before the removal.
     */
    @Override
    public void remove(net.minecraft.world.entity.Entity.RemovalReason reason) {
        if (TRACE_REMOVAL && !level().isClientSide() && !isRemoved() && legacy != null) {
            org.slf4j.LoggerFactory.getLogger("LegacyConnector/Removal").warn("{} removed ({}) at {}", legacy.getClass().getName(), reason, blockPosition(),
                    new Throwable("removal trace"));
        }
        if (reason == RemovalReason.KILLED && !inLegacySetDead && !isRemoved() && legacy != null
                && Hosts1122.overrides(legacy.getClass(), "setDead")) {
            inLegacySetDead = true;
            try {
                legacy.setDead();
            } catch (Throwable t) {
                Hosts1122.failed(legacy.getClass(), "setDead", t);
            } finally {
                inLegacySetDead = false;
            }
            if (isRemoved()) return;
        }
        super.remove(reason);
    }

    @Override
    public void mcc$superTickDeath() {
        super.tickDeath();
    }

    @Override
    public boolean canBeAffected(net.minecraft.world.effect.MobEffectInstance effect) {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "isPotionApplicable", legacyconnector.v1_12_2.net.minecraft.potion.PotionEffect.class)) {
            var wrapped = legacyconnector.v1_12_2.net.minecraft.potion.PotionEffect.mcc$fromModern(effect);
            if (wrapped != null) return l.isPotionApplicable(wrapped);
        }
        return super.canBeAffected(effect);
    }

    @Override
    public boolean isInvertedHealAndHarm() {
        EntityLivingBase l = living();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "isEntityUndead")) return l.isEntityUndead();
        if (l != null && Hosts1122.overrides(legacy.getClass(), "getCreatureAttribute")) {
            return l.getCreatureAttribute() == legacyconnector.v1_12_2.net.minecraft.entity.EnumCreatureAttribute.UNDEAD;
        }
        return super.isInvertedHealAndHarm();
    }

    @Override
    public boolean killedEntity(ServerLevel level, LivingEntity victim) {
        boolean result = super.killedEntity(level, victim);
        if (legacy != null && EntityBridge1122.wrap(victim) instanceof EntityLivingBase v) legacy.onKillEntity(v);
        return result;
    }

    @Override
    public boolean fireImmune() {
        return legacy != null ? legacy.mcc$fireImmune() || super.fireImmune() : super.fireImmune();
    }

    // ------------------------------------------------------------------ sounds

    @Override
    protected SoundEvent getAmbientSound() {
        return legacy instanceof EntityLiving l ? Sounds1122.modern(l.mcc$ambientSound()) : super.getAmbientSound();
    }

    /** 1.12 played the ambient sound through {@code playLivingSound}, which mods override (a mammoth's trumpet, a pitch change): run theirs. */
    @Override
    public void playAmbientSound() {
        if (legacy instanceof EntityLiving l) l.playLivingSound();
        else super.playAmbientSound();
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource source) {
        EntityLivingBase l = living();
        return l != null ? Sounds1122.modern(l.mcc$hurtSound(legacySource(source))) : super.getHurtSound(source);
    }

    @Override
    protected SoundEvent getDeathSound() {
        EntityLivingBase l = living();
        return l != null ? Sounds1122.modern(l.mcc$deathSound()) : super.getDeathSound();
    }

    /** 1.12 {@code getFallSound(height)}: more than 4 blocks is the big fall. A mod's null is silence. */
    @Override
    public Fallsounds getFallSounds() {
        EntityLivingBase l = living();
        if (l == null) return super.getFallSounds();
        SoundEvent small = Sounds1122.modern(l.mcc$fallSound(4)), big = Sounds1122.modern(l.mcc$fallSound(5));
        return new Fallsounds(small == null ? net.minecraft.sounds.SoundEvents.EMPTY : small, big == null ? net.minecraft.sounds.SoundEvents.EMPTY : big);
    }

    @Override
    protected float getSoundVolume() {
        EntityLivingBase l = living();
        return l != null ? l.mcc$soundVolume() : super.getSoundVolume();
    }

    @Override
    public float getVoicePitch() {
        EntityLivingBase l = living();
        return l != null ? l.mcc$soundPitch() : super.getVoicePitch();
    }

    @Override
    public int getAmbientSoundInterval() {
        return legacy instanceof EntityLiving l ? l.getTalkInterval() : super.getAmbientSoundInterval();
    }

    private boolean inSoundSource;

    /**
     * The sound category of the legacy entity: 1.12's EntityMob (and mods overriding getSoundCategory) play as HOSTILE, but a host is a
     * PathfinderMob, whose modern ambient/hurt/death/step sounds played as NEUTRAL (Scape and Run: Parasites' mobs followed the "Friendly
     * Creatures" slider, #110). The legacy default asks the host back, hence the guard.
     */
    @Override
    public net.minecraft.sounds.SoundSource getSoundSource() {
        if (legacy == null || inSoundSource) return super.getSoundSource();
        inSoundSource = true;
        try {
            var category = legacy.getSoundCategory();
            return category != null ? category.mcc$modern() : super.getSoundSource();
        } catch (RuntimeException | LinkageError e) {
            return super.getSoundSource();
        } finally {
            inSoundSource = false;
        }
    }

    // ------------------------------------------------------------------ spawning, despawning, interaction, size

    private net.minecraft.world.level.ServerLevelAccessor spawnLevel;
    private net.minecraft.world.entity.MobSpawnType spawnType;

    /** A mod's {@code onInitialSpawn} runs as the modern spawn finalization; its {@code super} call reaches the modern one. */
    @Override
    public net.minecraft.world.entity.SpawnGroupData finalizeSpawn(net.minecraft.world.level.ServerLevelAccessor level, net.minecraft.world.DifficultyInstance difficulty,
            net.minecraft.world.entity.MobSpawnType type, net.minecraft.world.entity.SpawnGroupData data, net.minecraft.nbt.CompoundTag tag) {
        if (!(legacy instanceof EntityLiving l)) {
            return super.finalizeSpawn(level, difficulty, type, data, tag);
        }
        spawnLevel = level;
        spawnType = type;
        boolean region = !(level instanceof ServerLevel);
        if (region) l.mcc$worldOverride = level;
        try {
            var result = l.onInitialSpawn(legacyconnector.v1_12_2.net.minecraft.world.DifficultyInstance.mcc$of(difficulty), SpawnData1122.Group.legacy(data));
            return SpawnData1122.Group.modern(result);
        } catch (RuntimeException | LinkageError e) {
            Hosts1122.failed(legacy.getClass(), "onInitialSpawn", e);
            return data;
        } finally {
            if (region) l.mcc$worldOverride = null;
            spawnLevel = null;
            spawnType = null;
        }
    }

    /** The modern spawn finalization (random follow range bonus, left-handedness) for the base {@code onInitialSpawn}. */
    public net.minecraft.world.entity.SpawnGroupData mcc$superFinalizeSpawn(net.minecraft.world.DifficultyInstance difficulty,
            net.minecraft.world.entity.SpawnGroupData data) {
        var level = spawnLevel != null ? spawnLevel : level() instanceof ServerLevel sl ? sl : null;
        if (level == null) return data;
        if (!(level instanceof ServerLevel sl && sl.getServer().isSameThread())) {
            // off the server thread (chunk population on a worker, e.g. C2ME) the level's RandomSource may be bound to the
            // server thread: apply the vanilla follow range bonus and left-handedness with a thread-safe source instead
            var rnd = net.minecraft.util.RandomSource.createThreadSafe();
            var follow = getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE);
            if (follow != null) {
                follow.addPermanentModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                        "Random spawn bonus", rnd.triangle(0.0, 0.11485000171139358),
                        net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_BASE));
            }
            setLeftHanded(rnd.nextFloat() < 0.05F);
            return data;
        }
        return super.finalizeSpawn(level, difficulty, spawnType != null ? spawnType : net.minecraft.world.entity.MobSpawnType.NATURAL, data, null);
    }

    @Override
    public boolean checkSpawnRules(net.minecraft.world.level.LevelAccessor level, net.minecraft.world.entity.MobSpawnType reason) {
        if (!(legacy instanceof EntityLiving l)) return super.checkSpawnRules(level, reason);
        // during chunk generation `level` is the generation region, not the entity's level
        boolean region = !(level instanceof ServerLevel);
        if (region) l.mcc$worldOverride = level;
        try {
            // 1.12's natural spawner checked the class's spawn placement (EntitySpawnPlacementRegistry) before getCanSpawnHere
            if ((reason == net.minecraft.world.entity.MobSpawnType.NATURAL || reason == net.minecraft.world.entity.MobSpawnType.CHUNK_GENERATION)
                    && level != null) {
                Object placement = dev.modding.legacyconnector.v1_12_2.bridge.RuntimeApis1122.placementOf(l.getClass());
                if (placement != null && !dev.modding.legacyconnector.v1_12_2.bridge.RuntimeApis1122.placementAllows(placement, dev.modding.legacyconnector.v1_12_2.bridge.WorldBridge1122.wrap(level),
                        new legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos(l))) {
                    return false;
                }
            }
            // 1.12's chunk-generation spawning (WorldEntitySpawner.performWorldGenSpawning) only checked the placement type and isNotColliding,
            // never getCanSpawnHere: animals spawn on any solid ground there, not only on their spawnable block (Candy World's gummy bears
            // on gummy blocks, which natural spawning refuses)
            if (reason == net.minecraft.world.entity.MobSpawnType.CHUNK_GENERATION) return true;
            return l.getCanSpawnHere();
        } catch (RuntimeException | LinkageError e) {
            return false;
        } finally {
            if (region) l.mcc$worldOverride = null;
        }
    }

    @Override
    public boolean checkSpawnObstruction(net.minecraft.world.level.LevelReader level) {
        if (!(legacy instanceof EntityLiving l) || !(level instanceof ServerLevel)) return super.checkSpawnObstruction(level);
        try {
            return l.isNotColliding();
        } catch (RuntimeException | LinkageError e) {
            return super.checkSpawnObstruction(level);
        }
    }

    /**
     * Despawning goes through the legacy {@code despawnEntity}, as in 1.12: a boss that overrides it with nothing stays however far the players are,
     * one that calls super gets the game's rules. What Peaceful removes goes afterwards (Twilight Forest's bosses put their spawner back first).
     */
    @Override
    public void checkDespawn() {
        if (!(legacy instanceof EntityLiving l) || level().isClientSide()) {
            super.checkDespawn();
            return;
        }
        try {
            l.mcc$despawnEntity();
        } catch (RuntimeException | LinkageError e) {
            super.checkDespawn();
            return;
        }
        if (!isRemoved() && level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL && shouldDespawnInPeaceful()) discard();
    }

    /** The game's own despawn rules: what the base {@code EntityLiving.despawnEntity} does. */
    public void mcc$vanillaDespawn() {
        super.checkDespawn();
    }

    @Override
    public boolean removeWhenFarAway(double distanceSq) {
        return legacy instanceof EntityLiving l ? l.mcc$canDespawn() : super.removeWhenFarAway(distanceSq);
    }

    @Override
    public boolean requiresCustomPersistence() {
        return super.requiresCustomPersistence() || legacy instanceof EntityLiving l && l.isNoDespawnRequired();
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        // a living entity that is no EntityLiving (a stand, a dummy, an easel) has only Entity's own hook
        if (legacy != null && !(legacy instanceof EntityLiving)) return HookState1122.interact(legacy, player, hand, level().isClientSide());
        if (!(legacy instanceof EntityLiving l) || !(EntityBridge1122.wrap(player) instanceof EntityPlayer p)) return InteractionResult.PASS;
        try {
            return l.mcc$processInteract(p, HookState1122.hand(hand)) ? InteractionResult.sidedSuccess(level().isClientSide()) : InteractionResult.PASS;
        } finally {
            LiveStacks1122.flushAll();
        }
    }

    @Override
    public InteractionResult mcc$superMobInteract(Player player, InteractionHand hand) {
        return super.mobInteract(player, hand);
    }

    @Override
    public InteractionResult interactAt(Player player, net.minecraft.world.phys.Vec3 vec, InteractionHand hand) {
        if (legacy == null) return InteractionResult.PASS;
        return HookState1122.interactAt(legacy, player, vec, hand);
    }

    @Override
    public void playerTouch(Player player) {
        if (legacy != null && EntityBridge1122.wrap(player) instanceof EntityPlayer p) legacy.onCollideWithPlayer(p);
    }

    @Override
    public boolean isPickable() {
        return legacy == null ? super.isPickable() : legacy.canBeCollidedWith();
    }

    @Override
    public boolean isPushable() {
        return legacy == null ? super.isPushable() : legacy.canBePushed();
    }

    @Override
    public void mcc$setSize(float width, float height) {
        // still in the legacy entity's constructor: its size is its type's (spawn room checks read the type)
        if (legacy == null) dev.modding.legacyconnector.core.host.LegacyTypeSize.constructed(getType(), width, height);
        if (width == this.width && height == this.height) return;
        this.width = width;
        this.height = height;
        refreshDimensions();
    }

    @Override
    public EntityDimensions getDimensions(Pose pose) {
        return width > 0 ? EntityDimensions.scalable(width, height) : super.getDimensions(pose);
    }

    // ------------------------------------------------------------------ saving and spawn data

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (legacy == null) return;
        // a throwing writeEntityToNBT must not fail the chunk save: the last good legacy keys are saved instead
        lastGoodNbt = dev.modding.legacyconnector.core.NbtSaveGuard.guardInPlace(tag, lastGoodNbt, () -> {
            legacy.mcc$saveExtended(new NBTTagCompound(tag));
            legacy.mcc$writeEntityToNBT(new NBTTagCompound(tag));
            legacy.mcc$writeCaps(new NBTTagCompound(tag));
        }, legacy, net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(getType()), blockPosition().toShortString());
        // a legacy owned entity (tameable) also exposes its owner the modern way: "Owner" as a UUID int array, as vanilla tameables save it
        UUID owner = getOwnerUUID();
        if (owner != null && !tag.contains("Owner")) tag.putUUID("Owner", owner);
    }

    /** {@code /execute on owner}, owner checks of vanilla code: the owner of a legacy {@code IEntityOwnable} (tamed animals). */
    @Override
    public UUID getOwnerUUID() {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.IEntityOwnable owned) {
            try {
                return owned.getOwnerId();
            } catch (RuntimeException | LinkageError e) {
                return null;
            }
        }
        return null;
    }

    @Override
    public boolean shouldBeSaved() {
        return super.shouldBeSaved() && Hosts1122.legacyKeeps(this, false);
    }

    @Override
    public boolean saveAsPassenger(CompoundTag tag) {
        return Hosts1122.legacyKeeps(this, true) && super.saveAsPassenger(tag);
    }

    /** The legacy keys of this entity's last successful save (see NbtSaveGuard). */
    private CompoundTag lastGoodNbt;

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (legacy == null) return;
        try {
            legacy.mcc$loadExtended(new NBTTagCompound(tag));
            legacy.mcc$readEntityFromNBT(new NBTTagCompound(tag));
            legacy.mcc$readCaps(new NBTTagCompound(tag));
        } catch (RuntimeException | LinkageError e) {
            Hosts1122.nbtFailure(this, "reading", e);
        }
    }

    @Override
    public void writeSpawnData(FriendlyByteBuf buf) {
        SpawnData1122.write(this, legacy, buf);
    }

    @Override
    public void readSpawnData(FriendlyByteBuf buf) {
        Entity read = SpawnData1122.read(this, legacy, buf);
        if (legacy == null && read != null) {
            legacy = read;
            srpStationary = SrpStationary1122.isStationary(legacy);
            EntityBridge1122.bind(legacy, this);
        }
    }

    // ------------------------------------------------------------------ 1.12.2 methods the game asked the entity (HostForwards1122)

    @Override
    public void onAddedToWorld() {
        super.onAddedToWorld();
        HostForwards1122.added(legacy);
    }

    @Override
    public void onRemovedFromWorld() {
        super.onRemovedFromWorld();
        HostForwards1122.removed(legacy);
    }

    @Override
    public boolean shouldBlockExplode(net.minecraft.world.level.Explosion explosion, net.minecraft.world.level.BlockGetter level, net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState state, float power) {
        Boolean own = HostForwards1122.explosionDestroys(legacy, explosion, pos, state, power);
        return own != null ? own : super.shouldBlockExplode(explosion, level, pos, state, power);
    }

    @Override
    public float getBlockExplosionResistance(net.minecraft.world.level.Explosion explosion, net.minecraft.world.level.BlockGetter level, net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState state, net.minecraft.world.level.material.FluidState fluid, float resistance) {
        Float own = HostForwards1122.explosionResistance(legacy, explosion, pos, state);
        return own != null ? own : super.getBlockExplosionResistance(explosion, level, pos, state, fluid, resistance);
    }

    @Override
    public boolean legacyconnector$ownSteering() {
        return HostForwards1122.ownSteering(legacy);
    }

    @Override
    public boolean isControlledByLocalInstance() {
        Boolean here = HostForwards1122.steeredHere(legacy);
        return here != null ? here : super.isControlledByLocalInstance();
    }

    @Override
    public boolean is(net.minecraft.world.entity.Entity other) {
        return super.is(other) || HostForwards1122.sameEntity(legacy, other);
    }

    @Override
    protected boolean canRide(net.minecraft.world.entity.Entity vehicle) {
        Boolean rides = HostForwards1122.canRide(legacy, vehicle);
        return rides != null ? rides && super.canRide(vehicle) : super.canRide(vehicle);
    }

    @Override
    protected boolean canAddPassenger(net.minecraft.world.entity.Entity passenger) {
        Boolean fits = HostForwards1122.canFit(legacy, passenger);
        return fits != null ? fits : super.canAddPassenger(passenger);
    }

    @Override
    protected void addPassenger(net.minecraft.world.entity.Entity passenger) {
        if (!HostForwards1122.addPassenger(legacy, passenger)) super.addPassenger(passenger);
    }

    @Override
    protected void removePassenger(net.minecraft.world.entity.Entity passenger) {
        if (!HostForwards1122.removePassenger(legacy, passenger)) super.removePassenger(passenger);
    }

    @Override
    public boolean canRiderInteract() {
        Boolean interact = HostForwards1122.riderInteract(legacy);
        return interact != null ? interact : super.canRiderInteract();
    }

    @Override
    public boolean dismountsUnderwater() {
        Boolean off = HostForwards1122.dismountsUnderwater(legacy, getFirstPassenger());
        return off != null ? off : super.dismountsUnderwater();
    }

    @Override
    public boolean isInvulnerableTo(net.minecraft.world.damagesource.DamageSource source) {
        return super.isInvulnerableTo(source) || HostForwards1122.invulnerable(legacy, source);
    }

    @Override
    public boolean isAttackable() {
        Boolean answer = HostForwards1122.attackable(legacy);
        return answer != null ? answer : super.isAttackable();
    }

    @Override
    public boolean ignoreExplosion() {
        Boolean answer = HostForwards1122.immuneToExplosions(legacy);
        return answer != null ? answer : super.ignoreExplosion();
    }

    @Override
    public boolean isInvulnerable() {
        Boolean answer = HostForwards1122.invulnerableFlag(legacy);
        return answer != null ? answer : super.isInvulnerable();
    }

    @Override
    public net.minecraft.world.level.material.PushReaction getPistonPushReaction() {
        var answer = HostForwards1122.pushReaction(legacy);
        return answer != null ? answer : super.getPistonPushReaction();
    }

    @Override
    public boolean canCollideWith(net.minecraft.world.entity.Entity other) {
        return super.canCollideWith(other) || !isPassengerOfSameVehicle(other) && HostForwards1122.collidesWith(legacy, other);
    }

    @Override
    protected boolean shouldDropLoot() {
        Boolean answer = HostForwards1122.dropsLoot(legacy);
        return answer != null ? answer : super.shouldDropLoot();
    }

    @Override
    public boolean isAffectedByPotions() {
        Boolean answer = HostForwards1122.hitByPotions(legacy);
        return answer != null ? answer : super.isAffectedByPotions();
    }

    @Override
    protected void pushEntities() {
        if (!HostForwards1122.pushesEntities(legacy)) super.pushEntities();
    }

    // ------------------------------------------------------------------ Entity hooks the modern movement code reaches

    /** 1.12 {@code canTriggerWalking}: false means no step sounds, trampling or step events. */
    @Override
    protected net.minecraft.world.entity.Entity.MovementEmission getMovementEmission() {
        if (legacy != null && HookState1122.customWalking(legacy) && !legacy.mcc$canTriggerWalking()) return net.minecraft.world.entity.Entity.MovementEmission.NONE;
        return super.getMovementEmission();
    }

    /** 1.12 {@code updateFallState}, called by move() with the block landed on. */
    @Override
    protected void checkFallDamage(double y, boolean onGround, net.minecraft.world.level.block.state.BlockState state, net.minecraft.core.BlockPos pos) {
        if (legacy == null || hooks.inFallState || !HookState1122.customFallState(legacy)) super.checkFallDamage(y, onGround, state, pos);
        else hooks.fallState(legacy, y, onGround, state, pos);
    }

    /** 1.12 {@code playStepSound(pos, block)}. */
    @Override
    protected void playStepSound(net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        if (legacy != null && HookState1122.customStepSound(legacy)) {
            legacy.mcc$playStepSound(legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos.mcc$of(pos),
                    dev.modding.legacyconnector.v1_12_2.bridge.StatesBridge1122.legacyBlock(state));
        } else {
            super.playStepSound(pos, state);
        }
    }

    /** 1.12 / Forge {@code getPickedResult}: the stack the middle click gives. */
    @Override
    public net.minecraft.world.item.ItemStack getPickResult() {
        if (legacy != null && HookState1122.customPick(legacy)) {
            var stack = legacy.getPickedResult(null);
            return stack == null || stack.isEmpty() ? null : dev.modding.legacyconnector.v1_12_2.bridge.Stacks1122.toModern(stack);
        }
        return super.getPickResult();
    }

    /** 1.12 {@code isOnLadder}. */
    @Override
    public boolean onClimbable() {
        if (legacy != null && !hooks.inLadder && Hosts1122.overrides(legacy.getClass(), "isOnLadder")) return hooks.ladder((EntityLivingBase) legacy);
        return super.onClimbable();
    }

    @Override
    public boolean mcc$superOnClimbable() {
        return super.onClimbable();
    }

    /** 1.12 {@code isMovementBlocked}: the mob stands still (freezes, is held) while it says so. */
    @Override
    protected boolean isImmobile() {
        if (legacy instanceof EntityLivingBase l && Hosts1122.overrides(legacy.getClass(), "isMovementBlocked")) return l.mcc$isMovementBlocked();
        return super.isImmobile();
    }

    /** 1.12 {@code getMaxSpawnedInChunk}: the biggest spawn pack. */
    @Override
    public int getMaxSpawnClusterSize() {
        if (legacy instanceof legacyconnector.v1_12_2.net.minecraft.entity.EntityLiving l && Hosts1122.overrides(legacy.getClass(), "getMaxSpawnedInChunk")) return l.getMaxSpawnedInChunk();
        return super.getMaxSpawnClusterSize();
    }
}
