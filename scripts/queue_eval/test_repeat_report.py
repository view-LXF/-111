"""Offline checks for the phone report's paired evidence and interactive filters."""
import csv
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import unittest

import repeat_report as report


class RepeatReport(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        directory = TemporaryDirectory()
        cls.addClassCleanup(directory.cleanup)
        cls.page = report.render(Path(directory.name), report.gather(report.repeat.OUT))

    def test_previous_cue_counts_follow_the_correct_round(self):
        for group, sample, arm, expected in (
                ('holdout', 'v2_14_positive_quiet', 'baseline', (True, False)),
                ('holdout', 'v2_01_positive_pcafe', 'baseline', (False, True)),
                ('reverse', 'v2_01_positive_pcafe', 'baseline', (True, True))):
            with self.subTest(group=group, sample=sample):
                with (self.page.parent / report.FILES[group]).open(encoding='utf-8-sig', newline='') as stream:
                    row = next(r for r in csv.DictReader(stream) if r['id'] == sample)
                for suffix, only_cue in zip(('_previous_', '_'), expected):
                    key = arm + suffix
                    counts = [int(row[key + field]) for field in ('cues', 'high', 'review')]
                    self.assertEqual(counts[0] > 0 and counts[1:] == [0, 0], only_cue)
                    if only_cue:
                        self.assertEqual(row[key + 'decision'], 'AUTO')

    @unittest.skipUnless(shutil.which('node'), 'Node.js is optional for the HTML filter test')
    def test_offline_filters_separate_main_and_development_pairs(self):
        # Run the generated inline script with only the DOM methods used by the page.
        source = r"""
const assert = require('node:assert/strict');
const html = require('node:fs').readFileSync(process.argv[2], 'utf8');
const elements = new Map([...html.matchAll(/ id="(\w+)"/g)].map(m =>
  [m[1], {value:'', children:[], add(){}, append(){}}]));
elements.get('data').textContent = html.split('id="data">')[1].split('</script>')[0];
elements.get('filter').value = 'all';
const document = {getElementById:id=>elements.get(id), querySelectorAll:()=>[],
                  createElement:()=>({setAttribute(){}, append(){}})};
function Option() {}
"""
        script = self.page.read_text('utf8').split('<script>')[1].split('</script>')[0]
        checks = r"""
for(const [filter, count] of Object.entries({all:324,added:22,lost:6,miss:27,removed:42,false:0,
                                            changed:10,strictChanged:2,offChanged:8,path:3,timeout:2,reverse:54})) {
  reset(filter);
  assert.equal(subset.length, count, filter);
}
reset('cue');
assert.deepEqual(subset.map(r=>r.id), ['v2_01_positive_pcafe']);
reset('previousCue');
assert.deepEqual(subset.map(r=>r.id), ['v2_01_positive_pcafe','v2_14_positive_quiet']);
showDetail(subset[1]);
assert.match($('detail').innerHTML, /上轮 · 关<\/td><td>自动<\/td><td>仅先导唤醒/);
assert.match($('detail').innerHTML, /本轮 · 关<\/td><td>自动<\/td><td>流式命中/);
const checkLate = (source, policy, count) => {
  $('lateSource').value = source;
  $('latePolicy').value = policy;
  $('latePolicy').onchange();
  const table = $('lateCases').innerHTML;
  assert.equal((table.match(/<tr>/g)||[]).length, count+1);
  return table;
};
$('jumpLate').onclick();
assert.equal($('devTimeouts').open, true);
assert.match(checkLate('', '', 12), /builtin_a38_noisy/);
assert.match(checkLate('legacy', '', 2), /neg_builtin_b24/);
assert.match(checkLate('extra', '', 10), /new_22_noise8/);
assert.match(checkLate('', 'both', 6), /new_01_noise8/);
assert.match(checkLate('', 'baseline', 3), /new_00_noise8/);
assert.match(checkLate('', 'guard', 3), /new_08_noise8/);
assert.doesNotMatch(checkLate('legacy', 'both', 0), /new_01_noise8/);
$('lateKind').value='positive';
checkLate('', '', 4);
$('lateKind').value='negative';
checkLate('', '', 8);
"""
        result = subprocess.run(['node', '-', str(self.page)], input=source + script + checks,
                                text=True, encoding='utf8', capture_output=True, timeout=60)
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == '__main__':
    unittest.main()
