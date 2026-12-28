package dev.modding.legacyconnector.v1_12_2.entity;

import legacyconnector.v1_12_2.net.minecraft.entity.Entity;
import legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_12_2.net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraftforge.entity.IEntityAdditionalSpawnData;
import dev.modding.legacyconnector.v1_12_2.bridge.EntityBridge1122;

/**
 * Host of a 1.12.2 projectile (arrows, throwables, every other {@code IProjectile}, and fireballs): the plain entity host with a modern
 * {@link net.minecraft.world.entity.projectile.Projectile} as its parent, so modern code that looks for projectiles (shields, walls,
 * deflection) finds legacy ones. The legacy update still flies it; a modern {@link #onHit} runs the legacy impact code.
 */
public class ProjectileHost1122 extends net.minecraft.world.entity.projectile.Projectile implements Host1122, IEntityAdditionalSpawnData {
    static final EntityDataAccessor<CompoundTag> DATA = SynchedEntityData.defineId(ProjectileHost1122.class, EntityDataSerializers.COMPOUND_TAG);

    private Entity legacy;
    private float width = -1.0F;
    private float height = -1.0F;
    private int failedTicks;
    private final HookState1122 hooks = new HookState1122();

    public ProjectileHost1122(EntityType<? extends ProjectileHost1122> type, Level level, Entity adopted) {
        super(type, level);
        if (adopted != null) {
            legacy = adopted;
        } else {
            Class<?> cls = Hosts1122.classFor(type);
            if (cls != null) legacy = Hosts1122.construct(cls, this, level);
        }
        if (legacy != null) EntityBridge1122.bind(legacy, this);
    }

    @Override
    public Entity mcc$legacy() {
        return legacy;
    }

    @Override
    protected void defineSynchedData() {
        this.entityData.define(DATA, new CompoundTag());
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (accessor == DATA && legacy != null && level().isClientSide()) DataSync1122.apply(legacy, entityData.get(DATA));
    }

    private void syncData() {
        if (legacy == null || level().isClientSide()) return;
        CompoundTag changed = DataSync1122.changed(legacy);
        if (changed != null) entityData.set(DATA, changed);
    }

    // ------------------------------------------------------------------ ticking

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
            syncData();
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
    protected net.minecraft.network.chat.Component getTypeName() {
        var name = Hosts1122.displayName(getType());
        return name != null ? name : super.getTypeName();
    }

    // ------------------------------------------------------------------ damage and interaction

    @Override
    public boolean skipAttackInteraction(net.minecraft.world.entity.Entity attacker) {
        return legacy != null ? legacy.hitByEntity(EntityBridge1122.wrap(attacker)) : super.skipAttackInteraction(attacker);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (legacy == null || HookState1122.ownFireDamage(legacy, source, amount)) return false;
        return legacy.attackEntityFrom(legacyconnector.v1_12_2.net.minecraft.util.DamageSource.mcc$of(source), amount);
    }

    @Override
    public void lavaHurt() {
        if (!HookState1122.ownLavaDamage(legacy)) super.lavaHurt();
    }

    @Override
    public boolean mcc$superHurt(DamageSource source, float amount) {
        if (isInvulnerableTo(source)) return false;
        markHurt();
        return false;
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (legacy == null) return InteractionResult.PASS;
        return HookState1122.interact(legacy, player, hand, level().isClientSide());
    }

    @Override
    public InteractionResult interactAt(Player player, net.minecraft.world.phys.Vec3 vec, InteractionHand hand) {
        if (legacy == null) return InteractionResult.PASS;
        return HookState1122.interactAt(legacy, player, vec, hand);
    }

    @Override
    public void handleEntityEvent(byte id) {
        if (legacy != null) legacy.handleStatusUpdate(id);
        else super.handleEntityEvent(id);
    }

    @Override
    public void mcc$superHandleEntityEvent(byte id) {
        super.handleEntityEvent(id);
    }

