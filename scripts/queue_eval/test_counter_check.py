"""Counter-study checks use the recorded synthetic snapshots. They never open a microphone."""
import json
import shutil
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import counter_check as study


class CounterArchive(unittest.TestCase):
    def test_clips_and_target_pairs_are_different_units(self):
        expected = {'initial': (88, 168, 40, 84), 'followup': (90, 150, 30, 50), 'challenge': (114, 174, 54, 58)}
        study.verify_all()
        for group, counts in expected.items():
            scripts = {key: line for key, _, line in study.plan(group)}
            rows = list(study.trials(group))
            self.assertEqual((len(scripts), len(rows), sum(kind in {'call','go','turn'} for _,_,kind in rows),
                              len({(scripts[key], target) for key,target,_ in rows})), counts)
            self.assertEqual(len({(key,target) for key,target,_ in rows}), len(rows))
            self.assertEqual(set(scripts), {key for key,_,_ in rows})
            for key,target,kind in rows:
                if kind == 'different_letter':
                    self.assertNotEqual(key[-1], target[0])
                    self.assertEqual(key.split('_')[1], target[1:])

    def test_swapped_historical_revisions_are_rejected(self):
        with TemporaryDirectory() as temp:
            base = Path(temp)
            for name in ('manifest', 'observations', 'ac2159e'):
                shutil.copyfile(study.DATA/'initial'/(name+'.json'), base/(name+'.json'))
            shutil.copyfile(base/'ac2159e.json', base/'bd7644a.json')
            with self.assertRaisesRegex(ValueError, 'Changed revision'):
                study.verify(base,'initial',verbose=False)

    def test_decoder_mismatch_cannot_be_mistaken_for_policy_change(self):
        with TemporaryDirectory() as temp:
            base = Path(temp)
            src = study.DATA/'challenge'
            shutil.copyfile(src/'manifest.json', base/'manifest.json')
            for key, value, reason in [('workers',4,'sharding'),('modelHashes',{},'models'),('vocabulary',[],'vocabulary')]:
                data = study.read(src/'observations.json')
                data[key] = value
                (base/'observations.json').write_text(json.dumps(data), encoding='utf8')
                with self.assertRaisesRegex(ValueError, reason):
                    study.inputs(base, 'challenge')
