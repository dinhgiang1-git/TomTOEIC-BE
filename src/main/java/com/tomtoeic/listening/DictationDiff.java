package com.tomtoeic.listening;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import static com.tomtoeic.listening.ListeningModels.Token;

public final class DictationDiff {
    private static final Pattern WORD=Pattern.compile("[\\p{L}\\p{N}]+(?:'[\\p{L}\\p{N}]+)*");
    private DictationDiff() {}
    public static List<String> tokens(String text) {
        String normalized=Normalizer.normalize(text,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace('’','\'').replace('‘','\'');
        return WORD.matcher(normalized).results().map(m -> m.group()).toList();
    }
    public static List<Token> compare(String expected,String actual) {
        var a=tokens(expected);var b=tokens(actual);
        if (a.size()>400 || b.size()>400) throw new IllegalArgumentException("Sentence exceeds token comparison limit");
        int[][] d=new int[a.size()+1][b.size()+1];
        for (int i=0;i<=a.size();i++) d[i][0]=i;
        for (int j=0;j<=b.size();j++) d[0][j]=j;
        for (int i=1;i<=a.size();i++) for (int j=1;j<=b.size();j++) d[i][j]=Math.min(d[i-1][j]+1,Math.min(d[i][j-1]+1,d[i-1][j-1]+(a.get(i-1).equals(b.get(j-1)) ? 0 : 1)));
        List<Token> diff=new ArrayList<>();int i=a.size(),j=b.size();
        while (i>0 || j>0) {
            if (i>0 && j>0 && a.get(i-1).equals(b.get(j-1))) {diff.add(new Token("equal",a.get(--i),b.get(--j)));}
            else if (i>0 && j>0 && d[i][j]==d[i-1][j-1]+1) {diff.add(new Token("replace",a.get(--i),b.get(--j)));}
            else if (i>0 && d[i][j]==d[i-1][j]+1) {diff.add(new Token("delete",a.get(--i),null));}
            else {diff.add(new Token("insert",null,b.get(--j)));}
        }
        Collections.reverse(diff);return List.copyOf(diff);
    }
}
