"""Checks for version matching, order reversal, deduplication and release fields."""
from collections import Counter
from copy import deepcopy
import unittest

import phone_repeat as repeat
import paired_phone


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

    def test_reverse_is_first_of_every_format_for_both_voices(self):
        groups = {}
        for i, case in enumerate(paired_phone.manifest('holdout')):
            groups.setdefault((case['voice'], repeat.target_format(case['target'])), (i, case['target']))
        self.assertEqual(tuple(groups.values()), paired_phone.ORDER_PROBE)
        order = paired_phone.schedule('reverse')
        self.assertEqual(Counter(x.strict for x in order), {False: 6, True: 6})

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


if __name__ == '__main__':
    unittest.main()
