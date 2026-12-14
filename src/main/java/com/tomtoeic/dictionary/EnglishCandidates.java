package com.tomtoeic.dictionary;
import java.text.Normalizer;
import java.util.*;
/** Candidates only: caller must verify against a dictionary, never claim arbitrary suffix stripping is a lemma. */
public final class EnglishCandidates {
 private EnglishCandidates(){}
 public static String normalize(String s){return Normalizer.normalize(s,Normalizer.Form.NFKC).strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);}
 public static List<String> of(String q){var out=new LinkedHashSet<String>();out.add(q);
 var irregular=Map.ofEntries(Map.entry("went","go"),Map.entry("gone","go"),Map.entry("sent","send"),Map.entry("taught","teach"),Map.entry("bought","buy"),Map.entry("brought","bring"),Map.entry("wrote","write"),Map.entry("written","write"),Map.entry("children","child"),Map.entry("men","man"),Map.entry("women","woman"),Map.entry("mice","mouse"),Map.entry("was","be"),Map.entry("were","be"),Map.entry("been","be"),Map.entry("did","do"),Map.entry("done","do"),Map.entry("had","have"));
 if(irregular.containsKey(q))out.add(irregular.get(q));
 if(q.matches("[a-z'-]{4,}")){if(q.endsWith("ies"))out.add(q.substring(0,q.length()-3)+"y");
 for(String suffix:List.of("ing","ed")){if(q.endsWith(suffix)&&q.length()>suffix.length()+2){String b=q.substring(0,q.length()-suffix.length());out.add(b);out.add(b+"e");if(b.length()>2&&b.charAt(b.length()-1)==b.charAt(b.length()-2))out.add(b.substring(0,b.length()-1));if(suffix.equals("ed")&&b.endsWith("i"))out.add(b.substring(0,b.length()-1)+"y");}}
 if(q.endsWith("es"))out.add(q.substring(0,q.length()-2));if(q.endsWith("s"))out.add(q.substring(0,q.length()-1));}
 return List.copyOf(out);
 }
}
