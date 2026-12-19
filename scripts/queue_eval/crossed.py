"""A post-hoc pronunciation diagnostic with matched suffixes, voices and rendering styles."""
from pathlib import Path
import argparse
import csv
import json
import subprocess
from build_holdout import ROOT, spoken, LETTERS, read, require, sha

VOICES = ['Microsoft '+v for v in ('Huihui','Yaoyao','Kangkang')]
SUFFIX = {'47':'48','48':'47','83':'84','84':'83'}
PREFIX = 'ABDH'


def plan():
    for vi,voice in enumerate(VOICES):
        for digits in SUFFIX:
            for fmt in ('units','digits'):
                num = spoken(digits, fmt=='units')
                for letter in PREFIX+'#':
                    for script in (['ordinal'] if letter=='#' else ['literal','phonetic']):
                        token = '第' if script=='ordinal' else LETTERS[letter] if script=='phonetic' else letter
                        code = ('D' if letter=='#' else letter)+digits
                        uid = f'x{vi}_{code}_{fmt}_{script}'
                        yield dict(id=uid,target=code,voice=voice,rate=1.0,format=fmt,script=script,scene='quiet',
                                   kind='neg_ordinal' if script=='ordinal' else 'pos_call',
                                   line='请'+token+num+'号顾客到前台取餐', audioFile=uid+'.wav')


def build(folder):
    folder=folder.resolve()
    rows=list(plan())
    seen={c['target'] for source in ['2026-12-12/phone-offline-113.json','queue-review/extra.json','queue-guard/holdout.json']
          for c in json.loads((ROOT/'docs/experiments'/source).read_text(encoding='utf8'))['cases']}
    require(len(rows)==216 and seen.isdisjoint(c['target'] for c in rows),'target overlap or grid error')
    folder.mkdir(parents=True,exist_ok=False)
    with (folder/'speech.csv').open('x',encoding='utf-8-sig',newline='') as f:
        writer=csv.DictWriter(f,['voice','line','rate','wav'])
        writer.writeheader()
        for r in rows:
            writer.writerow(dict(voice=r['voice'],line=r['line'],rate=r['rate'],wav=r['audioFile']))
    script=Path(__file__).with_name('synthesize.ps1').resolve()
    subprocess.run(['powershell.exe','-NoProfile','-NonInteractive','-File',str(script),'speech.csv'],cwd=folder,check=True)
    for r in rows:
        path=folder/r['audioFile']
        samples=read(path)
        require(8000<len(samples)<120000 and max(map(abs,samples))>500,r['id'])
        r['audioSha256']=sha(path)
    (folder/'crossed.json').write_text(json.dumps(dict(cases=rows),ensure_ascii=False,indent=2)+'\n',encoding='utf8')
    unique = {}
    for row in rows:
        unique.setdefault(row['audioSha256'],row)
    (folder/'unique.json').write_text(json.dumps(dict(cases=list(unique.values())),ensure_ascii=False,indent=2)+'\n',encoding='utf8')
    print(len(rows),'conditions',len({x['audioSha256'] for x in rows}),'distinct files')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--folder',type=Path,required=True)
    build(p.parse_args().folder)
