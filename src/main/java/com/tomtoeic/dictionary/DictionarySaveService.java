package com.tomtoeic.dictionary;
import com.tomtoeic.vocabulary.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.dictionary.DictionaryModels.*;
@Service
public class DictionarySaveService {
 private final JdbcClient db;private final VocabularyNotebookService notebooks;private final VocabularyReviewQueue queue;
 public DictionarySaveService(JdbcClient db,VocabularyNotebookService notebooks,VocabularyReviewQueue queue){this.db=db;this.notebooks=notebooks;this.queue=queue;}
 @Transactional public Saved save(String user,SaveInput input){String request;
  try{request=UUID.fromString(input.requestId()).toString();if(!request.equalsIgnoreCase(input.requestId()))throw new IllegalArgumentException();}catch(Exception e){throw DictionaryLookupService.bad("requestId must be a UUID.");}
  queue.lockUser(user);var old=db.sql("SELECT source,entry_id,notebook_id,word_id FROM dictionary.save_receipts WHERE user_id=:u AND request_id=:r").param("u",user).param("r",request).query((rs,i)->new String[]{rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4)}).optional();
  if(old.isPresent()){var a=old.get();if(!a[0].equals(input.source())||!a[1].equals(input.entryId())||!a[2].equals(input.notebookId()))throw new ResponseStatusException(HttpStatus.CONFLICT,"requestId already used for another save.");notebooks.get(user,a[2]);if(db.sql("SELECT count(*) FROM vocabulary.notebook_words WHERE notebook_id=:n AND word_id=:w").param("n",a[2]).param("w",a[3]).query(Long.class).single()==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Saved word was removed; use a new requestId to save again.");return new Saved(a[3],a[2],true,true);}
  // Repeated saves to the same notebook also preserve the resulting review identity, even with a new requestId.
  var prior=db.sql("SELECT s.word_id FROM dictionary.save_receipts s JOIN vocabulary.notebook_words nw ON nw.notebook_id=s.notebook_id AND nw.word_id=s.word_id WHERE s.user_id=:u AND s.source=:s AND s.entry_id=:e AND s.notebook_id=:n ORDER BY s.created_at LIMIT 1").param("u",user).param("s",input.source()).param("e",input.entryId()).param("n",input.notebookId()).query(String.class).optional();
  notebooks.get(user,input.notebookId());String word;
  if(prior.isPresent())word=prior.get();else if(input.source().equals("tomtoeic"))word=notebooks.copy(user,input.notebookId(),input.entryId()).id();
  else {var entry=db.sql("SELECT headword,meaning_vi,coalesce(ipa_us,ipa_uk),part_of_speech,example_en,example_vi FROM dictionary.entries WHERE id=:id").param("id",input.entryId()).query((rs,i)->new VocabularyModels.WordInput(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6))).optional().orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Dictionary entry not found."));if(entry.term().length()>120||(entry.ipa()!=null&&entry.ipa().length()>100)||(entry.part()!=null&&entry.part().length()>70)||(entry.example()!=null&&entry.example().length()>500)||(entry.translation()!=null&&entry.translation().length()>500))throw DictionaryLookupService.bad("This entry exceeds notebook field limits; add a shorter personal note manually.");word=notebooks.add(user,input.notebookId(),entry).id();}
  queue.enqueue(user,word);db.sql("INSERT INTO dictionary.save_receipts(user_id,request_id,source,entry_id,notebook_id,word_id) VALUES(:u,:r,:s,:e,:n,:w)").param("u",user).param("r",request).param("s",input.source()).param("e",input.entryId()).param("n",input.notebookId()).param("w",word).update();return new Saved(word,input.notebookId(),true,true);
 }
}
