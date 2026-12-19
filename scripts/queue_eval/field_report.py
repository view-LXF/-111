"""Build an offline, inspectable smartphone report and two UTF-8 CSV files from reviewed evidence."""
import argparse
import csv
import json
from pathlib import Path
from report import DATA, read, check, indexed
import android_score
import nearfield
import platforms
import emulator
import paired_robustness

HERE = Path(__file__).resolve().parent
BASE = DATA.parent
KIND = dict(positive='叫对号码',near='相邻号码',prefix='不同字母',bare='少了字母',longer='更长号码',
            amount='数量',window='窗口编号')
SCENE = dict(quiet='原始合成',pcafe='食堂 8 dB',pstation='车站 4 dB')
LABEL = dict(control_a38='清晰 A38',control_a380='A380',control_b38='B38',control_38='纯数字 38',a38_noisy='带噪 A38')
DOCS = ['01-项目计划书','02-设计与创新性分析报告','03-技术研究报告','04-开发文档','05-测试文档']
MATERIALS = {
    '听界-国赛-arm64.apk': ('安装听界','ARM64 调试版，独立包名'),
    '听界-操作演示.mp4': ('操作演示','MP4，应用实录和合成讲解'),
    '模拟取餐单-A38.png': ('模拟取餐单','PNG，用系统相册分享给听界'),
    '现场试用.html': ('现场试用表','8 分钟访谈与操作，初始为空'),
    '现场试用主持人手册.md': ('主持人手册','观察、同意、备份与同人复测'),
    '试用现场用纸.pdf': ('试用现场用纸','A4 单面打印，主持人与参与者分开'),
    '听界-现场答辩.pptx': ('答辩演示文稿','PPTX，含讲解和数据依据'),
    '真人对照工具.zip': ('真人播报对照','144 句配对工具，尚无受试者结果'),
    '叫号实验报告.html': ('桌面叫号实验','493 条记录，可试听合成原句'),
    '听界-源码与模型.zip': ('源码与模型','ZIP，含构建与复核说明'),
    '听界-累计修改.patch': ('累计修改','相对 71f03d1 的 Git 补丁'),
    '提交与复现指南.md': ('提交与复现指南','哪些材料要分开，怎样本地检查'),
}
BUNDLE = [*MATERIALS, *['参赛文档/'+d+'.docx' for d in DOCS]]


def dump_csv(dest,rows):
    with dest.open('w',encoding='utf-8-sig',newline='') as stream:
        out=csv.DictWriter(stream,fieldnames=list(rows[0]))
        out.writeheader()
        for row in rows:
            check(all(not isinstance(v,str) or not v.startswith(('=','+','-','@','\t','\r','\n'))
                      for v in row.values()), 'Invalid CSV cell')
            out.writerow(row)


def gather():
    tab=read(BASE/'android-pairs/holdout.json')
    air=read(BASE/'android-pairs/air.json')
    android_score.audit(tab)
    nearfield.audit(air)
    check(tab['device']==air['device'] and tab['complete'],'Android data')
    check(platforms.summary(tab)==read(BASE/'android-pairs/platforms.json'),'Platform discrepancy')
    source=indexed(read(DATA/'holdout.json')['cases'])
    desktop=indexed(read(DATA/'unseen-score.json')['rows'])
    table=[]
    for c in tab['rows']:
        s=source[c['id']]
        check(s['audioSha256']==c['wavSha256'],'Synthetic input mismatch')
        row=dict(id=c['id'],target=c['target'],scene=c['scene'],kind=c['kind'],line=s['line'],voice=s['voice'],
                 source_ms=c['input_ms'],sha256=c['wavSha256'])
        for arm in ('baseline','guard'):
            for key in ('decision','path','stream','stream_ms','review_ms','total_ms','pss_kib','active','frames'):
                row[arm+'_'+key]=c[arm][key]
        row['windows_guard']=desktop[c['id']]['guard']['result']
        table.append(row)
    sim=read(BASE/'emulator/results.json')
    emulator.audit(sim)
    check(len(table)==324 and len(air['rows'])==20,'Wrong trial count')
    sensitivity=paired_robustness.calculate()
    check(sensitivity==read(BASE/'paired-robustness/summary.json'),'Sensitivity data mismatch')
    studies=[]
    for label,path in [('同一批 324 条',DATA/'unseen-score.json'),
                       ('餐厅 672 条',BASE/'restaurant/score.json'),
                       ('更换合成器 576 条',BASE/'roles/frozen-score.json')]:
        arr=read(path)['rows']
        pair=[]
        for positive in (True,False):
            sub=[v for v in arr if v['positive']==positive]
            pair.append([sum(v[k]['result']!='MISS' for v in sub) for k in ('baseline','guard')]+[len(sub)])
        studies.append([label,*pair])
    return dict(studies=studies,pairs=table,air=air['rows'],device=tab['device'],metrics=tab['performance'],kinds=KIND,
                scenes=SCENE,clips=LABEL,emulator=sim,sensitivity=sensitivity)


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--folder',type=Path,required=True)
    p.add_argument('--distribution',action='store_true',help='Add links to the local full submission kit')
    p.add_argument('--check-files',action='store_true')
    a=p.parse_args()
    root=a.folder
    root.mkdir(parents=True,exist_ok=True)
    info=gather()
    dump_csv(root/'真机324对.csv',info['pairs'])
    dump_csv(root/'外放20次.csv',info['air'])
    if a.distribution and a.check_files:
        for f in BUNDLE:
            check((root/f).is_file() and (root/f).stat().st_size>0,'Missing '+f)
    info['bundle']=BUNDLE if a.distribution else []
    info['materials']=MATERIALS if a.distribution else {}
    raw=json.dumps(info,ensure_ascii=False,separators=(',',':')).replace('<',r'\u003c').replace('>',r'\u003e')
    template=(HERE/'field_report.html').read_text('utf8')
    check(template.count('__ECHO_TRIALS__')==1,'Template')
    out=root/'从这里开始.html'
    out.write_text(template.replace('__ECHO_TRIALS__',raw),'utf8')
    print(out,out.stat().st_size)


if __name__=='__main__':
    main()
