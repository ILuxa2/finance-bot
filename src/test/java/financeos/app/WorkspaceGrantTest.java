package financeos.app;
import java.time.*;import java.util.*;import java.security.*;import com.fasterxml.jackson.databind.*;
public final class WorkspaceGrantTest {
 public static void main(String[] args)throws Exception {
  var clock=Clock.fixed(Instant.parse("2026-12-04T10:00:00Z"),ZoneOffset.UTC);var j=new ObjectMapper();var db=new AppServiceTest.Memory();var service=new AppService(db,new byte[32],clock,Set.of(123L),2000000001L).personal(()->j.createObjectNode()).editable((actor,input)->j.createObjectNode().put("actor",actor).put("device",input.path("device").asText()));
  byte[] raw=new byte[32];new SecureRandom().nextBytes(raw);String proof=Base64.getUrlEncoder().withoutPadding().encodeToString(raw),hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)),code=clock.instant().getEpochSecond()+"."+hash;
  var command=j.createObjectNode().put("action","workspace").put("requestId","native-command-00001").put("expectedVersion","a".repeat(64)).put("dialogRevision",-1).put("text","/start");
  service.confirm(code,123,2000000001L,AppService.MAIN,true);String old=service.session(proof).path("accessToken").asText();
  AppServiceTest.denied(403,()->service.workspace(old,AppService.MAIN,command));AppServiceTest.denied(403,()->service.edit(old,AppService.MAIN,command));
  byte[] fullRaw=new byte[32];new SecureRandom().nextBytes(fullRaw);String fullProof=Base64.getUrlEncoder().withoutPadding().encodeToString(fullRaw),fullHash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(fullRaw)),fullCode=clock.instant().getEpochSecond()+"."+fullHash;
  var reply=AppVkCommands.handle(service,new financeos.vk.VkEvent("message_new",99,123,2000000001L,"full","/app_link_full "+fullCode));AppServiceTest.check(reply.text().contains("Полное управление"));var session=service.session(fullProof);AppServiceTest.check(session.path("canManage").asBoolean());var result=service.workspace(session.path("accessToken").asText(),AppService.MAIN,command.deepCopy().put("device","f".repeat(64)));AppServiceTest.check(result.path("device").asText().equals(fullHash));
  AppServiceTest.denied(400,()->WorkspaceCommand.validate(command.deepCopy().put("text","/app_link_full x"),clock));
  AppServiceTest.denied(413,()->WorkspaceCommand.validate(command.deepCopy().put("photo","a".repeat(1200001)),clock));
  var signed=EditCommand.sign(new byte[32],123,command.deepCopy().put("device",fullHash),clock);AppServiceTest.check(EditCommand.verify(new byte[32],signed,clock,Set.of(123L)).path("action").asText().equals("workspace"));
  System.out.println("Full native grants: explicit approval, old grant isolation, edit-route escalation blocked, device binding, photo limits and signed actions passed");
  var append=j.createObjectNode().put("action","append").put("requestId","offline-request-0001").put("expectedVersion","a".repeat(64)).put("date","2026-12-03").put("kopecks",123).put("comment","synthetic").put("kind","expense").put("category","Еда").put("section","Питание");
  AppServiceTest.denied(403,()->service.edit(old,AppService.MAIN,append));
  AppServiceTest.check(service.edit(session.path("accessToken").asText(),AppService.MAIN,append).path("actor").asLong()==123);
  AppServiceTest.denied(400,()->EditCommand.validate(append.deepCopy().put("kopecks",-1),clock));
  var transaction=j.createObjectNode().put("action","transaction").put("requestId","cached-form-00001").put("expectedVersion","a".repeat(64));transaction.putArray("commands").add("/set_limit").add("10");AppServiceTest.denied(403,()->service.edit(old,AppService.MAIN,transaction));AppServiceTest.check(service.edit(session.path("accessToken").asText(),AppService.MAIN,transaction).path("actor").asLong()==123);
 }
}
