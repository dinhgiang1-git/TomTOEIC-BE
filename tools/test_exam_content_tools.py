import unittest,tempfile,json,copy,urllib.error
from pathlib import Path
from unittest.mock import patch
from exam_tool_common import read_json,write_json_new,sha,local_path
from validate_exam_bundle import validate,probe_media
from upload_exam_media import prepare,upload
from build_toeic_exam import bind
from generate_exam_audio import validate_script,render

def draft():
 return {'slug':'qa-original','title':'Original draft','testType':'PART_DRILL','durationMinutes':5,'isPremium':False,'published':False,'mediaReviewed':False,'groups':[{'sourceKey':'g1','part':5,'position':0,'questions':[{'questionNumber':1,'skillTag':'word_form','prompt':'Please arrive ____ .','correctKey':'A','explanationVi':'Cần trạng từ.','options':[{'key':k,'text':v} for k,v in zip('ABCD',['early','earlier','earliest','earliness'])]}]}]}
class ToolTests(unittest.TestCase):
 def test_engine_draft_and_invalid_choice(self):
  n=draft();self.assertTrue(validate(n)['valid']);n['groups'][0]['questions'][0]['correctKey']='Z';self.assertFalse(validate(n)['valid'])
 def test_release_rejects_unreviewed_draft(self):self.assertFalse(validate(draft(),'release')['valid'])
 def test_bounds_and_boolean_strict(self):
  for field,value in [('durationMinutes',True),('isPremium',1),('title','x'*201)]:
   n=draft();n[field]=value;self.assertFalse(validate(n)['valid'])
 def test_duplicate_and_nonfinite_json(self):
  with tempfile.TemporaryDirectory() as d:
   p=Path(d)/'x.json'
   for text in ['{"x":1,"x":2}','{"x":NaN}']:
    p.write_text(text,encoding='utf-8')
    with self.assertRaises(ValueError):read_json(p)
 def test_no_overwrite_or_traversal(self):
  with tempfile.TemporaryDirectory() as d:
   p=Path(d)/'x';p.write_text('protected',encoding='utf-8')
   with self.assertRaises(ValueError):write_json_new(p,{},[p])
   self.assertEqual(p.read_text(encoding='utf-8'),'protected')
   for rel in ['../x','C:\\private.mp3','https://example.com/file']:
    with self.assertRaises(ValueError):local_path(d,rel)
 def prepared(self,d):
  p=Path(d)/'sound.mp3';p.write_bytes(b'ID3'+bytes(20))
  manifest={'schemaVersion':1,'examSlug':'qa-original','publicBaseUrl':'https://cdn.example.com','rights':{'sourceUrl':'https://example.com/own','rightsNote':'Original test-only fixture','reviewer':'QA fixture only','reviewedOn':'2026-12-14'},'assets':[{'id':'g1-audio','groupSourceKey':'g1','kind':'audio','path':'sound.mp3','sha256':sha(p)}]}
  return manifest,prepare(manifest,d)
 def test_upload_plans_immutable_keys_without_network(self):
  with tempfile.TemporaryDirectory() as d:
   m,p=self.prepared(d);self.assertFalse(p['uploaded']);self.assertIn(sha(Path(d)/'sound.mp3')[:16],p['assets'][0]['key'])
 def test_upload_preflights_all_hashes_before_client(self):
  with tempfile.TemporaryDirectory() as d:
   m,p=self.prepared(d);(Path(d)/'sound.mp3').write_bytes(b'ID3changed');calls=[]
   class Client:
    def put_object(self,**kw):calls.append(kw)
   with self.assertRaises(ValueError):upload(p,Client(),'fixture')
   self.assertEqual(calls,[])
 def test_upload_mock_receipt_and_duplicate_asset_rejected(self):
  with tempfile.TemporaryDirectory() as d:
   m,p=self.prepared(d);calls=[]
   class Client:
    def put_object(self,**kw):calls.append(kw['Body'].read())
   self.assertTrue(upload(p,Client(),'fixture')['uploaded']);self.assertEqual(len(calls),1)
   m['assets']*=2
   with self.assertRaises(ValueError):prepare(m,d)
 def test_bind_rejects_wrong_exam_and_does_not_publish(self):
  n=draft();media={'schemaVersion':1,'examSlug':'wrong','uploaded':False,'assets':[]}
  with self.assertRaises(ValueError):bind(n,media)
  media['examSlug']=n['slug'];out=bind(n,media);self.assertFalse(out['published']);self.assertFalse(out['mediaReviewed'])
 def test_probe_rejects_private_before_network(self):
  def resolve(*a,**kw):return [(2,1,6,'',('127.0.0.1',443))]
  with self.assertRaises(ValueError):probe_media([{'url':'https://cdn.example.com/a.mp3','kind':'audio'}],['cdn.example.com'],resolver=resolve,opener=lambda *a,**k:self.fail('network'))
 def test_probe_rejects_unlisted_host(self):
  with self.assertRaises(ValueError):probe_media([{'url':'https://evil.example/a.mp3','kind':'audio'}],['cdn.example.com'])
 def test_head_falls_back_to_bounded_range(self):
  calls=[]
  class Response:
   status=206;headers={'Content-Type':'audio/mpeg','Content-Length':'100'}
   def __enter__(self):return self
   def __exit__(self,*a):pass
   def read(self,n):self.n=n;return b'ID3'
  def opener(req,**kw):
   calls.append(req)
   if req.method=='HEAD':raise urllib.error.HTTPError(req.full_url,405,'no',{},None)
   self.assertEqual(req.get_header('Range'),'bytes=0-1023');return Response()
  result=probe_media([{'url':'https://cdn.example.com/a.mp3','kind':'audio'}],['cdn.example.com'],resolver=lambda *a,**k:[(2,1,6,'',('1.1.1.1',443))],opener=opener)
  self.assertTrue(result[0]['reachable']);self.assertEqual(len(calls),2)
 def script(self):return {'schemaVersion':1,'examSlug':'qa-original','rights':{'sourceUrl':'https://example.com/own','rightsNote':'Test-only original text'},'voices':{'host':{'locale':'en-US','voice':'en-US-FixtureNeural'}},'groups':[{'sourceKey':'g1','part':1,'output':'g1.mp3','segments':[{'text':'Test-only original line','speaker':'host'},{'silenceMs':500}]}]}
 def test_audio_default_only_plan_and_explicit_network_gate(self):
  with tempfile.TemporaryDirectory() as d:
   n=self.script();result=validate_script(n,d);self.assertFalse(result['networkCalled']);self.assertEqual(result['createdFiles'],0)
   with self.assertRaises(ValueError):render(n,d,Path(d)/'output')
   self.assertFalse((Path(d)/'output').exists())
 def test_audio_duplicate_or_escape_output_rejected(self):
  with tempfile.TemporaryDirectory() as d:
   n=self.script();n['groups'][0]['output']='../escape.mp3'
   with self.assertRaises(ValueError):validate_script(n,d)
 def test_audio_local_render_mock_measures_and_hashes(self):
  with tempfile.TemporaryDirectory() as d:
   n=self.script();n['groups'][0]['segments']=[{'silenceMs':500}]
   def runner(args,timeout):Path(args[-1]).write_bytes(b'ID3mock');return b''
   with patch('generate_exam_audio.shutil.which',return_value='fixture-command'):
    result=render(n,d,Path(d)/'out',runner=runner,probe=lambda *a:.5)
   self.assertEqual(result['assets'][0]['durationMs'],500);self.assertFalse(result['audioProvenance']['networkCalled']);self.assertEqual(result['assets'][0]['sha256'],sha(Path(d)/'out/g1.mp3'))
