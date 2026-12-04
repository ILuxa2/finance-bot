package financeos.app;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import java.util.*;
public final class EditCommand {
 private static final ObjectMapper J=new ObjectMapper();
 public static ObjectNode validate(JsonNode n,Clock clock)throws AppService.Failure {
  if("workspace".equals(n.path("action").asText()))return WorkspaceCommand.validate(n,clock);
  if("transaction".equals(n.path("action").asText())){
   String id=n.path("requestId").asText(),version=n.path("expectedVersion").asText();
   if(!id.matches("[A-Za-z0-9_-]{16,80}")||!version.matches("[a-f0-9]{64}")||!n.path("commands").isArray()||n.path("commands").isEmpty()||n.path("commands").size()>16)throw new AppService.Failure(400,"invalid_transaction");
   var out=J.createObjectNode().put("action","transaction").put("requestId",id).put("expectedVersion",version);var commands=out.putArray("commands");
   for(var c:n.path("commands")){if(!c.isTextual()||c.asText().isBlank()||c.asText().length()>15000||c.asText().chars().anyMatch(x->Character.isISOControl(x)&&x!='\n'))throw new AppService.Failure(400,"invalid_transaction");commands.add(c.asText());}return out;
  }
  if("append".equals(n.path("action").asText())){
   var copy=((ObjectNode)n).deepCopy();copy.put("operationId","new-operation");copy.remove("action");var out=validate(copy,clock);
   String category=n.path("category").asText(),section=n.path("section").asText(),kind=n.path("kind").asText();
   if(!Set.of("expense","income").contains(kind)||category.isBlank()||category.length()>80||section.isBlank()||section.length()>80||category.chars().anyMatch(Character::isISOControl)||section.chars().anyMatch(Character::isISOControl))throw new AppService.Failure(400,"invalid_operation");
   out.remove("operationId");return out.put("action","append").put("category",category).put("section",section).put("kind",kind);
  }
  String id=n.path("requestId").asText(),op=n.path("operationId").asText(),version=n.path("expectedVersion").asText(),date=n.path("date").asText(),comment=n.path("comment").asText();
  boolean day=false;try{var d=LocalDate.parse(date);day=date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") && d.getYear()>=1900 && !d.isAfter(LocalDate.now(clock.withZone(ZoneId.of("Europe/Moscow"))));}catch(RuntimeException ignored){}
  if(!id.matches("[A-Za-z0-9_-]{16,80}") || op.isBlank() || op.length()>160 || op.chars().anyMatch(Character::isISOControl) || !version.matches("[0-9a-f]{64}") || !day || !n.path("kopecks").isIntegralNumber() || !n.path("kopecks").canConvertToLong() || n.path("kopecks").asLong()<=0 || n.path("kopecks").asLong()>1_000_000_000L || !n.path("comment").isTextual() || comment.length()>500 || comment.chars().anyMatch(c->Character.isISOControl(c) && c!='\n')) throw new AppService.Failure(400,"invalid_edit");
  return J.createObjectNode().put("requestId",id).put("operationId",op).put("expectedVersion",version).put("date",date).put("kopecks",n.path("kopecks").asLong()).put("comment",comment);
 }
 private static byte[] mac(byte[] key,String payload)throws Exception {var m=Mac.getInstance("HmacSHA256");m.init(new SecretKeySpec(key,"HmacSHA256"));return m.doFinal(("financeos-private-edit-v1."+payload).getBytes(StandardCharsets.UTF_8));}
 public static ObjectNode sign(byte[] key,long actor,JsonNode input,Clock clock)throws Exception {
  var n=J.createObjectNode().put("actor",actor).put("issued",clock.instant().getEpochSecond());n.set("edit",validate(input,clock));
  String payload=Base64.getUrlEncoder().withoutPadding().encodeToString(J.writeValueAsBytes(n));
  return J.createObjectNode().put("payload",payload).put("signature",Base64.getUrlEncoder().withoutPadding().encodeToString(mac(key,payload)));
 }
 public static ObjectNode verify(byte[] key,JsonNode signed,Clock clock,Set<Long> members)throws Exception {
  String payload=signed.path("payload").asText(),signature=signed.path("signature").asText();
  if(payload.length()>2200000 || !signature.matches("[A-Za-z0-9_-]{43}") || !MessageDigest.isEqual(mac(key,payload),Base64.getUrlDecoder().decode(signature)))throw new AppService.Failure(403,"private_edit_forbidden");
  var n=J.readTree(Base64.getUrlDecoder().decode(payload));long age=clock.instant().getEpochSecond()-n.path("issued").asLong();
  if(age < -30 || age>120 || !members.contains(n.path("actor").asLong()))throw new AppService.Failure(403,"private_edit_expired");
  var out=validate(n.path("edit"),clock);out.put("actor",n.path("actor").asLong());return out;
 }
}
