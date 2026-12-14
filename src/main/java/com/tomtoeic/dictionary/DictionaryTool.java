package com.tomtoeic.dictionary;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
/** Offline only; import is explicit. No SpringBoot launch, auto-migration or provider calls. */
public final class DictionaryTool {
 public static void main(String[] args)throws Exception{if(args.length!=2||!Set.of("validate","import").contains(args[0]))throw new IllegalArgumentException("Use validate|import bundle.json");var json=new com.fasterxml.jackson.databind.ObjectMapper();if(args[0].equals("validate")){var n=new DictionaryCorpusImporter(null,null,json,null).validate(Path.of(args[1]));System.out.println("Validated entries: "+n.path("entries").size());return;}
  var props=new Properties();try(var reader=Files.newBufferedReader(Path.of(".env.local"),StandardCharsets.UTF_8)){props.load(reader);}var ds=new DriverManagerDataSource(setting(props,"DB_URL"),setting(props,"DB_USERNAME"),setting(props,"DB_PASSWORD"));var importer=new DictionaryCorpusImporter(JdbcClient.create(ds),ds,json,new com.tomtoeic.common.DatabaseDialect(ds));var bundle=importer.validate(Path.of(args[1]));var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));System.out.println("Imported entries: "+tx.execute(s->importer.importBundle(bundle)));
 }
 static String setting(Properties p,String key){return Objects.requireNonNullElse(System.getenv(key),p.getProperty(key));}
}
