import unittest,copy
from pathlib import Path
from validate_grammar_studio_packs import read,validate
class Packs(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.files=list(Path('content/grammar-reviewed').rglob('*.pack.json'))
        cls.pack=read(cls.files[0])
        cls.src=dict(schemaVersion=1,sourceSha256=cls.pack['sourceSha256'],lesson=dict(id=cls.pack['lessonId'],slug=cls.pack['lessonSlug']),book=dict(slug='a1'),patterns=[])
        # Structural negative fixtures. Real sentence reconstruction is covered by the PostgreSQL validation run.
        for r in cls.pack['patterns']:
            examples=[]
            for q in r['mcq']:
                examples.append(dict(id=q['exampleId'],exampleEn=' '*q['blankStart']+q['options'][q['correctIndex']]+' '+q['exampleId']))
            for q in r['errorSpots']:
                words=q['tokens'][:]
                words[q['errorTokenStart']:q['errorTokenEnd']]=[q['correctionOptions'][q['correctIndex']]]
                examples.append(dict(id=q['exampleId'],exampleEn=' '.join(words)))
            cls.src['patterns'].append(dict(pattern=dict(id=r['patternId']),examples=examples,exercises=[]))
    def test_reference(self):validate(self.pack,self.src)
    def test_stale(self):
        with self.assertRaises(ValueError):validate(dict(self.pack,sourceSha256='stale'),self.src)
    def test_html(self):
        p=copy.deepcopy(self.pack);p['patterns'][0]['mcq'][0]['explanations'][0]='<b>Giải thích</b>'
        with self.assertRaises(ValueError):validate(p,self.src)
    def test_same_source(self):
        p=copy.deepcopy(self.pack);items=p['bossQuiz']['items'];items[1]=items[0]
        with self.assertRaises(ValueError):validate(p,self.src)
    def test_empty_reason(self):
        p=copy.deepcopy(self.pack);p['patterns'][0]['mcq'][1]['explanations'][2]=''
        with self.assertRaises(ValueError):validate(p,self.src)
if __name__=='__main__':unittest.main()
