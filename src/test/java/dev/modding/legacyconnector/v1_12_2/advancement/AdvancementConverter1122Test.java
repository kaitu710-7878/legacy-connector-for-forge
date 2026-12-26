package dev.modding.legacyconnector.v1_12_2.advancement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The 1.12 to modern advancement json conversion, with a resolver that stands in for the layer's registries. */
class AdvancementConverter1122Test {
    private static final AdvancementConverter1122.Resolver R = new AdvancementConverter1122.Resolver() {
        public List<String> items(String id, Integer data) {
            if (id.equals("mod:missing")) return List.of();
            if (id.equals("mod:shard")) return data == null ? List.of("mod:shard_3") : List.of(); // subtypes start at 3
            String base = id.toLowerCase();
            if (data != null) return List.of(data == 0 ? base : base + "_" + data);
            return base.equals("mod:gem") ? List.of("mod:gem", "mod:gem_1", "mod:gem_2") : List.of(base);
        }

        public String block(String id) {
            return id.equals("mod:nothing") ? null : id.toLowerCase();
        }

        public String entity(String id) {
            return id.equals("mod:ghost") ? null : id.toLowerCase();
        }

        public String effect(String id) {
            return id.toLowerCase();
        }

        public String recipe(String id) {
            return id.startsWith("minecraft:") ? id : id.replace('/', '_') + "_code";
        }

        public String biome(String id) {
            return id.toLowerCase();
        }

        public List<String> structures(String name) {
            return name.equals("Village") ? List.of("minecraft:village_plains", "minecraft:village_desert") : List.of();
        }

        public String dimension(String name) {
            return name.equals("deep") ? "legacyconnector:dim_7" : null;
        }

        public String resource(String id) {
            return id.toLowerCase();
        }
    };

    private static AdvancementConverter1122.Result convert(String json) {
        return AdvancementConverter1122.convert(JsonParser.parseString(json).getAsJsonObject(), R);
    }

    private static JsonObject criterion(AdvancementConverter1122.Result r, String name) {
        return r.json.getAsJsonObject("criteria").getAsJsonObject(name);
    }

    @Test
    void displayIconAndFlags() {
        var r = convert("""
                {"parent":"Mod:Root","display":{"icon":{"item":"mod:Gem","data":2},"title":{"translate":"adv.t"},"description":"d","frame":"CHALLENGE",
                 "background":"mod:textures/gui/bg.png","hidden":true,"announce_to_chat":false},
                 "criteria":{"c":{"trigger":"minecraft:impossible"}},"requirements":[["c"]],
                 "rewards":{"experience":10,"recipes":["mod:thing","minecraft:stick"],"loot":["mod:loot/x"],"function":"mod:f"}}""");
        JsonObject d = r.json.getAsJsonObject("display");
        assertEquals("mod:gem_2", d.getAsJsonObject("icon").get("item").getAsString());
        assertEquals("challenge", d.get("frame").getAsString());
        assertEquals("mod:textures/gui/bg.png", d.get("background").getAsString());
        assertTrue(d.get("hidden").getAsBoolean());
        assertFalse(d.get("announce_to_chat").getAsBoolean());
        assertEquals("adv.t", d.getAsJsonObject("title").get("translate").getAsString());
        assertEquals("mod:root", r.json.get("parent").getAsString());
        assertEquals("mod:root", r.parent);
        var rewards = r.json.getAsJsonObject("rewards");
        assertEquals(10, rewards.get("experience").getAsInt());
        assertEquals("mod:thing_code", rewards.getAsJsonArray("recipes").get(0).getAsString());
        assertEquals("minecraft:stick", rewards.getAsJsonArray("recipes").get(1).getAsString());
        assertEquals("mod:loot/x", rewards.getAsJsonArray("loot").get(0).getAsString());
        assertFalse(rewards.has("function"));
        assertTrue(r.notes.stream().anyMatch(n -> n.contains("function")));
    }

