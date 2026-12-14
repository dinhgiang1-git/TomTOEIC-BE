import unittest
from validate_video_subtitles import audit
class ReadinessTests(unittest.TestCase):
 def valid(self):return [{'youtubeId':'fixtureonly','durationMs':1000,'captions':{'timingVerified':True},'cues':[{'startMs':0,'endMs':900,'textEn':'My friend.','textVi':'Bạn tôi.','words':[{'text':'My','ipa':'maɪ'},{'text':'friend.','ipa':'frend'}]}]}]
 def test_complete_fixture_passes_but_does_not_certify_review(self):self.assertTrue(audit(self.valid())['ready'])
 def test_empty_does_not_report_fake_zero_or_success(self):
  n=self.valid();n[0]['cues']=[];r=audit(n);self.assertFalse(r['ready']);self.assertIsNone(r['items'][0]['coveragePercent'])
 def test_translation_parity_and_ipa_gates(self):
  for field in ['textVi','words']:
   n=self.valid();n[0]['cues'][0].pop(field);self.assertFalse(audit(n)['ready'])
  n=self.valid();n[0]['cues'][0]['words'][0]['text']='Changed';self.assertFalse(audit(n)['ready'])
 def test_unverified_or_out_of_bounds_time_fails(self):
  n=self.valid();n[0]['captions']['timingVerified']=False;self.assertFalse(audit(n)['ready']);n=self.valid();n[0]['cues'][0]['endMs']=2000;self.assertFalse(audit(n)['ready'])
 def test_nonfinite_threshold_rejected(self):
  with self.assertRaises(ValueError):audit(self.valid(),float('nan'))
if __name__=='__main__':unittest.main()