    @Override
    public void push(net.minecraft.world.entity.Entity other) {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "applyEntityCollision", Entity.class)) {
            var wrapped = EntityBridge1122.wrap(other);
            if (wrapped != null) legacy.applyEntityCollision(wrapped);
        } else {
            super.push(other);
        }
    }

    @Override
    public void playerTouch(Player player) {
        if (legacy != null && EntityBridge1122.wrap(player) instanceof EntityPlayer p) legacy.onCollideWithPlayer(p);
    }

    @Override
    public boolean isPickable() {
        return legacy != null && legacy.canBeCollidedWith();
    }

    @Override
    public boolean isPushable() {
        return legacy != null && legacy.canBePushed();
    }

    @Override
    public boolean displayFireAnimation() {
        return legacy != null ? legacy.canRenderOnFire() : super.displayFireAnimation();
    }

    @Override
    public boolean canBeCollidedWith() {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "getCollisionBoundingBox")) return legacy.getCollisionBoundingBox() != null;
        return super.canBeCollidedWith();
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
    public void thunderHit(net.minecraft.server.level.ServerLevel level, net.minecraft.world.entity.LightningBolt bolt) {
        if (legacy == null) super.thunderHit(level, bolt);
        else legacy.onStruckByLightning(HookState1122.wrapBolt(bolt));
    }

    @Override
    public void mcc$superThunderHit(net.minecraft.server.level.ServerLevel level, net.minecraft.world.entity.LightningBolt bolt) {
        super.thunderHit(level, bolt);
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
        else super.lerpTo(x, y, z, yaw, pitch, steps, true);
    }

    @Override
    public void mcc$superLerpTo(double x, double y, double z, float yaw, float pitch, int steps) {
        super.lerpTo(x, y, z, yaw, pitch, steps, true);
    }

    @Override
    public boolean isPushedByFluid() {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "isPushedByWater")) return legacy.isPushedByWater();
        return super.isPushedByFluid();
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "isInRangeToRenderDist", double.class)) return legacy.isInRangeToRenderDist(distance);
        return super.shouldRenderAtSqrDistance(distance);
    }

    // ------------------------------------------------------------------ size

    @Override
    public void mcc$setSize(float width, float height) {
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
    protected void readAdditionalSaveData(CompoundTag tag) {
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
    protected void addAdditionalSaveData(CompoundTag tag) {
        if (legacy == null) return;
        // a throwing writeEntityToNBT must not fail the chunk save: the last good legacy keys are saved instead
        lastGoodNbt = dev.modding.legacyconnector.core.NbtSaveGuard.guardInPlace(tag, lastGoodNbt, () -> {
            legacy.mcc$saveExtended(new NBTTagCompound(tag));
            legacy.mcc$writeEntityToNBT(new NBTTagCompound(tag));
            legacy.mcc$writeCaps(new NBTTagCompound(tag));
        }, legacy, net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(getType()), blockPosition().toShortString());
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
    public void writeSpawnData(FriendlyByteBuf buf) {
        SpawnData1122.write(this, legacy, buf);
    }

    @Override
    public void readSpawnData(FriendlyByteBuf buf) {
        Entity read = SpawnData1122.read(this, legacy, buf);
        if (legacy == null && read != null) {
            legacy = read;
            EntityBridge1122.bind(legacy, this);
        }
    }

    // ------------------------------------------------------------------ modern hits

    /**
     * A modern caller reports a hit (vanilla's own tick never does: {@link #tick} runs the legacy update, which finds its own hits). Another
     * mod's wall or shield stops projectiles this way, so the legacy projectile's own impact runs: an arrow hurts the target, or stops at a
     * block hit; a throwable or fireball runs onImpact. One without impact code stops at the hit point of a block hit. The caller decides what
     * follows (a shield sends a stopped projectile back out through its motion, which the legacy entity reads from this host).
     */
    @Override
    protected void onHit(net.minecraft.world.phys.HitResult result) {
        if (legacy == null || level().isClientSide() || result.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
            super.onHit(result);
            return;
        }
        var at = result.getLocation();
        var vec = new legacyconnector.v1_12_2.net.minecraft.util.math.Vec3d(at.x, at.y, at.z);
        legacyconnector.v1_12_2.net.minecraft.util.math.RayTraceResult hit;
        if (result instanceof net.minecraft.world.phys.EntityHitResult e) {
            Entity target = EntityBridge1122.wrap(e.getEntity());
            if (target == null) return;
            hit = new legacyconnector.v1_12_2.net.minecraft.util.math.RayTraceResult(target, vec);
        } else if (result instanceof net.minecraft.world.phys.BlockHitResult b) {
            var pos = b.getBlockPos();
            hit = new legacyconnector.v1_12_2.net.minecraft.util.math.RayTraceResult(vec,
                    legacyconnector.v1_12_2.net.minecraft.util.EnumFacing.byIndex(b.getDirection().get3DDataValue()),
                    new legacyconnector.v1_12_2.net.minecraft.util.math.BlockPos(pos.getX(), pos.getY(), pos.getZ()));
        } else {
            return;
        }
        boolean handled;
        try {
            handled = legacy.mcc$impact(hit);
        } catch (RuntimeException | LinkageError ex) {
            handled = false;
        }
        if (!handled && result instanceof net.minecraft.world.phys.BlockHitResult) {
            setPos(at.x, at.y, at.z);
            setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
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

    /** 1.12 {@code onKillCommand} (the /kill command). */
    @Override
    public void kill() {
        if (legacy != null && Hosts1122.overrides(legacy.getClass(), "onKillCommand")) legacy.onKillCommand();
        else super.kill();
    }
}
