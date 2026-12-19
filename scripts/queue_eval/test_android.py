"""Synthetic validation fixtures only. No device observations."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import json

import android_score as scores
import paired_phone as runner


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
                    cues=0,high=high,review=0,frames=110,active=26,first_input_ms=-1,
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
        data['rows'][1]['guard']['decision']='AUTO'
        with self.assertRaises(ValueError):
            scores.audit(data)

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

    def test_plan(self):
        rows=runner.schedule('holdout')
        self.assertEqual([x.strict for x in rows],[False,True,True,False]*2)
        self.assertEqual(sum(x.size for x in rows),648)
        self.assertEqual(sum(x.size for x in runner.schedule('development')),338)


if __name__=='__main__':
    unittest.main()
