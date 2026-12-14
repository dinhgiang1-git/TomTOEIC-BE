package com.tomtoeic.grammar;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class GrammarStudioValidatorTest {
    final ObjectMapper json=new ObjectMapper();
    ObjectNode source(String text){var s=json.createObjectNode();s.putArray("examples").addObject().put("id","source-example").put("exampleEn",text);s.putArray("exercises");return s;}
    ObjectNode mcq(String text,int start,int end,String...options){var q=json.createObjectNode().put("exampleId","source-example").put("blankStart",start).put("blankEnd",end).put("correctIndex",0).put("trap","SV_AGREEMENT");var a=q.putArray("options");for(String o:options)a.add(o);q.putArray("explanations").add("Lý do đúng.").add("Lý do sai một.").add("Lý do sai hai.").add("Lý do sai ba.");return q;}
    @Test void rejectsSurrogateSplitsAndMidwordBlanks(){String s="😀 am here.";assertThatThrownBy(()->GrammarStudioValidator.span(s,0,1)).hasMessageContaining("surrogate");assertThatThrownBy(()->GrammarStudioValidator.span(s,1,2)).hasMessageContaining("surrogate");String sentence="She works here.";assertThatThrownBy(()->GrammarStudioValidator.mcq(mcq(sentence,5,9,"orks","play","went","does"),source(sentence))).hasMessageContaining("word");}
    @Test void rejectsCapitalizationAndArticleSurfaceLeaks(){String s="He works here.";assertThatThrownBy(()->GrammarStudioValidator.mcq(mcq(s,0,2,"He","she","they","we"),source(s))).hasMessageContaining("capitalization");String a="an apple";assertThatThrownBy(()->GrammarStudioValidator.mcq(mcq(a,3,8,"apple","orange","banana","apricot"),source(a))).hasMessageContaining("a/an");}
    @Test void rejectsDuplicateUnicodeOptionsAndFalseSourceParent(){String s="I am here.";assertThatThrownBy(()->GrammarStudioValidator.mcq(mcq(s,2,4,"am","ＡＭ","are","be"),source(s))).hasMessageContaining("Duplicate");var q=mcq(s,2,4,"am","is","are","be").put("exampleId","foreign");assertThatThrownBy(()->GrammarStudioValidator.mcq(q,source(s))).hasMessageContaining("Source ID");}
    @Test void acceptsClosedContractionsWithoutAmbiguousPositiveExpansion(){assertThat(GrammarStudioValidator.answer("won’t")).isEqualTo("will not");assertThat(GrammarStudioValidator.answer("isn't")).isEqualTo("is not");assertThat(GrammarStudioValidator.answer("he'd")).isEqualTo("he'd");}
}
