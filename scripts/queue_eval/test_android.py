"""Synthetic validation fixtures only. No device observations."""
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch
import unittest
import json

import android_score as scores
import paired_phone as runner
import nearfield as air
import emulator


class PairValidation(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        device = dict(model='fixture',api=35,abi='x86_64',device='emulator',apkSha256='0'*64)
        (self.folder/'device.json').write_text(json.dumps(device),'utf8')
        for arm in runner.schedule('holdout')[:2]:
            records=[dict(event='begin',battery='temperature: 290'),
                     dict(event='ready',package=runner.PACKAGE,mode='offline',suite=arm.suite,
                          strictQueue=arm.strict,letterReview=False,init_ms=15,pss_kib=52,**device)]
            for i,c in enumerate(runner.manifest(arm.suite)[:arm.size]):
                high=int(arm.strict and i==0)
                decision='AUTO' if high else 'MISS'
                records.append(dict(event='result',mode='offline',suite=arm.suite,i=i,id=c['id'],
                    strictQueue=arm.strict,letterReview=False,wavSha256=c['audioSha256'].lower(),
                    target=c['target'],decision=decision,stream=decision,path='none',
                    cues=0,high=high,review=0,frames=110,active=26,first_input_ms=3500 if high else -1,
                    input_ms=1300,audio_ms=5500,total_ms=6,stream_ms=5,review_ms=1,
                    pss_kib=22,max_frame_ms=3,primary='never publish',host_time='private'))
            records.extend([dict(event='instrument',text='INSTRUMENTATION_CODE: -1'),dict(event='end',battery='')])
            (self.folder/arm.file()).write_text('\n'.join(map(json.dumps,records)),'utf8')

    def test_pair_audit(self):
        data=scores.score(self.folder,'holdout',1)
        scores.audit(data)
        self.assertFalse(data['complete'])
        self.assertNotIn('never publish',json.dumps(data))
        self.assertNotIn('host_time',json.dumps(data))
        self.assertEqual(len(data['groups']['all/positive']['added']),1)
        self.assertEqual([29.0,None],data['runs'][0]['batteryC'])
        with self.assertRaises(FileNotFoundError):
            scores.score(self.folder,'holdout')
        for extra in (data,data['device'],data['runs'][0],data['rows'][0],data['rows'][1]['guard']):
            extra['host_time']='private'
            with self.assertRaises(ValueError):
                scores.audit(data)
            del extra['host_time']
        data['rows'][1]['guard']['decision']="AUTO"
        with self.assertRaises(ValueError):
            scores.audit(data)

    def test_pair_frame_count_requires_both_arms_and_rounding_rule(self):
        doc = scores.score(self.folder, 'holdout', 1)
        first = doc['rows'][0]
        for count1, count2 in ((109, 109), (110, 111), (112, 112)):
            with self.subTest(counts=(count1, count2)), self.assertRaises(ValueError):
                first['baseline']['frames'], first['guard']['frames'] = count1, count2
                scores.audit(doc)
        # A final fractional millisecond can occupy a separate 50 ms frame.
        first['baseline']['frames'] = first['guard']['frames'] = 111
        scores.audit(doc)
        first['positive'] = 1
        with self.assertRaises(ValueError):
            scores.audit(doc)

    def test_raw_rejects_bad_status_label_order_policy_and_digest(self):
        arm=runner.schedule('holdout')[1]
        path=self.folder/arm.file()
        original=path.read_text('utf8')
        for key,value in (('i',3),('letterReview',True),('strictQueue',False),('wavSha256','bad'),
                          ('id','z'),('target','z'),('total_ms',3),('decision','AUTO'),('path','bad')):
            with self.subTest(key=key):
                items=list(map(json.loads,original.splitlines()))
                items[3][key]=value
                path.write_text('\n'.join(map(json.dumps,items)),'utf8')
                with self.assertRaises((RuntimeError,ValueError)):
                    runner.validate(path,arm)
        path.write_text(original.replace('CODE: -1','CODE: 0'),'utf8')
        with self.assertRaises(ValueError):
            runner.validate(path,arm)

    def test_public_pair_rejects_bad_values_even_when_summary_recomputed(self):
        original = scores.score(self.folder, 'holdout', 1)
        for update in (
            dict(first_input_ms={'host_time': 'private'}),
            dict(first_input_ms=5501),
            dict(first_input_ms=True),
            dict(path='typo', decision='REVIEW'),
            dict(path='dialect', decision='REVIEW', review_ms=6001, total_ms=6006),
            dict(path='timeout'),
            dict(path='queue_retry', decision='REVIEW'),
            dict(path='queue_prefix', decision='REVIEW'),
            dict(review_ms=6050, total_ms=6055)
        ):
            with self.subTest(update=update):
                doc=json.loads(json.dumps(original))
                doc['rows'][0]['baseline'].update(update)
                doc.update(scores.summarize(doc['rows']))
                with self.assertRaises(ValueError):
                    scores.audit(doc)
        # The original protocol accepts a review completed exactly at the limit.
        row=original['rows'][0]['baseline']
        row.update(path='dialect',decision='REVIEW',review_ms=6000,total_ms=6005)
        original.update(scores.summarize(original['rows']))
        scores.audit(original)
        row.update(path='timeout',decision='MISS',review_ms=6001,total_ms=6006)
        original.update(scores.summarize(original['rows']))
        scores.audit(original)

    def test_android_metadata_and_emulator_are_allowlisted(self):
        data = scores.score(self.folder,'holdout',1)
        for mapping,key,value in ((data['device'],'model',{'serial':'private'}),
                                  (data['device'],'abi','x86_64/private'),
                                  (data['device'],'api',False),
                                  (data['runs'][0],'batteryC',[22,{'private':1}]),
                                  (data['runs'][0],'batteryC',[float('nan'),31])):
            with self.subTest(key=key):
                old=mapping[key]
                mapping[key]=value
                with self.assertRaises(ValueError):
                    scores.audit(data)
                mapping[key]=old
        doc=runner.read(runner.ROOT/'docs/experiments/emulator/results.json')
        for obj in (doc,doc['runs'][0],doc['runs'][0]['resources']):
            obj['host_time']='private'
            with self.assertRaises(ValueError):
                emulator.audit(doc)
            del obj['host_time']

    def test_air_summary_does_not_need_microphone(self):
        rows=[]
        for block,strict,clips in air.SCHEDULE:
            for i,clip in enumerate(clips):
                h=air.sha256((air.SAMPLES/(clip+'.wav')).read_bytes()).hexdigest()
                rows.append(dict(block=block,strict=strict,order=i,clip=clip,positive=clip in air.LABELS,
                    wavSha256=h,speaker_ms=2100,decision='MISS',stream='MISS',path='none',
                    capture_ms=7001,input_type=15,max_dbfs=-62,floor_dbfs=-64,clipped=0,cues=0,high=0,
                    review=0,total_ms=5,stream_ms=3,review_ms=2,first_input_ms=-1,pss_kib=123,
                    active=8,frames=140,max_frame_ms=1))
        doc=dict(device=air.read(self.folder/'device.json'),target='A38',uniqueSourceClips=5,
                 rows=rows,summary=air.summarize(rows))
        air.audit(doc)
        self.assertEqual(len(doc['summary']['baseline']['quietOrLowContrast']),10)
        for k,v in [('primary','private'),('clip','wrong'),('positive',False),('decision','AUTO'),
                    ('first_input_ms',{'private':1}),('input_type',{'private':1}),('max_dbfs',True),
                    ('speaker_ms',0),('active',141),('max_dbfs',2),('total_ms',55),('strict',True),('wavSha256','0'*64)]:
            with self.subTest(k=k):
                changed=json.loads(json.dumps(doc))
                changed['rows'][0][k]=v
                with self.assertRaises(ValueError):
                    air.audit(changed)
        altered=json.loads(json.dumps(doc))
        altered['rows'][0].update(path='mystery',decision='REVIEW')
        altered['summary']=air.summarize(altered['rows'])
        with self.assertRaises(ValueError):
            air.audit(altered)
        doc['summary']['baseline']['positive']['MISS']=0
        with self.assertRaises(ValueError):
            air.audit(doc)

    def test_plan(self):
        rows=runner.schedule('holdout')
        self.assertEqual([x.strict for x in rows],[False,True,True,False]*2)
        self.assertEqual(sum(x.size for x in rows),648)
        self.assertEqual(sum(x.size for x in runner.schedule('development')),338)

    def test_reverse_replays_one_full_target_per_voice_and_format(self):
        probe = runner.schedule('reverse')
        self.assertEqual(len(probe), 12)
        self.assertTrue({arm.file() for arm in probe}.isdisjoint(arm.file() for arm in runner.schedule('holdout')))
        self.assertEqual(len({arm.file() for arm in probe}), len(probe))
        cases = runner.manifest('holdout')
        seen = set()
        for first, second in zip(probe[::2], probe[1::2]):
            self.assertEqual(first.start, second.start)
            base = runner.schedule('holdout')[2 * (first.start // 81)]
            self.assertEqual([first.strict, second.strict], [not base.strict, base.strict])
            subset = cases[first.start:first.start + first.size]
            self.assertEqual((first.size,second.size), (9,9))
            self.assertEqual(len({c['target'] for c in subset}), 1)
            sample = subset[0]
            name = sample['target']
            seen.add((sample['voice'], 'digits' if name.isdigit() else len(name)))
        self.assertEqual(len(seen), 6)

    def simulate_playback(self, messages, proc, speaker, *, locked=False):
        phone = runner.phone
        plan = (dict(mode='locked_service', micConsent='true', schedule='10,31', durationSec='60')
                if locked else air.config(False))
        plan['count'] = '2'
        clips = [air.SAMPLES/(key+'.wav') for key in air.CLIPS[:2]]
        lines = ['INSTRUMENTATION_STATUS: data='+json.dumps(item)+'\n' for item in messages]
        proc.stdout = StringIO(''.join(lines)+'INSTRUMENTATION_CODE: -1\n')
        proc.wait.return_value = 0
        with patch.object(phone.subprocess, 'Popen', return_value=proc), \
                patch.object(phone, 'adb_check', return_value=''), patch.object(phone.time, 'sleep'), \
                patch.object(phone, 'play_wav', speaker), patch('builtins.print'):
            phone.run_instrument('never-called', None, runner.PACKAGE,
                                 self.folder/'fixture.jsonl', plan, clips, lock_screen=locked)
        return clips

    def test_repeated_play_signals_cannot_trigger_extra_audio(self):
        ready = dict(event='ready')
        play = dict(event='play', i=0)
        result = dict(event='result', i=0, strictQueue=False, decision='MISS')
        for invalid in (play, dict(play, i=True), dict(play, i=-1), dict(play, i='1'),
                        dict(event='lock_play', trial=1), dict(play, i=2)):
            with self.subTest(invalid=invalid):
                proc = Mock()
                speaker = Mock(return_value=(123, ''))
                with self.assertRaisesRegex(RuntimeError, 'playback'):
                    self.simulate_playback([ready, play, result, invalid], proc, speaker)
                self.assertEqual(speaker.call_count, 1)
                proc.kill.assert_called_once_with()
                proc.wait.assert_called_once_with()
                self.assertTrue(proc.stdout.closed)
        proc = Mock()
        speaker = Mock(return_value=(123, ''))
        clips = self.simulate_playback([ready, play, result, dict(play, i=1), dict(result, i=1)], proc, speaker)
        self.assertEqual([args.args[0] for args in speaker.call_args_list], clips)
        proc.kill.assert_not_called()
        proc.wait.assert_called_once_with()
        self.assertTrue(proc.stdout.closed)

    def test_playback_requires_ready_then_alternating_requests_and_results(self):
        ready = dict(event='ready')
        lock = dict(event='ready_for_lock', duration_s=60)
        for locked in (False, True):
            prefix = [ready, lock] if locked else [ready]
            if locked:
                plays = [dict(event='lock_play', trial=i) for i in range(2)]
                results = [dict(event='lock_trial_result', trial=i) for i in range(2)]
            else:
                plays = [dict(event='play', i=i) for i in range(2)]
                results = [dict(event='result', i=i, strictQueue=False, decision='MISS') for i in range(2)]
            invalid = [
                (prefix[:-1] + [plays[0]], 0),
                (prefix + [ready, plays[0]], 0),
                (prefix + [results[0], plays[0]], 0),
                (prefix + plays, 1),
                (prefix + [plays[0], results[1], plays[1]], 1),
                (prefix + [plays[0], results[0], results[0], plays[1]], 1),
                (prefix + [plays[0], results[0], plays[1]], 2),
            ]
            for messages, count in invalid:
                with self.subTest(locked=locked, messages=messages):
                    proc, speaker = Mock(), Mock(return_value=(123, ''))
                    with self.assertRaises(RuntimeError):
                        self.simulate_playback(messages, proc, speaker, locked=locked)
                    self.assertEqual(speaker.call_count, count)
                    proc.wait.assert_called_once_with()
                    self.assertTrue(proc.stdout.closed)
            if locked:
                # The phone may emit unrelated health ticks between lock trials.
                messages = [ready, lock, dict(event='health_tick'), plays[0], results[0],
                            dict(event='health_tick'), plays[1], results[1]]
                speaker = Mock(return_value=(123, ''))
                self.simulate_playback(messages, Mock(), speaker, locked=True)
                self.assertEqual(speaker.call_count, 2)

    def test_locked_schedule_rejected_before_adb_and_log_creation(self):
        phone = runner.phone
        output = self.folder/'never-created.jsonl'
        clips = [air.SAMPLES/(key+'.wav') for key in air.CLIPS[:2]]
        for schedule in ('', '10', '10,20,30', '10,', '10,bad', '10,10', '20,10', '-1,10', '10,99'):
            with self.subTest(schedule=schedule), patch.object(phone, 'adb_check', return_value='') as adb, \
                    patch.object(phone.subprocess, 'Popen') as launch:
                plan = dict(mode='locked_service', micConsent='true', count='2', durationSec='60', schedule=schedule)
                with self.assertRaisesRegex(ValueError, 'schedule'):
                    phone.run_instrument('never-called', None, runner.PACKAGE, output, plan, clips, lock_screen=True)
                adb.assert_not_called()
                launch.assert_not_called()
                self.assertFalse(output.exists())

    def test_playback_interruption_reaps_adb_and_preserves_error(self):
        messages = [dict(event='ready'), dict(event='play', i=0), dict(event='play', i=1)]
        for error in (OSError('speaker unavailable'), KeyboardInterrupt()):
            with self.subTest(error=type(error).__name__):
                proc, speaker = Mock(), Mock(side_effect=error)
                with self.assertRaises(type(error)) as caught:
                    self.simulate_playback(messages, proc, speaker)
                self.assertIs(caught.exception, error)
                self.assertEqual(speaker.call_count, 1)
                proc.kill.assert_called_once_with()
                proc.wait.assert_called_once_with()
                self.assertTrue(proc.stdout.closed)
                events = [json.loads(line)['event'] for line in (self.folder/'fixture.jsonl').read_text('utf8').splitlines()]
                self.assertEqual(events[-1], 'aborted')
                self.assertNotIn('end', events)

    def test_live_commands_fail_before_writing_or_touching_adb(self):
        for mode in ('nearfield', 'quiet_wait', 'locked_service'):
            for pkg, consent in ((runner.PACKAGE, 'false'), ('com.echoguard.app.pixel', 'true')):
                with self.subTest(mode=mode, pkg=pkg):
                    out = self.folder/'would-be-live.jsonl'
                    with self.assertRaisesRegex(ValueError, 'consent'):
                        runner.phone.run_instrument('must-not-run', None, pkg, out,
                                                    dict(mode=mode, micConsent=consent))
                    self.assertFalse(out.exists())
        with self.assertRaisesRegex(ValueError, 'Permission'):
            air.run(air.argparse.Namespace(consent=False))
        runner.phone.require_capture_consent(runner.PACKAGE, air.config(True))
        runner.phone.require_capture_consent(runner.PACKAGE, dict(mode='offline'))


if __name__=='__main__':
    unittest.main()
