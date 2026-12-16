package nz.kiwi.caption;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hy-MT3 prompt and output checks. Pure Java so desktop tools can reuse exactly the app's prompt. */
final class TranslationPrompt {
    static final String BOS = "<｜hy_begin▁of▁sentence｜>", USER = "<｜hy_User｜>", ASSISTANT = "<｜hy_Assistant｜>";
    private static final String BACKGROUND = "在新西兰听到的英语口语，可能是导游讲解、店员或日常对话。";
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,:]\\d+)*");

    /** Complete model input: chat markers around the user turn. */
    static String wrap(String content) { return BOS + USER + content + ASSISTANT; }

    static String build(String en, String previous, List<String[]> refs) {
        StringBuilder p = new StringBuilder("【背景信息】\n").append(BACKGROUND);
        if (previous != null && !previous.isBlank()) p.append("上一句：").append(previous.trim());
        p.append('\n');
        if (!refs.isEmpty()) {
            p.append("\n参考下面的翻译：\n");
            for (String[] r : refs) p.append(r[0]).append(" 翻译成 ").append(r[1]).append('\n');
        }
        p.append("\n请结合背景信息将以下文本翻译为中文，只输出译文。\n\n【待翻译文本】\n").append(en);
        return p.toString();
    }

    static String clean(String s) {
        return s.replace("【待翻译文本】", "").trim();
    }

    /** Numbers in the English that the Chinese does not contain (as digits or, below 100, as Chinese numerals). */
    static List<String> missingNumbers(String en, String zh) {
        String target = zh.replace(",", "").replace("，", "");
        List<String> missing = new ArrayList<>();
        Matcher m = NUMBER.matcher(en);
        while (m.find()) {
            String n = m.group().replace(",", "");
            if (target.contains(n)) continue;
            if (n.matches("\\d{1,2}") && target.contains(chinese(Integer.parseInt(n)))) continue;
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
