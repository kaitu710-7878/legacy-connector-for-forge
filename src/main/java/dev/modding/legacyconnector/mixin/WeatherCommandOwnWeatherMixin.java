package dev.modding.legacyconnector.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.commands.WeatherCommand;
import net.minecraft.server.level.ServerLevel;
import dev.modding.legacyconnector.core.DimensionWeather;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** {@code /weather} run in a legacy mod dimension with weather of its own ({@link DimensionWeather}) sets that dimension's weather. */
@Mixin(value = WeatherCommand.class, priority = 1500)
public abstract class WeatherCommandOwnWeatherMixin {
    @WrapOperation(method = {"setClear", "setRain", "setThunder"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;overworld()Lnet/minecraft/server/level/ServerLevel;"),
            require = 0)
    private static ServerLevel legacyconnector$weatherLevel(MinecraftServer server, Operation<ServerLevel> original,
            @Local(argsOnly = true) CommandSourceStack source) {
        ServerLevel custom = DimensionWeather.commandLevel(server, source);
        return custom != null && custom != server.overworld() ? custom : original.call(server);
    }
}