class AudioPreparationTests(unittest.TestCase):
 def authoring(self):return {'examSlug':'qa-original','rights':{'sourceUrl':'https://example.com/own','rightsNote':'Test-only source'},'audioScripts':[{'groupSourceKey':'g1','part':3,'turns':[{'speaker':'Host','locale':'en-GB','text':'A test-only line.','pauseAfterMs':250}]}]}
 def test_template_requires_explicit_choices_and_preserves_pause(self):
  from prepare_exam_audio_script import voice_template,prepare as audio_prepare
  n=self.authoring();selection=voice_template(n);self.assertTrue(all(x['voice'] is None for x in selection['voices'].values()))
  with tempfile.TemporaryDirectory() as d:
   with self.assertRaises(ValueError):audio_prepare(n,selection,d)
   for v in selection['voices'].values():v['voice']='en-GB-FixtureNeural'
   out=audio_prepare(n,selection,d);self.assertEqual(out['groups'][0]['segments'][1],{'silenceMs':250});self.assertEqual(len(out['voices']),1)
 def test_foreign_voices_rejected(self):
  from prepare_exam_audio_script import voice_template,prepare as audio_prepare
  n=self.authoring();selection=voice_template(n);selection['voices']={}
  with tempfile.TemporaryDirectory() as d:
   with self.assertRaises(ValueError):audio_prepare(n,selection,d)
 def test_non_object_bundle_is_reported_not_crashed(self):
  result=validate([]);self.assertFalse(result['valid']);self.assertEqual(result['media'],[])
if __name__=='__main__':unittest.main()
