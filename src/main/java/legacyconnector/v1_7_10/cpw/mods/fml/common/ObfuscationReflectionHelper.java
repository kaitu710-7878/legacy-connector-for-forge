package legacyconnector.v1_7_10.cpw.mods.fml.common;

import legacyconnector.v1_7_10.cpw.mods.fml.relauncher.ReflectionHelper;

/**
 * Reflection on legacy (shim) classes. SRG names written as literals were already renamed by the loader; others are mapped
 * by {@link ReflectionHelper}.
 */
public class ObfuscationReflectionHelper {
    public static <T, E> T getPrivateValue(Class<? super E> cls, E instance, int fieldIndex) {
        return ReflectionHelper.getPrivateValue(cls, instance, fieldIndex);
    }

    public static <T, E> T getPrivateValue(Class<? super E> cls, E instance, String... names) {
        return ReflectionHelper.getPrivateValue(cls, instance, names);
    }

    public static <T, E> void setPrivateValue(Class<? super T> cls, T instance, E value, int fieldIndex) {
        ReflectionHelper.setPrivateValue(cls, instance, value, fieldIndex);
    }

    public static <T, E> void setPrivateValue(Class<? super T> cls, T instance, E value, String... names) {
        ReflectionHelper.setPrivateValue(cls, instance, value, names);
    }

    public static String[] remapFieldNames(String className, String... names) {
        if (names == null || names.length == 0) return names;
        String[] out = null;
        for (int i = 0; i < names.length; i++) {
            String mcp = dev.modding.legacyconnector.compat.jdk.SrgNames.fieldForVersion("1.7.10", names[i]);
            if (mcp != null) {
                if (out == null) out = names.clone();
                out[i] = mcp;
            }
        }
        return out == null ? names : out;
    }
}
