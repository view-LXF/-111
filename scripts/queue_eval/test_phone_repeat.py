"""Checks for version matching, order reversal, deduplication and release fields."""
from collections import Counter
from copy import deepcopy
import csv
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import phone_repeat as repeat
import paired_phone
import repeat_report


class PhoneReplication(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.history = repeat.read(repeat.PREVIOUS)

    def test_changes_include_review_upgrades_and_timeout_recovery(self):
        base = self.history['rows']
        self.assertEqual(repeat.compare_versions(base, base)['baseline']['changes'], [])
        changed = deepcopy(base)
        review = next(r for r in changed if r['guard']['decision'] == 'REVIEW')
        timeout = next(r for r in changed if r['baseline']['path'] == 'timeout')
        review['guard']['decision'] = 'AUTO'
        timeout['baseline']['path'] = 'none'
        changes = repeat.compare_versions(base, changed)
        self.assertEqual(changes['guard']['positive']['REVIEW>AUTO'], 1)
        self.assertEqual(changes['baseline']['changes'][0]['oldPath'], 'timeout')
        for field in ('target', 'id', 'wavSha256', 'kind', 'scene', 'positive', 'input_ms'):
            with self.subTest(field=field):
                modified = dict(base[0], **{field: None})
                with self.assertRaises(ValueError):
                    repeat.compare_versions(base, [modified, *base[1:]])

    def test_history_order_imbalance_and_cue_only_events(self):
        old = self.history['rows']
        report = repeat.stratify(old)
        self.assertEqual(report['digits']['firstArmByTarget'], {'guard': 12})
        self.assertEqual(report['letter2']['firstArmByTarget'], {'baseline': 16})
        self.assertEqual(len(report['letter2']['positive']['added']), 6)
        self.assertEqual(len(report['letter2']['positive']['lost']), 6)
        for arm in ('baseline', 'guard'):
            self.assertEqual(sum(x[arm]['cueOnly'] for x in repeat.profile(old).values()), 1)

    def test_source_duplicates_keep_the_first_record_for_the_same_task_only(self):
        # Deliberately different synthetic outcomes, never written to an evidence file.
        def entry(name, result):
            return dict(id=name, wavSha256='fixture', target='X33', positive=True, kind='test',
                        baseline={'decision': 'MISS'}, guard={'decision': result})
        a, b = entry('first', 'MISS'), entry('second', 'REVIEW')
        first, duplicates = repeat.deduplicate([a, b])
        self.assertEqual(first, [a])
        self.assertEqual(duplicates[0]['changed'], ['guard'])
        with self.assertRaises(ValueError):
            repeat.deduplicate([a, dict(b, target='X32')])

    def test_file_duration_and_frames_must_match_recorded_wav_samples(self):
        tables = [repeat.read(repeat.OUT / (key + '.json')) for key in (*repeat.STAGES, 'resources')]
        dev = {r['id']: r for r in tables[1]['rows']}
        # This duplicate would still satisfy the 4200 ms padding and rounded frame bounds.
        duplicate = dev['hn_k_d05']
        duplicate['input_ms'] += 1
        duplicate['audio_ms'] += 1
        with self.assertRaisesRegex(ValueError, 'hn_k_d05'):
            repeat.analyze(*tables)
        duplicate['input_ms'] -= 1
        duplicate['audio_ms'] -= 1
        # Exactly 8000 ms including padding. There is no sub-millisecond tail.
        for arm in repeat.ARMS:
            dev['diag_b26'][arm]['frames'] += 1
        with self.assertRaisesRegex(ValueError, 'diag_b26'):
            repeat.analyze(*tables)

    def test_reverse_is_first_of_every_format_for_both_voices(self):
        groups = {}
        for i, case in enumerate(paired_phone.manifest('holdout')):
            groups.setdefault((case['voice'], repeat.target_format(case['target'])), (i, case['target']))
        self.assertEqual(tuple(groups.values()), paired_phone.ORDER_PROBE)
        order = paired_phone.schedule('reverse')
        self.assertEqual(Counter(x.strict for x in order), {False: 6, True: 6})

    def test_previous_result_follows_audio_and_task_not_position(self):
        history = self.history['rows']
        selected = [history[270], history[0]]
        rows = list(repeat_report.pairs(dict(rows=selected), self.history))
        for before, row in zip(selected, rows, strict=True):
            self.assertEqual(row['wavSha256'], before['wavSha256'])
            for arm in repeat.ARMS:
                self.assertEqual(row[arm+'_previous_decision'], before[arm]['decision'])
                self.assertEqual(row[arm+'_previous_total_ms'], before[arm]['total_ms'])
        with self.assertRaises(ValueError):
            list(repeat_report.pairs(dict(rows=[dict(selected[0], target='A38')]), self.history))

    def test_report_exports_plain_cells_and_escaped_html_only(self):
        with TemporaryDirectory() as temp:
            dest = Path(temp)
            output = dest/'export.csv'
            for bad in (' =1+2', '+1', '-2', '@a', '\ttext', '\rtext', '\ntext', {'private': True}):
                with self.subTest(bad=bad), self.assertRaises(ValueError):
                    repeat_report.dump_csv(output, [dict(value=bad)])
            self.assertFalse(output.exists())
            row = dict(value='</script><b>合成 & 语句</b>', level=-49.5, offset=-1)
            repeat_report.render(dest, {'rows': {name: [row] for name in repeat_report.FILES}})
            page = (dest/'真机复测.html').read_text('utf8')
            self.assertNotIn(row['value'], page)
            self.assertIn(r'\u003c/script\u003e', page)
            for name in repeat_report.FILES.values():
                with (dest/name).open(encoding='utf-8-sig', newline='') as source:
                    self.assertEqual(list(csv.DictReader(source)), [{k: str(v) for k,v in row.items()}])

    def test_resource_binding_refuses_missing_duplicate_or_private_fields(self):
        runs = self.history['runs'][:2]
        blocks = [dict(privateLogSha256=r['privateLogSha256'], uid_rx_bytes=0, uid_tx_bytes=1,
                       process_cpu_ms=22,wall_duration_ms=21,end_pss_kib=10) for r in runs]
        result = repeat.resource_summary(blocks, runs)
        self.assertEqual((result['decisions'], result['receivedBytes'], result['sentBytes']), (162, 0, 2))
        for bad in (blocks[:1], blocks[::-1], [blocks[0], blocks[0]],
                    [dict(blocks[0], uid_tx_bytes=None), blocks[1]],
                    [dict(blocks[0], host_time='private'), blocks[1]]):
            with self.assertRaises(ValueError):
                repeat.resource_summary(bad, runs)

    def test_process_window_must_cover_the_sequential_files_and_model_init(self):
        sample = self.history
        measurements = []
        for run in sample['runs']:
            block = sample['rows'][run['start']:run['start'] + run['count']]
            total = run['init_ms'] + sum(row[run['policy']]['total_ms'] for row in block)
            measurements.append(dict(wall_duration_ms=total))
        repeat.check_windows(sample, measurements)
        measurements[3]['wall_duration_ms'] -= 1
        with self.assertRaises(ValueError):
            repeat.check_windows(sample, measurements)

    def test_timeout_sensitivity_excludes_a_pair_once_even_if_both_arms_time_out(self):
        samples = deepcopy(self.history['rows'][:9])
        samples[1]['baseline']['path'] = 'timeout'
        samples[4]['guard']['path'] = 'timeout'
        for arm in repeat.ARMS:
            samples[8][arm]['path'] = 'timeout'
        before = deepcopy(samples)
        result = repeat.within_budget(samples)
        self.assertEqual(result['omitted'], [samples[i]['id'] for i in (1, 4, 8)])
        self.assertEqual(result['retained'], repeat.profile([samples[i] for i in (0, 2, 3, 5, 6, 7)]))
        self.assertEqual(samples, before)


if __name__ == '__main__':
    unittest.main()
