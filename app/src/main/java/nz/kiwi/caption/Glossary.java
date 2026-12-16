package nz.kiwi.caption;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * New Zealand names and terms. One list feeds three places: recognizer hotwords (ASCII
 * spellings the acoustic model can emit), translation references (only for terms that occur
 * in the sentence), and macron restoration for display.
 */
final class Glossary {
    // English (as recognized, ASCII) → Chinese reference for the translator.
    private static final String[][] TERMS = {
        {"Treaty of Waitangi", "《怀唐伊条约》"}, {"Waitangi Tribunal", "怀唐伊法庭"}, {"Waitangi", "怀唐伊"},
        {"Maori", "毛利"}, {"Aotearoa", "奥特亚罗瓦（新西兰）"}, {"Pakeha", "帕克哈（欧裔新西兰人）"},
        {"the Crown", "英国王室"}, {"coach", "大巴"}, {"Bay of Islands", "岛屿湾"},
        {"Auckland", "奥克兰"}, {"Wellington", "惠灵顿"}, {"Christchurch", "基督城"}, {"Queenstown", "皇后镇"},
        {"Rotorua", "罗托鲁瓦"}, {"Taupo", "陶波"}, {"Tauranga", "陶朗加"}, {"Dunedin", "但尼丁"},
        {"Napier", "纳皮尔"}, {"Nelson", "尼尔森"}, {"Picton", "皮克顿"}, {"Wanaka", "瓦纳卡"},
        {"Kaikoura", "凯库拉"}, {"Hokitika", "霍基蒂卡"}, {"Greymouth", "格雷茅斯"}, {"Te Anau", "蒂阿瑙"},
        {"Milford Sound", "米尔福德峡湾"}, {"Fiordland", "峡湾国家公园"}, {"Tongariro", "汤加里罗"},
        {"Aoraki", "奥拉基（库克山）"}, {"Mount Cook", "库克山"}, {"Abel Tasman", "亚伯塔斯曼"},
        {"Lake Tekapo", "蒂卡波湖"}, {"Lake Wakatipu", "瓦卡蒂普湖"}, {"Waitomo", "怀托摩"}, {"Hobbiton", "霍比屯"},
        {"Coromandel", "科罗曼德"}, {"Northland", "北地大区"}, {"Otago", "奥塔哥"}, {"Canterbury", "坎特伯雷"},
        {"Marlborough", "马尔堡"}, {"Southland", "南地大区"}, {"Hawke's Bay", "霍克斯湾"}, {"Cook Strait", "库克海峡"},
        {"Stewart Island", "斯图尔特岛"}, {"Franz Josef", "弗朗茨约瑟夫冰川"}, {"Fox Glacier", "福克斯冰川"},
        {"Te Papa", "蒂帕帕国家博物馆"}, {"Captain Cook", "库克船长"}, {"James Cook", "詹姆斯·库克"},
        {"Kupe", "库佩"}, {"Hone Heke", "霍内·赫克"}, {"Te Rauparaha", "特劳帕拉哈"}, {"Ngapuhi", "恩加普希部落"},
        {"Ngai Tahu", "恩盖塔胡部落"}, {"Te Arawa", "特阿拉瓦部落"}, {"Tainui", "泰努伊部落"},
        {"ANZAC", "澳新军团"}, {"marae", "毛利会堂"}, {"iwi", "部落（iwi）"}, {"hapu", "亚部落（hapū）"},
        {"whanau", "大家庭（whānau）"}, {"haka", "哈卡战舞"}, {"hangi", "地坑烤餐（hāngī）"}, {"powhiri", "毛利欢迎仪式"},
        {"pounamu", "新西兰绿玉"}, {"greenstone", "绿玉"}, {"kauri", "贝壳杉"}, {"pohutukawa", "新西兰圣诞树"},
        {"moa", "恐鸟"}, {"tuatara", "楔齿蜥"}, {"kea", "啄羊鹦鹉"}, {"tui", "簇胸吸蜜鸟"}, {"weka", "新西兰秧鸡"},
        {"kia ora", "你好（毛利语问候）"}, {"EFTPOS", "EFTPOS 刷卡"}, {"flat white", "馥芮白"}, {"long black", "澳式黑咖啡"},
        {"sovereignty", "主权"}, {"Parliament", "议会"},
    };
    // Words the recognizer tends to miss; ASCII only so every piece exists in its vocabulary.
    static final String[] HOTWORDS = {
        "Maori", "Waitangi", "Aotearoa", "Pakeha", "Rotorua", "Taupo", "Tauranga", "Tongariro", "Waitomo",
        "Hobbiton", "Wanaka", "Wakatipu", "Tekapo", "Kaikoura", "Hokitika", "Aoraki", "Fiordland", "Coromandel",
        "Ngapuhi", "Ngai Tahu", "Te Arawa", "Te Papa", "Te Rauparaha", "Te Anau", "Hone Heke", "Kupe",
        "marae", "iwi", "hapu", "whanau", "haka", "hangi", "powhiri", "pounamu", "kauri", "pohutukawa", "tuatara",
    };
    private static final String[][] MACRONS = {
        {"Maori", "Māori"}, {"Pakeha", "Pākehā"}, {"Taupo", "Taupō"}, {"Kaikoura", "Kaikōura"},
        {"Ngapuhi", "Ngāpuhi"}, {"whanau", "whānau"}, {"hapu", "hapū"}, {"hangi", "hāngī"}, {"powhiri", "pōwhiri"},
        {"pohutukawa", "pōhutukawa"}, {"tui", "tūī"},
    };
    private static final List<Map.Entry<Pattern, String>> TERM_PATTERNS = new ArrayList<>();
    private static final List<Map.Entry<Pattern, String>> MACRON_PATTERNS = new ArrayList<>();
    static {
        for (String[] t : TERMS) TERM_PATTERNS.add(Map.entry(word(t[0]), t[1]));
        for (String[] t : MACRONS) MACRON_PATTERNS.add(Map.entry(word(t[0]), t[1]));
    }