    @Test
    void unknownIconBecomesBarrier() {
        var r = convert("{\"display\":{\"icon\":{\"item\":\"mod:missing\"},\"title\":\"t\",\"description\":\"d\"},\"criteria\":{}}");
        assertEquals("minecraft:barrier", r.json.getAsJsonObject("display").getAsJsonObject("icon").get("item").getAsString());
    }

    @Test
    void inventoryChangedRunsThroughTheLegacyParser() {
        // inventory_changed is wrapped for the 1.12 deserializer (Forge/custom predicates and NBT must not be widened).
        var r = convert("""
                {"criteria":{"a":{"trigger":"minecraft:inventory_changed","conditions":{"items":[{"item":"mod:gem","data":1},{"item":"mod:gem"}]}},
                 "b":{"trigger":"inventory_changed","conditions":{"items":[{"item":"mod:missing"}]}}}}""");
        var a = criterion(r, "a");
        assertEquals("legacyconnector:legacy", a.get("trigger").getAsString());
        var wrapped = a.getAsJsonObject("conditions");
        assertEquals("minecraft:inventory_changed", wrapped.get("trigger").getAsString());
        assertEquals(2, wrapped.getAsJsonObject("conditions").getAsJsonArray("items").size());
        assertEquals("legacyconnector:legacy", criterion(r, "b").get("trigger").getAsString());
    }

    @Test
    void entityTriggersUseContextAwarePredicates() {
        var r = convert("""
                {"criteria":{"k":{"trigger":"minecraft:player_killed_entity","conditions":{"entity":{"type":"Mod:Beast"}}},
                 "g":{"trigger":"minecraft:player_killed_entity","conditions":{"entity":{"type":"mod:ghost"}}},
                 "h":{"trigger":"minecraft:entity_hurt_player","conditions":{"damage":{"dealt":{"min":3},"source_entity":{"type":"mod:beast"}}}}}}""");
        var check = criterion(r, "k").getAsJsonObject("conditions").getAsJsonArray("entity").get(0).getAsJsonObject();
        assertEquals("minecraft:entity_properties", check.get("condition").getAsString());
        assertEquals("mod:beast", check.getAsJsonObject("predicate").get("type").getAsString());
        assertEquals("minecraft:impossible", criterion(r, "g").get("trigger").getAsString());
        var dmg = criterion(r, "h").getAsJsonObject("conditions").getAsJsonObject("damage");
        assertEquals(3, dmg.getAsJsonObject("dealt_damage").get("min").getAsInt());
        assertEquals("mod:beast", dmg.getAsJsonObject("source_entity").get("type").getAsString());
    }

    @Test
    void killWithOneWeaponNeedsThatWeapon() {
        // a dropped killing_blow or held-item NBT let a kill with any weapon earn the advancement
        var r = convert("""
                {"criteria":{"w":{"trigger":"minecraft:player_killed_entity","conditions":{"killing_blow":{"is_projectile":false,
                   "source_entity":{"nbt":"{SelectedItem:{id:\\"mod:gem\\",Damage:2}}"}}}},
                 "o":{"trigger":"minecraft:player_killed_entity","conditions":{"killing_blow":{"source_entity":{"nbt":"{Health:5f}"}}}},
                 "q":{"trigger":"minecraft:player_killed_entity","conditions":{"killing_blow":{"is_ranged":true}}},
                 "a":{"trigger":"minecraft:player_hurt_entity","conditions":{"damage":{"type":{"direct_entity":{"type":"mod:arrow",
                   "nbt":"{arrowType:\\"fire\\"}"}}}}}}}""");
        var blow = criterion(r, "w").getAsJsonObject("conditions").getAsJsonObject("killing_blow");
        var tag = blow.getAsJsonArray("tags").get(0).getAsJsonObject();
        assertEquals("minecraft:is_projectile", tag.get("id").getAsString());
        assertFalse(tag.get("expected").getAsBoolean());
        var mainhand = blow.getAsJsonObject("source_entity").getAsJsonObject("equipment").getAsJsonObject("mainhand");
        assertEquals("mod:gem_2", mainhand.getAsJsonArray("items").get(0).getAsString());
        // NBT and flags with no modern counterpart: the criterion can not be met (never met by everything)
        assertEquals("minecraft:impossible", criterion(r, "o").get("trigger").getAsString());
        assertEquals("minecraft:impossible", criterion(r, "q").get("trigger").getAsString());
        // a mod entity's own keys are in its modern data: kept as the modern nbt predicate
        var arrow = criterion(r, "a").getAsJsonObject("conditions").getAsJsonObject("damage").getAsJsonObject("type").getAsJsonObject("direct_entity");
        assertEquals("{arrowType:\"fire\"}", arrow.get("nbt").getAsString());
    }

