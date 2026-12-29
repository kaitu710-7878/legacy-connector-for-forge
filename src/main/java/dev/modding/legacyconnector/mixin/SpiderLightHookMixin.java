package dev.modding.legacyconnector.mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import dev.modding.legacyconnector.mixinplugin.CoremodHook;
import dev.modding.legacyconnector.v1_7_10.bridge.CoremodSitesWorld;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Coremod hook site (generic, {@code CoremodSitesWorld.SPIDER_LIGHT}): 1.7.10 coremods changed the brightness above which a spider leaves
 * players alone (0.5). A no-op without such hooks.
 */
@CoremodHook
@Mixin(targets = "net.minecraft.world.entity.monster.Spider$SpiderTargetGoal", priority = 1500)
public abstract class SpiderLightHookMixin extends NearestAttackableTargetGoal<net.minecraft.world.entity.LivingEntity> {
    private SpiderLightHookMixin(Mob mob) {
        super(mob, net.minecraft.world.entity.LivingEntity.class, true);
    }

    @ModifyExpressionValue(method = "canUse", at = @At(value = "CONSTANT", args = "floatValue=0.5"), require = 0)
    private float legacyconnector$coremodSpiderLight(float threshold) {
        return CoremodSitesWorld.SPIDER_LIGHT.listed() ? CoremodSitesWorld.spiderThreshold(this.mob, threshold) : threshold;
    }
}
