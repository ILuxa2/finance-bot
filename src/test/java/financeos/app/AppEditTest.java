package financeos.app;
import java.time.*;import java.util.*;import java.security.*;import com.fasterxml.jackson.databind.*;import financeos.core.*;import financeos.data.*;import financeos.vk.*;
public final class AppEditTest {
 public static void main(String[] args)throws Exception {
  var j=new ObjectMapper();var clock=Clock.fixed(Instant.parse("2026-12-04T10:00:00Z"),ZoneId.of("Europe/Moscow"));
  var db=new AppServiceTest.Memory();var service=new AppService(db,new byte[32],clock,Set.of(123L),2000000001L).personal(()->j.createObjectNode()).editable((actor,input)->j.createObjectNode().put("actor",actor));
  byte[] raw=new byte[32];new SecureRandom().nextBytes(raw);String proof=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);String code=clock.instant().getEpochSecond()+"."+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
  var edit=j.createObjectNode().put("requestId","edit-request-00000001").put("operationId","test").put("expectedVersion","a".repeat(64)).put("date","2026-12-04").put("kopecks",12550).put("comment","synthetic");
  service.confirm(code,123,2000000001L);String qa=service.session(proof).path("accessToken").asText();var initial=service.snapshot(qa,AppService.BUDGET);
  var add=j.createObjectNode().put("requestId","add-request-00000001").put("expectedRevision",1).put("kind","expense").put("kopecks",100).put("section","Питание").put("category","Еда").put("comment","before").put("date","2026-12-04");
  var saved=service.write(qa,AppService.BUDGET,add);edit.put("operationId","add-request-00000001").put("expectedVersion",saved.path("financialVersion").asText());
  var changed=service.edit(qa,AppService.BUDGET,edit);AppServiceTest.check(changed.path("balance").asLong()==9987450 && changed.path("operations").size()==1);
  AppServiceTest.check(service.edit(qa,AppService.BUDGET,edit).path("revision").equals(changed.path("revision")));
  AppServiceTest.denied(409,()->service.edit(qa,AppService.BUDGET,edit.deepCopy().put("kopecks",1)));
  AppServiceTest.denied(409,()->service.edit(qa,AppService.BUDGET,edit.deepCopy().put("requestId","edit-request-00000002")));
  AppServiceTest.denied(400,()->EditCommand.validate(edit.deepCopy().put("date","2026-12-05"),clock));
  AppServiceTest.denied(400,()->EditCommand.validate(edit.deepCopy().put("kopecks",0),clock));
  var signed=EditCommand.sign(new byte[32],123,edit,clock);AppServiceTest.check(EditCommand.verify(new byte[32],signed,clock,Set.of(123L)).path("actor").asLong()==123);
  AppServiceTest.denied(403,()->EditCommand.verify(new byte[32],signed.deepCopy().put("signature","a".repeat(43)),clock,Set.of(123L)));
  AppServiceTest.denied(403,()->EditCommand.verify(new byte[32],signed,Clock.offset(clock,Duration.ofMinutes(3)),Set.of(123L)));
  AppServiceTest.denied(403,()->EditCommand.verify(new byte[32],signed,clock,Set.of(456L)));
  // Fresh view-only grants never gain edit capability.
  raw=new byte[32];new SecureRandom().nextBytes(raw);String viewProof=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);String viewCode=clock.instant().getEpochSecond()+"."+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
  service.confirm(viewCode,123,2000000001L,AppService.MAIN);String viewToken=service.session(viewProof).path("accessToken").asText();AppServiceTest.denied(403,()->service.edit(viewToken,AppService.MAIN,edit));
  byte[] editorRaw=new byte[32];new SecureRandom().nextBytes(editorRaw);String editorProof=Base64.getUrlEncoder().withoutPadding().encodeToString(editorRaw);String editorCode=clock.instant().getEpochSecond()+"."+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(editorRaw));
  var approved=AppVkCommands.handle(service,new VkEvent("message_new",99,123,2000000001L,"edit-link","/app_link_edit "+editorCode));AppServiceTest.check(approved.text().contains("Редактирование операций"));
  var editorSession=service.session(editorProof);AppServiceTest.check(editorSession.path("canEdit").asBoolean());AppServiceTest.check(service.edit(editorSession.path("accessToken").asText(),AppService.MAIN,edit).path("actor").asLong()==123);
  // Core calculation and undo are shared with VK, no partial edit on invalid input.
  var data=new LegacyUserData(Money.of("1000"),OffsetDateTime.parse("2026-12-01T10:00:00+03:00"),List.of(new LegacyUserData.TimedEntry(OffsetDateTime.parse("2026-12-02T10:00:00+03:00"),new LedgerEntry("one",LocalDate.of(2026,12,2),EntryKind.EXPENSE,Money.of("10"),"Еда","old",false))),List.of(),LegacyExtras.empty());
  var engine=new LocalBotEngine(123,data,clock);var before=engine.exportState();try{engine.appEdit("one","2026-12-03","0","no");throw new AssertionError();}catch(IllegalArgumentException expected){}AppServiceTest.check(before.equals(engine.exportState()));
  engine.appEdit("one","2026-12-03","25.50","changed");AppServiceTest.check(engine.appSnapshot().path("balance").asLong()==97450);AppServiceTest.check(!engine.exportState().undoHistory().isEmpty());
  System.out.println("App edits: QA money, idempotency, conflicts, validation, signed internal command, view-only grant, atomic core and undo passed");
 }
}
