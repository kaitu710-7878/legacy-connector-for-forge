package dev.modding.legacyconnector.core.client;

import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.world.BossEvent;

/**
 * The single client side boss bar of 1.8.9 and older ({@code BossStatus}, static fields a boss's renderer sets on every frame) and the modern boss
 * bars, both ways. What a mod sets is shown as a modern boss bar until its time runs out, unless the game already shows a bar of that name
 * (a hosted boss has one from the server). While no mod sets anything the fields hold the game's first boss bar, for the HUD mods that read them.
 */
public final class BossStatusBar {
    /** The legacy fields of one version. */
    public interface Fields {
        String name();

        float health();

        int time();

        boolean darkens();

        void set(String name, float health, int time);
    }

    /** The game's boss bars, and the one bar that is ours. */
    interface Bars {
        /** Name (with formatting codes) and progress of the first bar that is not ours, or null. */
        Map.Entry<String, Float> first();

        boolean shows(String name);

        void show(String name, float health, boolean darkens);

        void hide();
    }

    /** The legacy timer (100) ran down by one per frame; per tick that is three frames at 60 a second. */
    private static final int PER_TICK = 3;
    static final int FULL = 100;

    private final Fields fields;
    private String mirrored;
    private boolean shown;

    BossStatusBar(Fields fields) {
        this.fields = fields;
    }

    public static void register(net.minecraftforge.eventbus.api.IEventBus game, Fields fields) {
        var bar = new BossStatusBar(fields);
        var bars = new Game(new UUID(0x6c656761637962L, System.identityHashCode(bar)));
        game.addListener((net.minecraftforge.event.TickEvent.ClientTickEvent e) -> {
            if (e.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
            if (Minecraft.getInstance().level == null) bar.left();
            else bar.tick(bars);
        });
    }

    /** The world was left: the game dropped every bar. */
    void left() {
        shown = false;
        if (fields.time() > 0) fields.set(fields.name(), fields.health(), 0);
        mirrored = null;
    }

    void tick(Bars bars) {
        int time = fields.time();
        String name = fields.name();
        // a mirrored value is left at the full time; anything else with time left was set by a mod
        if (time > 0 && name != null && !(time == FULL && name.equals(mirrored))) {
            mirrored = null;
            if (bars.shows(name)) hide(bars);
            else {
                bars.show(name, Math.max(0.0F, Math.min(1.0F, fields.health())), fields.darkens());
                shown = true;
            }
            fields.set(name, fields.health(), Math.max(0, time - PER_TICK));
            return;
        }
        hide(bars);
        var first = bars.first();
        if (first != null) {
            mirrored = first.getKey();
            fields.set(mirrored, first.getValue(), FULL);
        } else if (mirrored != null) {
            mirrored = null;
            fields.set(name, fields.health(), 0);
        }
    }

    private void hide(Bars bars) {
        if (!shown) return;
        shown = false;
        bars.hide();
    }

    /** The bars of the running game. */
    private static final class Game implements Bars {
        private static java.lang.reflect.Field events;
        private final UUID id;

        Game(UUID id) {
            this.id = id;
        }

        private static BossHealthOverlay overlay() {
            return Minecraft.getInstance().gui.getBossOverlay();
        }

        @SuppressWarnings("unchecked")
        private static Map<UUID, LerpingBossEvent> events() {
            try {
                if (events == null) {
                    events = dev.modding.legacyconnector.core.util.SrgReflect.field(BossHealthOverlay.class, "events");
                }
                return events == null ? Map.of() : (Map<UUID, LerpingBossEvent>) events.get(overlay());
            } catch (ReflectiveOperationException | RuntimeException e) {
                return Map.of();
            }
        }

        @Override
        public Map.Entry<String, Float> first() {
            for (var e : events().entrySet()) {
                if (!e.getKey().equals(id)) return Map.entry(dev.modding.legacyconnector.core.LegacyText.of(e.getValue().getName()), e.getValue().getProgress());
            }
            return null;
        }

        @Override
        public boolean shows(String name) {
            String plain = plain(name);
            for (var e : events().entrySet()) {
                if (!e.getKey().equals(id) && plain.equals(plain(e.getValue().getName().getString()))) return true;
            }
            return false;
        }

        private static String plain(String text) {
            String s = net.minecraft.ChatFormatting.stripFormatting(text);
            return s == null ? "" : s.trim();
        }

        @Override
        public void show(String name, float health, boolean darkens) {
            LerpingBossEvent now = events().get(id);
            var wanted = new Bar(id, Component.literal(name), health, darkens);
            if (now == null) {
                overlay().update(ClientboundBossEventPacket.createAddPacket(wanted));
                return;
            }
            if (!now.getName().getString().equals(name)) overlay().update(ClientboundBossEventPacket.createUpdateNamePacket(wanted));
            if (now.shouldDarkenScreen() != darkens) overlay().update(ClientboundBossEventPacket.createUpdatePropertiesPacket(wanted));
            overlay().update(ClientboundBossEventPacket.createUpdateProgressPacket(wanted));
        }

        @Override
        public void hide() {
            overlay().update(ClientboundBossEventPacket.createRemovePacket(id));
        }
    }

    private static final class Bar extends BossEvent {
        Bar(UUID id, Component name, float health, boolean darkens) {
            super(id, name, BossBarColor.PINK, BossBarOverlay.PROGRESS); // the legacy bar was pink
            setProgress(health);
            setDarkenScreen(darkens);
        }
    }
}
