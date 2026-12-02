package com.appliedenhancements.localization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.Config;
import com.appliedenhancements.CraftingOrderMode;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.api.PatternBatchMoveApi;
import com.appliedenhancements.client.plan.AelisPlanRows;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressPhase;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.TranslatableEnum;
import org.junit.jupiter.api.Test;

class LocalizationCompletenessTest {
    private static final String ENGLISH_LANGUAGE =
            "assets/appliedenhancements/lang/en_us.json";
    private static final String CHINESE_LANGUAGE =
            "assets/appliedenhancements/lang/zh_cn.json";

    private static final Pattern TRANSLATION_KEY = Pattern.compile(
            "\"((?:gui\\.appliedenhancements|message\\.appliedenhancements"
                    + "|key\\.appliedenhancements|appliedenhancements\\.config)"
                    + "\\.[A-Za-z0-9_.-]+"
                    + "|key\\.categories\\.appliedenhancements)\"");
    private static final Pattern PLAN_HELPER_KEY = Pattern.compile(
            "\\btr\\(\\s*\"([A-Za-z0-9_.]+)\"");
    private static final Pattern CONFIG_TRANSLATION = Pattern.compile(
            "\\.translation\\(\"([^\"]+)\"\\)");
    private static final String CONFIG_INTEGER = "(?:[\\d_]+[lL]?|Long\\.MAX_VALUE)";
    private static final Pattern CONFIG_RANGE = Pattern.compile(
            "(?s)\\.comment\\((.*?)\\)\\s*\\.translation\\(\"([^\"]+)\"\\)\\s*"
                    + "\\.defineInRange\\(\"[^\"]+\",\\s*" + CONFIG_INTEGER
                    + ",\\s*(" + CONFIG_INTEGER + "),\\s*(" + CONFIG_INTEGER + ")\\)");
    private static final Pattern HAN_CHARACTER = Pattern.compile("\\p{IsHan}");
    private static final Pattern ENGLISH_CHARACTER = Pattern.compile("[A-Za-z]");
    private static final Pattern FORMAT_SPECIFIER = Pattern.compile(
            "%(?:\\d+\\$)?([a-zA-Z%])");

    private static final Set<String> INTENTIONALLY_LANGUAGE_NEUTRAL = Set.of(
            "gui.appliedenhancements.calculation_result.path.aelis",
            "gui.appliedenhancements.calculation_progress.engine.aelis",
            "key.categories.appliedenhancements");

    @Test
    void englishAndChineseContainTheSameNonEmptyKeysAndFormatArguments() throws Exception {
        Map<String, String> english = readLanguage(ENGLISH_LANGUAGE);
        Map<String, String> chinese = readLanguage(CHINESE_LANGUAGE);

        assertEquals(english.keySet(), chinese.keySet(),
                "en_us.json and zh_cn.json must contain exactly the same keys");
        for (String key : english.keySet()) {
            String englishValue = english.get(key);
            String chineseValue = chinese.get(key);
            assertFalse(englishValue.isBlank(), key + " has an empty English value");
            assertFalse(chineseValue.isBlank(), key + " has an empty Chinese value");
            assertFalse(HAN_CHARACTER.matcher(englishValue).find(),
                    key + " contains Chinese text in its English translation: " + englishValue);
            assertEquals(formatSignature(englishValue), formatSignature(chineseValue),
                    key + " uses different format arguments between languages");
            if (!INTENTIONALLY_LANGUAGE_NEUTRAL.contains(key)) {
                assertTrue(HAN_CHARACTER.matcher(chineseValue).find(),
                        key + " does not contain a Chinese translation: " + chineseValue);
            }
        }
    }

