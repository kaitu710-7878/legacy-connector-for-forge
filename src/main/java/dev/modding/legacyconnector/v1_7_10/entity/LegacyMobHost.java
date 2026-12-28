package dev.modding.legacyconnector.v1_7_10.entity;

import legacyconnector.v1_7_10.net.minecraft.entity.Entity;
import legacyconnector.v1_7_10.net.minecraft.entity.EntityLiving;
import legacyconnector.v1_7_10.net.minecraft.entity.EntityLivingBase;
import legacyconnector.v1_7_10.net.minecraft.entity.player.EntityPlayer;
import legacyconnector.v1_7_10.net.minecraft.nbt.NBTTagCompound;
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
import dev.modding.legacyconnector.v1_7_10.bridge.EntityBridge;
import dev.modding.legacyconnector.v1_7_10.bridge.SoundBridge;

/**
 * Host of a legacy living entity. Being a vanilla {@link PathfinderMob} gives the legacy entity real navigation,
 * movement/look/jump control, attributes, equipment, combat and despawning; the legacy object's overrides run in
 * their place (tick -> onUpdate, aiStep -> onLivingUpdate, AI step -> updateAITasks / updateEntityActionState, ...).
 */
public class LegacyMobHost extends PathfinderMob implements LegacyLivingHost, dev.modding.legacyconnector.core.LimbSwing.Touch, IEntityAdditionalSpawnData,
        net.minecraft.world.entity.monster.RangedAttackMob {
    static final EntityDataAccessor<CompoundTag> WATCHER = SynchedEntityData.defineId(LegacyMobHost.class, EntityDataSerializers.COMPOUND_TAG);

    private Entity legacy;
    private float width = -1.0F;
    private float height = -1.0F;
    private ServerLevel dropLevel;
    private DamageSource dropSource;
    private boolean dropRecentlyHit;

    public LegacyMobHost(EntityType<? extends LegacyMobHost> type, Level level, Entity adopted) {
        super(type, level);
        this.moveControl = new LegacyMoveControl(this);
        if (adopted != null) {
            legacy = adopted;
        } else {
            Class<?> cls = LegacyHosts.classFor(type);
            if (cls != null) legacy = LegacyHosts.construct(cls, this, level);
        }
        if (legacy != null) {
            EntityBridge.bind(legacy, this);
            if (!level.isClientSide()) entityData.set(WATCHER, legacy.mcc$dataWatcher().mcc$toTag());
        }
    }

    /** 1.7.10 mods set {@code isImmuneToFire = true} on the entity (Witchery's Elle wades into lava); the modern type is fire immune only by its builder. */
    @Override
    public boolean fireImmune() {
        return (legacy != null && legacy.isImmuneToFire) || super.fireImmune();
    }

    /** Forge {@code getPickedResult}: the stack the middle click gives. */
    @Override
    public net.minecraft.world.item.ItemStack getPickResult() {
        return LegacyHosts.customPick(legacy) ? LegacyHosts.pick(legacy) : super.getPickResult();
    }

    /**
     * Modern ground navigation refuses lava and burning blocks (malus -1 / 16) for every mob but the types that set a malus themselves. A 1.7.10 mob with
     * {@code isImmuneToFire} (Witchery's Elle, sent into a lava pool) gets no path into lava and stutters at its edge, so such a mob treats them as plain ground.
     */
    @Override
    public float getPathfindingMalus(net.minecraft.world.level.pathfinder.BlockPathTypes type) {
        float malus = super.getPathfindingMalus(type);
        if (malus != 0.0F && legacy != null && legacy.isImmuneToFire && (type == net.minecraft.world.level.pathfinder.BlockPathTypes.LAVA
                || type == net.minecraft.world.level.pathfinder.BlockPathTypes.DANGER_FIRE || type == net.minecraft.world.level.pathfinder.BlockPathTypes.DAMAGE_FIRE)) return 0.0F;
        return malus;
    }

    @Override
    public Entity mcc$legacy() {
        return legacy;
    }

    private EntityLivingBase living() {
        return legacy instanceof EntityLivingBase l ? l : null;
    }

    private boolean isAm2AirSled() {
        return legacy != null && legacy.getClass().getName().equals("am2.entities.EntityAirSled");
    }

    private EntityPlayer wrap(Player player) {
        return (EntityPlayer) EntityBridge.wrap(player);
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        this.entityData.define(WATCHER, new CompoundTag());
    }

    @Override
    public void mcc$syncWatcher(CompoundTag values) {
        entityData.set(WATCHER, values);
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (accessor == WATCHER && legacy != null && level().isClientSide()) legacy.mcc$dataWatcher().mcc$fromTag(entityData.get(WATCHER));
    }

    @Override
    protected void registerGoals() {
        // Legacy AI tasks are scheduled by the legacy entity itself (EntityAITasks).
    }

    // ------------------------------------------------------------------ ticking

    private int failedTicks;
    /** The boss bar of a legacy boss (IBossDisplayData): 1.7.10 showed it to every player that had the boss loaded, not only to those next to it. */
    private net.minecraft.server.level.ServerBossEvent bossEvent;

    private void updateBossBar() {
        if (!(level() instanceof ServerLevel sl)) return;
        if (isRemoved()) {
            clearBossBar();
            return;
        }
        float health, max;
        if (legacy instanceof legacyconnector.v1_7_10.net.minecraft.entity.boss.IBossDisplayData boss) {
            health = boss.getHealth();
            max = boss.getMaxHealth();
        } else {
            return;
        }
        if (health <= 0) {
            clearBossBar();
            return;
        }
        if (bossEvent == null) {
            bossEvent = new net.minecraft.server.level.ServerBossEvent(getDisplayName(), net.minecraft.world.BossEvent.BossBarColor.PURPLE,
                    net.minecraft.world.BossEvent.BossBarOverlay.PROGRESS);
        }
        bossEvent.setProgress(max <= 0 ? 0 : Math.max(0, Math.min(1, health / max)));
        bossEvent.setName(getDisplayName());
        if (tickCount % 20 != 0) return;
        for (var player : sl.players()) {
            boolean near = player.distanceToSqr(this) < 128.0 * 128.0;
            if (near) bossEvent.addPlayer(player);
            else bossEvent.removePlayer(player);
        }
        // A player that left this dimension is no longer in sl.players(): drop it from the bar too.
        for (var viewer : java.util.List.copyOf(bossEvent.getPlayers())) {
            if (viewer.level() != sl) bossEvent.removePlayer(viewer);
        }
    }

    /** Also called when the chunk unloads the entity (remove() is not): the bar must not outlive it. */
    @Override
    public void onRemovedFromWorld() {
        clearBossBar();
        super.onRemovedFromWorld();
    }

    @Override
    public void stopSeenByPlayer(net.minecraft.server.level.ServerPlayer player) {
        super.stopSeenByPlayer(player);
        if (bossEvent != null && player.level() != level()) bossEvent.removePlayer(player);
    }

    private void clearBossBar() {
        if (bossEvent == null) return;
        bossEvent.removeAllPlayers();
        bossEvent = null;
    }

    private boolean inLegacySetDead;

    @Override
    public void remove(net.minecraft.world.entity.Entity.RemovalReason reason) {
        if (!inLegacySetDead && LegacyHosts.runsSetDeadOnRemoval(this, legacy, reason)) {
            // the override's own super.setDead() removes the host (discard); then that removal is the one that counts
            inLegacySetDead = true;
            try {
                LegacyHosts.killedSetDead(legacy);
            } finally {
                inLegacySetDead = false;
            }
            if (isRemoved()) return;
        }
        clearBossBar();
        legacyconnector.v1_7_10.net.minecraft.entity.EntityTracker.mcc$noteRemoved(legacy, level());
        super.remove(reason);
    }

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
        return parts.get(this, () -> LegacyHosts.parts(legacy));
    }

    @Override
    public void tick() {
        if (legacy == null) {
            if (!level().isClientSide()) discard();
            return;
        }
        var ticking = legacy;
        dev.modding.legacyconnector.core.LegacyOffThread.runEntity(level(), ticking, () -> {
            try {
                ticking.onUpdate();
                failedTicks = 0;
                if (!dev.modding.legacyconnector.core.LegacyOffThread.offServerThread(level())) {
                    updateBossBar();
                } else if (level() instanceof ServerLevel sl) {
                    sl.getServer().execute(this::updateBossBar);
                }
            } catch (RuntimeException | LinkageError e) {
                if (LegacyHosts.tickFailed(this, ticking.getClass(), e, ++failedTicks)) discard();
            }
            parts.follow();
        });
    }

    @Override
    protected net.minecraft.network.chat.Component getTypeName() {
        var name = LegacyHosts.displayName(getType());
        return name != null ? name : super.getTypeName();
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
        else dev.modding.legacyconnector.core.LegacyOffThread.runEntity(level(), l, l::onLivingUpdate);
    }

    @Override
    public void mcc$superAiStep() {
        super.aiStep();
    }

    /** Airborne speed: the legacy entity's {@code jumpMovementFactor} (the Travelling Trunk sets 0.04 while it hops after its owner). */
    @Override
    protected float getFlyingSpeed() {
        return legacy instanceof EntityLivingBase l ? l.mcc$airSpeed() : super.getFlyingSpeed();
    }

    @Override
    protected void customServerAiStep() {
        if (legacy instanceof EntityLivingBase l) {
            dev.modding.legacyconnector.core.LegacyOffThread.runEntity(level(), l, () -> {
                float before = zza;
                l.mcc$serverAiStep();
                // the old AI drives the walk by writing moveForward itself (the Travelling Trunk, slimes, mods' own AI)
                if (zza != before) legacyDrivesForward = zza != 0.0F;
            });
        }
    }

    /** The legacy AI wrote the forward input and relies on it staying: the move control that runs after the AI step would reset it. */
    private boolean legacyDrivesForward;

    /**
     * Modern move control, except that an idle one (nothing asked it to move) no longer zeroes the forward input the legacy AI set:
     * in 1.7.10 {@code moveForward} stayed until legacy code changed it, only decaying by 2% a tick.
     */
    private static final class LegacyMoveControl extends net.minecraft.world.entity.ai.control.MoveControl {
        private final LegacyMobHost host;

        LegacyMoveControl(LegacyMobHost host) {
            super(host);
            this.host = host;
        }

        @Override
        public void tick() {
            if (operation != Operation.WAIT) host.legacyDrivesForward = false;
            boolean keep = host.legacyDrivesForward;
            float zza = host.zza;
            super.tick();
            if (keep) host.zza = zza;
        }
    }

    // ------------------------------------------------------------------ damage, death, drops

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (legacy == null) return super.hurt(source, amount);
        if (LegacyHookState.ownFireDamage(legacy, source, amount)) return false;
        boolean hit = legacy.attackEntityFrom(legacyconnector.v1_7_10.net.minecraft.util.DamageSource.mcc$wrap(source), amount);
        // /kill: 1.7.10's command killed only its sender, so mods filter damage without expecting it; the modern command reaches every
        // entity through this damage type, which vanilla lets past invulnerability. A mob whose own filter refused it dies the vanilla way.
        if (!hit && isAlive() && !level().isClientSide() && source.is(net.minecraft.world.damagesource.DamageTypes.GENERIC_KILL)) {
            return super.hurt(source, amount);
        }
        return hit;
    }

    @Override
    public void lavaHurt() {
        if (!LegacyHookState.ownLavaDamage(legacy)) super.lavaHurt();
    }

    @Override
    public boolean mcc$superHurt(DamageSource source, float amount) {
        return super.hurt(source, amount);
    }

    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Boolean> ARMOR_OVERRIDES = new java.util.concurrent.ConcurrentHashMap<>();

    /** True when the legacy class (or a legacy superclass) overrides getTotalArmorValue (func_70658_aO), 1.7.10's defence hook. */
    private boolean overridesTotalArmor() {
        if (!(legacy instanceof EntityLivingBase)) return false;
        return ARMOR_OVERRIDES.computeIfAbsent(legacy.getClass(), c -> {
            try {
                return c.getMethod("getTotalArmorValue").getDeclaringClass() != EntityLivingBase.class;
            } catch (ReflectiveOperationException | LinkageError e) {
                return false;
            }
        });
    }

    @Override
    public int getArmorValue() {
        return overridesTotalArmor() ? ((EntityLivingBase) legacy).getTotalArmorValue() : super.getArmorValue();
    }

    /** True while the legacy getHeldItem runs: its own super call (the shim's, which reads the modern main hand) gets the stored stack. */
    private boolean heldLookup;

    /**
     * 1.7.10 mobs that compute their held item (Invasion's zombies return a sword picked by their tier from {@code getHeldItem}, with nothing
     * in the equipment array) show and report what the legacy method answers: the modern renderer, the equipment tracker and
     * {@code getMainHandItem} read the main hand here. The stored stack (and the saved NBT, which reads the array directly) is
     * left alone; a class that does not override getHeldItem is untouched. Runs on both sides, and each side answers what its own copy of the
     * mob holds: a mod that reloads its item from the watcher only once per client copy (Invasion: watcher 29 against its own mark) keeps the
     * old one there until the mob is tracked again, as on 1.7.10, whose equipment packet filled the array that getHeldItem override does not read.
     */
    @Override
    public net.minecraft.world.item.ItemStack getItemBySlot(net.minecraft.world.entity.EquipmentSlot slot) {
        net.minecraft.world.item.ItemStack own = super.getItemBySlot(slot);
        if (slot != net.minecraft.world.entity.EquipmentSlot.MAINHAND || heldLookup || !(legacy instanceof EntityLivingBase l)
                || !LegacyHosts.overrides(legacy.getClass(), "getHeldItem")) return own;
        heldLookup = true;
        try {
            net.minecraft.world.item.ItemStack held = legacyconnector.v1_7_10.net.minecraft.item.ItemStack.mcc$toModern(l.getHeldItem());
            // the mod computed this item itself and its own damage already counts it: the modern equipment scan must not add the item's attribute modifiers (a sword's +damage) on top
            if (held.isEmpty() || held.getAttributeModifiers(slot).isEmpty()) return held;
            net.minecraft.world.item.ItemStack shown = held.copy();
            shown.getOrCreateTag().put("AttributeModifiers", new net.minecraft.nbt.ListTag());
            return shown;
        } catch (RuntimeException e) {
            return own;
        } finally {
            heldLookup = false;
        }
    }

    @Override
    public int mcc$superArmorValue() {
        return super.getArmorValue();
    }

    /** 1.7.10 applyArmorCalculations: damage * (25 - armour) / 25, replacing the 1.21 armour/toughness formula for overriding classes. */
    @Override
    protected float getDamageAfterArmorAbsorb(DamageSource source, float amount) {
        EntityLivingBase l = living();
        if (l != null && LegacyHosts.overrides(legacy.getClass(), "applyArmorCalculations", DAMAGE_PARAMS)) {
            return l.mcc$applyArmorCalculations(legacyconnector.v1_7_10.net.minecraft.util.DamageSource.mcc$wrap(source), amount);
        }
        if (!overridesTotalArmor()) return super.getDamageAfterArmorAbsorb(source, amount);
        if (!source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR)) {
            int armor = Math.min(25, Math.max(0, getArmorValue()));
            amount = amount * (25 - armor) / 25.0F;
        }
        return amount;
    }

    @Override
    protected void actuallyHurt(DamageSource source, float amount) {
        EntityLivingBase l = living();
        if (l == null) super.actuallyHurt(source, amount);
        else l.mcc$damageEntity(legacyconnector.v1_7_10.net.minecraft.util.DamageSource.mcc$wrap(source), amount);
    }

    @Override
    public void mcc$superActuallyHurt(DamageSource source, float amount) {
        // legacy code calls damageEntity directly (Thaumcraft's taintacles wither away): NeoForge's actuallyHurt reads
        // the damage container that only hurt() pushes
        super.actuallyHurt(source, amount);
    }

    /**
     * The /kill command (and anything else calling {@code kill()}): genericKill damage first, through the legacy attackEntityFrom. A legacy mob
     * that refuses direct damage (bosses taking damage only through their parts) is still killed, as the command promises: health 0 and the
     * mob's own death, so its death animation, drops and death hooks run as they would after a fatal hit.
     */
    @Override
    public void kill() {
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
        else l.onDeath(legacyconnector.v1_7_10.net.minecraft.util.DamageSource.mcc$wrap(source));
        if (isDeadOrDying() || isRemoved()) clearBossBar();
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
            l.mcc$dropLoot(recentlyHit, looting);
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
    public int getExperienceReward() {
        return legacy instanceof EntityLiving l ? l.mcc$experience() : super.getExperienceReward();
    }

    @Override
    public void travel(net.minecraft.world.phys.Vec3 input) {
        // The server steers the Air Sled. Applying its velocity here would also move it past the interpolated position.
        if (level().isClientSide() && isAm2AirSled()) return;
        EntityLivingBase l = living();
        if (l == null || inTravel) {
            super.travel(input);
            return;
        }
        limbTouched = false;
        l.moveEntityWithHeading((float) input.x, (float) input.z);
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

    public void mcc$jump() {
        jumpFromGround();
    }

    @Override
    public void mcc$superTravel(float strafe, float forward) {
        inTravel = true;
        // modern travel accelerates with getSpeed(); legacy walking used getAIMoveSpeed() (0.1 on the old AI, where the
        // attribute is only the forward push: HBM's glyphids with speed 1.5 crossed 1.5 blocks per tick)
        EntityLivingBase l = living();
        float before = getSpeed();
        float walk = l == null ? before : l.getAIMoveSpeed();
        float zza = this.zza;
        if (walk != before) {
            setSpeed(walk);
            this.zza = zza;
        }
        try {
            super.travel(new net.minecraft.world.phys.Vec3(strafe, 0.0, forward));
        } finally {
            inTravel = false;
            if (walk != before) {
                setSpeed(before);
                this.zza = zza;
            }
        }
    }

    @Override
    public void performRangedAttack(LivingEntity target, float power) {
        if (legacy instanceof legacyconnector.v1_7_10.net.minecraft.entity.IRangedAttackMob r) {
            r.attackEntityWithRangedAttack((EntityLivingBase) EntityBridge.wrap(target), power);
        }
    }

    @Override
    public void mcc$superSetTarget(LivingEntity target) {
        super.setTarget(target);
    }

    // ------------------------------------------------------------------ falling, the void, lightning, riding

    private final LegacyHookState hooks = new LegacyHookState();

    @Override
    public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
        if (legacy == null || hooks.inFall) return super.causeFallDamage(distance, multiplier, source);
        return hooks.fall(legacy, distance, multiplier, source);
    }

    @Override
    public void mcc$superFall(float distance) {
        hooks.superFall(distance, (d, m, s) -> super.causeFallDamage(d, m, s), damageSources().fall());
    }

    @Override
    protected void onBelowWorld() {
        if (legacy == null) super.onBelowWorld();
        else legacy.mcc$kill();
    }

    @Override
    public void mcc$superKill() {
        super.onBelowWorld();
    }

    @Override
    public void thunderHit(ServerLevel level, net.minecraft.world.entity.LightningBolt bolt) {
        if (legacy == null) super.thunderHit(level, bolt);
        else legacy.onStruckByLightning(LegacyHookState.wrapBolt(bolt));
    }

    @Override
    public void mcc$superThunderHit(ServerLevel level, net.minecraft.world.entity.LightningBolt bolt) {
        super.thunderHit(level, bolt);
    }

    @Override
    protected void positionRider(net.minecraft.world.entity.Entity passenger, net.minecraft.world.entity.Entity.MoveFunction callback) {
        if (legacy != null && LegacyHookState.customRider(legacy)) legacy.updateRiderPosition();
        else super.positionRider(passenger, callback);
    }

    @Override
    public void mcc$superPositionRider(net.minecraft.world.entity.Entity passenger) {
        super.positionRider(passenger, net.minecraft.world.entity.Entity::setPos);
    }

    @Override
    public void rideTick() {
        if (legacy != null && LegacyHosts.overrides(legacy.getClass(), "updateRidden")) legacy.updateRidden();
        else super.rideTick();
    }

    @Override
    public void mcc$superRideTick() {
        super.rideTick();
    }

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int steps, boolean teleport) {
        // the legacy method records the target for mobs that walk there themselves and, unless overridden, comes back as mcc$superLerpTo
        if (legacy != null) legacy.setPositionAndRotation2(x, y + legacy.mcc$yShift(), z, yaw, pitch, steps);
        else super.lerpTo(x, y, z, yaw, pitch, steps, true);
    }

    /**
     * Client: the server's velocity packet. 1.7.10 delivered it through setVelocity, which interpolating projectiles override
     * (they keep the packet's velocity next to the interpolated position and restore it on every position update).
     */
    @Override
    public void lerpMotion(double x, double y, double z) {
        if (legacy != null && LegacyHosts.overrides(legacy.getClass(), "setVelocity", double.class, double.class, double.class)) legacy.setVelocity(x, y, z);
        else super.lerpMotion(x, y, z);
    }

    @Override
    public void mcc$superLerpTo(double x, double y, double z, float yaw, float pitch, int steps) {
        super.lerpTo(x, y, z, yaw, pitch, steps, true);
    }

    @Override
    protected void playStepSound(net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        if (legacy != null && LegacyHookState.customStepSound(legacy)) {
            legacy.mcc$playStepSound(pos.getX(), pos.getY(), pos.getZ(), dev.modding.legacyconnector.v1_7_10.bridge.BlockBridge.legacyBlock(state));
        } else {
            super.playStepSound(pos, state);
        }
    }

    @Override
    public boolean isPushedByFluid() {
        if (legacy != null && LegacyHosts.overrides(legacy.getClass(), "isPushedByWater")) return legacy.isPushedByWater();
        return super.isPushedByFluid();
    }

    // ------------------------------------------------------------------ collisions, effects, kills

    private static final Class<?>[] DAMAGE_PARAMS = {legacyconnector.v1_7_10.net.minecraft.util.DamageSource.class, float.class};
    // hooks asked every tick: one parameter array each (no varargs array per call)
    private static final Class<?>[] COLLIDE_PARAMS = {Entity.class};
    private static final Class<?>[] INT_PARAM = {int.class};
    private static final Class<?>[] POTION_PARAMS = {legacyconnector.v1_7_10.net.minecraft.potion.PotionEffect.class};

    @Override
    protected void doPush(net.minecraft.world.entity.Entity other) {
        EntityLivingBase l = living();
        if (l != null && LegacyHosts.overrides(legacy.getClass(), "collideWithEntity", COLLIDE_PARAMS)) l.mcc$collideWithEntity(EntityBridge.wrap(other));
        else super.doPush(other);
    }

    @Override
    public void mcc$superDoPush(net.minecraft.world.entity.Entity other) {
        super.doPush(other);
    }

    @Override
    protected float getDamageAfterMagicAbsorb(DamageSource source, float amount) {
        EntityLivingBase l = living();
        if (l != null && LegacyHosts.overrides(legacy.getClass(), "applyPotionDamageCalculations", DAMAGE_PARAMS)) {
            return l.mcc$applyPotionDamageCalculations(legacyconnector.v1_7_10.net.minecraft.util.DamageSource.mcc$wrap(source), amount);
        }
        return super.getDamageAfterMagicAbsorb(source, amount);
    }

    @Override
    public float mcc$superMagicAbsorb(DamageSource source, float amount) {
        return super.getDamageAfterMagicAbsorb(source, amount);
    }

    @Override
    protected int decreaseAirSupply(int air) {
        EntityLivingBase l = living();
        if (l != null && LegacyHosts.overrides(legacy.getClass(), "decreaseAirSupply", INT_PARAM)) return l.mcc$decreaseAirSupply(air);
        return super.decreaseAirSupply(air);
    }

    @Override
    public int mcc$superDecreaseAirSupply(int air) {
        return super.decreaseAirSupply(air);
    }

    @Override
    public boolean canDrownInFluidType(net.minecraftforge.fluids.FluidType type) {
        EntityLivingBase l = living();
        if (l != null && type == net.minecraftforge.common.ForgeMod.WATER_TYPE.get() && l.canBreatheUnderwater()) return false;
        return super.canDrownInFluidType(type);
    }

    @Override
    protected void tickDeath() {
        EntityLivingBase l = living();
        if (l != null && LegacyHosts.overrides(legacy.getClass(), "onDeathUpdate")) l.mcc$onDeathUpdate();
        else super.tickDeath();
    }

    @Override
    public void mcc$superTickDeath() {
        super.tickDeath();
    }

    @Override
    public boolean canBeAffected(net.minecraft.world.effect.MobEffectInstance effect) {
        EntityLivingBase l = living();
        if (l != null && LegacyHosts.overrides(legacy.getClass(), "isPotionApplicable", POTION_PARAMS)) {
            var wrapped = legacyconnector.v1_7_10.net.minecraft.potion.PotionEffect.mcc$wrap(effect);
            if (wrapped != null) return l.isPotionApplicable(wrapped);
        }
        return super.canBeAffected(effect);
    }

    @Override
    public boolean killedEntity(ServerLevel level, LivingEntity victim) {
        boolean result = super.killedEntity(level, victim);
        if (legacy != null && EntityBridge.wrap(victim) instanceof EntityLivingBase v) legacy.onKillEntity(v);
        return result;
    }

    // ------------------------------------------------------------------ sounds

    /**
     * The periodic idle sound (Mob.baseTick's timer, as 1.7.10's onEntityUpdate). Mods that override {@code playLivingSound}
     * (to pick among several sounds, play only in some states, or with their own volume and pitch) have theirs run.
     */
    @Override
    public void playAmbientSound() {
        if (legacy instanceof EntityLiving l && LegacyHookState.customLivingSound(l)) l.playLivingSound();
        else super.playAmbientSound();
    }

    @Override
    protected SoundEvent getAmbientSound() {
        return legacy instanceof EntityLiving l ? SoundBridge.sound(l.mcc$livingSound()) : super.getAmbientSound();
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource source) {
        EntityLivingBase l = living();
        return l != null ? SoundBridge.sound(l.mcc$hurtSound()) : super.getHurtSound(source);
    }

    @Override
    protected SoundEvent getDeathSound() {
        EntityLivingBase l = living();
        return l != null ? SoundBridge.sound(l.mcc$deathSound()) : super.getDeathSound();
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

    // ------------------------------------------------------------------ despawning, interaction, size

    /** The legacy spawn data of one spawn group, carried between its members through the modern group data. */
    private record Group(legacyconnector.v1_7_10.net.minecraft.entity.IEntityLivingData data) implements net.minecraft.world.entity.SpawnGroupData {
    }

    /**
     * 1.7.10 ran {@code onSpawnWithEgg} for every mob the game itself spawned (natural spawns, spawners, eggs, /summon): that is
     * where a mod's mob gets its weapon, armour and variant (Advanced Lightsabers' ghosts came without their lightsabers). Only the
     * legacy spawn egg item called it.
     */
    @Override
    @SuppressWarnings("deprecation")
    public net.minecraft.world.entity.SpawnGroupData finalizeSpawn(net.minecraft.world.level.ServerLevelAccessor level, net.minecraft.world.DifficultyInstance difficulty,
            net.minecraft.world.entity.MobSpawnType type, net.minecraft.world.entity.SpawnGroupData data, net.minecraft.nbt.CompoundTag tag) {
        net.minecraft.world.entity.SpawnGroupData modern = super.finalizeSpawn(level, difficulty, type, data instanceof Group ? null : data, null);
        if (!(legacy instanceof EntityLiving l)) return modern;
        // during chunk generation `level` is the generation region, not the entity's level
        boolean region = !(level instanceof ServerLevel);
        if (region) l.mcc$worldOverride = level;
        try {
            var group = l.onSpawnWithEgg(data instanceof Group g ? g.data() : null);
            return group == null ? modern : new Group(group);
        } catch (RuntimeException | LinkageError e) {
            dev.modding.legacyconnector.core.degraded.LegacyCall.failed("onSpawnWithEgg", legacy, e, null);
            return modern;
        } finally {
            if (region) l.mcc$worldOverride = null;
        }
    }

    @Override
    public boolean checkSpawnRules(net.minecraft.world.level.LevelAccessor level, net.minecraft.world.entity.MobSpawnType reason) {
        if (!(legacy instanceof EntityLiving l)) return super.checkSpawnRules(level, reason);
        // During chunk generation `level` is the generation region, not the entity's level.
        boolean region = !(level instanceof ServerLevel);
        if (region) l.mcc$worldOverride = level;
        try {
            boolean allowed = l.getCanSpawnHere();
            // a spawner's mob was asked only getCanSpawnHere in 1.7.10 (collision included, or not: the mod's rule decides alone); the game asks
            // checkSpawnObstruction right after, which must not veto what the mod allowed (a worm spawned inside its buried spawner's rock)
            mcc$spawnerAllowed = reason == net.minecraft.world.entity.MobSpawnType.SPAWNER && allowed;
            return allowed;
        } finally {
            if (region) l.mcc$worldOverride = null;
        }
    }

    private boolean mcc$spawnerAllowed;

    /**
     * A mob on a {@code waterCreature} spawn list spawns IN water: the game's rule that no liquid touches the new mob's box
     * ({@code Mob.checkSpawnObstruction}) rejected every position of the ocean (Aquatic Abyss' fish never spawned naturally). Its own
     * {@code getCanSpawnHere} decides about liquids, as in 1.7.10.
     */
    @Override
    public boolean checkSpawnObstruction(net.minecraft.world.level.LevelReader level) {
        if (mcc$spawnerAllowed) {
            mcc$spawnerAllowed = false;
            return true;
        }
        if (dev.modding.legacyconnector.v1_7_10.bridge.LegacyEntitySpawns.listedAs(legacy.getClass(),
                legacyconnector.v1_7_10.net.minecraft.entity.EnumCreatureType.waterCreature)) {
            return level.isUnobstructed(this);
        }
        return super.checkSpawnObstruction(level);
    }

    /**
     * Despawning goes through the legacy {@code despawnEntity}: a boss that overrides it with nothing (as 1.7.10's dragon did) is
     * never removed for being far from the players, one that calls super gets the game's rules.
     */
    @Override
    public void checkDespawn() {
        if (!(legacy instanceof EntityLiving l) || level().isClientSide) {
            super.checkDespawn();
            return;
        }
        if (level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL && shouldDespawnInPeaceful()) {
            discard();
            return;
        }
        try {
            l.mcc$despawnEntity();
        } catch (RuntimeException | LinkageError e) {
            super.checkDespawn();
        }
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
        if (legacy == null || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        return legacy.interactFirst(wrap(player)) ? InteractionResult.sidedSuccess(level().isClientSide()) : InteractionResult.PASS;
    }

    @Override
    public void playerTouch(Player player) {
        if (legacy != null) legacy.onCollideWithPlayer(wrap(player));
    }

    /** Forge 1.7.10 {@code shouldDismountInWater}: a living mount lets its rider go under water. */
    @Override
    public boolean dismountsUnderwater() {
        if (legacy == null) return super.dismountsUnderwater();
        var rider = getFirstPassenger();
        return legacy.shouldDismountInWater(rider == null ? null : EntityBridge.wrap(rider));
    }

    /** Forge 1.7.10 {@code shouldRiderSit}: stand-on vehicles (OreSpawn's Hoverboard) say false, and the renderers ask the vehicle. */
    @Override
    public boolean shouldRiderSit() {
        return legacy == null || legacy.shouldRiderSit();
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
        if (legacy != null) {
            // a throwing writeEntityToNBT must not fail the chunk save: the last good legacy keys are saved instead
            lastGoodNbt = dev.modding.legacyconnector.core.NbtSaveGuard.guardInPlace(tag, lastGoodNbt, () -> {
                legacy.mcc$writeEntityToNBT(new NBTTagCompound(tag));
                legacy.mcc$saveExtended(new NBTTagCompound(tag));
            }, legacy, net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(getType()), blockPosition().toShortString());
        }
    }

    @Override
    public boolean shouldBeSaved() {
        return super.shouldBeSaved() && LegacyHosts.legacyKeeps(this);
    }

    /** The legacy keys of this entity's last successful save (see NbtSaveGuard). */
    private CompoundTag lastGoodNbt;

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (legacy != null && !LegacyHosts.bareTag(tag)) {
            try {
                legacy.mcc$readEntityFromNBT(new NBTTagCompound(tag));
                legacy.mcc$loadExtended(new NBTTagCompound(tag));
            } catch (RuntimeException | LinkageError e) {
                LegacyHosts.nbtFailure(this, "reading", e);
            }
        }
    }

    @Override
    public void writeSpawnData(FriendlyByteBuf buf) {
        LegacySpawnData.write(this, legacy, buf);
    }

    @Override
    public void readSpawnData(FriendlyByteBuf buf) {
        Entity read = LegacySpawnData.read(this, legacy, buf);
        if (legacy == null && read != null) {
            legacy = read;
            EntityBridge.bind(legacy, this);
        }
    }

    // ------------------------------------------------------------------ Entity hooks the modern movement, collision and attack code reaches

    /** 1.7.10 {@code canTriggerWalking}: false means no step sounds, no trampling and no step events. */
    @Override
    protected net.minecraft.world.entity.Entity.MovementEmission getMovementEmission() {
        if (legacy != null && LegacyHookState.customWalking(legacy) && !legacy.mcc$canTriggerWalking()) return net.minecraft.world.entity.Entity.MovementEmission.NONE;
        return super.getMovementEmission();
    }

    /** 1.7.10 {@code updateFallState}, called by moveEntity on every move. */
    @Override
    protected void checkFallDamage(double y, boolean onGround, net.minecraft.world.level.block.state.BlockState state, net.minecraft.core.BlockPos pos) {
        if (legacy == null || hooks.inFallState || !LegacyHookState.customFallState(legacy)) super.checkFallDamage(y, onGround, state, pos);
        else hooks.fallState(legacy, y, onGround, state, pos);
    }

    @Override
    public void mcc$superFallState(double y, boolean onGround) {
        hooks.superFallState(y, onGround, (yy, g, s, p) -> super.checkFallDamage(yy, g, s, p), this);
    }

    /** 1.7.10 {@code getCollisionBorderSize}: the margin added around the box when projectiles and the crosshair test it. */
    @Override
    public float getPickRadius() {
        if (legacy != null && LegacyHookState.customBorder(legacy)) return legacy.getCollisionBorderSize();
        return super.getPickRadius();
    }

    /** 1.7.10 {@code canAttackWithItem} and {@code hitByEntity}: a player's melee attack that this entity swallows. */
    @Override
    public boolean skipAttackInteraction(net.minecraft.world.entity.Entity attacker) {
        if (legacy != null && LegacyHookState.skipAttack(legacy, attacker)) return true;
        return super.skipAttackInteraction(attacker);
    }

    /** 1.7.10 {@code getBoundingBox}: a box other entities collide with makes this entity solid. */
    @Override
    public boolean canBeCollidedWith() {
        if (legacy != null && LegacyHookState.solid(legacy)) return true;
        return super.canBeCollidedWith();
    }

    /** 1.7.10 {@code getCollisionBox(other)}: the box this entity collides with when it touches {@code other}. */
    @Override
    public boolean canCollideWith(net.minecraft.world.entity.Entity other) {
        if (legacy != null && LegacyHookState.collidesWith(legacy, other) && !isPassengerOfSameVehicle(other)) return true;
        return super.canCollideWith(other);
    }

    /** 1.7.10 {@code pushOutOfBlocks}, which items, orbs and players called to get out of a block. */
    @Override
    protected void moveTowardsClosestSpace(double x, double y, double z) {
        if (legacy != null && !hooks.inPushOut && LegacyHookState.customPushOut(legacy)) hooks.pushOut(legacy, x, y, z);
        else super.moveTowardsClosestSpace(x, y, z);
    }

    @Override
    public void mcc$superPushOut(double x, double y, double z) {
        hooks.superPushOut(() -> super.moveTowardsClosestSpace(x, y, z));
    }

    /** 1.7.10 {@code isOnLadder}. */
    @Override
    public boolean onClimbable() {
        if (legacy != null && !hooks.inLadder && LegacyHookState.customLadder(legacy)) return hooks.ladder(legacy);
        return super.onClimbable();
    }

    @Override
    public boolean mcc$superOnClimbable() {
        return super.onClimbable();
    }

    /**
     * Entity events from World.setEntityState (hearts of breeding, taming smoke, a mod's own animation ids): the legacy object sees them first, then
     * the modern ones (hurt flash, death) run.
     */
    @Override
    public void handleEntityEvent(byte id) {
        if (legacy != null && level().isClientSide()) {
            try {
                legacy.handleHealthUpdate(id);
            } catch (RuntimeException | LinkageError ignored) {
                // an event handler must not break the packet that carried it
            }
        }
        super.handleEntityEvent(id);
    }

    /** 1.7.10 {@code getMaxSpawnedInChunk}: the biggest spawn pack of this mob. */
    @Override
    public int getMaxSpawnClusterSize() {
        if (legacy instanceof legacyconnector.v1_7_10.net.minecraft.entity.EntityLiving l && LegacyHosts.overrides(legacy.getClass(), "getMaxSpawnedInChunk")) return l.getMaxSpawnedInChunk();
        return super.getMaxSpawnClusterSize();
    }

    /** 1.7.10 {@code isMovementBlocked}: the mob stands still (held, frozen) while it says so. */
    @Override
    protected boolean isImmobile() {
        if (legacy instanceof EntityLivingBase l && LegacyHosts.overrides(legacy.getClass(), "isMovementBlocked")) return l.mcc$isMovementBlocked();
        return super.isImmobile();
    }
}
