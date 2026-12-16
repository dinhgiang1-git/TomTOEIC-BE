import base64,contextlib,io,json,tempfile,unittest
from pathlib import Path
from import_study4_exam import convert,Passages

class Study4ImportTests(unittest.TestCase):
    def fixture(self,root,audio=None):
        groups=[];number=1;parts=[]
        for part,count in enumerate([6,25,39,30,30,16,54],1):
            size=3 if part in (3,4) else 4 if part==6 else 1
            rows=[]
            for position in range(count//size):
                questions=[]
                for _ in range(size):
                    questions.append({'number':str(number),'text':'Question','choices':['A. One','B. Two','C. Three']+([] if part==2 else ['D. Four']),'correctAnswer':'A'})
                    number+=1
                rows.append({'groupId':str(number),'passage':'Passage' if part>=6 else '', 'audio':[], 'images':[], 'questions':questions})
            parts.append({'part':part,'count':count,'groups':rows})
        source=root/'Fixture - STUDY4-JSON'/'test.json';source.parent.mkdir()
        source.write_text(json.dumps({'title':'Fixture - STUDY4','parts':parts,'assets':{},'missingMedia':[]}),encoding='utf-8')
        if audio:
            (root/'Fixture - STUDY4.html').write_text('<audio><source src="'+audio+'"></audio>',encoding='utf-8')
        return source
    def test_extracts_only_audio_sources(self):
        parser=Passages();parser.feed('<source src="ignored"><audio><source src="https://example.com/test.mp3"></audio>')
        self.assertEqual(parser.audio_urls,['https://example.com/test.mp3'])
    def test_full_recording_only_attaches_to_listening(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);url='https://s4-media1.study4.com/example.mp3';source=self.fixture(root,url)
            with contextlib.redirect_stdout(io.StringIO()):convert(source,root/'out.json',root/'media')
            d=json.loads((root/'out.json').read_text(encoding='utf-8'))
            self.assertEqual(sum(len(g['questions']) for g in d['groups']),200)
            for g in d['groups']:self.assertEqual(g['audioUrl'],url if g['part']<=4 else None)
    def test_missing_audio_and_untrusted_sources_fail_before_output(self):
        for url in [None,'https://evil.example/test.mp3','http://s4-media1.study4.com/test.mp3','https://study4.com.evil.example/test.mp3']:
            with self.subTest(url=url),tempfile.TemporaryDirectory() as tmp:
                root=Path(tmp);source=self.fixture(root,url)
                with self.assertRaises(ValueError):convert(source,root/'out.json',root/'media')
                self.assertFalse((root/'out.json').exists())

if __name__=='__main__':unittest.main()
