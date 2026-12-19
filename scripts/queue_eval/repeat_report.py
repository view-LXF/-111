"""Generate offline phone replication results and analysis-ready CSV files."""
from pathlib import Path
import argparse
import json

import nearfield
from paired_phone import STAGES
import phone_repeat as repeat
from report import DATA, read, check, dump_csv
from android_score import ARMS, KEEP

HERE = Path(__file__).resolve().parent
FILES = dict(holdout='复测324对.csv', development='开发集169对.csv', reverse='反向顺序54对.csv',
             resources='进程资源24组.csv')


def pairs(table, previous=None):
    old = {r['wavSha256']: r for r in previous['rows']} if previous else {}
    for r in table['rows']:
        item = {k: r[k] for k in ('suite', 'id', 'i', 'target', 'kind', 'scene', 'positive', 'wavSha256',
                                  'input_ms', 'audio_ms')}
        for arm in ARMS:
            item.update({arm + '_' + k: r[arm][k] for k in KEEP})
            if previous:
                prior = old[r['wavSha256']]
                check(prior['id'] == r['id'] and prior['target'] == r['target'], 'Comparison mismatch')
                for k in ('decision', 'stream', 'path', 'total_ms'):
                    item[arm + '_previous_' + k] = prior[arm][k]
        yield item


def resource_rows(studies, blocks):
    ordered = ((k, r) for k in STAGES for r in studies[k]['runs'])
    for (stage, run), m in zip(ordered, blocks, strict=True):
        check(m['privateLogSha256'] == run['privateLogSha256'], 'Block order mismatch')
        yield {**dict(stage=stage), **{k:v for k,v in run.items() if k != 'batteryC'},
               'startC':run['batteryC'][0], 'endC':run['batteryC'][1], **m}


def gather(folder):
    repeat.verify(folder)
    tables = {k: read(folder/(k+'.json')) for k in STAGES}
    previous = read(repeat.PREVIOUS)
    main = tables['holdout']
    prior_air = read(repeat.PREVIOUS.with_name('air.json'))
    nearfield.audit(prior_air)
    check(prior_air['device'] == previous['device'], 'Prior speaker cohort uses a different phone build')
    items = {
        'holdout': list(pairs(main, previous)),
        'reverse': list(pairs(tables['reverse'], main)),
        'development': list(pairs(tables['development'])),
        'resources': list(resource_rows(tables, read(folder/'resources.json'))),
    }
    check([len(items[k]) for k in FILES] == [324,169,54,24], 'Unexpected number of export rows')
    for r, c in zip(items['holdout'], read(DATA/'holdout.json')['cases'], strict=True):
        check(r['id'] == c['id'], 'Reference sentence order changed')
        r['line'] = c['line']
        r['voice'] = c['voice']
    return dict(rows=items, summary=read(folder/'summary.json'), metrics=main['performance'],
                device=main['device'], oldAir=prior_air['rows'], files=FILES)


def render(out, data):
    out.mkdir(parents=True, exist_ok=True)
    for key, filename in FILES.items():
        dump_csv(out / filename, data['rows'][key])
    text = json.dumps(data, ensure_ascii=False, allow_nan=False, separators=(',', ':'))
    template = (HERE / 'repeat_report.html').read_text('utf8')
    check(template.count('__REPEAT__') == 1, 'Report template')
    safe = text.replace('<',r'\u003c').replace('>',r'\u003e').replace('&',r'\u0026')
    path = out/'真机复测.html'
    path.write_text(template.replace('__REPEAT__',safe),'utf8')
    return path


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--folder', type=Path, required=True)
    p.add_argument('--input', default=repeat.OUT, type=Path)
    a = p.parse_args()
    print('Validated phone repeat, 4 CSV files and', render(a.folder, gather(a.input)))
