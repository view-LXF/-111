"""Create the pinned cross-voice challenge. Does not import any recognition code."""
from array import array
import argparse
import csv
import hashlib
import json
import math
from pathlib import Path
import shutil
import subprocess
import sys
import wave

ROOT = Path(__file__).resolve().parents[2]
VOICES = ('Microsoft Yaoyao', 'Microsoft Kangkang')
TARGETS = (
    ('A73','B62','C34','D86','F42','K57','L08','H95','A317','B064','C142','D509','42','68','706','291','3948','5821'),
    ('A46','B91','C52','D74','F69','K84','L06','H57','A406','B025','C153','D837','51','96','803','427','6139','2584'),
)
LETTERS = {'A':'爱','B':'比','C':'西','D':'弟','F':'艾弗','H':'艾尺','K':'凯','L':'艾尔'}
TAILS = ['号顾客请来取餐','号到前台拿餐','号请到服务台领取物品','号顾客请到自提区取件']
NOISE = {
    'pcafe': ('074df3168451c0ca58d467055989045f9a850d6ac82afc0a0828a8c54fb09d16', 8),
    'pstation': ('7691a1b343c17246b06ed7027c70ff643dd3dd38b8c0d1a65fbc1105ebf437e9', 4)
}


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def spoken(code, tens):
    letters = ''.join(LETTERS[c] for c in code if c.isalpha())
    digits = ''.join('零一二三四五六七八九'[int(c)] for c in code if c.isdigit())
    if tens and len(digits)==2 and digits[0]!='零':
        digits = digits[0] + '十' + (digits[1] if digits[1]!='零' else '')
    return letters+digits


def plan():
    for v, targets in enumerate(TARGETS):
        for i,target in enumerate(targets):
            tail=TAILS[(i+v)%len(TAILS)]
            near=target[:-1]+str((int(target[-1])+1)%10)
            if i < 4:
                confuser=('B' if target[0]=='A' else 'A')+target[1:]
                kind='prefix'
            elif i < 8:
                confuser=target[1:]
                kind='bare'
            elif i < 12:
                confuser=target+'0'
                kind='longer'
            elif i < 15:
                confuser=target
                kind='window'
            else:
                confuser=target
                kind='amount'
            rate=(0.92,1.,1.08)[(i+v)%3]
            for label,code in [('positive',target),('near',near),(kind,confuser)]:
                phrase=spoken(code, i%2==0)
                line='请'+phrase+tail
                if label=='window':
                    line='请到'+phrase+'号窗口咨询'
                if label=='amount':
                    line='本次活动共有'+phrase+'人参加'
                yield dict(base=f'v{v+1}_{i+1:02d}_{label}',target=target,kind=label,
                           voice=VOICES[v],rate=rate,line=line)


def read(path):
    with wave.open(str(path)) as w:
        require(w.getparams()[:3]==(1,2,16000),str(path))
        return array('h',w.readframes(w.getnframes()))


def mix(x, noise, db, offset):
    # Measured over first through last active sample, inclusive. Both sources get the same headroom gain.
    active=[i for i,a in enumerate(x) if abs(a)>160]
    start,end=active[0],active[-1]+1
    n=noise[offset:offset+len(x)]
    require(len(n)==len(x),'noise interval exceeds file')
    gain=math.sqrt(sum(a*a for a in x[start:end])/sum(b*b for b in n[start:end])/10**(db/10))
    samples=[a+b*gain for a,b in zip(x,n)]
    headroom=min(1.,32000/max(map(abs,samples)))
    return array('h',(round(a*headroom) for a in samples))


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def build(folder, source, clean=None):
    require(sys.byteorder=='little','little endian required')
    folder=folder.resolve()
    folder.mkdir(parents=True,exist_ok=False)
    script=Path(__file__).with_name('synthesize.ps1').resolve()
    sounds={}
    for name,(checksum,_) in NOISE.items():
        path=source/(name+'.wav')
        require(sha(path)==checksum,'wrong DEMAND channel '+name)
        sounds[name]=read(path)
    rows=list(plan())
    previous={r['target'] for path in ('2026-12-12/phone-offline-113.json','queue-review/extra.json')
              for r in json.loads((ROOT/'docs/experiments'/path).read_text('utf8'))['cases']}
    targets={r['target'] for r in rows}
    require(len(rows)==108 and len(targets)==36 and previous.isdisjoint(targets),'target overlap')
    with (folder/'speech.csv').open('x',encoding='utf-8-sig',newline='') as file:
        writer=csv.DictWriter(file,['voice','line','rate','wav'])
        writer.writeheader()
        for r in rows:
            writer.writerow(dict(voice=r['voice'],line=r['line'],rate=r['rate'],wav=r['base']+'_quiet.wav'))
    if clean is None:
        subprocess.run(['powershell.exe','-NoProfile','-NonInteractive','-File',str(script),'speech.csv'],
                       cwd=folder,check=True)
    else:
        for r in rows:
            name=r['base']+'_quiet.wav'
            shutil.copyfile(clean/name,folder/name)
    cases=[]
    for i,r in enumerate(rows):
        speech=read(folder/(r['base']+'_quiet.wav'))
        require(8000 < len(speech) < 120000,r['base'])
        for scene in ('quiet','pcafe','pstation'):
            key=r['base']+'_'+scene
            offset=None
            db=None
            path=folder/(key+'.wav')
            if scene!='quiet':
                noise=sounds[scene]
                db=NOISE[scene][1]
                offset=((i*37777)+(314159 if scene=='pcafe' else 786433))%(len(noise)-len(speech))
                samples=mix(speech,noise,db,offset)
                with wave.open(str(path),'wb') as w:
                    w.setparams((1,2,16000,0,'NONE','not compressed'))
                    w.writeframes(samples.tobytes())
            cases.append(dict(r,id=key,scene=scene,snrDb=db,offset=offset,
                              audioFile=path.name,audioSha256=sha(path)))
    (folder/'holdout.json').write_text(json.dumps(dict(noise=NOISE,cases=cases),ensure_ascii=False,indent=2)+'\n',encoding='utf8')
    if clean is not None:
        frozen=ROOT/'docs/experiments/queue-guard/holdout.json'
        require(json.loads(frozen.read_text('utf8'))['cases']==cases, 'Did not reconstruct the original audio')
    print('Created',len(cases),'files',sha(folder/'holdout.json'))


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--source',type=Path,required=True)
    p.add_argument('--folder',type=Path,required=True)
    p.add_argument('--clean',type=Path,help='Use 108 existing clean WAVs and check all 324 against the original')
    args=p.parse_args()
    build(args.folder,args.source,args.clean)
