package com.tomtoeic.listening;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class ListeningWordsTest {
 final ObjectMapper json=new ObjectMapper();final ListeningWords words=new ListeningWords(json);
 @Test void exactFallbackPreservesPunctuationAndDoesNotInventIpa(){var result=words.parse("Hello, world!",null,null,null);assertThat(result).hasSize(2);assertThat(result.get(0).text()).isEqualTo("Hello,");assertThat(result).allMatch(w->w.ipa()==null&&w.startMs()==null);}
 @Test void validatesExactTokensAndMeasuredTiming()throws Exception{var good=json.readTree("[{\"text\":\"My\",\"ipa\":\"maɪ\",\"startMs\":100,\"endMs\":300},{\"text\":\"friend.\",\"startMs\":300,\"endMs\":700}]");assertThat(words.validate("My friend.",good,100,800)).hasSize(2);assertThatThrownBy(()->words.validate("My friends.",good,100,800)).hasMessageContaining("reproduce");assertThatThrownBy(()->words.validate("My friend.",good,null,null)).hasMessageContaining("continuous");((com.fasterxml.jackson.databind.node.ObjectNode)good.get(1)).put("startMs",200);assertThatThrownBy(()->words.validate("My friend.",good,100,800)).hasMessageContaining("overlapping");}
 @Test void rejectsPartialTimingMissingPairsAndInvalidTokens()throws Exception{var partial=json.readTree("[{\"text\":\"I\",\"startMs\":0,\"endMs\":20},{\"text\":\"am.\"}]");assertThatThrownBy(()->words.validate("I am.",partial,0,100)).hasMessageContaining("Partial");((com.fasterxml.jackson.databind.node.ObjectNode)partial.get(0)).remove("endMs");assertThatThrownBy(()->words.validate("I am.",partial,0,100)).hasMessageContaining("paired");assertThatThrownBy(()->words.parse("I am.","[{\"text\":\"I am.\"}]",null,null)).hasMessageContaining("text");}
 @Test void hintsUseLongestCorrectPrefixAndNeverReturnWholeSentence(){var h=ListeningStudioController.hint("version","My friend is here.","MY wrong");assertThat(h.position()).isEqualTo(1);assertThat(h.nextWord()).isEqualTo("friend");assertThat(ListeningStudioController.hint("version","My friend.","my friend extra").nextWord()).isNull();assertThat(ListeningStudioController.hint("version","Don't stop.","DON’T").nextWord()).isEqualTo("stop");}

}
