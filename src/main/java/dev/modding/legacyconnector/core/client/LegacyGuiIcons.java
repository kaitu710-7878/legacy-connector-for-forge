package dev.modding.legacyconnector.core.client;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import dev.modding.legacyconnector.core.pack.GeneratedPack;
import org.slf4j.LoggerFactory;

/**
 * Minecraft's {@code textures/gui/icons.png} (hearts, armor, food, air, the experience and jump bars, the crosshair, the attack indicators and the
 * player list's ping bars on one 256 x 256 sheet), which 1.20.2 split into GUI sprites ({@code textures/gui/sprites/hud/...}). Legacy mods of every
 * version bind it and blit its old coordinates (AppleSkin's hunger and health previews, custom health bars, mana bars that copy the vanilla look); with
 * the file gone they drew the missing texture. The generated asset pack gets the sheet back, put together from the current sprites when it is first
 * read (resource packs that change the sprites change it too). Layout: 1.20.1's {@code Gui} and {@code PlayerTabOverlay}, the same since 1.9.
 */
public final class LegacyGuiIcons {
    private LegacyGuiIcons() {}

    public static final String PATH = "assets/minecraft/textures/gui/icons.png";
    private static final int SIZE = 256;

    /** One sprite at its place on the old sheet: sprite path under {@code textures/gui/sprites/}, position and size in sheet pixels. */
    record Cell(String sprite, int x, int y, int width, int height) {}

    /** Every cell of the old sheet that has a sprite now. */
    static List<Cell> layout() {
        List<Cell> cells = new ArrayList<>();
        cells.add(new Cell("hud/crosshair", 0, 0, 15, 15));
        // hearts: x = 16 + (type index * 2 + variant) * 9; variant 0 full, 1 half, 2 full blinking, 3 half blinking; y 0, hardcore 45
        for (int hardcore = 0; hardcore < 2; hardcore++) {
            int y = hardcore == 0 ? 0 : 45;
            String hc = hardcore == 0 ? "" : "hardcore_";
            cells.add(new Cell("hud/heart/container" + (hardcore == 0 ? "" : "_hardcore"), 16, y, 9, 9));
            cells.add(new Cell("hud/heart/container" + (hardcore == 0 ? "" : "_hardcore") + "_blinking", 25, y, 9, 9));
            String[] types = {"", "poisoned_", "withered_"};
            for (int t = 0; t < types.length; t++) {
                int x = 16 + (2 + t * 2) * 2 * 9;   // type index 2 normal, 4 poisoned, 6 withered: x 52, 88, 124
                cells.add(new Cell("hud/heart/" + types[t] + hc + "full", x, y, 9, 9));
                cells.add(new Cell("hud/heart/" + types[t] + hc + "half", x + 9, y, 9, 9));
                cells.add(new Cell("hud/heart/" + types[t] + hc + "full_blinking", x + 18, y, 9, 9));
                cells.add(new Cell("hud/heart/" + types[t] + hc + "half_blinking", x + 27, y, 9, 9));
            }
            cells.add(new Cell("hud/heart/absorbing_" + hc + "full", 160, y, 9, 9));
            cells.add(new Cell("hud/heart/absorbing_" + hc + "half", 169, y, 9, 9));
            cells.add(new Cell("hud/heart/frozen_" + hc + "full", 178, y, 9, 9));
            cells.add(new Cell("hud/heart/frozen_" + hc + "half", 187, y, 9, 9));
        }
        // armor and the mount's hearts (row 9)
        cells.add(new Cell("hud/armor_empty", 16, 9, 9, 9));
        cells.add(new Cell("hud/armor_half", 25, 9, 9, 9));
        cells.add(new Cell("hud/armor_full", 34, 9, 9, 9));
        cells.add(new Cell("hud/heart/vehicle_container", 52, 9, 9, 9));
        cells.add(new Cell("hud/heart/vehicle_full", 88, 9, 9, 9));
        cells.add(new Cell("hud/heart/vehicle_half", 97, 9, 9, 9));
        // air (row 18)
        cells.add(new Cell("hud/air", 16, 18, 9, 9));
        cells.add(new Cell("hud/air_bursting", 25, 18, 9, 9));
        // food (row 27): container 16 (hunger effect 133), full 52 / half 61 (hunger effect 88 / 97)
        cells.add(new Cell("hud/food_empty", 16, 27, 9, 9));
        cells.add(new Cell("hud/food_full", 52, 27, 9, 9));
        cells.add(new Cell("hud/food_half", 61, 27, 9, 9));
        cells.add(new Cell("hud/food_full_hunger", 88, 27, 9, 9));
        cells.add(new Cell("hud/food_half_hunger", 97, 27, 9, 9));
        cells.add(new Cell("hud/food_empty_hunger", 133, 27, 9, 9));
        // experience bar, jump bar
        cells.add(new Cell("hud/experience_bar_background", 0, 64, 182, 5));
        cells.add(new Cell("hud/experience_bar_progress", 0, 69, 182, 5));
        cells.add(new Cell("hud/jump_bar_cooldown", 0, 74, 182, 5));
        cells.add(new Cell("hud/jump_bar_background", 0, 84, 182, 5));
        cells.add(new Cell("hud/jump_bar_progress", 0, 89, 182, 5));
        // attack indicators (row 94)
        cells.add(new Cell("hud/hotbar_attack_indicator_background", 0, 94, 18, 18));
        cells.add(new Cell("hud/hotbar_attack_indicator_progress", 18, 94, 18, 18));
        cells.add(new Cell("hud/crosshair_attack_indicator_background", 36, 94, 16, 4));
        cells.add(new Cell("hud/crosshair_attack_indicator_progress", 52, 94, 16, 4));
        cells.add(new Cell("hud/crosshair_attack_indicator_full", 68, 94, 16, 16));
        // the player list's ping bars: five bars at y 176, one bar less every 8 pixels, unknown at 216
        for (int bars = 5; bars >= 1; bars--) cells.add(new Cell("icon/ping_" + bars, 0, 176 + (5 - bars) * 8, 10, 8));
        cells.add(new Cell("icon/ping_unknown", 0, 216, 10, 8));
        return cells;
    }

