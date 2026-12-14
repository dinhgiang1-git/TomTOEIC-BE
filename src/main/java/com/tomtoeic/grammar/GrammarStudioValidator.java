package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import java.text.Normalizer;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Structural guards cannot prove unique linguistic correctness. Content still needs editorial review. */
public final class GrammarStudioValidator {
    private static final Set<String> ROLES=Set.of("keyword","noun","aux","subject","verb","complement");
    private GrammarStudioValidator(){}
    public static void require(boolean value,String message){if(!value)throw error(400,message);}
    public static ResponseStatusException error(int status,String message){return new ResponseStatusException(HttpStatus.valueOf(status),message);}
    public static String text(JsonNode node,String field,int max){var value=node.path(field);require(value.isTextual()&&!value.asText().isBlank()&&value.asText().length()<=max,"Invalid "+field);return value.asText();}
    public static int number(JsonNode node,String field,int min,int max){var value=node.path(field);require(value.isIntegralNumber()&&value.canConvertToInt()&&value.asInt()>=min&&value.asInt()<=max,"Invalid "+field);return value.asInt();}
    public static String normalize(String value){return Normalizer.normalize(value,Normalizer.Form.NFKC).replace('’','\'').strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);}
    public static String answer(String value){String s=normalize(value);for(var entry:Map.ofEntries(Map.entry("don't","do not"),Map.entry("doesn't","does not"),Map.entry("didn't","did not"),Map.entry("isn't","is not"),Map.entry("aren't","are not"),Map.entry("wasn't","was not"),Map.entry("weren't","were not"),Map.entry("can't","can not"),Map.entry("cannot","can not"),Map.entry("won't","will not"),Map.entry("haven't","have not"),Map.entry("hasn't","has not"),Map.entry("hadn't","had not"),Map.entry("couldn't","could not"),Map.entry("shouldn't","should not"),Map.entry("wouldn't","would not")).entrySet())s=s.replaceAll("(?<![a-z])"+java.util.regex.Pattern.quote(entry.getKey())+"(?![a-z])",entry.getValue());return s;}
    public static void span(String sentence,int start,int end){require(start>=0&&start<end&&end<=sentence.length(),"Span outside source sentence.");require(!(start>0&&Character.isLowSurrogate(sentence.charAt(start)))&&!(end<sentence.length()&&Character.isLowSurrogate(sentence.charAt(end))),"Span splits UTF-16 surrogate pair.");}
    private static void spans(JsonNode spans,String sentence){require(spans.isArray()&&spans.size()<=40,"Invalid spans.");int previous=0;for(JsonNode s:spans){int start=number(s,"start",0,sentence.length()),end=number(s,"end",1,sentence.length());span(sentence,start,end);require(start>=previous,"Overlapping or unsorted spans.");previous=end;if(s.has("role"))require(ROLES.contains(text(s,"role",20)),"Unknown span role.");}}
    private static void choices(JsonNode options,int size){require(options.isArray()&&options.size()==size,"Wrong option count.");var seen=new HashSet<String>();for(JsonNode x:options){require(x.isTextual()&&!x.asText().isBlank()&&x.asText().length()<=200,"Invalid option.");require(seen.add(normalize(x.asText())),"Duplicate normalized options.");}}
    public static void blueprint(JsonNode d,JsonNode source){
        require(d.isObject()&&d.toString().length()<=60000,"Invalid blueprint.");var tokens=d.path("formulaTokens");require(tokens.isArray()&&!tokens.isEmpty()&&tokens.size()<=30,"Invalid formulaTokens.");for(JsonNode t:tokens){text(t,"text",500);require(ROLES.contains(text(t,"role",20)),"Unknown formula role.");}
        String anchor=text(d,"anchorExampleId",26);var examples=new HashMap<String,String>();source.path("examples").forEach(e->examples.put(e.path("id").asText(),e.path("exampleEn").asText()));require(examples.containsKey(anchor),"Anchor is not a source example.");spans(d.path("anchorSpans"),examples.get(anchor));
        var bullets=d.path("bulletRules");require(bullets.isArray()&&bullets.size()>=2&&bullets.size()<=3,"Expected 2..3 bullet rules.");for(JsonNode b:bullets)require(b.isTextual()&&!b.asText().isBlank()&&b.asText().length()<=1000,"Invalid bullet rule.");
        var mistakes=d.path("mistakes");require(mistakes.isArray()&&mistakes.size()<=5,"Invalid mistakes.");for(JsonNode m:mistakes){require(!normalize(text(m,"wrong",1000)).equals(normalize(text(m,"right",1000))),"Mistake must change the sentence.");text(m,"reasonVi",1000);}
        var highlights=d.path("exampleHighlights");require(highlights.isObject(),"Invalid exampleHighlights.");highlights.fields().forEachRemaining(e->{require(examples.containsKey(e.getKey()),"Highlight example does not belong to pattern.");spans(e.getValue(),examples.get(e.getKey()));});
        if(d.hasNonNull("quickCheck")){var q=d.path("quickCheck");text(q,"promptVi",1000);int n=q.path("options").size();require(n>=2&&n<=4,"Quick check requires 2..4 options.");choices(q.path("options"),n);number(q,"correctIndex",0,n-1);text(q,"explanationVi",1000);}
    }
    public static String mcq(JsonNode d,JsonNode source){
        String sentence=GrammarStudioSources.sentence(source,d);int start=number(d,"blankStart",0,sentence.length()),end=number(d,"blankEnd",1,sentence.length());span(sentence,start,end);
        require((start==0||!Character.isLetterOrDigit(sentence.charAt(start-1)))&&(end==sentence.length()||!Character.isLetterOrDigit(sentence.charAt(end))),"Blank cuts inside a word.");
        choices(d.path("options"),4);int correct=number(d,"correctIndex",0,3);require(sentence.substring(start,end).equals(d.path("options").get(correct).asText()),"Correct option must reconstruct exact source.");
        var explanations=d.path("explanations");require(explanations.isArray()&&explanations.size()==4,"Expected four explanations.");for(JsonNode e:explanations)require(e.isTextual()&&!e.asText().isBlank()&&e.asText().length()<=1500,"Invalid explanation.");trap(d);
        // Reject trivial capitalization and a/an leaks. These checks do not imply semantic uniqueness.
        if(start==0){long upper=java.util.stream.StreamSupport.stream(d.path("options").spliterator(),false).filter(x->Character.isUpperCase(x.asText().codePointAt(0))).count();require(upper==0||upper==4,"Inconsistent initial capitalization leaks answer.");}
        String before=sentence.substring(0,start).stripTrailing().toLowerCase(Locale.ROOT);if(before.matches(".*\\b(?:a|an)$")){boolean vowel=before.matches(".*\\ban$");require(java.util.stream.StreamSupport.stream(d.path("options").spliterator(),false).allMatch(x->"aeiou".indexOf(Character.toLowerCase(x.asText().charAt(0)))>=0==vowel),"a/an surface leak; use a different source span.");}
        return sentence;
    }
    private static void trap(JsonNode d){try{GrammarMcqController.Trap.valueOf(text(d,"trap",40));}catch(IllegalArgumentException e){throw error(400,"Unknown trap.");}}
    public static String errorSpot(JsonNode d,JsonNode source){
        String sentence=GrammarStudioSources.sentence(source,d);var tokens=d.path("tokens");require(tokens.isArray()&&tokens.size()>=2&&tokens.size()<=100,"Invalid error tokens.");for(JsonNode t:tokens)require(t.isTextual()&&!t.asText().isBlank()&&!t.asText().contains(" ")&&t.asText().length()<=100,"Error tokens must be nonempty single lexical pieces.");
        int start=number(d,"errorTokenStart",0,tokens.size()-1),end=number(d,"errorTokenEnd",1,tokens.size());require(start<end&&end-start<=3,"Error span must be one bounded region.");choices(d.path("correctionOptions"),3);int correct=number(d,"correctIndex",0,2);text(d,"explanationVi",1500);trap(d);
        String wrong=join(tokens,start,end),repair=d.path("correctionOptions").get(correct).asText();require(!normalize(wrong).equals(normalize(repair)),"Repair is identical to faulty span.");String rebuilt=(join(tokens,0,start)+" "+repair+" "+join(tokens,end,tokens.size())).strip().replaceAll("\\s+"," ");require(rebuilt.equals(sentence.strip().replaceAll("\\s+"," ")),"Repair must reconstruct the exact source sentence.");return sentence;
    }
    public static String join(JsonNode tokens,int start,int end){List<String> words=new ArrayList<>();for(int i=start;i<end;i++)words.add(tokens.get(i).asText());return String.join(" ",words);}
}
