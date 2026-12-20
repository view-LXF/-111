"""Build a local three-role field-study kit. The recorder receives neither labels nor utterances."""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil

HERE = Path(__file__).resolve().parent
SOURCE = HERE.parent/'field-trials.py'
SPEC = importlib.util.spec_from_file_location('trials', SOURCE)
TRIALS = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(TRIALS)


def inline(name):
    return (HERE/name).read_text(encoding='utf8')


def render(where, name, page, data):
    markup = inline('base.html')
    payload = json.dumps(data, ensure_ascii=False, separators=(',',':')).replace('<','\\u003c')
    script = inline('common.js') + '\n' + inline(page+'.js')
    for token, value in {'PAGE':page,'TITLE':name,'DATA':payload,
                         'CSS':inline('base.css'),'SCRIPT':script}.items():
        markup = markup.replace('@@'+token+'@@', value)
    (where/(name+'.html')).write_text(markup, encoding='utf8', newline='\n')


def prepare(folder, letters=None):
    folder.mkdir(exist_ok=True,parents=True)
    if any(folder.iterdir()):
        raise SystemExit('Choose a new empty folder to preserve existing study records.')
    trials = list(TRIALS.plan(letters))
    scenes = TRIALS.LETTER_SCENES if letters else TRIALS.SCENES
    common = dict(meta=[m for m,_,_ in trials], columns=TRIALS.COLUMNS,
                  outcomes=TRIALS.OUTCOMES,scenes=scenes)
    common['version'] = hashlib.sha256(json.dumps(common,sort_keys=True).encode()).hexdigest()[:16]
    render(folder, '01 现场记录', 'record', common)
    render(folder, '02 播报稿', 'speak', dict(scenes=scenes, lines=[m[:3]+[script] for m,script,_ in trials]))
    render(folder, '03 配对评分', 'score', dict(common, labels=[truth for _,_,truth in trials], letters=letters))
    TRIALS.prepare(folder/'备用表格', letters)
    shutil.copyfile(SOURCE,folder/'field-trials.py')
    shutil.copyfile(HERE/('LETTERS.md' if letters else 'README.md'), folder/'使用说明.md')
    if not letters:
        shutil.copyfile(HERE/'LETTERS.md', folder/'LETTERS.md')
    print('Generated',len(trials),'blind record rows and separate reading and scoring sheets')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--folder',required=True,type=Path)
    parser.add_argument('--letters', choices=TRIALS.SPEAKERS, help='One speaker, separate 16-clip diagnostic')
    args = parser.parse_args()
    prepare(args.folder, args.letters)
