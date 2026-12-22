package nz.kiwi.caption;

import java.util.List;

/** Pure Java checks for the real ASR token splitting and translation safety rules. */
public class NumbersCheck {
    private static int tests;
    private static void expect(Object expected, Object result) {
        ++tests;
        if (!expected.equals(result)) throw new AssertionError("Expected " + expected + " but got " + result);
    }

    private static Segmenter.Plan plan(boolean last, String... tokens) {
        float[] starts = new float[tokens.length];
        for (int i = 0; i < starts.length; ++i) starts[i] = i * 0.5f;
        return Segmenter.plan(new Refiner.Result(tokens, starts), starts[starts.length - 1] + .8f, last);
    }

    public static void main(String[] args) {
        expect(List.of("It costs $12.50.", "Next."), plan(true, " It", " costs", " $", "12", ".", "50", ".", " Next", ".").commit());
        expect(List.of("It costs $12.50."), plan(true, " It", " costs", " $12.", "5", "0.").commit());
        expect(List.of("Meet at 3.15 p.m. outside."), plan(true, " Meet", " at", " 3", ".", "15", " p", ".", "m", ".", " outside.").commit());
        expect(List.of("At 3 p.m.", "Turn left."), plan(true, " At", " 3", " p.", "m.", " Turn", " left.").commit());
        expect(List.of("We need 12.", "50 came."), plan(true, " We", " need", " 12.", " 50", " came.").commit());
        expect(List.of(), plan(false, " It", " costs", " $12", ".").commit());
        expect("It costs $12.", plan(false, " It", " costs", " $12", ".").held());
        expect(List.of(), plan(false, " Meet", " at", " 3", ".").commit());
        expect(List.of("See you soon."), plan(false, " See", " you", " soon.").commit());
        expect(List.of("First."), plan(false, " First.", " Then", " we", " could.").commit());
        expect(List.of(), plan(false, " This", " ticket", " was", " going", " to", " cost", " $1", ",", "500", " per", " adult", " but").commit());
        expect("That is $11.50.", Money.normalize("That is eleven dollars fifty."));
        expect("$1.50", Money.normalize("a dollar fifty"));
        expect("$12", Money.normalize("$12 dollars"));
        expect("US$12", Money.normalize("$12 USD"));
        expect("NZ$12.50", Money.normalize("$12.50 New Zealand dollars"));
        expect("five dollars one child", Money.normalize("five dollars one child"));
        expect("two dollars fifty tickets", Money.normalize("two dollars fifty tickets"));
        expect("That is $12.50.", Money.normalize("That is twelve dollars and fifty cents."));
        expect("A$3.70 or US$5", Money.normalize("three Australian dollars seventy or five US dollars"));
        expect("NZ$12.50", Money.normalize("12.50 NZD"));
        expect("C$12", Money.normalize("12 Canadian dollars"));
        expect("€12 and £20", Money.normalize("12 euros and £20"));
        expect("$27.05", Money.normalize("twenty-seven dollars and five cents"));
        expect("one hundred and fifty dollars", Money.normalize("one hundred and fifty dollars"));
        expect("It is $12.50.", Money.normalize("It is $12.50."));
        expect("请支付$12.50。", Money.restore("Pay $12.50.", "请支付12.50澳元。"));
        expect("请支付$12.50。", Money.restore("Pay $12.50.", "请支付12.5美元。"));
        expect("US$12和NZ$15", Money.restore("US$12 and NZ$15", "12澳币和15美金"));
        expect("票价为$1,200。", Money.restore("Cost $1,200.", "票价为1200纽币。"));
        expect("超过40位酋长。", Money.restore("More than 40 chiefs.", "超过40位酋长。"));
        expect(List.of("12"), TranslationPrompt.missingNumbers("Pay 12.", "付112元。"));
        expect(List.of("2"), TranslationPrompt.missingNumbers("Pay 2.", "付十二元。"));
        expect(List.of("12.50"), TranslationPrompt.missingNumbers("Pay $12.50.", "付12元50分。"));
        expect(List.of(), TranslationPrompt.missingNumbers("Meet at 3:15.", "3：15集合。"));
        expect(List.of(), TranslationPrompt.missingNumbers("In 1975 there were 12.", "1975年有十二个。"));
        expect(List.of(), TranslationPrompt.missingNumbers("In 1840, more than 40.", "1840年，超过40位。"));
        expect(List.of("1840"), TranslationPrompt.missingNumbers("1840 to 1840.", "1840年。"));
        expect(true, TranslationPrompt.build("Turn right just after it.", "Look for the station.", List.of()).contains("问路指引"));
        expect(false, TranslationPrompt.build("Turn left on the stage.", null, List.of()).contains("问路指引"));
        expect(true, TranslationPrompt.build("The fare includes the return crossing.", null, List.of()).contains("客票说明"));
        expect(false, TranslationPrompt.build("Wait at the crossing.", null, List.of()).contains("客票说明"));
        System.out.println(tests + " checks passed");
    }
}
