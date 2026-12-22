"""Cross-check OfflineTest logs, including facts that a successful process alone cannot prove."""
from pathlib import Path
import re
import sys
import unicodedata

HERE = Path(__file__).resolve().parent
LOGS = Path(sys.argv[1]) if len(sys.argv) > 1 else HERE / "results"


def words(text):
    text = unicodedata.normalize("NFD", text.lower()).encode("ascii", "ignore").decode()
    for digits, phrase in (("1840", "eighteen forty"), ("1975", "nineteen seventy five"),
                           ("40", "forty"), ("6(?:th)?", "sixth"), ("10", "ten")):
        text = re.sub(r"\b" + digits + r"\b", phrase, text)
    text = re.sub(r"\bon sixth february\b", "on the sixth of february", text)
    return re.findall(r"[a-z0-9]+", text.replace("'", ""))


def edits(reference, actual):
    row = list(range(len(actual) + 1))
    for i, left in enumerate(reference, 1):
        next_row = [i]
        for j, right in enumerate(actual, 1):
            next_row.append(min(row[j] + 1, next_row[-1] + 1, row[j - 1] + (left != right)))
        row = next_row
    return row[-1]


def check(case):
    log = (LOGS / (case + ".txt")).read_text(encoding="utf-8")
    fields = dict(re.findall(r"^INSTRUMENTATION_RESULT: (\w+)=(.*)$", log, re.M))
    rows = [line.split(" | ", 1) for line in log.splitlines() if " | " in line]
    if rows:
        rows[0][0] = rows[0][0].removeprefix("INSTRUMENTATION_RESULT: transcript=")
    en = " ".join(row[0] for row in rows)
    zh = "".join(row[1] for row in rows)

    def require(ok, message):
        if not ok:
            raise ValueError(f"{case}: {message}")

    require(log.strip().endswith("INSTRUMENTATION_CODE: -1"), fields.get("failure", "incomplete run"))
    require(fields["incomplete"] == "false" and int(fields["lines"]) == len(rows), "missing rows")
    if case in ("silent", "random", "noise"):
        require(not rows and all(fields[key] == "-1" for key in (
            "firstEnglishMillis", "firstPreviewMillis", "firstCommitMillis", "firstChineseMillis")),
            "captions on background input")
    elif case.startswith("pausetrip"):
        require(len(rows) == 1 and "timetable" in en.lower(), "unexpected rows after pause")
    else:
        require(int(fields["firstPreviewMillis"]) >= 0, "no preview")
        if case == "history":
            reference = words((HERE.parent / "new-zealand-history.txt").read_text(encoding="utf-8"))
            n = edits(reference, words(en))
            print(f"history WER {n}/{len(reference)} = {100*n/len(reference):.2f}%")
            require(zh.count("1840") >= 2 and all(s in zh for s in
                    ("2月6日", "1975", "毛利", "怀唐伊", "主权", "政府")), "check history facts")
        else:
            require(any("$12.50" in english and "$12.50" in chinese for english, chinese in rows),
                    "check amount and currency")
            require(not any(currency in zh for currency in ("澳元", "美元", "澳币")), "unexpected currency")
            require("quarter to" in en and "not a quarter past" in en, "check meeting time")
    print(case, "OK", len(rows), "rows")


if __name__ == "__main__":
    for name in ("history", "trip0", "trip10", "pausetrip0", "pausetrip10", "noise", "silent", "random"):
        check(name)
