package legacyconnector.v1_12_2.net.minecraft.client.resources;

import java.util.Map;

/**
 * The loaded translations of the current language ({@code I18n.i18nLocale}). {@code properties} is the game's own table (mods read it, and
 * add entries to it at run time).
 */
public class Locale {
    // Match the vanilla declaration order for mods which discover the translation table by index.
    private static final com.google.common.base.Splitter SPLITTER = com.google.common.base.Splitter.on('=').limit(2);
    private static final java.util.regex.Pattern PATTERN = java.util.regex.Pattern.compile("%(\\d+\\$)?[\\d.]*[df]");
    /** A live view, including when a legacy mod reads this field with java.lang.reflect.Field.get. */
    @Deprecated
    public Map<String, String> properties = new java.util.AbstractMap<>() {
        @Override public java.util.Set<Entry<String, String>> entrySet() { return mcc$translationTable(Locale.this).entrySet(); }
        @Override public String get(Object key) { return mcc$translationTable(Locale.this).get(key); }
        @Override public String put(String key, String value) { return mcc$translationTable(Locale.this).put(key, value); }
        @Override public String remove(Object key) { return mcc$translationTable(Locale.this).remove(key); }
        @Override public void clear() { mcc$translationTable(Locale.this).clear(); }
    };
    private boolean unicode;
    /** The layer's own state, in a nested holder: mods find the translation table by type (as "the" Map field). */
    private final Fallback mcc$fallback = new Fallback();

    private static final class Fallback {
        final Map<String, String> properties = new java.util.concurrent.ConcurrentHashMap<>();
    }

    public String mcc$fallbackTranslation(String key) { return mcc$fallback.properties.get(key); }

    @SuppressWarnings("unchecked")
    public static Map<String, String> mcc$translationTable(Locale l) {
        var language = net.minecraft.locale.Language.getInstance();
        for (Class<?> c = language.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            java.lang.reflect.Field f = null;
            for (String candidate : new String[]{"storage", "f_118910_"}) {
                try {
                    f = c.getDeclaredField(candidate);
                    break;
                } catch (NoSuchFieldException ignored) {
                }
            }
            if (f == null) {
                for (java.lang.reflect.Field declared : c.getDeclaredFields()) {
                    if (!java.lang.reflect.Modifier.isStatic(declared.getModifiers())
                            && Map.class.isAssignableFrom(declared.getType())) {
                        f = declared;
                        break;
                    }
                }
            }
            if (f == null) continue;
            try {
                f.setAccessible(true);
                Object map = f.get(language);
                if (map instanceof Map<?, ?> m) {
                    try {
                        ((Map<String, String>) m).putAll(Map.of());
                        return (Map<String, String>) m;
                    } catch (UnsupportedOperationException e) {
                        // an immutable table: writable copy below
                    }
                    var copy = new java.util.HashMap<>((Map<String, String>) m);
                    f.set(language, copy);
                    return copy;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                // try the superclass
            }
        }
        return l.mcc$fallback.properties;
    }

    public void loadLocaleDataFiles(IResourceManager resourceManager, java.util.List<String> languageList) {
    }

    public String formatMessage(String key, Object[] format) {
        return I18n.format(key, format);
    }

    public boolean hasKey(String key) {
        return I18n.hasKey(key);
    }
}
