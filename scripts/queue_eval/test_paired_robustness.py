"""Synthetic pairs only. No Android, audio, or model dependencies."""
import unittest

import paired_robustness as audit


def fixture():
    # Only the first target changes, simultaneously across all three scenes.
    cases, rows = [], []
    for number in range(36):
        for kind in ('positive', 'near', 'window'):
            base = f'{number:02d}_{kind}'
            for scene in ('quiet', 'pcafe', 'pstation'):
                i = len(rows)
                common = dict(target=str(number), kind=kind, scene=scene, id=base + '_' + scene)
                cases.append(dict(**common, base=base, voice=audit.VOICES[number // 18],
                                  line=base, rate=1, audioSha256=f'{i:064x}'))
                off = 'AUTO' if number == 0 and kind == 'near' else 'MISS'
                on = 'REVIEW' if number == 0 and kind == 'positive' else 'MISS'
                rows.append(dict(**common, i=i, suite='holdout', wavSha256=f'{i:064x}',
                                 positive=kind == 'positive', baseline={'decision': off},
                                 guard={'decision': on}))
    groups = {
        'all/positive': dict(n=108, transition={'MISS>MISS': 105, 'MISS>REVIEW': 3},
                             baseline=dict(AUTO=0, REVIEW=0, MISS=108),
                             guard=dict(AUTO=0, REVIEW=3, MISS=105),
                             added=[r['id'] for r in rows[:3]], lost=[]),
        'all/negative': dict(n=216, transition={'MISS>MISS': 213, 'AUTO>MISS': 3},
                             baseline=dict(AUTO=3, REVIEW=0, MISS=213),
                             guard=dict(AUTO=0, REVIEW=0, MISS=216),
                             added=[], lost=[r['id'] for r in rows[3:6]]),
    }
    return (dict(stage='holdout', complete=True, device={'device': 'phone'}, rows=rows,
                 groups=groups), dict(cases=cases))


class TargetResampling(unittest.TestCase):
    def test_remove_the_only_changing_target(self):
        metrics = audit.analyze(*fixture())['metrics']
        true, false = metrics['truePrompt'], metrics['falsePrompt']
        self.assertEqual((true['n'], true['deltaCount'], true['added']), (108, 3, 3))
        self.assertEqual((false['n'], false['deltaCount'], false['lost']), (216, -3, 3))
        self.assertEqual(true['leaveOneOutPpMinMax'], [0, round(300 / 105, 6)])
        self.assertEqual(false['leaveOneOutPpMinMax'], [round(-300 / 210, 6), 0])
        self.assertEqual(metrics['trueAuto']['deltaCount'], 0)
        self.assertEqual(metrics['falseAuto'], false)
        self.assertEqual(true['resampledCountP025P975'], [0, 9])
        self.assertEqual(false['resampledCountP025P975'], [-9, 0])

    def test_draws_keep_voices_and_all_outcomes_together(self):
        strata = [[(3, -6, 0, -3), (0, 0, 0, 0)], [(0, 0, 1, 0)]]
        sample = audit.resample(strata, 100, 7)
        self.assertEqual(sample, audit.resample(strata, 100, 7))
        self.assertEqual(set(sample['truePrompt']), {0, 3, 6})
        self.assertEqual(sample['trueAuto'], [1] * 100)
        self.assertEqual(sample['falsePrompt'], [-2 * x for x in sample['truePrompt']])
        self.assertEqual(sample['falseAuto'], [-x for x in sample['truePrompt']])

    def test_downgrade_is_only_an_auto_loss(self):
        row = dict(positive=True, baseline={'decision': 'AUTO'}, guard={'decision': 'REVIEW'})
        self.assertEqual(audit.paired_counts([row], *audit.METRICS['truePrompt'])['lost'], 0)
        self.assertEqual(audit.paired_counts([row], *audit.METRICS['trueAuto'])['lost'], 1)

    def test_reject_incomplete_or_inconsistent_pairs(self):
        for field, value in [('i', False), ('target', 'other'), ('positive', 1), ('scene', 'pcafe'),
                             ('id', 'duplicate'), ('wavSha256', '0' * 63 + '1'),
                             ('baseline', {'decision': 'UNKNOWN'}), ('guard', {})]:
            with self.subTest(field=field):
                doc, manifest = fixture()
                doc['rows'][0][field] = value
                with self.assertRaises(ValueError):
                    audit.blocks(doc, manifest)
        doc, manifest = fixture()
        doc['rows'].pop()
        with self.assertRaisesRegex(ValueError, '324'):
            audit.blocks(doc, manifest)

    def test_reject_bad_source_grouping_and_stale_totals(self):
        doc, manifest = fixture()
        manifest['cases'][0]['line'] = 'other'
        with self.assertRaisesRegex(ValueError, 'variants'):
            audit.blocks(doc, manifest)
        doc, manifest = fixture()
        for case in manifest['cases'][:9]:
            case['voice'] = audit.VOICES[1]
        with self.assertRaisesRegex(ValueError, '18 per voice'):
            audit.blocks(doc, manifest)
        doc, manifest = fixture()
        doc['groups']['all/negative']['lost'].pop()
        with self.assertRaisesRegex(ValueError, 'totals'):
            audit.blocks(doc, manifest)


if __name__ == '__main__':
    unittest.main()