    /**
     * The sheet, from the sprites {@code read} returns (PNG bytes by sprite path, null when missing). A sprite drawn at a larger size (a high
     * resolution pack) is scaled down to its cell; a missing one leaves its cell transparent.
     */
    static byte[] compose(Function<String, byte[]> read) throws IOException {
        BufferedImage sheet = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (Cell cell : layout()) {
            byte[] png = read.apply(cell.sprite());
            if (png == null) continue;
            BufferedImage sprite = ImageIO.read(new ByteArrayInputStream(png));
            if (sprite == null) continue;
            // an animated sprite is a vertical strip of square-ish frames: its first frame
            int frameHeight = Math.min(sprite.getHeight(), Math.max(1, sprite.getWidth() * cell.height() / cell.width()));
            for (int y = 0; y < cell.height(); y++) {
                for (int x = 0; x < cell.width(); x++) {
                    int sx = x * sprite.getWidth() / cell.width();
                    int sy = y * frameHeight / cell.height();
                    sheet.setRGB(cell.x() + x, cell.y() + y, sprite.getRGB(sx, sy));
                }
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(sheet, "png", out);
        return out.toByteArray();
    }

    /** Adds the sheet to the generated asset pack (client). */
    public static void register() {
        GeneratedPack.addLateContributor((type, out) -> {
            if (type == PackType.CLIENT_RESOURCES) contribute(out);
        });
    }

    private static void contribute(Map<String, Supplier<byte[]>> out) {
        // a mod or a pack of its own that ships the old sheet keeps it
        if (out.containsKey(PATH)) return;
        // 1.20.1 still ships textures/gui/icons.png natively; the split sprites this sheet is composed from only exist from 1.20.2 on.
        // Ask the vanilla pack: during pack construction the resource manager does not have the new pack yet, and an empty
        // composed sheet here hid the crosshair and HUD icons.
        if (dev.modding.legacyconnector.v1_7_10.client.LegacySprites.ModResources.vanillaTextureExists("minecraft", "textures/gui/icons.png")) return;
        out.put(PATH, () -> {
            try {
                return compose(LegacyGuiIcons::sprite);
            } catch (IOException | RuntimeException e) {
                LoggerFactory.getLogger("LegacyConnector/Textures").warn("The legacy GUI icon sheet could not be put together", e);
                throw new java.io.UncheckedIOException(e instanceof IOException io ? io : new IOException(e));
            }
        });
    }

    /** A sprite's PNG from the game's resources (resource packs included), else from the vanilla pack; null when neither has it. */
    private static byte[] sprite(String name) {
        ResourceLocation id = new ResourceLocation("minecraft", "textures/gui/sprites/" + name + ".png");
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        try {
            var resource = mc.getResourceManager().getResource(id);
            if (resource.isPresent()) {
                try (InputStream in = resource.get().open()) {
                    return in.readAllBytes();
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // the vanilla pack below
        }
        try {
            var supplier = mc.getVanillaPackResources().getResource(PackType.CLIENT_RESOURCES, id);
            if (supplier == null) return null;
            try (InputStream in = supplier.get()) {
                return in.readAllBytes();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
