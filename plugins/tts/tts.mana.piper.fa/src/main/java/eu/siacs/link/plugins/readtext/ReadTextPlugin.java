package eu.siacs.link.plugins.readtext;

import android.content.Context;
import java.io.File;

/** Signed Read Text runtime entry point. The normalizer and its dictionary ship in this package. */
public final class ReadTextPlugin {
    private final SmartPhoneticNormalizer normalizer;

    private ReadTextPlugin(SmartPhoneticNormalizer normalizer) {
        if (normalizer == null) throw new IllegalArgumentException("Read Text normalizer is required");
        this.normalizer = normalizer;
    }

    public static ReadTextPlugin create(Context context, File packageDirectory) throws Exception {
        if (context == null || packageDirectory == null) {
            throw new IllegalArgumentException("Read Text context and package directory are required");
        }
        return new ReadTextPlugin(SmartPhoneticNormalizer.fromPackageDirectory(packageDirectory));
    }

    public String[] normalize(String input) {
        return result(normalizer.normalize(input));
    }

    public String[] normalizeForSynthesis(String input) {
        return result(normalizer.normalizeForSynthesis(input));
    }

    public String prepareUnitForSynthesis(String unit) {
        return normalizer.prepareUnitForSynthesis(unit);
    }

    private static String[] result(SmartPhoneticNormalizer.Result value) {
        if (value == null) return new String[] {"", "0", "0", "0", "0"};
        return new String[] {
                value.text == null ? "" : value.text,
                Integer.toString(value.dictionaryWords),
                Integer.toString(value.fallbackWords),
                Integer.toString(value.numbers),
                Integer.toString(value.acronyms)
        };
    }
}
