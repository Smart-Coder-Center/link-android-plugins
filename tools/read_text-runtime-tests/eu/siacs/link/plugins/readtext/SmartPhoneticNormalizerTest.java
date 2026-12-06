package eu.siacs.link.plugins.readtext;

import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SmartPhoneticNormalizerTest {
    private SmartPhoneticNormalizer normalizer() {
        Map<String, String> words = new HashMap<>();
        words.put("hello", "هِلو");
        words.put("link", "لینک");
        words.put("maps", "مَپس");
        words.put("version", "وِرژن");
        words.put("nalink", "نالینک");
        words.put("ir", "آی‌آر");
        words.put("reg", "رِگ");
        Map<String, String> acronyms = new HashMap<>();
        acronyms.put("GPS", "جی‌پی‌اِس");
        acronyms.put("URL", "یو‌آر‌اِل");
        acronyms.put("5G", "فایو‌جی");
        acronyms.put("HTTPS", "اِیچ‌تی‌تی‌پی‌اِس");
        Map<String, String> symbols = new HashMap<>();
        symbols.put("=", "مساوی");
        symbols.put("÷", "تقسیم");
        symbols.put("/", "اِسلَش");
        symbols.put("\\", "بَک‌اِسلَش");
        symbols.put("@", "اَت‌ساین");
        symbols.put("(", "پرانتز باز");
        symbols.put(")", "پرانتز بسته");
        Map<String, String> emojis = new HashMap<>();
        emojis.put("😂", "ایموجی خنده");
        emojis.put("👍", "ایموجی لایک");
        emojis.put("❤️", "ایموجی قلب قرمز");
        Map<String, String> urlSymbols = new HashMap<>();
        urlSymbols.put("slash", "اِسلَش");
        urlSymbols.put("backslash", "بَک‌اِسلَش");
        urlSymbols.put("dot", "نقطه");
        return new SmartPhoneticNormalizer(words, acronyms, symbols, emojis,
                Collections.emptyMap(), Collections.emptyMap(), urlSymbols);
    }

    @Test public void convertsKnownEnglishWordsWithoutTranslatingMeaning() {
        SmartPhoneticNormalizer.Result result = normalizer().normalize("Hello Link Maps");
        assertEquals("هِلو لینک مَپس", result.text);
        assertEquals(3, result.dictionaryWords);
        assertEquals(0, result.fallbackWords);
    }

    @Test public void expandsKnownAcronymsAndUnknownInitialismsAsLetterNames() {
        SmartPhoneticNormalizer.Result result = normalizer().normalize("GPS URL CPU");
        assertEquals("جی‌پی‌اِس یو‌آر‌اِل سی‌پی‌یو", result.text);
        assertEquals(3, result.acronyms);
    }

    @Test public void expandsIntegersDecimalsVersionsAndTimes() {
        SmartPhoneticNormalizer.Result result =
                normalizer().normalize("Version 2.5.1, error 404, at 09:30");
        assertTrue(result.text.contains("دو ممیز پنج ممیز یک"));
        assertTrue(result.text.contains("چهارصد و چهار"));
        assertTrue(result.text.contains("نه و سی دقیقه"));
        assertFalse(result.text.matches(".*[A-Za-z0-9].*"));
        assertEquals(3, result.numbers);
    }

    @Test public void convertsMixedLetterAndDigitTokens() {
        SmartPhoneticNormalizer.Result result = normalizer().normalize("5G V2");
        assertEquals("فایو‌جی وی دو", result.text);
        assertEquals(2, result.numbers);
    }

    @Test public void preservesPersianTextAndPunctuation() {
        SmartPhoneticNormalizer.Result result =
                normalizer().normalize("سلام، Link آماده است!");
        assertEquals("سلام، لینک آماده است!", result.text);
    }

    @Test public void fallsBackToLetterSoundRulesForUnknownWords() {
        SmartPhoneticNormalizer.Result result = normalizer().normalize("phone");
        assertEquals("فون", result.text);
        assertEquals(1, result.fallbackWords);
    }


    @Test public void expandsLargeNumbersAsGroupedCardinals() {
        SmartPhoneticNormalizer.Result result = normalizer().normalize(
                "7 25 348 1250 125000 1234567");
        assertEquals("هفت بیست و پنج سیصد و چهل و هشت هزار و دویست و پنجاه "
                + "صد و بیست و پنج هزار یک میلیون و دویست و سی و چهار هزار و پانصد و شصت و هفت",
                result.text);
    }

    @Test public void convertsSymbolsAndEmojiUsingPluginData() {
        SmartPhoneticNormalizer.Result result = normalizer().normalize(
                "5 = 3 ÷ 2 @ 😂 👍 ❤️");
        assertEquals("پنج مساوی سه تقسیم دو اَت‌ساین ایموجی خنده "
                + "ایموجی لایک ایموجی قلب قرمز", result.text);
    }

    @Test public void keepsSentencePunctuationSilentAndReadsDecimalDotsAsMeemiz() {
        SmartPhoneticNormalizer.Result result = normalizer().normalize(
                "3.14. پایان،");
        assertEquals("سه ممیز چهارده. پایان،", result.text);
    }

    private SmartPhoneticNormalizer normalizerWithIdentifierKeywords() {
        Map<String, String> contexts = new HashMap<>();
        contexts.put("شماره موبایل", "phone");
        contexts.put("موبایل", "phone");
        contexts.put("mobile", "phone");
        contexts.put("phone", "phone");
        contexts.put("کد ملی", "national_id");
        contexts.put("national id", "national_id");
        contexts.put("شماره کارت", "bank_card");
        contexts.put("bank card", "bank_card");
        contexts.put("کد رهگیری", "tracking_code");
        contexts.put("tracking code", "tracking_code");
        return new SmartPhoneticNormalizer(Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), contexts);
    }

    @Test public void readsIranianMobileWithoutSpacesInNaturalGroups() {
        SmartPhoneticNormalizer normalizer = normalizerWithIdentifierKeywords();
        assertEquals("صفر، نهصد و یازده، صد و بیست و پنج، چهل و چهار، سی و شش",
                normalizer.normalize("09111254436").text);
        assertEquals("به‌علاوه نود و هشت، نهصد و یازده، صد و بیست و پنج، چهل و چهار، سی و شش",
                normalizer.normalize("+989111254436").text);
        assertEquals("صفر صفر نود و هشت، نهصد و یازده، صد و بیست و پنج، چهل و چهار، سی و شش",
                normalizer.normalize("00989111254436").text);
    }

    @Test public void readsContextualIdentifiersAsDigitsInsteadOfCardinals() {
        SmartPhoneticNormalizer normalizer = normalizerWithIdentifierKeywords();
        assertEquals("کد ملی صفر یک دو سه چهار پنج شش هفت هشت نه",
                normalizer.normalize("کد ملی 0123456789").text);
        assertEquals("شماره کارت یک دو سه چهار پنج شش هفت هشت",
                normalizer.normalize("شماره کارت 12345678").text);
    }

    @Test public void detectsPhoneContextBeforeUnspacedMobileNumber() {
        SmartPhoneticNormalizer normalizer = normalizerWithIdentifierKeywords();
        assertEquals("موبایل صفر، نهصد و یازده، صد و بیست و پنج، چهل و چهار، سی و شش",
                normalizer.normalize("موبایل 09111254436").text);
    }


    @Test public void readsUrlsAsStructuredAddressesWithSeparatedSymbols() {
        SmartPhoneticNormalizer.Result result =
                normalizer().normalize("https://nalink.ir/reg/");
        assertEquals("اِیچ‌تی‌تی‌پی‌اِس، اِسلَش، اِسلَش، نالینک، نقطه، آی‌آر، اِسلَش، رِگ، اِسلَش",
                result.text);
    }

    @Test public void distinguishesSlashBackslashAndDivisionOutsideUrls() {
        SmartPhoneticNormalizer.Result result =
                normalizer().normalize("hello/link\\maps ÷ 2");
        assertEquals("هِلو اِسلَش لینک بَک‌اِسلَش مَپس تقسیم دو", result.text);
    }

    @Test public void speaksNumericSlashAsSlashRatherThanDivisionOrDecimal() {
        assertEquals("یک اِسلَش دو اِسلَش دو هزار و بیست و شش",
                normalizer().normalize("1/2/2026").text);
    }

    @Test public void preparesShortStandaloneWordsInsideTheNormalizer() {
        assertEquals("سلام،،،،،،", normalizer().normalizeForSynthesis("سلام").text);
        assertEquals("آره باشه،،.", normalizer().normalizeForSynthesis("آره باشه.").text);
        assertEquals("سلام،،،،،،. آره،،،،،،،.",
                normalizer().normalizeForSynthesis("سلام. آره.").text);
    }

    @Test public void synthesisPreparationIsIdempotentAndCountsExistingCommas() {
        assertEquals("سلام،،،،،،",
                normalizer().normalizeForSynthesis("سلام،،").text);
        String once = normalizer().normalizeForSynthesis("سلام").text;
        assertEquals(once, normalizer().normalizeForSynthesis(once).text);
    }

    @Test public void leavesEmptyInputEmpty() {
        assertEquals("", new SmartPhoneticNormalizer(
                Collections.emptyMap(), Collections.emptyMap()).normalize("").text);
    }
}
