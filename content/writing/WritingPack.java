import com.fasterxml.jackson.databind.*;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.writing.WritingPromptStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import java.nio.file.*;
import java.util.*;

class WritingPack {
 public static void main(String[] args) throws Exception {
  var mapper = new ObjectMapper();
  var pack = mapper.readTree(Files.readString(Path.of("content/writing/topics.json")));
  var env = new Properties();
  try(var reader=Files.newBufferedReader(Path.of(".env.local"))){env.load(reader);}
  var url=env.getProperty("DB_URL");
  if(!url.matches("jdbc:postgresql://(localhost|127[.]0[.]0[.]1)(:[0-9]+)?/.*")) throw new IllegalArgumentException("Local DB only");
  var source=new DriverManagerDataSource(url,env.getProperty("DB_USERNAME"),env.getProperty("DB_PASSWORD"));
  boolean apply=Arrays.equals(args,new String[]{"--import"});
  try(var c=source.getConnection()){
   c.setAutoCommit(false);
   c.setReadOnly(!apply);
   var db=new SingleConnectionDataSource(c,true);
   var client=JdbcClient.create(db);
   var store=new WritingPromptStore(client,new AssessmentJson(mapper),new DatabaseDialect(db));
   var seen=new HashSet<String>();
   int added=0;
   for(var raw:pack){
    var entry=store.normalize(raw);
    String slug=entry.get("slug").asText();
    if(!seen.add(slug))throw new IllegalArgumentException(slug);
    var old=client.sql("select content from writing.prompts where slug=?").param(slug).query(String.class).optional();
    if(old.isPresent()){
     if(!mapper.readTree(old.get()).equals(entry))throw new IllegalStateException("Conflict "+slug);
    }else{
     if(apply)store.create(entry);
     added++;
    }
   }
   var catalog=store.listPublished();
   if(apply && catalog.stream().filter(p->seen.contains(p.path("slug").asText())).count()!=seen.size())throw new IllegalStateException("Incomplete catalog");
   System.out.printf("Validated %d, new %d, catalog %d%n",seen.size(),added,catalog.size());
   if(apply)c.commit();else c.rollback();
  }
 }
}
