package com.tomtoeic.grammar;
import java.util.*;
import java.nio.file.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.tomtoeic.common.DatabaseDialect;
/** Offline, read-only acceptance against the configured PostgreSQL corpus. */
public class GrammarMixedAudit {
 public static void main(String[] args)throws Exception{
  var p=new Properties();try(var r=Files.newBufferedReader(Path.of(".env.local"))){p.load(r);}
  var ds=new DriverManagerDataSource(p.getProperty("DB_URL"),p.getProperty("DB_USERNAME","postgres"),p.getProperty("DB_PASSWORD"));
  var db=JdbcClient.create(ds);
  var dialect=new DatabaseDialect(ds);
  var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(ds));
  tx.setReadOnly(true);tx.setIsolationLevel(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
  tx.execute(status->{
    var json=new ObjectMapper().findAndRegisterModules().setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL);
    var src=new GrammarStudioSources(db,json,new GrammarQueryService(db));
    var store=new GrammarStudioStore(db,json,src,dialect);
    var boss=new GrammarBossController(db,json,new GrammarStudioController(store,src,db,json),src);
    var lessons=db.sql("SELECT id FROM grammar.lessons ORDER BY id").query(String.class).list();
    int available=0,patterns=0;
    Map<String,Long> mix=new TreeMap<>();
    for(var id:lessons){
        var q=boss.quiz(id);
        if(!q.available()||!q.coverage().missingPatternIds().isEmpty()||q.items().size()!=2*q.coverage().patternCount()){System.out.println("Incomplete "+id);continue;}
        String body=json.valueToTree(q).toString();
        for(String field:List.of("correctIndex","errorTokenStart","canonical","explanationVi","referenceSentence"))if(body.contains(field))throw new IllegalStateException("Spoiler "+field);
        patterns+=q.coverage().patternCount();available++;q.questionMix().forEach((k,v)->mix.merge(k,v,Long::sum));
    }
    System.out.println(available+"/"+lessons.size()+" lessons, "+patterns+" patterns "+mix);
    if(available!=lessons.size()||available==0)throw new IllegalStateException("Missing lesson coverage");
    return available;
  });
 }
}