    private static Pattern word(String s) {
        return Pattern.compile("(?<![\\p{L}'])" + Pattern.quote(s) + "(?![\\p{L}])", Pattern.CASE_INSENSITIVE);
    }

    /** Terms that occur in the sentence, longest match first; a shorter term inside a longer one is skipped. */
    static List<String[]> find(String english) {
        String plain = strip(english);
        List<String[]> hits = new ArrayList<>();
        boolean[] used = new boolean[plain.length()];
        for (Map.Entry<Pattern, String> e : TERM_PATTERNS) {
            Matcher m = e.getKey().matcher(plain);
            while (m.find()) {
                boolean free = true;
                for (int i = m.start(); i < m.end(); i++) free &= !used[i];
                if (!free) continue;
                for (int i = m.start(); i < m.end(); i++) used[i] = true;
                hits.add(new String[]{m.group(), e.getValue()});
                break;
            }
        }
        return hits;
    }

    /** Māori words with their long vowels, for display only. */
    static String withMacrons(String english) {
        String out = english;
        for (Map.Entry<Pattern, String> e : MACRON_PATTERNS) {
            Matcher m = e.getKey().matcher(out);
            StringBuilder b = new StringBuilder();
            while (m.find()) {
                String g = m.group();
                String r = e.getValue();
                if (Character.isUpperCase(g.charAt(0))) r = Character.toUpperCase(r.charAt(0)) + r.substring(1);
                m.appendReplacement(b, Matcher.quoteReplacement(r));
            }
            m.appendTail(b);
            out = b.toString();
        }
        return out;
    }

    /** Remove macrons so either spelling matches the ASCII table. */
    static String strip(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private Glossary() {}
}
