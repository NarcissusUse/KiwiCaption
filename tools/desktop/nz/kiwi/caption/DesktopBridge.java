package nz.kiwi.caption;

import java.util.List;

/** Public entry points to the app's package-private text logic, for desktop tools only. */
public final class DesktopBridge {
    public static String display(String en) { return Glossary.withMacrons(en); }
    public static String normalize(String en, String previous) { return TranslationPrompt.clock(Money.normalize(en), previous); }
    public static String restore(String en, String zh) { return Money.restore(en, zh); }
    public static List<String[]> glossary(String en) { return Glossary.find(en); }
    public static String prompt(String en, String previous, List<String[]> refs) {
        return TranslationPrompt.wrap(TranslationPrompt.build(en, previous, refs));
    }
    public static List<String> missing(String en, String zh) { return TranslationPrompt.missingNumbers(en, zh); }
    public static String clean(String zh) { return TranslationPrompt.clean(zh); }
    private DesktopBridge() {}
}