    @Test
    void placementAndBlockTriggersKeepEveryField() {
        // an unread field was met by every placement / block / sleep
        var r = convert("""
                {"criteria":{"p":{"trigger":"minecraft:placed_block","conditions":{"block":"mod:vine","item":{"item":"mod:gem","data":1}}},
                 "s":{"trigger":"minecraft:placed_block","conditions":{"block":"mod:vine","state":{"age":"3"}}},
                 "v":{"trigger":"minecraft:enter_block","conditions":{"block":"minecraft:water","state":{"level":"0"}}},
                 "b":{"trigger":"minecraft:slept_in_bed","conditions":{"location":{"biome":"mod:dark"}}},
                 "e":{"trigger":"minecraft:used_ender_eye","conditions":{"distance":{"min":10}}}}}""");
        var location = criterion(r, "p").getAsJsonObject("conditions").getAsJsonArray("location");
        assertEquals(2, location.size());
        var tool = location.get(1).getAsJsonObject();
        assertEquals("minecraft:match_tool", tool.get("condition").getAsString());
        assertEquals("mod:gem_1", tool.getAsJsonObject("predicate").getAsJsonArray("items").get(0).getAsString());
        assertEquals("minecraft:impossible", criterion(r, "s").get("trigger").getAsString());
        assertEquals("0", criterion(r, "v").getAsJsonObject("conditions").getAsJsonObject("state").get("level").getAsString());
        assertEquals("minecraft:slept_in_bed", criterion(r, "b").get("trigger").getAsString());
        assertEquals(10, criterion(r, "e").getAsJsonObject("conditions").getAsJsonObject("distance").get("min").getAsInt());
    }

    @Test
    void locationTrigger() {
        var r = convert("""
                {"criteria":{"b":{"trigger":"location","conditions":{"biome":"Mod:Dark"}},
                 "f":{"trigger":"minecraft:location","conditions":{"feature":"Village"}},
                 "x":{"trigger":"minecraft:location","conditions":{"feature":"Nope"}},
                 "d":{"trigger":"minecraft:changed_dimension","conditions":{"to":"deep"}}}}""");
        var loc = criterion(r, "b").getAsJsonObject("conditions").getAsJsonArray("player").get(0).getAsJsonObject()
                .getAsJsonObject("predicate").getAsJsonObject("location");
        assertEquals("mod:dark", loc.get("biome").getAsString());
        var any = criterion(r, "f").getAsJsonObject("conditions").getAsJsonArray("player").get(0).getAsJsonObject();
        assertEquals("minecraft:any_of", any.get("condition").getAsString());
        var terms = any.getAsJsonArray("terms");
        assertEquals(2, terms.size());
        assertEquals("minecraft:village_plains",
                terms.get(0).getAsJsonObject().getAsJsonObject("predicate").getAsJsonObject("location").get("structure").getAsString());
        assertEquals("minecraft:village_desert",
                terms.get(1).getAsJsonObject().getAsJsonObject("predicate").getAsJsonObject("location").get("structure").getAsString());
        assertEquals("minecraft:impossible", criterion(r, "x").get("trigger").getAsString());
        assertEquals("legacyconnector:dim_7", criterion(r, "d").getAsJsonObject("conditions").get("to").getAsString());
    }

