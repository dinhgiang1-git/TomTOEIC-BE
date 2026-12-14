import unittest,tempfile,json,importlib.util
from pathlib import Path
spec=importlib.util.spec_from_file_location('prepare',Path(__file__).with_name('prepare_dictionary_corpus.py'));mod=importlib.util.module_from_spec(spec);spec.loader.exec_module(mod)
class CorpusTest(unittest.TestCase):
 def test_real_gloss_only_dedupe_and_no_ipa_guessing(self):
  with tempfile.TemporaryDirectory() as d:
   p=Path(d);source=p/'raw.jsonl';n={'lang_code':'en','word':'friend','pos':'noun','senses':[{'glosses':['người bạn']}],'sounds':[{'ipa':'/frend/'}]};source.write_text(json.dumps(n)+'\n'+json.dumps(n)+'\n'+json.dumps({'lang_code':'vi','word':'bad'})+'\n',encoding='utf-8');r=mod.convert(source,p/'out.json',p/'report.json');self.assertEqual(r['entries'],1);row=json.loads((p/'out.json').read_text(encoding='utf-8'))['entries'][0];self.assertEqual(row['meaningVi'],'người bạn');self.assertNotIn('ipaUs',row)
 def test_no_overwrite_paths(self):
  with tempfile.TemporaryDirectory() as d:
   p=Path(d)/'source';p.write_bytes(b'original')
   with self.assertRaises(ValueError):mod.convert(p,p,Path(d)/'report')
   self.assertEqual(p.read_bytes(),b'original')
if __name__=='__main__':unittest.main()
