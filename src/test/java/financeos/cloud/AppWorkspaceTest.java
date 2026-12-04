package financeos.cloud;
import com.fasterxml.jackson.databind.*;import com.fasterxml.jackson.databind.node.*;import financeos.data.*;import financeos.vk.*;import financeos.app.*;
import java.nio.file.*;import java.time.*;import java.util.*;
public final class AppWorkspaceTest {
 static final ObjectMapper J=new ObjectMapper();static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-04T10:00:00Z"),ZoneId.of("Europe/Moscow"));static byte[] backup,state;static long seq;
 static final Map<String,Long> revisions=new HashMap<>();
 static void check(boolean yes){if(!yes)throw new AssertionError();}
 static ObjectNode send(String device,String text)throws Exception {
  var input=J.createObjectNode().put("action","workspace").put("requestId","workspace-request-"+(++seq)).put("actor",42).put("device",device).put("expectedVersion",FinanceSnapshots.version(state)).put("dialogRevision",text.equals("/start")?-1:revisions.getOrDefault(device,0L)).put("text",text);
  var result=AppWorkspace.run(backup,state,42,2000000001L,99,Set.of(42L),CLOCK,input,e->"ИТОГ 660.00");
  if(FinanceSnapshots.project(state).equals(FinanceSnapshots.project(result.state())) && !FinanceSnapshots.version(state).equals(FinanceSnapshots.version(result.state())))throw new AssertionError("UI changed financial hash: "+text);
  state=result.state();revisions.put(device,result.dialog().path("revision").asLong());return result.dialog();
 }
 static String button(JsonNode dialog,String contains){for(var b:dialog.path("buttons"))if(b.path("label").asText().toLowerCase().contains(contains.toLowerCase()))return b.path("command").asText();throw new AssertionError("Missing button "+contains+" in "+dialog.path("text"));}
 static long balance()throws Exception{return PersonalAppProjection.render(backup,state,42,2000000001L,Set.of(42L),CLOCK).path("balance").asLong();}
 public static void main(String[] args)throws Exception {
  var sheets=new LinkedHashMap<String,List<Map<String,String>>>();LegacySheetSchema.headers().keySet().forEach(k->sheets.put(k,List.of()));
  sheets.put("StartupState",List.of(Map.of("telegram_user_id","7","created_at","2026-12-01T10:00:00+03:00","total_balance","1000")));
  sheets.put("Categories",List.of(Map.of("telegram_user_id","7","category_name","Еда","status","active"),Map.of("telegram_user_id","7","category_name","Зарплата","status","active")));
  sheets.put("BudgetPlan",List.of(Map.of("telegram_user_id","7","month","2026-12","category","Еда","planned_amount","100")));
  backup=J.writeValueAsBytes(Map.of("formatVersion",1,"sheets",sheets));var data=new LegacyDataMapper().user(sheets,"7");var temp=Files.createTempFile("native-test-",".json");
  try{var engine=new LocalBotEngine(42,data,CLOCK);new LocalStateFile(temp,42,data).save(engine.exportState());var root=(ObjectNode)J.readTree(Files.readAllBytes(temp));root.put("pendingCategory","VK draft preserved");root.put("unknown","preserved");state=J.writeValueAsBytes(root);}finally{Files.deleteIfExists(temp);}
  var dayView=J.createObjectNode().put("asOf","2026-12-04T20:59:00Z");check(!PersonalAppProjection.stale(dayView,Clock.fixed(Instant.parse("2026-12-04T20:59:59Z"),ZoneOffset.UTC)));check(PersonalAppProjection.stale(dayView,Clock.fixed(Instant.parse("2026-12-04T21:00:00Z"),ZoneOffset.UTC)));
  String a="a".repeat(64),b="b".repeat(64);send(a,"/start");send(a,"/defaults_skip");send(a,"/expense");send(a,"Еда");send(b,"/start");send(a,"10, synthetic expense");check(balance()==99000);
  var root=J.readTree(state);check(root.path("pendingCategory").asText().equals("VK draft preserved"));check(root.path("unknown").asText().equals("preserved"));check(root.path("appSessions").size()==2);
  send(a,"/edit_operations");send(a,"local-1");var card=send(a,"/edit_delete");check(card.path("text").asText().contains("Удал"));send(a,"/edit_delete_confirm");check(balance()==100000);send(a,"/undo");check(balance()==99000);
  send(a,"/income");send(a,"Зарплата");send(a,"20, synthetic income");check(balance()==101000);
  for(String command:List.of("/plans","/plan_fact","/debts","/goals","/regular","/regular_pending","/forecast","/report","/history_all","/sections","/limits","/preferences","/help")){send(b,"/start");var reply=send(b,command);check(!reply.path("text").asText().isBlank());}
  check(balance()==101000);
  String version=FinanceSnapshots.version(state);long oldRev=revisions.get(b);var resumed=send(b,"/native_resume");check(resumed.path("revision").asLong()==oldRev);check(FinanceSnapshots.version(state).equals(version));
  var photo=J.createObjectNode().put("action","workspace").put("actor",42).put("device",b).put("requestId","photo-workspace-001").put("dialogRevision",revisions.get(b)).put("text","").put("photo",Base64.getEncoder().encodeToString(new byte[]{(byte)255,(byte)216,(byte)255}));
  var photoResult=AppWorkspace.run(backup,state,42,2000000001L,99,Set.of(42L),CLOCK,photo,e->"ИТОГ 660.00");check(photoResult.dialog().path("text").asText().contains("660"));state=photoResult.state();revisions.put(b,photoResult.dialog().path("revision").asLong());check(balance()==101000);send(b,"/start");
  // Manual receipt and category allocation use exactly the same core flow.
  send(a,"/receipt");var receipt=send(a,"660");receipt=send(a,button(receipt,"Одной"));receipt=send(a,"Еда");
  check(receipt.path("text").asText().contains("660"));
  // Only confirming the final receipt can change money.
  long before=balance();for(var item:receipt.path("buttons"))if(item.path("label").asText().contains("Сохран")){send(a,item.path("command").asText());break;}
  check(balance()==before-66000);
  var source=(ObjectNode)J.readTree(state);var session=source.path("appSessions").path(a);var stale=J.createObjectNode().put("actor",42).put("device",a).put("requestId","workspace-stale-0001").put("text","1, duplicate").put("dialogRevision",session.path("revision").asLong()-1);
  try{AppWorkspace.run(backup,state,42,2000000001L,99,Set.of(42L),CLOCK,stale,e->"");throw new AssertionError();}catch(AppService.Failure expected){check(expected.code.equals("dialog_conflict"));}
  // Saving the VK state must not discard native drafts.
  var dir=Files.createTempDirectory("native-preserve-");var file=dir.resolve("state.json");try{Files.write(file,state);var local=new LocalStateFile(file,42,data);var loaded=local.load().orElseThrow();local.save(loaded);check(J.readTree(Files.readAllBytes(file)).path("appSessions").equals(source.path("appSessions")));}finally{Files.deleteIfExists(file);Files.deleteIfExists(dir);}
  System.out.println("Native workspace: independent VK/device drafts, expense/income/delete/undo, financial views, receipt allocation, stale actions and persistence passed");
 }
}