    @Test
    void simpleTriggers() {
        var r = convert("""
                {"criteria":{"t":{"trigger":"minecraft:tick"},
                 "r":{"trigger":"minecraft:recipe_unlocked","conditions":{"recipe":"mod:a/b"}},
                 "c":{"trigger":"minecraft:consume_item","conditions":{"item":{"item":"mod:food","count":{"min":2},"durability":{"max":5},"enchantments":[{"enchantment":"Mod:Sharp","levels":{"min":2}}]}}},
                 "p":{"trigger":"minecraft:placed_block","conditions":{"block":"mod:plant"}},
                 "e":{"trigger":"minecraft:enter_block","conditions":{"block":"mod:nothing"}},
                 "u":{"trigger":"minecraft:something_new"}}}""");
        assertEquals("minecraft:tick", criterion(r, "t").get("trigger").getAsString());
        assertEquals("mod:a_b_code", criterion(r, "r").getAsJsonObject("conditions").get("recipe").getAsString());
        var item = criterion(r, "c").getAsJsonObject("conditions").getAsJsonObject("item");
        assertEquals("mod:food", item.getAsJsonArray("items").get(0).getAsString());
        assertEquals(2, item.getAsJsonObject("count").get("min").getAsInt());
        assertEquals(5, item.getAsJsonObject("durability").get("max").getAsInt());
        var ench = item.getAsJsonArray("enchantments").get(0).getAsJsonObject();
        assertEquals("mod:sharp", ench.get("enchantment").getAsString());
        assertEquals(2, ench.getAsJsonObject("levels").get("min").getAsInt());
        assertEquals("mod:plant", criterion(r, "p").getAsJsonObject("conditions").getAsJsonArray("location").get(0).getAsJsonObject().get("block").getAsString());
        assertEquals("minecraft:impossible", criterion(r, "e").get("trigger").getAsString());
        assertEquals("minecraft:impossible", criterion(r, "u").get("trigger").getAsString());
        assertTrue(r.notes.stream().anyMatch(n -> n.contains("something_new")));
    }

    @Test
    void triggersOfModsAreWrapped() {
        var r = convert("{\"criteria\":{\"m\":{\"trigger\":\"mod:cast_spell\",\"conditions\":{\"spell\":\"fire\"}},\"n\":{\"trigger\":\"mod:plain\"}}}");
        var m = criterion(r, "m");
        assertEquals("legacyconnector:legacy", m.get("trigger").getAsString());
        assertEquals("mod:cast_spell", m.getAsJsonObject("conditions").get("trigger").getAsString());
        assertEquals("fire", m.getAsJsonObject("conditions").getAsJsonObject("conditions").get("spell").getAsString());
        assertEquals(0, criterion(r, "n").getAsJsonObject("conditions").getAsJsonObject("conditions").size());
    }

    @Test
    void anIconWithoutSubtypeZeroShowsItsFirstSubtype() {
        var r = convert("{\"display\":{\"icon\":{\"item\":\"mod:shard\"},\"title\":\"t\",\"description\":\"d\"},\"criteria\":{}}");
        assertEquals("mod:shard_3", r.json.getAsJsonObject("display").getAsJsonObject("icon").get("item").getAsString());
    }

    @Test
    void vanillaBackgroundsUseTheModernTextureNames() {
        var r = convert("{\"display\":{\"icon\":{\"item\":\"mod:gem\"},\"title\":\"t\",\"description\":\"d\","
                + "\"background\":\"minecraft:textures/blocks/planks_oak.png\"},\"criteria\":{}}");
        assertEquals("minecraft:textures/block/oak_planks.png", r.json.getAsJsonObject("display").get("background").getAsString());
        var own = convert("{\"display\":{\"icon\":{\"item\":\"mod:gem\"},\"title\":\"t\",\"description\":\"d\","
                + "\"background\":\"mod:textures/blocks/cheese.png\"},\"criteria\":{}}");
        assertEquals("mod:textures/blocks/cheese.png", own.json.getAsJsonObject("display").get("background").getAsString());
    }

