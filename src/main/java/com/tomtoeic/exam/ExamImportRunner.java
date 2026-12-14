package com.tomtoeic.exam;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.common.DatabaseDialect;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
/** Explicit offline entry point, NOT a Spring ApplicationRunner. Never launches web/Flyway/provider. */
public final class ExamImportRunner {
 public static JsonNode read(Path path,ObjectMapper mapper)throws Exception{if(!Files.isRegularFile(path)||Files.size(path)>10000000)throw new IllegalArgumentException("Exam bundle must be a regular file <=10MB");return mapper.readTree(Files.readAllBytes(path));}
 public static void main(String[] args)throws Exception{
  if(args.length<2||args.length>3||!Set.of("validate","import").contains(args[0])||args.length==3&&!args[2].equals("--allow-publish"))throw new IllegalArgumentException("Use validate|import exam.json [--allow-publish]");
  var mapper=new ObjectMapper().findAndRegisterModules().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);var json=new AssessmentJson(mapper);var raw=read(Path.of(args[1]),mapper);var n=new ExamBundleValidator(json).normalize(raw);int count=0;for(var g:n.path("groups"))count+=g.path("questions").size();String outcome="validated";
  if(args[0].equals("import")){
   if(n.path("published").asBoolean()&&args.length<3)throw new IllegalArgumentException("Published content requires explicit --allow-publish; tool never changes review flags.");
   var props=new Properties();if(Files.isRegularFile(Path.of(".env.local")))try(var reader=Files.newBufferedReader(Path.of(".env.local"),StandardCharsets.UTF_8)){props.load(reader);}var ds=new DriverManagerDataSource(setting(props,"DB_URL"),setting(props,"DB_USERNAME"),setting(props,"DB_PASSWORD"));var store=new ExamStore(JdbcClient.create(ds),json,new DatabaseDialect(ds));var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));var receipt=tx.execute(s->store.imports(raw));outcome=receipt.path("outcome").asText();
  }
  System.out.println(mapper.writeValueAsString(Map.of("outcome",outcome,"slug",n.path("slug").asText(),"testType",n.path("testType").asText(),"questionCount",count,"published",n.path("published").asBoolean(),"contentVersion",json.hash(n))));
 }
 static String setting(Properties p,String key){String value=System.getenv(key);if(value==null)value=p.getProperty(key);if(value==null||value.isBlank())throw new IllegalArgumentException("Missing DB configuration: "+key);return value;}
}
