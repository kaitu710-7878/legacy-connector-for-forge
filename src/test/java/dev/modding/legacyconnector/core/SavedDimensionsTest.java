package dev.modding.legacyconnector.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import net.minecraft.nbt.NbtOps;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import org.junit.jupiter.api.Test;

public class SavedDimensionsTest {
    // a world saved while Galacticraft's asteroids biome was registered
    @Test
    void biomesOfLegacyModsThatAreGoneAreLeftOut() {
        var settings = JsonParser.parseString("""
                {"dimensions": {
                  "minecraft:overworld": {"generator": {"biome_source": {"preset": "minecraft:overworld"}}},
                  "witchery:torment": {"generator": {"biome_source": {"dimension": 56,
                    "biomes": ["minecraft:plains", "galacticraftmars:asteroids", "galacticraftmars:mars", "othermod:gone"]}}},
                  "witchery:mirror": {"generator": {"biome_source": {"biomes": "#galacticraftmars:gone"}}}}}""");
        var result = (JsonObject) SavedDimensions.withoutBiomes(new Dynamic<>(JsonOps.INSTANCE, settings), Set.of("galacticraftmars", "witchery"),
                biome -> biome.getPath().equals("mars")).getValue();

        var expected = JsonParser.parseString(settings.toString().replace("\"galacticraftmars:asteroids\",", ""));
        assertEquals(expected, result);
    }

    @Test
    void legacyBiomeSourceLosesBiomesOfAnyMissingMod() {
        var settings = JsonParser.parseString("""
                {"dimensions": {"witchery:torment": {"generator": {"biome_source": {
                  "type": "legacyconnector:legacy", "dimension": 56,
                  "biomes": ["minecraft:plains", "hbm:crater"]}}}}}""");
        var result = (JsonObject) SavedDimensions.withoutBiomes(new Dynamic<>(JsonOps.INSTANCE, settings), Set.of(),
                biome -> biome.getNamespace().equals("minecraft")).getValue();
        assertEquals(1, result.getAsJsonObject("dimensions").getAsJsonObject("witchery:torment").getAsJsonObject("generator")
                .getAsJsonObject("biome_source").getAsJsonArray("biomes").size());
    }

    @Test
    void nbtSettingsKeepTheirRootWhenBiomesAreRemoved() {
        CompoundTag settings = new CompoundTag();
        CompoundTag dimensions = new CompoundTag();
        CompoundTag stem = new CompoundTag();
        CompoundTag generator = new CompoundTag();
        CompoundTag biomeSource = new CompoundTag();
        ListTag biomes = new ListTag();
        biomes.add(StringTag.valueOf("minecraft:plains"));
        biomes.add(StringTag.valueOf("galacticraftmars:asteroids"));
        biomeSource.put("biomes", biomes);
        biomeSource.putInt("dimension", 56);
        generator.put("biome_source", biomeSource);
        stem.put("generator", generator);
        dimensions.put("witchery:torment", stem);
        settings.put("dimensions", dimensions);

        Dynamic<?> result = SavedDimensions.withoutBiomes(new Dynamic<>(NbtOps.INSTANCE, settings), Set.of("galacticraftmars"),
                biome -> biome.getPath().equals("mars"));

        assertTrue(result.getValue() instanceof CompoundTag, "root must stay the settings compound");
        CompoundTag root = (CompoundTag) result.getValue();
        assertEquals(1, root.getCompound("dimensions").getCompound("witchery:torment").getCompound("generator")
                .getCompound("biome_source").getList("biomes", 8).size());
    }

    // a world saved while GregTech's dimension was called kubatech:mod
    @Test
    void onlyLegacyDimensionsWithoutATypeAreLeftOut() {
        var settings = JsonParser.parseString("""
                {"seed": 1, "dimensions": {
                  "minecraft:overworld": {"type": "minecraft:overworld"},
                  "kubatech:mod": {"type": "kubatech:mod"},
                  "witchery:torment": {"type": "witchery:torment"},
                  "othermod:place": {"type": "othermod:gone"}}}""");
        var result = (JsonObject) SavedDimensions.without(new Dynamic<>(JsonOps.INSTANCE, settings), Set.of("kubatech", "witchery"),
                type -> type.getNamespace().equals("minecraft") || type.toString().equals("witchery:torment")).getValue();

        assertEquals(Set.of("minecraft:overworld", "witchery:torment", "othermod:place"), result.getAsJsonObject("dimensions").keySet());
        assertEquals(1, result.get("seed").getAsInt());
    }
}
