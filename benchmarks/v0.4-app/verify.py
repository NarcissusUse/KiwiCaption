"""Validate saved OfflineTest replays and report WER against the common English references."""
from pathlib import Path
import re
import runpy
import sys

HERE = Path(__file__).resolve().parent
LOGS = Path(sys.argv[1]) if len(sys.argv) > 1 else HERE / 'results'
asr = runpy.run_path(str(HERE.parent / 'v0.4-asr/compare.py'))
words, distance = asr['words'], asr['distance']
refs = {'history': HERE.parent / 'new-zealand-history.txt',
        'trip': HERE.parent / 'v0.3-app/ferry.txt', 'new': HERE.parent / 'v0.4-asr/unseen.txt'}


def check(path):
    model, case = path.stem.split('-', 1)
    data = path.read_text()
    fields = dict(re.findall(r'^INSTRUMENTATION_RESULT: (\w+)=(.*)$', data, re.M))
    assert data.strip().endswith('INSTRUMENTATION_CODE: -1'), (case, fields.get('failure'))
    assert fields['model'] == model and fields['incomplete'] == 'false'
    rows = [line.split(' | ', 1) for line in data.split('transcript=')[1].splitlines() if ' | ' in line]
    assert len(rows) == int(fields['lines'])
    if case in {'silent', 'random', 'noise'}:
        assert not rows and all(fields[f'first{x}Millis'] == '-1' for x in ['English','Preview','Commit','Chinese'])
        print(path.stem, 'no captions')
        return
    en = ' '.join(row[0] for row in rows)
    zh = ''.join(row[1] for row in rows)
    if case.startswith('pausetrip'):
        assert len(rows) == 1 and 'timetable' in en.lower()
        print(path.stem, 'single sentence')
        return
    ref = words(refs[case.rstrip('0123456789')].read_text())
    err = distance(ref, words(en))
    print(path.stem, f'{err}/{len(ref)} WER {err / len(ref):.2%}', 'lines', len(rows))
    assert all(row[0] and re.search('[一-龥]', row[1]) for row in rows)
    assert 0 <= int(fields['firstPreviewMillis']) <= int(fields['audioMillis'])
    assert int(fields['feedMillis']) >= int(fields['audioMillis']) - 100
    if case == 'history':
        assert err == 0
        assert zh.count("2月6日") == 1 and zh.count("1840") == 2
        assert all(t in zh for t in ("1975", "怀唐伊", "毛利", "主权", "政府"))
    elif case.startswith('trip'):
        assert err <= 1
        assert en.count('$12.50') == zh.count('$12.50') == 1
        assert not any(t in zh for t in ("澳元", "美元", "澳币"))
        assert all(t in en.lower() for t in ("quarter to three", "not a quarter past three"))
        assert all(t in zh for t in ("不要过桥", "桥前左转", "开车绕行", "一刻"))
        assert '三点过一刻' in zh or '三点一刻' in zh
    else:
        assert err <= 2
        assert "全额退款" in zh and "观鲸" in zh
        assert re.search(r'(?:11[:：]10|十一点十分)', zh)
        assert re.search(r'不[^。！？]*(?:10[:：]50|十点五十分|十一点差十)', zh)
        assert '10点到11点' not in zh


if __name__ == '__main__':
    for name in ('v3-history', 'v3-trip0', 'v3-trip10', 'v3-new0', 'v3-new10', 'v3-noise',
                 'v3-random', 'v3-silent', 'v3-pausetrip0', 'v2-history', 'v2-trip0'):
        check(LOGS / (name + '.txt'))