    @Test
    void advancementsModsBuildInCodeKeepTheirConditionsOrTheirInstance() {
        var vanilla = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.ConstructBeaconTrigger.Instance(
                new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.MinMaxBounds(2f, 4f));
        var own = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.AbstractCriterionInstance(
                new legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation("mod:cast_spell"));
        java.util.Map<String, legacyconnector.v1_12_2.net.minecraft.advancements.Criterion> criteria = new java.util.LinkedHashMap<>();
        criteria.put("beacon", new legacyconnector.v1_12_2.net.minecraft.advancements.Criterion(vanilla));
        criteria.put("spell", new legacyconnector.v1_12_2.net.minecraft.advancements.Criterion(own));
        var builder = new legacyconnector.v1_12_2.net.minecraft.advancements.Advancement.Builder(
                new legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation("mod:root"), null, null, criteria, new String[][] {{"beacon", "spell"}});
        BuiltAdvancements1122.reset();
        JsonObject legacy = BuiltAdvancements1122.legacyJson("mod:a", builder);
        assertEquals("mod:root", legacy.get("parent").getAsString());
        var r = AdvancementConverter1122.convert(legacy, R);
        var beacon = criterion(r, "beacon");
        assertEquals("minecraft:construct_beacon", beacon.get("trigger").getAsString());
        assertEquals(2, beacon.getAsJsonObject("conditions").getAsJsonObject("level").get("min").getAsInt());
        var spell = criterion(r, "spell").getAsJsonObject("conditions");
        assertEquals("mod:cast_spell", spell.get("trigger").getAsString());
        String ref = spell.getAsJsonObject("conditions").get(BuiltAdvancements1122.REF).getAsString();
        assertTrue(BuiltAdvancements1122.instance(ref) == own, "the mod's trigger gets the instance the mod built");
        assertEquals(2, r.json.getAsJsonArray("requirements").get(0).getAsJsonArray().size());
        // a negated requirement (read by a coremod's completion hook) names a criterion that is never met, so 1.20.1 accepts the requirements.
        var negated = new legacyconnector.v1_12_2.net.minecraft.advancements.Advancement.Builder(null, null, null, criteria,
                new String[][] {{"beacon"}, {"!spell"}});
        var n = AdvancementConverter1122.convert(BuiltAdvancements1122.legacyJson("mod:n", negated), R);
        assertEquals("minecraft:impossible", criterion(n, "!spell").get("trigger").getAsString());
        // a mod's subclass of vanilla's inventory instance keeps its instance (its own test) through the legacy trigger
        var bounds = legacyconnector.v1_12_2.net.minecraft.advancements.critereon.MinMaxBounds.UNBOUNDED;
        var extended = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.InventoryChangeTrigger.Instance(bounds, bounds, bounds, null) {};
        java.util.Map<String, legacyconnector.v1_12_2.net.minecraft.advancements.Criterion> inv = new java.util.LinkedHashMap<>();
        inv.put("has", new legacyconnector.v1_12_2.net.minecraft.advancements.Criterion(extended));
        var e = AdvancementConverter1122.convert(BuiltAdvancements1122.legacyJson("mod:e",
                new legacyconnector.v1_12_2.net.minecraft.advancements.Advancement.Builder(null, null, null, inv, new String[][] {{"has"}})), R);
        var has = criterion(e, "has");
        assertEquals("legacyconnector:legacy", has.get("trigger").getAsString());
        assertEquals("minecraft:inventory_changed", has.getAsJsonObject("conditions").get("trigger").getAsString());
        String extendedRef = has.getAsJsonObject("conditions").getAsJsonObject("conditions").get(BuiltAdvancements1122.REF).getAsString();
        assertTrue(BuiltAdvancements1122.instance(extendedRef) == extended);
        // so does a mod's subclass of placed_block's instance (its own test; as vanilla conditions it would match any block)
        var placed = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.PlacedBlockTrigger.Instance(null, null, null, null) {};
        java.util.Map<String, legacyconnector.v1_12_2.net.minecraft.advancements.Criterion> plant = new java.util.LinkedHashMap<>();
        plant.put("wheat", new legacyconnector.v1_12_2.net.minecraft.advancements.Criterion(placed));
        var p = BuiltAdvancements1122.convert(BuiltAdvancements1122.legacyJson("mod:p",
                new legacyconnector.v1_12_2.net.minecraft.advancements.Advancement.Builder(null, null, null, plant, new String[][] {{"wheat"}})), R);
        var wheat = p.getAsJsonObject("criteria").getAsJsonObject("wheat");
        assertEquals("legacyconnector:legacy", wheat.get("trigger").getAsString());
        assertEquals("minecraft:placed_block", wheat.getAsJsonObject("conditions").get("trigger").getAsString());
        assertTrue(BuiltAdvancements1122.instance(wheat.getAsJsonObject("conditions").getAsJsonObject("conditions").get(BuiltAdvancements1122.REF).getAsString()) == placed);
        // vanilla's own instance of placed_block stays the modern trigger
        java.util.Map<String, legacyconnector.v1_12_2.net.minecraft.advancements.Criterion> plain = new java.util.LinkedHashMap<>();
        plain.put("any", new legacyconnector.v1_12_2.net.minecraft.advancements.Criterion(
                new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.PlacedBlockTrigger.Instance(null, null, null, null)));
        var q = BuiltAdvancements1122.convert(BuiltAdvancements1122.legacyJson("mod:q",
                new legacyconnector.v1_12_2.net.minecraft.advancements.Advancement.Builder(null, null, null, plain, new String[][] {{"any"}})), R);
        assertEquals("minecraft:placed_block", q.getAsJsonObject("criteria").getAsJsonObject("any").get("trigger").getAsString());
        BuiltAdvancements1122.reset();
        assertTrue(BuiltAdvancements1122.instance(ref) == null);
    }

