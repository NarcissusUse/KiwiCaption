package nz.kiwi.caption;
import java.util.Locale;
import java.util.regex.Pattern;

/** Only punctuation is inferred. Do not replace a similar-sounding name or number. */
final class English {
    private static final Pattern QUESTION=Pattern.compile(
        "^(?:(?:excuse me|please|sorry) )?(?:what|where|when|why|who|which|how|do|does|did|is|are|can|could|would|will|have|has|should|may|am|was|were)\\b.*");
    static String finish(String text){
        String en=text.trim();
        if(en.isEmpty() || ".!?".indexOf(en.charAt(en.length()-1))>=0)return en;
        return en+(QUESTION.matcher(en.toLowerCase(Locale.ROOT)).matches()?"?":".");
    }
}
