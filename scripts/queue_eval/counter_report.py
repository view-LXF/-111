"""Build an offline, row-level comparison from validated synthetic snapshots only."""
import argparse
import json
from pathlib import Path

import counter_check
from report import indexed, read


def load():
    counter_check.verify_all()
    groups = {}
    for group, (n, _) in counter_check.SIZES.items():
        root = counter_check.DATA/group
        cases = indexed(read(root/'manifest.json')['cases'])
        speech = indexed(read(root/'observations.json')['rows'])
        current = read(root/'current.json')['rows']
        previous = read(root/'bd7644a.json')['rows']
        clips = {
            key: dict(line=case['line'], voice=case['voice'].removeprefix('Microsoft '),
                      **{field: speech[key][field] for field in
                         ('main', 'dialect', 'retry', 'clean', 'fixed', 'fixedClean', 'nb', 'nbClean')})
            for key, case in cases.items()
        }
        rows = [dict(id=row['id'], code=row['target'], kind=row['kind'],
                     positive=row['kind'] in ('call', 'go', 'turn'),
                     audio=[old['audio'], row['audio']], text=[old['text'], row['text']])
                for old, row in zip(previous, current, strict=True)]
        groups[group] = dict(n=n, clips=clips, rows=rows)
    return groups


def build(folder):
    data = load()
    template = Path(__file__).with_suffix('.html').read_text(encoding='utf8')
    payload = json.dumps(data, ensure_ascii=False, separators=(',', ':')).replace('<', '\\u003c')
    folder.mkdir(parents=True, exist_ok=True)
    out = folder/'叫号对照.html'
    out.write_text(template.replace('@@STUDIES@@', payload), encoding='utf8', newline='\n')
    print('Generated', out, 'with', sum(len(v['rows']) for v in data.values()), 'paired decisions')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--folder', type=Path, required=True)
    build(parser.parse_args().folder)