    @Test
    void everyLiteralTranslationKeyUsedByTheModExistsInBothLanguages() throws Exception {
        Map<String, String> english = readLanguage(ENGLISH_LANGUAGE);
        Map<String, String> chinese = readLanguage(CHINESE_LANGUAGE);
        Set<String> usedKeys = new HashSet<>();

        for (Path source : javaSources()) {
            String text = Files.readString(source);
            var matcher = TRANSLATION_KEY.matcher(text);
            while (matcher.find()) {
                String key = matcher.group(1);
                if (!key.endsWith(".")) {
                    usedKeys.add(key);
                }
            }
            if (source.getFileName().toString().equals("AelisCraftConfirmScreen.java")) {
                var helperKeys = PLAN_HELPER_KEY.matcher(text);
                while (helperKeys.find()) {
                    String suffix = helperKeys.group(1);
                    if (!suffix.endsWith(".")) usedKeys.add("gui.appliedenhancements.plan." + suffix);
                }
            }
        }

        var missingEnglish = new ArrayList<String>();
        var missingChinese = new ArrayList<String>();
        for (String key : usedKeys) {
            if (!english.containsKey(key)) {
                missingEnglish.add(key);
            }
            if (!chinese.containsKey(key)) {
                missingChinese.add(key);
            }
        }
        missingEnglish.sort(String::compareTo);
        missingChinese.sort(String::compareTo);
        assertTrue(missingEnglish.isEmpty(), "Missing English keys: " + missingEnglish);
        assertTrue(missingChinese.isEmpty(), "Missing Chinese keys: " + missingChinese);
    }

    @Test
    void dynamicallyComposedTranslationKeysExistInBothLanguages() throws Exception {
        Map<String, String> english = readLanguage(ENGLISH_LANGUAGE);
        Map<String, String> chinese = readLanguage(CHINESE_LANGUAGE);
        var dynamicKeys = new ArrayList<String>();

        for (CraftingCalculationProgressPhase phase : CraftingCalculationProgressPhase.values()) {
            dynamicKeys.add("gui.appliedenhancements.calculation_progress.phase."
                    + phase.name().toLowerCase(Locale.ROOT));
        }
        for (PatternBatchMoveApi.Failure failure : PatternBatchMoveApi.Failure.values()) {
            String suffix = failure == PatternBatchMoveApi.Failure.NONE
                    ? "unknown"
                    : failure.name().toLowerCase(Locale.ROOT);
            dynamicKeys.add("message.appliedenhancements.pattern_batch_move.failure." + suffix);
        }

        for (AelisPlanRows.Filter filter : AelisPlanRows.Filter.values()) {
            dynamicKeys.add("gui.appliedenhancements.plan.filter." + filter.name().toLowerCase(Locale.ROOT));
        }

        for (String key : dynamicKeys) {
            assertTrue(english.containsKey(key), "Missing dynamic English key: " + key);
            assertTrue(chinese.containsKey(key), "Missing dynamic Chinese key: " + key);
        }
    }

    @Test
    void everyConfigValueHasALocalizedNameAndBilingualTomlComments() throws Exception {
        Map<String, String> english = readLanguage(ENGLISH_LANGUAGE);
        Map<String, String> chinese = readLanguage(CHINESE_LANGUAGE);

        assertLocalizedValues(Config.SPEC.getSpec(), english, chinese);
    }

    private static void assertLocalizedValues(UnmodifiableConfig section,
            Map<String, String> english, Map<String, String> chinese) {
        for (var entry : section.entrySet()) {
            if (entry.getValue() instanceof UnmodifiableConfig child) {
                assertLocalizedValues(child, english, chinese);
                continue;
            }
            var value = (ModConfigSpec.ValueSpec) entry.getValue();
            var key = value.getTranslationKey();
            assertTrue(key != null && english.containsKey(key) && chinese.containsKey(key),
                    () -> entry.getKey() + " lacks a localized name: " + key);
            String comment = value.getComment();
            assertTrue(comment != null && ENGLISH_CHARACTER.matcher(comment).find()
                    && HAN_CHARACTER.matcher(comment).find(), () -> key + " lacks a bilingual TOML comment");
        }
    }

    @Test
    void everyConfigNameAndTooltipExistsInBothLanguages() throws Exception {
        Map<String, String> english = readLanguage(ENGLISH_LANGUAGE);
        Map<String, String> chinese = readLanguage(CHINESE_LANGUAGE);
        for (Path source : javaSources()) {
            String text = Files.readString(source);
            if (!text.contains("ModConfigSpec.Builder")) continue;
            var keys = CONFIG_TRANSLATION.matcher(text);
            int count = 0;
            while (keys.find()) {
                count++;
                for (String key : List.of(keys.group(1), keys.group(1) + ".tooltip")) {
                    assertTrue(english.containsKey(key), "Missing config English key: " + key);
                    assertTrue(chinese.containsKey(key), "Missing config Chinese key: " + key);
                }
            }
            assertTrue(count > 0, source + " defines no translated config names");
        }
    }