    @Test
    void predicatesModsBuildInCodeAreTheir112Json() {
        var five = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.MinMaxBounds(5f, 5f);
        var upTo = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.MinMaxBounds(null, 10f);
        var distance = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.DistancePredicate(null, upTo, null, null, null);
        var levitation = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.LevitationTrigger.Instance(distance, five);
        assertEquals(JsonParser.parseString("{\"distance\":{\"y\":{\"max\":10.0}},\"duration\":5.0}"), levitation.mcc$conditions);
        var location = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.LocationPredicate(
                legacyconnector.v1_12_2.net.minecraft.advancements.critereon.MinMaxBounds.UNBOUNDED, upTo,
                legacyconnector.v1_12_2.net.minecraft.advancements.critereon.MinMaxBounds.UNBOUNDED, (legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation) null,
                "Village", "overworld");
        var entity = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.EntityPredicate(
                new legacyconnector.v1_12_2.net.minecraft.util.ResourceLocation("minecraft:zombie"), distance, location, null, null);
        var tame = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.TameAnimalTrigger.Instance(entity);
        var e = tame.mcc$conditions.getAsJsonObject("entity");
        assertEquals("minecraft:zombie", e.get("type").getAsString());
        assertEquals("Village", e.getAsJsonObject("location").get("feature").getAsString());
        assertEquals(10f, e.getAsJsonObject("location").getAsJsonObject("position").getAsJsonObject("y").get("max").getAsFloat());
        assertTrue(entity.test(null, null) == false, "an entity condition needs an entity");
        var damage = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.DamagePredicate(five, null, null, Boolean.TRUE, null);
        var hurt = new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.EntityHurtPlayerTrigger.Instance(damage);
        assertEquals(JsonParser.parseString("{\"damage\":{\"dealt\":5.0,\"blocked\":true}}"), hurt.mcc$conditions);
        assertEquals(JsonParser.parseString("{}"), new legacyconnector.v1_12_2.net.minecraft.advancements.critereon.TameAnimalTrigger.Instance().mcc$conditions);
    }
}
