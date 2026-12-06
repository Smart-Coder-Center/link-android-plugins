package eu.siacs.link.plugins.readtext;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline Persian-script phonetic normalizer shipped inside the signed Read Text runtime.
 *
 * This class deliberately does not translate meanings and does not invoke any TTS engine.
 * Dictionary data is loaded from this same signed Read Text package directory.
 */
public final class SmartPhoneticNormalizer {
    public static final String PLUGIN_ID = "tts.mana.piper.fa";
    private static final Pattern URLS = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_@.-])(?:(?:https?|ftp)://|www\\.)[^\\s<>\\\"'،؛؟!]+|(?:[A-Za-z0-9-]+\\.)+[A-Za-z]{2,}(?::[0-9]+)?(?:/[^\\s<>\\\"'،؛؟!]*)?");
    private static final Pattern TOKENS = Pattern.compile(
            "[A-Za-z]+[0-9]+|[0-9]+[A-Za-z]+|[A-Za-z]+(?:['’][A-Za-z]+)*|(?:\\+98|0098)?[0-9۰-۹٠-٩]+(?:[.,٫٬:/-][0-9۰-۹٠-٩]+)*[%٪]?");
    private static final String[] DIGITS = {
            "صفر", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه"
    };
    private static final String[] ONES = {
            "", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه"
    };
    private static final String[] TEENS = {
            "ده", "یازده", "دوازده", "سیزده", "چهارده", "پانزده", "شانزده",
            "هفده", "هجده", "نوزده"
    };
    private static final String[] TENS = {
            "", "", "بیست", "سی", "چهل", "پنجاه", "شصت", "هفتاد", "هشتاد", "نود"
    };
    private static final String[] HUNDREDS = {
            "", "صد", "دویست", "سیصد", "چهارصد", "پانصد", "ششصد", "هفتصد", "هشتصد", "نهصد"
    };
    private static final String[] SCALES = {
            "", "هزار", "میلیون", "میلیارد", "بیلیون"
    };
    private static final String[] LETTER_NAMES = {
            "اِی", "بی", "سی", "دی", "ای", "اِف", "جی", "اِیچ", "آی", "جِی",
            "کِی", "اِل", "اِم", "اِن", "او", "پی", "کیو", "آر", "اِس", "تی",
            "یو", "وی", "دابِل‌یو", "اِکس", "وای", "زِد"
    };

    private final Map<String, String> words;
    private final Map<String, String> acronyms;
    private final Map<String, String> symbols;
    private final Map<String, String> emojis;
    private final Map<String, String> numberWords;
    private final Map<String, String> identifierKeywords;
    private final Map<String, String> urlSymbols;

    public static final class Result {
        public final String text;
        public final int dictionaryWords;
        public final int fallbackWords;
        public final int numbers;
        public final int acronyms;

        Result(String text, int dictionaryWords, int fallbackWords, int numbers, int acronyms) {
            this.text = text;
            this.dictionaryWords = dictionaryWords;
            this.fallbackWords = fallbackWords;
            this.numbers = numbers;
            this.acronyms = acronyms;
        }
    }

    public SmartPhoneticNormalizer(Map<String, String> words, Map<String, String> acronyms) {
        this(words, acronyms, Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyMap(), Collections.emptyMap());
    }

    public SmartPhoneticNormalizer(Map<String, String> words, Map<String, String> acronyms,
                                   Map<String, String> symbols, Map<String, String> emojis) {
        this(words, acronyms, symbols, emojis, Collections.emptyMap(), Collections.emptyMap());
    }

    public SmartPhoneticNormalizer(Map<String, String> words, Map<String, String> acronyms,
                                   Map<String, String> symbols, Map<String, String> emojis,
                                   Map<String, String> numberWords) {
        this(words, acronyms, symbols, emojis, numberWords, Collections.emptyMap());
    }

    public SmartPhoneticNormalizer(Map<String, String> words, Map<String, String> acronyms,
                                   Map<String, String> symbols, Map<String, String> emojis,
                                   Map<String, String> numberWords,
                                   Map<String, String> identifierKeywords) {
        this(words, acronyms, symbols, emojis, numberWords, identifierKeywords, Collections.emptyMap());
    }

    public SmartPhoneticNormalizer(Map<String, String> words, Map<String, String> acronyms,
                                   Map<String, String> symbols, Map<String, String> emojis,
                                   Map<String, String> numberWords,
                                   Map<String, String> identifierKeywords,
                                   Map<String, String> urlSymbols) {
        this.words = immutableLowercaseMap(words);
        this.acronyms = immutableUppercaseMap(acronyms);
        this.symbols = immutableMap(symbols);
        this.emojis = immutableMap(emojis);
        this.numberWords = immutableMap(numberWords);
        this.identifierKeywords = immutableLowercaseMap(identifierKeywords);
        this.urlSymbols = immutableMap(urlSymbols);
    }

    public static SmartPhoneticNormalizer fromPackageDirectory(File directory) throws Exception {
        if (directory == null || !directory.isDirectory()) {
            throw new IllegalStateException("Phonetic dictionary package is not installed");
        }
        File dictionary = new File(directory, "dictionary.json");
        if (!dictionary.isFile() || dictionary.length() <= 0 || dictionary.length() > 2L * 1024L * 1024L) {
            throw new IllegalStateException("Phonetic dictionary file is missing or invalid");
        }
        byte[] bytes;
        try (FileInputStream input = new FileInputStream(dictionary)) {
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            bytes = output.toByteArray();
        }
        JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (root.optInt("schema_version", -1) != 1) {
            throw new IllegalStateException("Unsupported phonetic dictionary schema");
        }
        return new SmartPhoneticNormalizer(readMap(root.optJSONObject("words")),
                readMap(root.optJSONObject("acronyms")),
                readMap(root.optJSONObject("symbols")),
                readMap(root.optJSONObject("emojis")),
                readMap(root.optJSONObject("number_words")),
                readMap(root.optJSONObject("identifier_keywords")),
                readMap(root.optJSONObject("url_symbols")));
    }

    private static Map<String, String> readMap(JSONObject object) {
        Map<String, String> result = new LinkedHashMap<>();
        if (object == null) return result;
        java.util.Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            String value = object.optString(key, "").trim();
            if (!key.trim().isEmpty() && !value.isEmpty()) result.put(key, value);
        }
        return result;
    }

    private static Map<String, String> immutableMap(Map<String, String> source) {
        Map<String, String> result = new LinkedHashMap<>();
        if (source != null) {
            for (Map.Entry<String, String> entry : source.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isEmpty()
                        && entry.getValue() != null && !entry.getValue().trim().isEmpty()) {
                    result.put(entry.getKey(), entry.getValue().trim());
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, String> immutableLowercaseMap(Map<String, String> source) {
        Map<String, String> result = new LinkedHashMap<>();
        if (source != null) {
            for (Map.Entry<String, String> entry : source.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    result.put(entry.getKey().trim().toLowerCase(Locale.ROOT), entry.getValue().trim());
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, String> immutableUppercaseMap(Map<String, String> source) {
        Map<String, String> result = new LinkedHashMap<>();
        if (source != null) {
            for (Map.Entry<String, String> entry : source.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    result.put(entry.getKey().trim().toUpperCase(Locale.ROOT), entry.getValue().trim());
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * Returns the exact Persian text prepared for synthesis. Phonetic conversion and
     * minimum-length punctuation are both owned by this normalizer, so the Lab and
     * every TTS caller see and use the same result.
     */
    public Result normalizeForSynthesis(String input) {
        Result normalized = normalize(input);
        if (normalized == null || normalized.text == null || normalized.text.isEmpty()) return normalized;
        return new Result(padNormalizedUnits(normalized.text), normalized.dictionaryWords,
                normalized.fallbackWords, normalized.numbers, normalized.acronyms);
    }

    /** Pad each independently synthesized sentence unit without moving its punctuation. */
    private static String padNormalizedUnits(String text) {
        StringBuilder output = new StringBuilder(text.length() + 24);
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (current != '\n' && current != '\r' && current != '.' && current != '؟'
                    && current != '!' && current != '…' && current != '؛' && current != ':') {
                continue;
            }
            int end = i + 1;
            if (current == '.' || current == '؟' || current == '!') {
                while (end < text.length()) {
                    char next = text.charAt(end);
                    if (next == '.' || next == '؟' || next == '!') end++;
                    else break;
                }
            }
            output.append(padUnitPreservingWhitespace(text.substring(start, end)));
            start = end;
            i = end - 1;
        }
        if (start < text.length()) output.append(padUnitPreservingWhitespace(text.substring(start)));
        return output.toString();
    }

    private static String padUnitPreservingWhitespace(String unit) {
        int start = 0;
        int end = unit.length();
        while (start < end && Character.isWhitespace(unit.charAt(start))) start++;
        while (end > start && Character.isWhitespace(unit.charAt(end - 1))) end--;
        if (start == end) return unit;
        return unit.substring(0, start) + padUnitForSynthesis(unit.substring(start, end))
                + unit.substring(end);
    }

    /**
     * Final per-unit guard used after the TTS frontend has split/expanded the text.
     * The padding algorithm remains entirely inside SmartPhoneticNormalizer.
     */
    public String prepareUnitForSynthesis(String unit) {
        return padUnitForSynthesis(unit);
    }

    /** Adds the minimum phonetic runway to one unit; spaces and existing commas count. */
    private static String padUnitForSynthesis(String unit) {
        final int minimumCodePoints = 10;
        if (unit == null || unit.isEmpty()) return unit;

        int insertionIndex = unit.length();
        while (insertionIndex > 0) {
            int codePoint = unit.codePointBefore(insertionIndex);
            if (codePoint == '.' || codePoint == '؟' || codePoint == '!'
                    || codePoint == '…' || codePoint == '؛' || codePoint == ':'
                    || codePoint == '\n' || codePoint == '\r') {
                insertionIndex -= Character.charCount(codePoint);
            } else {
                break;
            }
        }

        boolean hasSpokenContent = false;
        for (int offset = 0; offset < insertionIndex;) {
            int codePoint = unit.codePointAt(offset);
            if (Character.isLetterOrDigit(codePoint)) {
                hasSpokenContent = true;
                break;
            }
            offset += Character.charCount(codePoint);
        }
        if (!hasSpokenContent) return unit;

        int currentLength = unit.codePointCount(0, insertionIndex);
        int missing = minimumCodePoints - currentLength;
        if (missing <= 0) return unit;

        StringBuilder result = new StringBuilder(unit.length() + missing);
        result.append(unit, 0, insertionIndex);
        for (int i = 0; i < missing; i++) result.append('،');
        result.append(unit, insertionIndex, unit.length());
        return result.toString();
    }

    private String urlSymbol(String key, String fallback) {
        String value = urlSymbols.get(key);
        return value == null || value.isEmpty() ? fallback : value;
    }

    public Result normalize(String input) {
        if (input == null || input.isEmpty()) return new Result("", 0, 0, 0, 0);
        Matcher urls = URLS.matcher(input);
        StringBuilder output = new StringBuilder(input.length() + 32);
        int[] counts = new int[4];
        int cursor = 0;
        while (urls.find()) {
            int end = trimUrlEnd(input, urls.start(), urls.end());
            if (end <= urls.start()) continue;
            appendNormalized(output, normalizePlainText(input.substring(cursor, urls.start())), counts);
            appendNormalized(output, normalizeUrl(input.substring(urls.start(), end)), counts);
            cursor = end;
            urls.region(end, input.length());
        }
        appendNormalized(output, normalizePlainText(input.substring(cursor)), counts);
        return new Result(cleanSpacing(output.toString()), counts[0], counts[1], counts[2], counts[3]);
    }

    private static int trimUrlEnd(String input, int start, int end) {
        while (end > start) {
            char last = input.charAt(end - 1);
            if (last == '.' || last == ',' || last == ';' || last == ':' || last == '!'
                    || last == '?' || last == ')' || last == ']' || last == '}') {
                end--;
            } else {
                break;
            }
        }
        return end;
    }

    private static void appendNormalized(StringBuilder output, Result result, int[] counts) {
        if (result == null || result.text.isEmpty()) return;
        if (output.length() > 0 && !Character.isWhitespace(output.charAt(output.length() - 1))) {
            output.append(' ');
        }
        output.append(result.text);
        counts[0] += result.dictionaryWords;
        counts[1] += result.fallbackWords;
        counts[2] += result.numbers;
        counts[3] += result.acronyms;
    }

    private Result normalizeUrl(String url) {
        java.util.ArrayList<String> parts = new java.util.ArrayList<>();
        int[] counts = new int[4];
        int cursor = 0;
        int scheme = url.indexOf("://");
        if (scheme > 0) {
            appendUrlWord(parts, url.substring(0, scheme), counts);
            cursor = scheme + 3;
            parts.add(urlSymbol("slash", "اِسلَش"));
            parts.add(urlSymbol("slash", "اِسلَش"));
        }

        int authorityEnd = cursor;
        while (authorityEnd < url.length() && "/?#".indexOf(url.charAt(authorityEnd)) < 0) {
            authorityEnd++;
        }
        appendUrlAuthority(parts, url.substring(cursor, authorityEnd), counts);
        cursor = authorityEnd;
        appendUrlRemainder(parts, url.substring(cursor), counts);
        return new Result(join(parts, "، "), counts[0], counts[1], counts[2], counts[3]);
    }

    private void appendUrlAuthority(java.util.List<String> parts, String authority, int[] counts) {
        if (authority.isEmpty()) return;
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            appendUrlRemainder(parts, authority.substring(0, at), counts);
            parts.add(urlSymbol("at", "اَت‌ساین"));
            authority = authority.substring(at + 1);
        }
        int colon = authority.lastIndexOf(':');
        String port = null;
        if (colon > 0 && authority.substring(colon + 1).matches("[0-9]+")) {
            port = authority.substring(colon + 1);
            authority = authority.substring(0, colon);
        }
        appendUrlRemainder(parts, authority, counts);
        if (port != null) {
            parts.add(urlSymbol("colon", "دو نقطه"));
            appendUrlWord(parts, port, counts);
        }
    }

    private void appendUrlRemainder(java.util.List<String> parts, String value, int[] counts) {
        StringBuilder token = new StringBuilder();
        for (int offset = 0; offset < value.length();) {
            int cp = value.codePointAt(offset);
            int width = Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                token.appendCodePoint(cp);
                offset += width;
                continue;
            }
            flushUrlToken(parts, token, counts);
            switch (cp) {
                case '.': parts.add(urlSymbol("dot", "نقطه")); break;
                case '/': parts.add(urlSymbol("slash", "اِسلَش")); break;
                case '\\': parts.add(urlSymbol("backslash", "بَک‌اِسلَش")); break;
                case '-': parts.add(urlSymbol("hyphen", "خط تیره")); break;
                case '_': parts.add(urlSymbol("underscore", "آندرلاین")); break;
                case '?': parts.add(urlSymbol("question", "علامت سؤال")); break;
                case '&': parts.add(urlSymbol("ampersand", "اَند")); break;
                case '=': parts.add(urlSymbol("equals", "مساوی")); break;
                case '#': parts.add(urlSymbol("hash", "هَش")); break;
                case ':': parts.add(urlSymbol("colon", "دو نقطه")); break;
                case '+': parts.add(urlSymbol("plus", "به‌علاوه")); break;
                case '@': parts.add(urlSymbol("at", "اَت‌ساین")); break;
                case '%': parts.add(urlSymbol("percent", "درصد")); break;
                case '~': parts.add(urlSymbol("tilde", "تِلدا")); break;
                default: parts.add(new String(Character.toChars(cp))); break;
            }
            offset += width;
        }
        flushUrlToken(parts, token, counts);
    }

    private void flushUrlToken(java.util.List<String> parts, StringBuilder token, int[] counts) {
        if (token.length() == 0) return;
        appendUrlWord(parts, token.toString(), counts);
        token.setLength(0);
    }

    private void appendUrlWord(java.util.List<String> parts, String token, int[] counts) {
        Result result = normalizePlainText(token);
        if (!result.text.isEmpty()) parts.add(result.text);
        counts[0] += result.dictionaryWords;
        counts[1] += result.fallbackWords;
        counts[2] += result.numbers;
        counts[3] += result.acronyms;
    }

    private Result normalizePlainText(String input) {
        if (input == null || input.isEmpty()) return new Result("", 0, 0, 0, 0);
        Matcher matcher = TOKENS.matcher(input);
        StringBuilder output = new StringBuilder(input.length() + 24);
        int cursor = 0;
        int dictionaryCount = 0;
        int fallbackCount = 0;
        int numberCount = 0;
        int acronymCount = 0;
        while (matcher.find()) {
            output.append(normalizeSpecials(input.substring(cursor, matcher.start())));
            String token = matcher.group();
            String replacement;
            String upper = token.toUpperCase(Locale.ROOT);
            String lower = token.toLowerCase(Locale.ROOT);
            String knownAcronym = acronyms.get(upper);
            Matcher mixed = Pattern.compile("^([0-9]+)([A-Za-z]+)$|^([A-Za-z]+)([0-9]+)$").matcher(token);
            if (knownAcronym != null) {
                replacement = knownAcronym;
                acronymCount++;
                if (mixed.matches()) numberCount++;
            } else if (mixed.matches()) {
                boolean digitsFirst = mixed.group(1) != null;
                String letters = digitsFirst ? mixed.group(2) : mixed.group(3);
                String digits = digitsFirst ? mixed.group(1) : mixed.group(4);
                String letterPart = words.get(letters.toLowerCase(Locale.ROOT));
                if (letterPart != null) {
                    dictionaryCount++;
                } else if (letters.equals(letters.toUpperCase(Locale.ROOT))) {
                    letterPart = spellLetters(letters.toUpperCase(Locale.ROOT));
                    acronymCount++;
                } else {
                    letterPart = fallbackPronunciation(letters.toLowerCase(Locale.ROOT));
                    fallbackCount++;
                }
                String numberPart = pronounceNumber(digits);
                numberCount++;
                replacement = digitsFirst ? numberPart + " " + letterPart : letterPart + " " + numberPart;
            } else if (startsWithDigit(token.charAt(0))
                    || token.startsWith("+") && token.length() > 1 && startsWithDigit(token.charAt(1))) {
                String identifierKind = identifierContext(input, matcher.start());
                replacement = identifierKind == null
                        ? pronounceNumber(token) : pronounceIdentifier(token, identifierKind);
                numberCount++;
            } else {
                String knownWord = words.get(lower);
                if (knownWord != null) {
                    replacement = knownWord;
                    dictionaryCount++;
                } else if (isInitialism(token)) {
                    replacement = spellLetters(upper);
                    acronymCount++;
                } else {
                    replacement = fallbackPronunciation(lower);
                    fallbackCount++;
                }
            }
            if (containsAsciiLetter(token)) {
                appendScriptBoundaryBefore(output, input, matcher.start());
                output.append(replacement);
                appendScriptBoundaryAfter(output, input, matcher.end());
            } else {
                output.append(replacement);
            }
            cursor = matcher.end();
        }
        output.append(normalizeSpecials(input.substring(cursor)));
        return new Result(cleanSpacing(output.toString()), dictionaryCount, fallbackCount,
                numberCount, acronymCount);
    }

    private static boolean containsAsciiLetter(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) return true;
        }
        return false;
    }

    /** Separates a Latin-script token from adjacent Persian/other-script words. */
    private static void appendScriptBoundaryBefore(StringBuilder output, String input, int tokenStart) {
        if (tokenStart <= 0 || output.length() == 0) return;
        int previous = input.codePointBefore(tokenStart);
        if (!Character.isWhitespace(previous)
                && !Character.isWhitespace(output.charAt(output.length() - 1))) {
            output.append(' ');
        }
    }

    private static void appendScriptBoundaryAfter(StringBuilder output, String input, int tokenEnd) {
        if (tokenEnd >= input.length()) return;
        int next = input.codePointAt(tokenEnd);
        if (Character.isLetterOrDigit(next) || next == '/' || next == '\\') {
            output.append(' ');
        }
    }

    /** Expands symbols and emoji from the data-only dictionary, preferring the longest key. */
    private String normalizeSpecials(String segment) {
        if (segment == null || segment.isEmpty()) return "";
        StringBuilder result = new StringBuilder(segment.length());
        for (int offset = 0; offset < segment.length();) {
            String match = longestMatch(segment, offset, emojis);
            String emojiReplacement = match == null ? null : emojis.get(match);
            if (match != null) {
                appendSeparated(result, emojiReplacement);
                offset += match.length();
                offset = consumeEmojiSequenceTail(segment, offset);
                continue;
            }

            match = longestMatch(segment, offset, symbols);
            if (match != null) {
                appendSeparated(result, symbols.get(match));
                offset += match.length();
                continue;
            }

            int codePoint = segment.codePointAt(offset);
            if (isEmojiBase(codePoint)) {
                appendSeparated(result, "ایموجی");
                offset += Character.charCount(codePoint);
                offset = consumeEmojiSequenceTail(segment, offset);
                continue;
            }

            result.appendCodePoint(codePoint);
            offset += Character.charCount(codePoint);
        }
        return result.toString();
    }

    /** Keeps one emoji (including skin-tone/variation/ZWJ parts) as one spoken unit. */
    private static int consumeEmojiSequenceTail(String text, int offset) {
        while (offset < text.length()) {
            int next = text.codePointAt(offset);
            if (isEmojiExtension(next)) {
                offset += Character.charCount(next);
            } else if (next == 0x200D) {
                int joinerLength = Character.charCount(next);
                int joinedOffset = offset + joinerLength;
                if (joinedOffset >= text.length()) break;
                int joined = text.codePointAt(joinedOffset);
                if (!isEmojiBase(joined)) break;
                offset = joinedOffset + Character.charCount(joined);
            } else {
                break;
            }
        }
        return offset;
    }

    /** Adds boundaries on both sides so emoji never merge with words or neighboring emoji. */
    private static void appendSeparated(StringBuilder target, String spokenEmoji) {
        if (target.length() > 0 && !Character.isWhitespace(target.charAt(target.length() - 1))) {
            target.append(' ');
        }
        target.append(spokenEmoji);
        target.append(' ');
    }

    private static boolean isEmojiBase(int codePoint) {
        return (codePoint >= 0x1F000 && codePoint <= 0x1FAFF)
                || (codePoint >= 0x2600 && codePoint <= 0x27BF)
                || (codePoint >= 0x1F1E6 && codePoint <= 0x1F1FF);
    }

    private static boolean isEmojiExtension(int codePoint) {
        return (codePoint >= 0xFE00 && codePoint <= 0xFE0F)
                || (codePoint >= 0x1F3FB && codePoint <= 0x1F3FF)
                || codePoint == 0xFE0E || codePoint == 0xFE0F;
    }

    private static String longestMatch(String text, int offset, Map<String, String> dictionary) {
        String best = null;
        for (String key : dictionary.keySet()) {
            if (key.length() > 0 && (best == null || key.length() > best.length())
                    && text.startsWith(key, offset)) best = key;
        }
        return best;
    }

    private static boolean startsWithDigit(char value) {
        return (value >= '0' && value <= '9')
                || (value >= '۰' && value <= '۹')
                || (value >= '٠' && value <= '٩');
    }

    private static boolean isInitialism(String token) {
        if (token.length() < 2 || token.length() > 8) return false;
        boolean hasLetter = false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (Character.isLetter(c)) {
                if (!Character.isUpperCase(c)) return false;
                hasLetter = true;
            } else if (c != '\'' && c != '’') return false;
        }
        return hasLetter;
    }

    private static String spellLetters(String value) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 'A' || c > 'Z') continue;
            if (result.length() > 0) result.append('‌');
            result.append(LETTER_NAMES[c - 'A']);
        }
        return result.toString();
    }

    private static String fallbackPronunciation(String word) {
        String value = word.replace("’", "").replace("'", "");
        boolean silentFinalE = value.endsWith("e") && value.length() > 3
                && !value.endsWith("le") && !value.endsWith("ye");
        if (silentFinalE) value = value.substring(0, value.length() - 1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length();) {
            String remaining = value.substring(i);
            String replacement = null;
            int consumed = 0;
            String[][] rules = {
                    {"tion", "شِن"}, {"sion", "ژِن"}, {"tch", "چ"}, {"dge", "ج"},
                    {"igh", "آی"}, {"ch", "چ"}, {"sh", "ش"}, {"ph", "ف"},
                    {"th", "ث"}, {"ng", "نگ"}, {"qu", "کو"}, {"ck", "ک"},
                    {"wh", "و"}, {"wr", "ر"}, {"kn", "ن"}, {"ee", "ی"},
                    {"ea", "ی"}, {"oo", "او"}, {"ou", "آو"}, {"ow", "آو"},
                    {"oi", "اوی"}, {"oy", "اوی"}, {"ai", "ای"}, {"ay", "ای"},
                    {"ar", "آر"}, {"or", "اُر"}, {"er", "اِر"}, {"ur", "اِر"}
            };
            for (String[] rule : rules) {
                if (remaining.startsWith(rule[0])) {
                    replacement = rule[1];
                    consumed = rule[0].length();
                    break;
                }
            }
            if (replacement == null) {
                char c = value.charAt(i);
                switch (c) {
                    case 'a': replacement = "اَ"; break;
                    case 'e': replacement = "اِ"; break;
                    case 'i': replacement = "ای"; break;
                    case 'o': replacement = silentFinalE && i + 1 == value.length() - 1 ? "و" : "آ"; break;
                    case 'u': replacement = "اَ"; break;
                    case 'b': replacement = "ب"; break;
                    case 'c': replacement = i + 1 < value.length()
                            && "eiy".indexOf(value.charAt(i + 1)) >= 0 ? "س" : "ک"; break;
                    case 'd': replacement = "د"; break;
                    case 'f': replacement = "ف"; break;
                    case 'g': replacement = i + 1 < value.length()
                            && "eiy".indexOf(value.charAt(i + 1)) >= 0 ? "ج" : "گ"; break;
                    case 'h': replacement = "ه"; break;
                    case 'j': replacement = "ج"; break;
                    case 'k': replacement = "ک"; break;
                    case 'l': replacement = "ل"; break;
                    case 'm': replacement = "م"; break;
                    case 'n': replacement = "ن"; break;
                    case 'p': replacement = "پ"; break;
                    case 'q': replacement = "ک"; break;
                    case 'r': replacement = "ر"; break;
                    case 's': replacement = "س"; break;
                    case 't': replacement = "ت"; break;
                    case 'v': replacement = "و"; break;
                    case 'w': replacement = "و"; break;
                    case 'x': replacement = "کس"; break;
                    case 'y': replacement = "ی"; break;
                    case 'z': replacement = "ز"; break;
                    default: replacement = String.valueOf(c); break;
                }
                consumed = 1;
            }
            out.append(replacement);
            i += consumed;
        }
        return out.toString();
    }

    /**
     * The longest matching plugin-provided context phrase immediately before a number wins.
     */
    private String identifierContext(String input, int tokenStart) {
        if (identifierKeywords.isEmpty() || tokenStart <= 0) return null;
        String prefix = input.substring(0, tokenStart).toLowerCase(Locale.ROOT)
                .replaceAll("[\\s:：،,;؛#№]+$", "");
        String bestKeyword = null;
        String bestKind = null;
        for (Map.Entry<String, String> entry : identifierKeywords.entrySet()) {
            String keyword = entry.getKey();
            if (keyword.isEmpty() || !prefix.endsWith(keyword)) continue;
            int start = prefix.length() - keyword.length();
            if (start > 0 && Character.isLetterOrDigit(prefix.charAt(start - 1))) continue;
            if (bestKeyword == null || keyword.length() > bestKeyword.length()) {
                bestKeyword = keyword;
                bestKind = entry.getValue();
            }
        }
        return bestKind;
    }

    private String pronounceIdentifier(String raw, String kind) {
        String folded = foldDigits(raw);
        if ("phone".equals(kind)) {
            String mobile = pronounceIranianMobile(folded);
            if (mobile != null) return mobile;
        }
        // National IDs, bank-card numbers and tracking codes are identifiers, not quantities.
        return speakDigits(digitsOnly(folded));
    }

    /**
     * Supports local 09xxxxxxxxx, +989xxxxxxxxx and 00989xxxxxxxxx.
     * Local mobile numbers are read as 0 | 3 | 3 | 2 | 2 digits.
     */
    private String pronounceIranianMobile(String raw) {
        String folded = foldDigits(raw);
        String digits = digitsOnly(folded);
        String prefix;
        String national;
        if (folded.startsWith("+98") && digits.length() == 12) {
            prefix = "به‌علاوه نود و هشت";
            national = digits.substring(2);
        } else if (folded.startsWith("0098") && digits.length() == 14) {
            prefix = "صفر صفر نود و هشت";
            national = digits.substring(4);
        } else if (digits.length() == 11 && digits.startsWith("09")) {
            prefix = "صفر";
            national = digits.substring(1);
        } else {
            return null;
        }
        if (!national.matches("9[0-9]{9}")) return null;
        java.util.ArrayList<String> parts = new java.util.ArrayList<>();
        parts.add(prefix);
        int[] sizes = {3, 3, 2, 2};
        int offset = 0;
        for (int size : sizes) {
            String group = national.substring(offset, offset + size);
            parts.add(group.length() > 1 && group.startsWith("0")
                    ? speakDigits(group) : cardinal(group));
            offset += size;
        }
        return join(parts, "، ");
    }

    private static String digitsOnly(String value) {
        StringBuilder digits = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') digits.append(c);
        }
        return digits.toString();
    }

    private String pronounceNumber(String raw) {
        String token = foldDigits(raw).replace("٫", ".").replace("٬", ",");
        boolean percent = token.endsWith("%") || token.endsWith("٪");
        if (percent) token = token.substring(0, token.length() - 1);
        if (!percent) {
            String mobile = pronounceIranianMobile(token);
            if (mobile != null) return mobile;
        }

        String spoken;
        if (token.matches("[0-9]{1,2}:[0-9]{2}")) {
            String[] time = token.split(":", -1);
            spoken = cardinal(time[0]) + " و " + cardinal(time[1]) + " " + numberWord("minute", "دقیقه");
        } else if (token.matches("[0-9]+[.,][0-9]{3}(?:[.,][0-9]{3})*")) {
            spoken = cardinal(token.replace(",", "").replace(".", ""));
        } else if (token.matches("[0-9]+[.,][0-9]+[.,][0-9.]+")) {
            String[] parts = token.split("[.,]", -1);
            spoken = joinNumberParts(parts);
        } else if (token.matches("[0-9]+[.,][0-9]+")) {
            String[] parts = token.split("[.,]", -1);
            spoken = cardinal(parts[0]) + " " + numberWord("decimal_separator", "ممیز") + " " + (parts[1].startsWith("0") ? speakDigits(parts[1]) : cardinal(parts[1]));
        } else if (token.matches("[0-9]+/[0-9]+(?:/[0-9]+)?")) {
            String[] parts = token.split("/", -1);
            java.util.ArrayList<String> spokenParts = new java.util.ArrayList<>(parts.length);
            for (String part : parts) spokenParts.add(cardinal(part));
            spoken = join(spokenParts, " اِسلَش ");
        } else if (token.length() > 1 && token.startsWith("0")) {
            spoken = speakDigits(token);
        } else {
            spoken = cardinal(token);
        }
        return percent ? spoken + " " + numberWord("percent", "درصد") : spoken;
    }

    private String joinNumberParts(String[] parts) {
        StringBuilder result = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (result.length() > 0) result.append(" ").append(numberWord("decimal_separator", "ممیز")).append(" ");
            result.append(cardinal(part));
        }
        return result.toString();
    }

    private static String foldDigits(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '۰' && c <= '۹') c = (char) ('0' + c - '۰');
            else if (c >= '٠' && c <= '٩') c = (char) ('0' + c - '٠');
            result.append(c);
        }
        return result.toString();
    }

    private String speakDigits(String value) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') continue;
            if (result.length() > 0) result.append(' ');
            result.append(numberWord("digit_" + (c - '0'), DIGITS[c - '0']));
        }
        return result.toString();
    }

    private String cardinal(String value) {
        String number = value.replaceFirst("^0+(?!$)", "");
        if (number.isEmpty()) return numberWord("zero", "صفر");
        if (!number.matches("[0-9]+") || number.length() > 15) return speakDigits(number);
        java.util.ArrayList<String> groups = new java.util.ArrayList<>();
        for (int end = number.length(); end > 0; end -= 3) {
            groups.add(0, number.substring(Math.max(0, end - 3), end));
        }
        java.util.ArrayList<String> parts = new java.util.ArrayList<>();
        for (int i = 0; i < groups.size(); i++) {
            int valuePart = Integer.parseInt(groups.get(i));
            if (valuePart == 0) continue;
            int scale = groups.size() - i - 1;
            String words = threeDigits(valuePart);
            if (scale > 0 && scale < SCALES.length) {
                String scaleName = numberWord("scale_" + scale, SCALES[scale]);
                words = scale == 1 && valuePart == 1 ? scaleName : words + " " + scaleName;
            }
            parts.add(words);
        }
        return parts.isEmpty() ? numberWord("zero", "صفر") : join(parts, " و ");
    }

    private String threeDigits(int value) {
        java.util.ArrayList<String> parts = new java.util.ArrayList<>();
        int hundreds = value / 100;
        int rest = value % 100;
        if (hundreds > 0) parts.add(numberWord("hundred_" + hundreds, HUNDREDS[hundreds]));
        if (rest >= 1 && rest <= 9) parts.add(numberWord("digit_" + rest, ONES[rest]));
        else if (rest >= 10 && rest <= 19) parts.add(numberWord("teen_" + rest, TEENS[rest - 10]));
        else if (rest >= 20) {
            parts.add(numberWord("tens_" + (rest / 10), TENS[rest / 10]));
            if (rest % 10 != 0) parts.add(numberWord("digit_" + (rest % 10), ONES[rest % 10]));
        }
        return join(parts, " و ");
    }

    private String numberWord(String key, String fallback) {
        String value = numberWords.get(key);
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private static String join(java.util.List<String> values, String separator) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            if (result.length() > 0) result.append(separator);
            result.append(value);
        }
        return result.toString();
    }

    private static String cleanSpacing(String value) {
        return value.replaceAll("[ \\t]{2,}", " ")
                .replaceAll(" +([،؛؟.!:])", "$1")
                .replaceAll("([،؛؟.!:])(?=[^،؛؟.!:\\s])", "$1 ")
                .trim();
    }
}
