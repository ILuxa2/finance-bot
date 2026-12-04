package financeos.cloud;
import com.fasterxml.jackson.databind.*;import com.fasterxml.jackson.databind.node.*;import com.sun.net.httpserver.HttpServer;
import financeos.data.*;import financeos.vk.*;import java.net.*;import java.net.http.*;import java.nio.file.*;import java.time.*;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;
public final class AppEditTransactionTest {
 static void check(boolean yes){if(!yes)throw new AssertionError();}
 static String etag(byte[] bytes){return "\""+FinanceSnapshots.hash(bytes)+"\"";}
 public static void main(String[] args)throws Exception {
  var j=new ObjectMapper();var objects=new ConcurrentHashMap<String,byte[]>();var conflict=new AtomicBoolean(true);var lose=new AtomicBoolean(false);var commits=new AtomicInteger();
  var sheets=new LinkedHashMap<String,List<Map<String,String>>>();LegacySheetSchema.headers().keySet().forEach(k->sheets.put(k,List.of()));
  sheets.put("StartupState",List.of(Map.of("telegram_user_id","7","created_at","2026-12-01T10:00:00+03:00","total_balance","1000")));
  byte[] base=j.writeValueAsBytes(Map.of("formatVersion",1,"sheets",sheets));var data=new LegacyDataMapper().user(sheets,"7");
  var temp=Files.createTempFile("app-edit-test-",".json");byte[] state;
  try {var engine=new LocalBotEngine(42,data,Clock.systemUTC());new LocalStateFile(temp,42,data).save(engine.exportState());var root=(ObjectNode)j.readTree(Files.readAllBytes(temp));
   ((ArrayNode)root.path("entries")).addObject().put("timestamp","2026-12-02T10:00:00+03:00").put("id","local-1").put("date","2026-12-02").put("kind","EXPENSE").put("amount","10").put("category","Еда").put("description","before").put("planned",false);
   root.put("nextEntryId",2);root.put("uiActorId",42);root.putObject("memberSessions").putObject("999").put("pendingCategory","keep-draft");root.put("unknownMetadata","preserved");state=j.writeValueAsBytes(root);
  } finally {Files.deleteIfExists(temp);}
  objects.put("/test-bucket/base.json",base);objects.put("/test-bucket/state.json",j.writeValueAsBytes(new CloudVkProcessor.Envelope(1,Base64.getEncoder().encodeToString(state),new LinkedHashMap<>(),new LinkedHashSet<>(),"",123)));
  var server=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),0),0);
  server.createContext("/test-bucket/",x->{try{String path=x.getRequestURI().getPath();var old=objects.get(path);if(x.getRequestMethod().equals("GET")){if(old==null){x.sendResponseHeaders(404,-1);return;}x.getResponseHeaders().set("ETag",etag(old));x.sendResponseHeaders(200,old.length);x.getResponseBody().write(old);}
   else if(x.getRequestMethod().equals("PUT")){byte[] bytes=x.getRequestBody().readAllBytes();boolean valid=old==null?"*".equals(x.getRequestHeaders().getFirst("If-None-Match")):etag(old).equals(x.getRequestHeaders().getFirst("If-Match"));
    if(!valid || (path.endsWith("state.json") && conflict.getAndSet(false))){x.sendResponseHeaders(412,-1);return;}
    objects.put(path,bytes);if(path.endsWith("state.json")){commits.incrementAndGet();if(lose.getAndSet(false)){x.sendResponseHeaders(503,-1);return;}}
    x.getResponseHeaders().set("ETag",etag(bytes));x.sendResponseHeaders(200,-1);
   }else{x.sendResponseHeaders(405,-1);}
  }finally{x.close();}});server.start();
  try {
   var endpoint=URI.create("http://localhost:"+server.getAddress().getPort());var client=HttpClient.newHttpClient();
   var processor=new CloudVkProcessor(client,endpoint,endpoint.resolve("/history"),endpoint.resolve("/send"),endpoint.resolve("/members"),()->"synthetic","test-bucket","synthetic",99,42,2000000001L,"base.json","state.json",Set.of(42L));
   var target=new ObjectStorageStateStore(client,endpoint,"test-bucket","read-v1/main.json",()->"synthetic");
   var edit=j.createObjectNode().put("actor",42).put("requestId","edit-cloud-request01").put("operationId","local-1").put("expectedVersion",FinanceSnapshots.version(state)).put("date","2026-12-03").put("kopecks",2550).put("comment","after");
   var result=j.readTree(processor.editVerified(edit,target));check(result.path("balance").asLong()==97450);check(commits.get()==1);
   var envelope=j.readTree(objects.get("/test-bucket/state.json"));var next=j.readTree(Base64.getDecoder().decode(envelope.path("stateBase64").asText()));check(next.path("unknownMetadata").asText().equals("preserved"));check(next.path("memberSessions").path("999").path("pendingCategory").asText().equals("keep-draft"));check(envelope.path("lastConversationMessageId").asLong()==123);check(next.path("undoHistory").size()==1);
   check(j.readTree(processor.editVerified(edit,target)).path("balance").asLong()==97450);check(commits.get()==1);
   try{processor.editVerified(edit.deepCopy().put("requestId","edit-cloud-request02"),target);throw new AssertionError();}catch(financeos.app.AppService.Failure expected){check(expected.status==409);}
   var second=edit.deepCopy().put("requestId","edit-cloud-request03").put("expectedVersion",result.path("financialVersion").asText()).put("kopecks",3000);lose.set(true);
   try{processor.editVerified(second,target);throw new AssertionError();}catch(java.io.IOException expected){}
   check(commits.get()==2);check(j.readTree(processor.editVerified(second,target)).path("balance").asLong()==97000);check(commits.get()==2);
   var currentState=Base64.getDecoder().decode(j.readTree(objects.get("/test-bucket/state.json")).path("stateBase64").asText());
   var command=j.createObjectNode().put("action","workspace").put("actor",42).put("device","a".repeat(64)).put("requestId","workspace-cloud-0001").put("expectedVersion",FinanceSnapshots.version(currentState)).put("dialogRevision",-1).put("text","/start");
   var workspace=j.readTree(processor.workspaceVerified(command,target,e->"ИТОГ 660.00"));check(workspace.path("snapshot").path("balance").asLong()==97000);check(commits.get()==3);
   check(j.readTree(processor.workspaceVerified(command,target,e->"unused")).path("dialog").equals(workspace.path("dialog")));check(commits.get()==3);
   var nextCommand=command.deepCopy().put("expectedVersion",workspace.path("snapshot").path("financialVersion").asText()).put("requestId","workspace-cloud-0002").put("dialogRevision",workspace.path("dialog").path("revision").asLong()).put("text","/expense");lose.set(true);
   try{processor.workspaceVerified(nextCommand,target,e->"unused");throw new AssertionError();}catch(java.io.IOException expected){}
   check(commits.get()==4);check(j.readTree(processor.workspaceVerified(nextCommand,target,e->"unused")).path("dialog").path("revision").asLong()==2);check(commits.get()==4);
   // A stale read model must be repaired even though the rejected action changes no finances.
   var staleView=(ObjectNode)j.readTree(objects.get("/test-bucket/read-v1/main.json"));staleView.put("financialVersion","0".repeat(64));objects.put("/test-bucket/read-v1/main.json",j.writeValueAsBytes(staleView));
   var staleCommand=nextCommand.deepCopy().put("requestId","workspace-stale-view").put("expectedVersion","0".repeat(64));
   int savedCount=commits.get();
   try{processor.workspaceVerified(staleCommand,target,e->"unused");throw new AssertionError();}catch(financeos.app.AppService.Failure expected){check(expected.code.equals("revision_conflict"));}
   var actual=Base64.getDecoder().decode(j.readTree(objects.get("/test-bucket/state.json")).path("stateBase64").asText());
   var repaired=j.readTree(objects.get("/test-bucket/read-v1/main.json"));check(repaired.path("financialVersion").asText().equals(FinanceSnapshots.version(actual)));check(commits.get()==savedCount);
   var opened=j.readTree(processor.workspaceVerified(nextCommand.deepCopy().put("requestId","workspace-after-sync").put("expectedVersion",repaired.path("financialVersion").asText()).put("dialogRevision",-1).put("text","/start"),target,e->"unused"));
   var expense=j.readTree(processor.workspaceVerified(nextCommand.deepCopy().put("requestId","workspace-open-expense").put("expectedVersion",opened.path("snapshot").path("financialVersion").asText()).put("dialogRevision",opened.path("dialog").path("revision").asLong()).put("text","/expense"),target,e->"unused"));check(!expense.path("dialog").path("text").asText().isBlank());
   var append=j.createObjectNode().put("action","append").put("actor",42).put("requestId","offline-expense-001").put("expectedVersion","0".repeat(64)).put("date","2026-12-03").put("kopecks",123).put("comment","offline test").put("kind","expense").put("category","Еда").put("section","Прочее");
   var added=j.readTree(processor.editVerified(append,target));check(added.path("balance").asLong()==96877);
   var replayed=j.readTree(processor.editVerified(append,target));check(replayed.path("balance").asLong()==96877);
   // Evict the transient receipt: the permanent ledger ID still prevents a duplicate.
   var withoutReceipt=(ObjectNode)j.readTree(objects.get("/test-bucket/state.json"));((ObjectNode)withoutReceipt.path("replies")).remove("app-edit:offline-expense-001");objects.put("/test-bucket/state.json",j.writeValueAsBytes(withoutReceipt));
   check(j.readTree(processor.editVerified(append,target)).path("balance").asLong()==96877);
   var reset=(ObjectNode)j.readTree(objects.get("/test-bucket/state.json"));var rolledBack=(ObjectNode)j.readTree(Base64.getDecoder().decode(reset.path("stateBase64").asText()));
   ((ArrayNode)rolledBack.path("entries")).remove(rolledBack.path("entries").size()-1);reset.put("stateBase64",Base64.getEncoder().encodeToString(j.writeValueAsBytes(rolledBack)));((ObjectNode)reset.path("replies")).remove("app-edit:offline-expense-001");objects.put("/test-bucket/state.json",j.writeValueAsBytes(reset));
   check(j.readTree(processor.editVerified(append,target)).path("balance").asLong()==97000);
   try{processor.editVerified(append.deepCopy().put("requestId","offline-expense-002").put("section","Удалённый раздел"),target);throw new AssertionError();}catch(IllegalArgumentException expected){}
   check(Arrays.equals(base,objects.get("/test-bucket/base.json")));
   var formState=Base64.getDecoder().decode(j.readTree(objects.get("/test-bucket/state.json")).path("stateBase64").asText());
   var form=j.createObjectNode().put("action","transaction").put("actor",42).put("requestId","cached-form-00001").put("expectedVersion",FinanceSnapshots.version(formState));form.putArray("commands").add("/set_limit").add("100");
   var formResult=j.readTree(processor.editVerified(form,target));check(formResult.path("balance").asLong()==97000);check(formResult.path("cachedViews").has("/debt_list"));int count=commits.get();processor.editVerified(form,target);check(commits.get()==count);
   var stable=objects.get("/test-bucket/state.json");var failed=form.deepCopy().put("requestId","cached-form-00002").put("expectedVersion",formResult.path("financialVersion").asText());failed.putArray("commands").add("/set_limit").add("200").add("/transfer").add("1, invalid batch");
   try{processor.editVerified(failed,target);throw new AssertionError();}catch(IllegalArgumentException expected){}check(Arrays.equals(stable,objects.get("/test-bucket/state.json")));
   System.out.println("App edit transaction: synthetic source, CAS retry, lost commit response, deduplication, conflict, private projection, recovery and shared drafts preserved");
  } finally {server.stop(0);}
 }
}
