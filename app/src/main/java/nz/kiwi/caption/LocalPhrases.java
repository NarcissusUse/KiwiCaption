package nz.kiwi.caption;

import java.util.Locale;

/** Whole utterances only. Never rewrite part of a sentence that might include a negation. */
final class LocalPhrases {
    static String find(String s) {
        String key=s.toLowerCase(Locale.ROOT).replace('’','\'').replaceAll("[,.?!]+","")
                    .replaceAll("\\s+"," ").trim();
        return switch(key) {
            case "kia ora","hello","hi","hi there","hey there" -> "你好！";
            case "good morning","morning" -> "早上好！";
            case "good afternoon" -> "下午好！";
            case "good evening" -> "晚上好！";
            case "good night" -> "晚安！";
            case "cheers mate","thanks mate","thanks","thank you" -> "谢谢！";
            case "thank you so much","thanks a lot","thank you very much" -> "非常感谢！";
            case "you're welcome","you are welcome" -> "不客气。";
            case "sweet as","no worries","no problem","all good" -> "没问题。";
            case "how's it going","how are you","how are you doing" -> "你好吗？";
            case "how can i help you","how can i help" -> "有什么可以帮你的吗？";
            case "see you later","see ya","see you","goodbye","bye" -> "再见！";
            case "excuse me" -> "打扰一下。";
            case "sorry","i'm sorry" -> "对不起。";
            case "yes","yeah","yep" -> "是的。";
            case "no","nope" -> "不。";
            case "no thank you","no thanks" -> "不用了，谢谢。";
            case "yes please" -> "好的，谢谢。";
            case "okay","ok","sure" -> "好的。";
            case "cash or card","will that be cash or card","are you paying by cash or card" -> "付现金还是刷卡？";
            case "can i pay by card","can i pay with a card","could i pay by card","do you take cards" -> "可以刷卡吗？";
            case "do you take eftpos","can i pay by eftpos" -> "可以用 EFTPOS 刷卡吗？";
            case "would you like a receipt","do you need a receipt","do you want a receipt","receipt" -> "需要小票吗？";
            case "would you like a bag","do you need a bag","do you want a bag" -> "需要袋子吗？";
            case "anything else","would you like anything else" -> "还需要别的吗？";
            case "is that everything","is that all" -> "就这些吗？";
            case "that's all thanks","that's it thanks" -> "就这些，谢谢。";
            case "for here or to go","dine in or takeaway","have here or takeaway","eat in or take away",
                "eat in or takeaway","having here or takeaway" -> "在这儿吃还是打包带走？";
            case "a flat white please","can i have a flat white please","i would like a flat white please",
                "can i get a flat white","can i get a flat white please","one flat white please" -> "请给我一杯馥芮白。";
            case "a long black please","one long black please" -> "请给我一杯澳式黑咖啡。";
            default -> null;
        };
    }
}
