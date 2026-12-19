"""Independent follow-up for constrained-letter review. No ASR imports."""
from pathlib import Path
import argparse
import csv
import json
import subprocess
import wave
from build_holdout import ROOT, LETTERS, spoken, read, sha, mix, require
from crossed import VOICES

HASH = 'e71324756b5e71ddf53b0d5da436a7c44cbc1e29121cfe65c18d518ea3c298cd'
CODES = ['A31','B45','D76','H92','F54','K24','L63','M87',
         'A263','B947','D542','H386','F719','K451','L658','M827']
SOUND = dict(LETTERS, M='艾姆')
ALTERNATE = dict(zip('ABDHF KLM'.replace(' ',''), 'BDAKLMFH'))


def plan():
    for vi,voice in enumerate(VOICES):
        for j,code in enumerate(CODES):
            prefix,digits = code[0],code[1:]
            near = digits[:-1]+str((int(digits[-1])+1)%10)
            literal = (vi+j+j//8)%2 == 1
            tens = len(digits)==2 and (vi+j//2)%2==0
            end = ['号顾客请到取餐区拿餐','号请来领取餐品','号顾客请在前台领取'][vi]
            def letter(ch):
                return ch if literal else SOUND[ch]
            start = letter(prefix)
            spoken_digits = spoken(digits,tens)
            expressions = [
                ('pos_call',start+spoken_digits),
                ('neg_suffix',start+spoken(near,tens)),
                ('neg_prefix',letter(ALTERNATE[prefix])+spoken_digits),
                ('neg_long',start+spoken(digits+'0',False)),
                ('neg_bare',spoken_digits),
                ('neg_ordinal','第'+spoken_digits),
                ('neg_window',start+spoken_digits),
            ]
            for kind,call in expressions:
                text = '请到'+call+'号窗口排队付款' if kind=='neg_window' else '请'+call+end
                key = 'r%d_%02d_%s'%(vi,j,kind)
                yield dict(base=key,target=code,kind=kind,line=text,voice=voice,rate=[1.0,1.04,.96][vi],
                           style='literal' if literal else 'phonetic')


def build(folder,restaurant):
    require(sha(restaurant)==HASH,'Wrong PRESTO ch08 file')
    folder=folder.resolve()
    folder.mkdir(parents=True,exist_ok=False)
    noise=read(restaurant)
    prior={c['target'] for f in ['2026-12-12/phone-offline-113.json','queue-review/extra.json',
           'queue-guard/holdout.json','pronunciation/crossed.json']
           for c in json.loads((ROOT/'docs/experiments'/f).read_text('utf8'))['cases']}
    rows=list(plan())
    require(prior.isdisjoint(CODES) and len(rows)==336,'target or design error')
    with (folder/'speech.csv').open('x',encoding='utf-8-sig',newline='') as f:
        writer=csv.DictWriter(f,['voice','line','rate','wav'])
        writer.writeheader()
        for r in rows:
            writer.writerow(dict(voice=r['voice'],line=r['line'],rate=r['rate'],wav=r['base']+'_quiet.wav'))
    script=Path(__file__).with_name('synthesize.ps1').resolve()
    subprocess.run(['powershell.exe','-NoProfile','-NonInteractive','-File',str(script),'speech.csv'],cwd=folder,check=True)
    cases=[]
    for i,r in enumerate(rows):
        speech=read(folder/(r['base']+'_quiet.wav'))
        require(8000<len(speech)<120000 and max(map(abs,speech))>500, r['base'])
        for scene in ('quiet','presto'):
            key=r['base']+'_'+scene
            path=folder/(key+'.wav')
            offset=None
            if scene=='presto':
                offset=(i*90917+37291)%(len(noise)-len(speech))
                samples=mix(speech,noise,6,offset)
                with wave.open(str(path),'wb') as w:
                    w.setparams((1,2,16000,0,'NONE','not compressed'))
                    w.writeframes(samples.tobytes())
            cases.append(dict(r,id=key,scene=scene,snrDb=6 if scene=='presto' else None,offset=offset,
                              audioFile=path.name,audioSha256=sha(path)))
    distinct=len({c['audioSha256'] for c in cases})
    print(len(cases),'cases',distinct,'distinct WAVs')
    require(distinct==len(cases),'a repeated file requires review before decoding')
    (folder/'restaurant.json').write_text(json.dumps(dict(prestoSha256=HASH,cases=cases),
        ensure_ascii=False,indent=2)+'\n',encoding='utf8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--folder',type=Path,required=True)
    p.add_argument('--restaurant',type=Path,required=True)
    a=p.parse_args()
    build(a.folder,a.restaurant)
