package com.tomtoeic.listening;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
/** Explicit standalone validation/import; never starts Spring, migrates schema, replaces catalog or deletes history. */
public final class VideoImportTool {
 public static void main(String[] args)throws Exception {
  if(args.length!=2||!Set.of("validate","import").contains(args[0]))throw new IllegalArgumentException("Use validate|import file-or-directory");var json=new ObjectMapper();var bundle=VideoBundleFiles.read(Path.of(args[1]),json);
  if(args[0].equals("import")){var props=new Properties();if(Files.isRegularFile(Path.of(".env.local")))try(var r=Files.newBufferedReader(Path.of(".env.local"),StandardCharsets.UTF_8)){props.load(r);}var ds=new DriverManagerDataSource(setting(props,"DB_URL"),setting(props,"DB_USERNAME"),setting(props,"DB_PASSWORD"));var db=JdbcClient.create(ds);var importer=new VideoImporter(db,json,new VideoContentService(db,json,new ListeningContentService(db,json)));new TransactionTemplate(new DataSourceTransactionManager(ds)).execute(status->importer.importBundle(bundle,false));}
  long active=java.util.stream.StreamSupport.stream(bundle.spliterator(),false).filter(n->n.path("catalogActive").asBoolean(true)).count();System.out.println(json.writeValueAsString(Map.of("mode",args[0],"videos",bundle.size(),"activeCatalogEntries",active,"replacedCatalog",false)));
 }
 static String setting(Properties p,String key){String v=System.getenv(key);if(v==null)v=p.getProperty(key);if(v==null||v.isBlank())throw new IllegalArgumentException("Missing DB setting: "+key);return v;}
}
