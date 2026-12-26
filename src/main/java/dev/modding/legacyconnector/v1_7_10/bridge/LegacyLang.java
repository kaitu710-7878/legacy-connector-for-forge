package dev.modding.legacyconnector.v1_7_10.bridge;

import net.minecraft.locale.Language;
import dev.modding.legacyconnector.core.pack.GeneratedTranslations;

/**
 * Legacy translation keys the modern language does not hold, resolved as 1.7.10 resolved them (asked by the client language on a
 * miss, see {@code ClientLanguageLegacyKeysMixin}): keys mods register from code at any time (LanguageRegistry, StringTranslate),
 * also after the generated resource pack was built; the en_US lang files of the legacy jars; and 1.7.10 vanilla keys
 * ({@code tile.stone.name}) through their modern counterparts. So a {@code Component.translatable} of a legacy key (item and block
 * names, Jade's tooltip) shows what 1.7.10 showed.
 */
public final class LegacyLang {
    private LegacyLang() {
    }

    /**
     * Modern description ids of legacy content whose text is under other keys: a 1.12 block whose own key no lang file has, named by its
     * item's key as 1.12's item stack named it (an ItemBlock that puts the mod's namespace into the key), an entity type named
     * by the key its legacy registration name gave in 1.12. Each maps to the legacy keys to try, in order.
     */
    private static final java.util.Map<String, java.util.function.Supplier<java.util.List<String>>> ALIASES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final ThreadLocal<Boolean> IN_ALIAS = new ThreadLocal<>();

    /** Lets a missing {@code key} show the text of the first of {@code candidates} the language has (the first registration of a key wins). */
    public static void alias(String key, java.util.function.Supplier<java.util.List<String>> candidates) {
        if (key != null && candidates != null) ALIASES.putIfAbsent(key, candidates);
    }

    /** Text shown for a key when neither the languages nor its aliases have any (a technical block the mod never named). */
    private static final java.util.Map<String, String> FALLBACK_TEXT = new java.util.concurrent.ConcurrentHashMap<>();

    /** Lets a {@code key} that nothing translates show {@code text} rather than the raw key. */
    public static void fallbackText(String key, String text) {
        if (key != null && text != null && !text.isEmpty()) FALLBACK_TEXT.putIfAbsent(key, text);
    }

    /** "fakeAir", "tile.gaia_head" to "Fake Air", "Gaia Head": a readable name from an identifier. */
    public static String readable(String id) {
        if (id == null) return null;
        String s = id.substring(id.lastIndexOf('.') + 1);
        s = s.substring(s.indexOf(':') + 1).replaceAll("([a-z0-9])([A-Z])", "$1 $2").replace('_', ' ').trim();
        StringBuilder b = new StringBuilder(s.length());
        for (String w : s.split("\\s+")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.length() == 0 ? null : b.toString();
    }

    private static String aliased(Language lang, String key) {
        var candidates = ALIASES.get(key);
        if (candidates == null || IN_ALIAS.get() != null) return null;
        IN_ALIAS.set(Boolean.TRUE);
        try {
            java.util.List<String> keys = candidates.get();
            if (keys == null) return null;
            for (String candidate : keys) {
                if (candidate != null && !candidate.equals(key) && lang.has(candidate)) return lang.getOrDefault(candidate, candidate);
            }
            return null;
        } catch (RuntimeException | LinkageError e) {
            return null;
        } finally {
            IN_ALIAS.remove();
        }
    }

    /** The text of {@code key}, or null when no legacy source has it. O(1): a few map lookups. */
    public static String lookup(Language lang, String key) {
        if (key == null) return null;
        String registered = GeneratedTranslations.get("en_US", key);
        if (registered != null) return registered;
        String injected1122 = lookup1122Runtime(key);
        if (injected1122 != null) return injected1122;
        String potion1122 = lookup1122PotionKey(lang, key);
        if (potion1122 != null) return potion1122;
        String alias = aliased(lang, key);
        if (alias != null) return alias;
        String tag = OreDictBridge.tagTranslation(key);
        if (tag != null) return tag;
        // the accessory slot tags the Baubles bridge fills (curios:ring, ...): named as the accessory mod names the slot
        if (key.startsWith("tag.item.curios.") && key.indexOf('.', "tag.item.curios.".length()) < 0) {
            String slot = "curios.identifier." + key.substring("tag.item.curios.".length());
            if (lang.has(slot)) return lang.getOrDefault(slot, key);
        }
        String generic = VanillaNames.genericName(key);
        if (generic != null) return generic;
        String modern = legacyconnector.v1_7_10.net.minecraft.util.StatCollector.mcc$modernKey(key);
        if (modern != null && !modern.equals(key) && lang.has(modern)) return lang.getOrDefault(modern, key);
        String vanilla = dev.modding.legacyconnector.core.VanillaLangKeys.text(lang, key);
        return vanilla != null ? vanilla : FALLBACK_TEXT.get(key);
    }

    /** Runtime-injected 1.12.2 translations (e.g. IC2's lang_ic2/*.properties into LanguageMap.languageList or Locale.properties). */
    private static String lookup1122Runtime(String key) {
        String s = legacyconnector.v1_12_2.net.minecraft.util.text.translation.LanguageMap.mcc$runtimeTranslation(key);
        if (s != null) return s;
        var locale = legacyconnector.v1_12_2.net.minecraft.client.resources.I18n.i18nLocale;
        if (locale != null) {
            s = locale.mcc$fallbackTranslation(key);
            if (s != null) return s;
            if (key.endsWith(".name") && key.length() > 5) {
                return locale.mcc$fallbackTranslation(key.substring(0, key.length() - 5));
            }
        }
        return null;
    }

    /**
     * 1.20.1 potion items look up {@code item.minecraft.<kind>.effect.<name>}, whereas 1.12.2 mods (e.g. SRP) ship
     * {@code <kind>.effect.<name>} in their lang files.
     */
    private static String lookup1122PotionKey(Language lang, String key) {
        if (!key.startsWith("item.minecraft.")) return null;
        String legacyKey = key.substring("item.minecraft.".length());
        if (!(legacyKey.startsWith("potion.effect.")
                || legacyKey.startsWith("splash_potion.effect.")
                || legacyKey.startsWith("lingering_potion.effect.")
                || legacyKey.startsWith("tipped_arrow.effect."))) {
            return null;
        }
        if (lang != null && lang.has(legacyKey)) return lang.getOrDefault(legacyKey, key);
        String injected = lookup1122Runtime(legacyKey);
        if (injected != null) return injected;
        return GeneratedTranslations.get("en_US", legacyKey);
    }
}
