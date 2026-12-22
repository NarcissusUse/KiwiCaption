package nz.kiwi.caption;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keep dollar amounts in source notation. "$" alone does not identify a country. */
final class Money {
    private static final List<String> SMALL = Arrays.asList("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" "));
    private static final List<String> TENS = Arrays.asList("_ _ twenty thirty forty fifty sixty seventy eighty ninety".split(" "));
    private static final String WORDS = "(?:" + String.join("|", TENS.subList(2, 10))
            + ")(?:[ -](?:" + String.join("|", SMALL.subList(1, 10)) + "))?|" + String.join("|", SMALL);
    private static final String DIGITS = "\\d+(?:,\\d{3})*(?:\\.\\d+)?";
    private static final String CODE = "NZD|USD|AUD|CAD|SGD|HKD|EUR|GBP";
    private static final Pattern SPOKEN = Pattern.compile(
            "\\$?\\b(" + DIGITS + "|" + WORDS + "|a)\\s+"
            + "(?:(New Zealand|NZ|Australian|US|American|Canadian|Singapore|Hong Kong)\\s+)?"
            + "(dollars?|bucks?|euros?|" + CODE + ")\\b"
            + "(?:(?:\\s+and(?=\\s+(?:\\d\\d?|" + WORDS + ")\\s+cents?\\b))?\\s+"
            + "(\\d\\d?|" + WORDS + ")\\b(?:\\s+(cents?)\\b)?)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCALE = Pattern.compile("(?i)\\b(?:hundred|thousand|million|billion)(?: and)? $");
    private static final Pattern AFTER_CENTS = Pattern.compile(
            "(?i)^\\s*(?:$|[.,;?!]|(?:a|an|each|per|for|and|or|but|with|including|in|at|to|from|plus|only|please|more|less|extra|off|today)\\b)");
    private static final String PREFIX = "(?:\\b(?:NZ|US|AU?|CA?|SG|HK|S)\\$|[$£€]|\\b(?:" + CODE + ")\\s*)";
    private static final Pattern PRICE = Pattern.compile("(" + PREFIX + ")\\s*(" + DIGITS + ")", Pattern.CASE_INSENSITIVE);
    private static final String LABEL = "新西兰元|新西兰币|纽币|纽元|澳大利亚元|澳洲元|澳元|澳币|美元|美金|加元|加币|欧元|英镑|港元|港币|新加坡元|新币|人民币|元|" + CODE;
    private static final Pattern TRANSLATED = Pattern.compile(
            "(" + PREFIX + "|" + LABEL + ")?\\s*(?<![\\d.,:])(" + DIGITS + ")"
            + "(?:\\s*(" + LABEL + "))?", Pattern.CASE_INSENSITIVE);

    // Applied only to the translator input. Keep the user's English transcript verbatim.
    static String normalize(String english) {
        Matcher m = SPOKEN.matcher(english);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            // Do not parse just the final words of "three hundred and fifty dollars",
            // or a value that already has an explicit currency prefix.
            String before = english.substring(0, m.start());
            if (SCALE.matcher(before).find() || before.matches("(?i).*\\b(?:NZ|US|AU?|CA?|SG|HK|S)$")
                    && m.group().startsWith("$")) continue;
            String country = m.group(2);
            String unit = m.group(3).toLowerCase(Locale.ROOT);
            String prefix = switch (country == null ? unit : country.toLowerCase(Locale.ROOT)) {
                case "new zealand", "nz", "nzd" -> "NZ$";
                case "us", "american", "usd" -> "US$";
                case "australian", "aud" -> "A$";
                case "canadian", "cad" -> "C$";
                case "singapore", "sgd" -> "S$";
                case "hong kong", "hkd" -> "HK$";
                case "euro", "euros", "eur" -> "€";
                case "gbp" -> "£";
                default -> "$";
            };
            String value = m.group(1).equalsIgnoreCase("a") ? "1" : digits(m.group(1));
            if (m.group(4) != null) {
                String cents = digits(m.group(4));
                // "Two dollars one child" and "two dollars fifty tickets" are ambiguous.
                // Require either an explicit cents unit or a plausible two-digit price.
                if (value.contains(".") || (m.group(5) == null &&
                        (cents.length() < 2 || !AFTER_CENTS.matcher(english.substring(m.end())).find()))) continue;
                value += "." + (cents.length() == 1 ? "0" : "") + cents;
            }
            m.appendReplacement(b, Matcher.quoteReplacement(prefix + value));
        }
        m.appendTail(b);
        return b.toString();
    }

    private static String digits(String s) {
        if (Character.isDigit(s.charAt(0))) return s;
        String[] word = s.toLowerCase(Locale.ROOT).split("[ -]");
        int n = SMALL.indexOf(word[0]);
        if (n < 0) n = TENS.indexOf(word[0]) * 10 + (word.length == 1 ? 0 : SMALL.indexOf(word[1]));
        return Integer.toString(n);
    }

    static boolean containsPrice(String en) {
        return PRICE.matcher(en).find();
    }

    private static String key(String n) {
        String value = n.replace(",", "");
        if (value.contains(".")) value = value.replaceFirst("0+$", "").replaceFirst("\\.$", "");
        return value;
    }

    /** Replace a translated currency label only when the corresponding numeric value matches.
     * Never pick a country when the amount could refer to different currencies. */
    static String restore(String en, String zh) {
        Matcher source = PRICE.matcher(en);
        Map<String, String> originals = new LinkedHashMap<>();
        while (source.find()) {
            String amount = source.group();
            originals.merge(key(source.group(2)), amount, (a, b) -> a.equals(b) ? a : "");
        }
        if (originals.isEmpty() || zh.isEmpty()) return zh;
        Matcher translated = TRANSLATED.matcher(zh);
        StringBuffer out = new StringBuffer();
        while (translated.find()) {
            if (translated.group(1) == null && translated.group(3) == null) continue;
            String price = originals.get(key(translated.group(2)));
            if (price != null && !price.isEmpty()) {
                translated.appendReplacement(out, Matcher.quoteReplacement(price));
            }
        }
        translated.appendTail(out);
        return out.toString();
    }

    private Money() {}
}
