"""Compile the pre-guard decision code in isolation and check every paired baseline result."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT/'docs/experiments/queue-guard'
SOURCE = 'app/src/main/java/com/echoguard/app/core/'
ORIGINAL = '6254cf4'
FILES = ['domain/'+name+'.kt' for name in ('HotwordModels','QueueNumberMatcher','PinyinFuzzyMatcher',
    'NoiseReviewPolicy','DialectReviewPolicy','QueueCallReview','NoiseReviewPipeline')] + ['audio/NoiseReviewFilter.kt','audio/SpectralVoiceEnhancer.kt']
ENTRY = r'''import com.echoguard.app.core.domain.*
import java.util.Base64

fun main() {
    System.`in`.bufferedReader(Charsets.UTF_8).forEachLine { line ->
        val (keyword, encoded) = line.split('\t', limit = 2)
        val fields = encoded.split('\t').map { String(Base64.getDecoder().decode(it), Charsets.UTF_8) }
        val task = WatchTask("trial", keyword, TaskCategory.QUEUE_NUMBER, createdAtMs = 0, expiresAtMs = null)
        val tasks = listOf(task)
        val primary = fields[0]
        val main = QueueNumberMatcher.match(primary, task)
        if (main != null) {
            println((if (main.level == MatchLevel.HIGH_CONFIDENCE) "AUTO" else "REVIEW") + ",main")
        } else if (DialectReviewPolicy.choose(primary, fields[1], tasks, 0) != null) {
            println("REVIEW,dialect")
        } else {
            val pcm = ShortArray(1600)
            val candidate = NoiseReviewPipeline.run(primary, pcm, tasks, 0, { fields[2] },
                { if (it === pcm) fields[3].lines() else fields[4].lines() },
                { if (it === pcm) fields[5] else fields[6] })
            println(if (candidate.match == null) "MISS,none" else "REVIEW," + candidate.path)
        }
    }
}
'''


def encode(v):
    if isinstance(v, list):
        v = '\n'.join(v)
    return base64.b64encode(v.encode('utf8')).decode()


def verify(tmp, source):
    cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home()/'.gradle'))
    lib = next(cache.glob('wrapper/dists/gradle-8.9-bin/*/gradle-8.9/lib'))
    std = next(lib.glob('kotlin-stdlib-[0-9]*.jar'))
    pin = next(cache.glob('caches/modules-2/files-2.1/com.belerweb/pinyin4j/2.5.1/*/pinyin4j-2.5.1.jar'))
    java = str(Path(os.environ['JAVA_HOME'])/'bin/java') if 'JAVA_HOME' in os.environ else 'java'
    cp = os.pathsep.join(map(str,(std,pin)))
    hashes = {}
    for file in FILES:
        path = SOURCE+file
        data = (source/path).read_bytes() if source else subprocess.check_output(
            ['git','show',ORIGINAL+':'+path],cwd=ROOT)
        (tmp/Path(file).name).write_bytes(data)
        hashes[file] = hashlib.sha256(data.replace(b'\r\n',b'\n')).hexdigest()
    # Compose's marker annotation is not needed for the standalone JVM calculation.
    (tmp/'Immutable.kt').write_text('package androidx.compose.runtime\nannotation class Immutable\n',encoding='utf8')
    (tmp/'Original.kt').write_text(ENTRY,encoding='utf8')
    subprocess.run([java,'-Dfile.encoding=UTF-8','-cp',str(lib/'*'),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
        '-no-stdlib','-no-reflect','-cp',cp,'-d','baseline.jar',*sorted(p.name for p in tmp.glob('*.kt'))],
        cwd=tmp,check=True)
    total = 0
    for group,obs in [('old','dev'),('extra','dev'),('unseen','unseen')]:
        observations = {r['id']: r for r in json.loads((DATA/(obs+'.json')).read_text(encoding='utf8'))['rows']}
        results = json.loads((DATA/(group+'-score.json')).read_text(encoding='utf8'))['rows']
        lines = []
        for r in results:
            raw = observations[r['id']]
            lines.append('\t'.join([r['target']] + [encode(raw[k]) for k in
                ['main','dialect','clean','nb','nbClean','fixed','fixedClean']]))
        calculated = subprocess.run([java,'-Dfile.encoding=UTF-8','-cp','baseline.jar'+os.pathsep+cp,'OriginalKt'],
            cwd=tmp,input='\n'.join(lines)+'\n',text=True,capture_output=True,encoding='utf8',check=True)
        pairs = list(zip(results,calculated.stdout.splitlines(),strict=True))
        for r,actual in pairs:
            prior = r['baseline']
            if actual != prior['result']+','+prior['path']:
                raise ValueError((r['id'],prior,actual))
        print(group,len(pairs),'identical decisions and paths')
        total += len(pairs)
    return {'revision':ORIGINAL,'sourcesSha256Lf':hashes,'identical':total}


if __name__=='__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--source',type=Path,help='Optional extracted root of revision 6254cf4')
    p.add_argument('--report',type=Path)
    args = p.parse_args()
    with tempfile.TemporaryDirectory(dir=ROOT/'app/build') as folder:
        result = verify(Path(folder),args.source)
    if args.report:
        args.report.write_text(json.dumps(result,indent=2)+'\n',encoding='utf8')