    @Test
    void configRangesHaveBilingualCommentsAndLocalizedBounds() throws Exception {
        Map<String, String> english = readLanguage(ENGLISH_LANGUAGE);
        Map<String, String> chinese = readLanguage(CHINESE_LANGUAGE);
        for (Path source : javaSources()) {
            String text = Files.readString(source);
            if (!text.contains("ModConfigSpec.Builder")) continue;
            var ranges = CONFIG_RANGE.matcher(text);
            int count = 0;
            while (ranges.find()) {
                count++;
                String key = ranges.group(2) + ".tooltip";
                String lower = configBound(ranges.group(3));
                String upper = configBound(ranges.group(4));
                String bounds = lower + " ~ " + upper;
                assertTrue(ranges.group(1).contains("Range / 取值范围: " + bounds),
                        key + " is missing bilingual TOML range documentation");
                assertTrue(english.get(key).contains(bounds), key + " has incorrect English bounds");
                assertTrue(chinese.get(key).contains(bounds), key + " has incorrect Chinese bounds");
            }
            assertEquals(text.split("\\.defineInRange\\(", -1).length - 1, count,
                    source + " has unchecked numeric configuration ranges");
        }
    }

    private static String configBound(String bound) {
        return bound.equals("Long.MAX_VALUE") ? Long.toString(Long.MAX_VALUE)
                : bound.replace("_", "").replaceFirst("[lL]$", "");
    }

    @Test
    void configEnumsTranslateWithoutChangingTheirSerializedNames() throws Exception {
        Map<String, String> english = readLanguage(ENGLISH_LANGUAGE);
        Map<String, String> chinese = readLanguage(CHINESE_LANGUAGE);
        List<Enum<?>> options = new ArrayList<>();
        options.addAll(List.of(CraftingOrderMode.values()));
        options.addAll(List.of(AelisCycleSeedPolicy.values()));
        for (Enum<?> option : options) {
            assertTrue(option instanceof TranslatableEnum, option.name() + " cannot be translated by NeoForge");
            var contents = ((TranslatableEnum) option).getTranslatedName().getContents();
            assertTrue(contents instanceof TranslatableContents, option.name() + " still uses a literal label");
            String key = ((TranslatableContents) contents).getKey();
            assertTrue(english.containsKey(key), "Missing enum English key: " + key);
            assertTrue(chinese.containsKey(key), "Missing enum Chinese key: " + key);
            assertEquals(option.name(), option.toString(), "TOML enum values must remain stable");
        }
    }

    private static Map<String, String> readLanguage(String path) throws IOException {
        try (var stream = LocalizationCompletenessTest.class.getClassLoader()
                .getResourceAsStream(path)) {
            assertTrue(stream != null, "Missing language resource: " + path);
            JsonObject json = JsonParser.parseReader(new InputStreamReader(
                    stream, StandardCharsets.UTF_8)).getAsJsonObject();
            var result = new HashMap<String, String>();
            for (var entry : json.entrySet()) {
                assertTrue(entry.getValue().isJsonPrimitive()
                                && entry.getValue().getAsJsonPrimitive().isString(),
                        path + " contains a non-string value for " + entry.getKey());
                result.put(entry.getKey(), entry.getValue().getAsString());
            }
            return Map.copyOf(result);
        }
    }

    private static Map<Character, Integer> formatSignature(String value) {
        var result = new HashMap<Character, Integer>();
        var matcher = FORMAT_SPECIFIER.matcher(value);
        while (matcher.find()) {
            char conversion = matcher.group(1).charAt(0);
            if (conversion != '%') {
                result.merge(Character.toLowerCase(conversion), 1, Integer::sum);
            }
        }
        return Map.copyOf(result);
    }

    private static List<Path> javaSources() throws Exception {
        Path sourceRoot = projectRoot().resolve("src/main/java");
        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            return paths.filter(path -> path.getFileName().toString().endsWith(".java"))
                    .toList();
        }
    }

    private static Path projectRoot() throws Exception {
        Path candidate = Path.of(AppliedEnhancements.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).toAbsolutePath();
        while (candidate != null) {
            if (Files.isDirectory(candidate.resolve("src/main/java"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("Could not locate the project root from compiled classes");
    }

}
