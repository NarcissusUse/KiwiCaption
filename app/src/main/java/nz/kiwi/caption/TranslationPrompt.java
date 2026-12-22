package nz.kiwi.caption;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hy-MT3 prompt and output checks. Pure Java so desktop tools can reuse exactly the app's prompt. */
final class TranslationPrompt {
    static final String BOS = "<｜hy_begin▁of▁sentence｜>", USER = "<｜hy_User｜>", ASSISTANT = "<｜hy_Assistant｜>";
    private static final String BACKGROUND = "在新西兰听到的英语口语，可能是导游讲解、店员或日常对话。";
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:,\\d{3})*(?:[.:]\\d+)*");
    private static final String PRICE_RULE = "金额请照抄数字与货币符号，勿推断币种。";

    private static final Pattern TURN = Pattern.compile("(?i)\\b(?:turn|bear|take a|hang a) (?:left|right)\\b");
    private static final Pattern LANDMARK = Pattern.compile("(?i)\\b(?:bridge|intersection|junction|corner|roundabout|crossroads|lights|station|stop|entrance|exit)\\b");
    private static final Pattern TICKET = Pattern.compile("(?i)\\b(?:tickets?|fares?|passes|pass|booking)\\b");
    private static final Pattern CROSSING = Pattern.compile("(?i)\\b(?:return|outward|inbound|outbound) crossings?\\b");

    // Spatial and ticketing senses can be lost when the previous sentence changes subject.
    private static String context(String en, String previous) {
        if (TURN.matcher(en).find() && (LANDMARK.matcher(en).find()
                || (previous != null && LANDMARK.matcher(previous).find())))
            return "这是问路指引。before 和 after 表示到达路标之前或之后，it 指前面提到的地点。";
        if (TICKET.matcher(en).find() && CROSSING.matcher(en).find())
            return "这是客票说明。crossing 表示行程，未说明时不要推测具体交通方式。";
        return "";
    }

    static String preview(String en) {
        String hint = en.matches("(?i).*\\bcoach(?:es)?\\b.*") && en.matches(
                "(?i).*\\b(?:leaves?|leaving|arrives?|arriving|departs?|seats?|aboard|board|passengers?|driver|station|airport)\\b.*")
                ? "此处 coach 指大巴。" : "";
        return "将以下英语译成简体中文，只输出译文。" + hint + (Money.containsPrice(en) ? PRICE_RULE : "") + "\n\n" + en;
    }

    /** Complete model input: chat markers around the user turn. */
    static String wrap(String content) { return BOS + USER + content + ASSISTANT; }

    static String build(String en, String previous, List<String[]> refs) {
        StringBuilder p = new StringBuilder("【背景信息】\n").append(BACKGROUND).append(context(en, previous));
        if (previous != null && !previous.isBlank()) p.append("上一句：").append(previous.trim());
        p.append('\n');
        if (!refs.isEmpty()) {
            p.append("\n参考下面的翻译：\n");
            for (String[] r : refs) p.append(r[0]).append(" 翻译成 ").append(r[1]).append('\n');
        }
        p.append("\n请结合背景信息将以下文本翻译为中文，只输出译文。");
        if (Money.containsPrice(en)) p.append(PRICE_RULE);
        p.append("\n\n【待翻译文本】\n").append(en);
        return p.toString();
    }

    static String clean(String s) {
        return s.replace("【待翻译文本】", "").trim();
    }

    /** Numbers in the English that the Chinese does not contain (as digits or, below 100, as Chinese numerals). */
    static List<String> missingNumbers(String en, String zh) {
        String target = zh.replace('：', ':');
        List<String> actual = new ArrayList<>();
        Matcher found = NUMBER.matcher(target);
        while (found.find()) actual.add(found.group().replace(",", ""));
        List<String> missing = new ArrayList<>();
        Matcher m = NUMBER.matcher(en);
        while (m.find()) {
            String n = m.group().replace(",", "");
            if (actual.remove(n)) continue;
            if (n.matches("\\d{1,2}") && Pattern.compile("(?<![零一二三四五六七八九十百千万])"
                    + chinese(Integer.parseInt(n)) + "(?![零一二三四五六七八九十百千万])").matcher(target).find()) continue;
            missing.add(n);
        }
        return missing;
    }

    static String chinese(int n) {
        String[] d = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};
        if (n < 10) return d[n];
        if (n < 20) return "十" + (n % 10 == 0 ? "" : d[n % 10]);
        return d[n / 10] + "十" + (n % 10 == 0 ? "" : d[n % 10]);
    }

    private TranslationPrompt() {}
}
