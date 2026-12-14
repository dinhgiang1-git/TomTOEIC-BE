import unittest,tempfile,json,subprocess,sys
from pathlib import Path
from enrich_listening_ipa import enrich
class EnricherTests(unittest.TestCase):
 def test_exact_unknown_ambiguous_no_morphology(self):
  source={'segments':[{'textEn':'Friend friends, read.'}]};lex={'entries':[{'term':'friend','ipa':'frend'},{'term':'read','ipa':'riːd'},{'term':'read','ipa':'red'}],'provenance':{'source':'fixture','license':'test only'}}
  out,report=enrich(source,lex);words=out['segments'][0]['words'];self.assertEqual(words[0]['ipa'],'frend');self.assertNotIn('ipa',words[1]);self.assertNotIn('ipa',words[2]);self.assertEqual(report['withIpa'],1)
 def test_changed_inventory_drops_all_old_timestamps(self):
  source=[{'cues':[{'textEn':'My new friend.','words':[{'text':'My','startMs':0,'endMs':10},{'text':'old','startMs':10,'endMs':20},{'text':'friend.','startMs':20,'endMs':30}]}]}]
  out,_=enrich(source,{'entries':[]});self.assertTrue(all('startMs' not in w for w in out[0]['cues'][0]['words']))
 def test_output_report_never_overwrite_inputs_or_each_other(self):
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);source=root/'source.json';lexicon=root/'lexicon.json';source.write_text('{"segments":[]}',encoding='utf-8');lexicon.write_text(json.dumps({'entries':[],'provenance':{'source':'fixture','license':'test'}}),encoding='utf-8');original=(source.read_bytes(),lexicon.read_bytes())
   for output,report in [(root/'out.json',source),(root/'out.json',lexicon),(root/'out.json',root/'out.json'),(source,root/'report.json')]:
    result=subprocess.run([sys.executable,str(Path(__file__).with_name('enrich_listening_ipa.py')),'--input',str(source),'--lexicon',str(lexicon),'--output',str(output),'--report',str(report)],capture_output=True);self.assertNotEqual(result.returncode,0);self.assertEqual(original,(source.read_bytes(),lexicon.read_bytes()))
 def test_per_video_coverage_preserves_tokens_and_empty_unknown(self):
  source=[{'youtubeId':'a','cues':[{'textEn':'My friend.','textVi':'Bạn tôi.'}]},{'youtubeId':'b','cues':[]}]
  out,report=enrich(source,{'accent':'us','entries':[{'term':'friend','ipa':'frend'}]});self.assertEqual(report['videos'][0]['coveragePercent'],50);self.assertIsNone(report['videos'][1]['coveragePercent']);self.assertEqual(' '.join(w['text'] for w in out[0]['cues'][0]['words']),'My friend.');self.assertEqual(out[0]['wordsProvenance']['accent'],'us')
 def test_outer_quotes_do_not_break_contraction_exact_lookup(self):
  source={'segments':[{'textEn':"'I'm really...' don't"}]};out,report=enrich(source,{'entries':[{'term':"I'm",'ipa':'aɪm'},{'term':'really','ipa':'rili'},{'term':"don't",'ipa':'doʊnt'}]});self.assertEqual(report['withIpa'],3);self.assertEqual(' '.join(w['text'] for w in out['segments'][0]['words']),"'I'm really...' don't")
if __name__=='__main__':unittest.main()
