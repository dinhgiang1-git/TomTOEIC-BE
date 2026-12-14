package com.tomtoeic.listening;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.springframework.stereotype.Component;
import static com.tomtoeic.listening.ListeningContentService.*;

@Component
public class ListeningWords {
    public record Word(String text,String lemma,String ipa,Integer startMs,Integer endMs){}
    private final ObjectMapper json;
    public ListeningWords(ObjectMapper json){this.json=json;}
    public List<Word> parse(String sentence,String stored,Integer cueStart,Integer cueEnd){
        if(stored==null)return Arrays.stream(sentence.strip().split("\\s+")).map(t->new Word(t,null,null,null,null)).toList();
        try{JsonNode node=json.readTree(stored);if(node.isTextual())node=json.readTree(node.asText());return validate(sentence,node,cueStart,cueEnd);}catch(IllegalArgumentException e){throw e;}catch(Exception e){throw new IllegalArgumentException("Invalid words JSON",e);}
    }
    public List<Word> validate(String sentence,JsonNode rows,Integer cueStart,Integer cueEnd){
        require(rows.isArray()&&rows.size()>0&&rows.size()<=400,"Expected1..400 words.");List<Word> words=new ArrayList<>();int previous=cueStart==null?0:cueStart;boolean any=false,all=true;
        for(JsonNode n:rows){require(n.isObject(),"Invalid word.");String text=n.path("text").asText("");require(!text.isBlank()&&text.length()<=200&&!text.matches(".*\\s.*"),"Invalid word text.");String lemma=optional(n,"lemma",200),ipa=optional(n,"ipa",300);boolean start=n.hasNonNull("startMs"),end=n.hasNonNull("endMs");require(start==end,"Word timing must be paired.");Integer a=null,b=null;
            if(start){require(cueStart!=null&&cueEnd!=null,"Audio sentences have no verified continuous word timing.");require(n.path("startMs").isInt()&&n.path("endMs").isInt(),"Integer word timing required.");a=n.path("startMs").asInt();b=n.path("endMs").asInt();require(a>=previous&&a>=cueStart&&b>a&&b<=cueEnd,"Word times outside cue or overlapping.");previous=b;any=true;}else all=false;
            words.add(new Word(text,lemma,ipa,a,b));}
        require(!any||all,"Partial word timing is ambiguous; provide all words or none.");require(String.join(" ",words.stream().map(Word::text).toList()).equals(sentence.strip().replaceAll("\\s+"," ")),"Words must reproduce source text exactly.");return List.copyOf(words);
    }
    private String optional(JsonNode n,String key,int max){if(!n.hasNonNull(key))return null;require(n.path(key).isTextual()&&!n.path(key).asText().isBlank()&&n.path(key).asText().length()<=max,"Invalid "+key);return n.path(key).asText();}
    private static void require(boolean ok,String message){if(!ok)throw new IllegalArgumentException(message);}
}
