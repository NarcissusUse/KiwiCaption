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
    private static final Map<String, String> PLACES = Map.ofEntries(
            Map.entry("bridge", "桥"), Map.entry("intersection", "路口"), Map.entry("junction", "路口"),
            Map.entry("corner", "拐角"), Map.entry("roundabout", "环岛"), Map.entry("crossroads", "十字路口"),
            Map.entry("traffic lights", "红绿灯"), Map.entry("station", "车站"), Map.entry("bus stop", "公交站"),
            Map.entry("entrance", "入口"), Map.entry("exit", "出口"), Map.entry("tunnel", "隧道"));
    private static final Pattern LANDMARK = Pattern.compile("(?i)\\b(?:" + String.join("|", PLACES.keySet()) + ")\\b");
    private static final Pattern RELATIVE = Pattern.compile(
            "(?i)^\\s+(?:just |right )?(before|after) it(?=$|[.,;!?]|\\s+(?:and|then|but)\\b)");
    private static final Pattern DRIVE_AROUND = Pattern.compile("(?i)\\bdrive a?round\\b");
    private static final Pattern DETOUR = Pattern.compile("(?i)\\b(?:instead|cancelled|canceled|blocked|closed|detour)\\b");
    private static final Pattern QUARTER = Pattern.compile("(?i)\\bquarter (?:to|past) (?:\\d{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\\b");
    private static final Pattern TICKET = Pattern.compile("(?i)\\b(?:tickets?|fares?|passes|pass|booking)\\b");
    private static final Pattern CROSSING = Pattern.compile("(?i)\\b(?:return|outward|inbound|outbound) crossings?\\b");

    private static final List<String> HOURS = Arrays.asList(
            "_ one two three four five six seven eight nine ten eleven twelve".split(" "));
    private static final Pattern CLOCK = Pattern.compile(
            "(?i)(?<![\\d:.$])\\b(five|ten|fifteen|twenty[ -]five|twenty|5|10|15|20|25)"
            + "( minutes?)? (past|to) (1[0-2]|[1-9]|" + String.join("|", HOURS.subList(1,13)) + ")"
            + "(?=$|[.,;!?]| (?:a\\.m|p\\.m|am|pm|and|not|today|tomorrow|this|in the)\\b)");
    private static final Pattern NEGATED = Pattern.compile("(?i)\\bnot\\s+$");

    /** Convert unambiguous clock expressions only on the translation side.
     * "10 to 11" by itself is often a range. A contrasting "not" can refer to a
     * time in the preceding caption if recognition split the speaker's correction. */
    static String clock(String en, String previous) {
        Matcher m = CLOCK.matcher(en);
        StringBuffer out = new StringBuffer();
        boolean time = false;
        if (previous != null) {
            Matcher prior = CLOCK.matcher(previous);
            while (prior.find())
                if (prior.group(3).equalsIgnoreCase("past") || prior.group(2) != null) time = true;
        }
        while (m.find()) {
            boolean past = m.group(3).equalsIgnoreCase("past");
            if (!past && m.group(2) == null && !(time && NEGATED.matcher(en.substring(0,m.start())).find()))
                continue;
            int minute = switch (m.group(1).toLowerCase(Locale.ROOT)) {
                case "five", "5" -> 5;
                case "ten", "10" -> 10;
                case "fifteen", "15" -> 15;
                case "twenty", "20" -> 20;
                default -> 25;
            };
            String hourText = m.group(4).toLowerCase(Locale.ROOT);
            int hour = Character.isDigit(hourText.charAt(0)) ? Integer.parseInt(hourText) : HOURS.indexOf(hourText);
            if (!past) {
                hour = hour == 1 ? 12 : hour - 1;
                minute = 60 - minute;
            }
            m.appendReplacement(out, String.format(Locale.ROOT, "%d:%02d", hour, minute));
            time = true;
        }
        return m.appendTail(out).toString();
    }

    // Prefer an explicit landmark in the current clause. Do not resolve an ambiguous "it".
    private static String direction(String en, String previous) {
        Matcher turn = TURN.matcher(en);
        if (!turn.find()) return "";
        Matcher landmark = LANDMARK.matcher(en.substring(0, turn.start()));
        if (!landmark.find()) {
            if (previous == null) return "";
            landmark = LANDMARK.matcher(previous);
            if (!landmark.find()) return "";
        }
        String place = PLACES.get(landmark.group().toLowerCase(Locale.ROOT));
        Matcher relation = RELATIVE.matcher(en.substring(turn.end()));
        if (landmark.find() || !relation.find()) return "";
        String location = relation.group(1).equalsIgnoreCase("before") ? "在" + place + "前" : "过了" + place + "后";
        return "这是问路指引。" + relation.group().trim() + " 指" + location + "，保留否定。";
    }

    // Spatial and ticketing senses can be lost when the previous sentence changes subject.
    private static String context(String en, String previous) {
        String hint = direction(en, previous);
        Matcher drive = DRIVE_AROUND.matcher(en);
        if (drive.find() && (DETOUR.matcher(en).find()
                || previous != null && DETOUR.matcher(previous).find()))
            hint += "这是改道通知，" + drive.group() + " 指开车绕行。";
        if (QUARTER.matcher(en).find())
            hint += "时间需保留否定，quarter to 指差一刻，quarter past 指过一刻。";
        if (TICKET.matcher(en).find() && CROSSING.matcher(en).find())
            hint += "这是客票说明。crossing 表示行程，未说明时不要推测具体交通方式。";
        return hint;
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
