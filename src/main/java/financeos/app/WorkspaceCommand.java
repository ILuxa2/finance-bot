package financeos.app;
import com.fasterxml.jackson.databind.*;import com.fasterxml.jackson.databind.node.ObjectNode;import java.time.*;import java.util.*;
public final class WorkspaceCommand {
 private static final ObjectMapper J=new ObjectMapper();
 public static ObjectNode validate(JsonNode n,Clock clock)throws AppService.Failure {
  String id=n.path("requestId").asText(),version=n.path("expectedVersion").asText(),text=n.path("text").asText(),device=n.path("device").asText();long revision=n.path("dialogRevision").asLong(-99);
  if(!id.matches("[A-Za-z0-9_-]{16,80}") || !version.matches("[0-9a-f]{64}") || !n.path("text").isTextual() || text.length()>50000 || text.indexOf('\0')>=0 || revision < -1 || (revision==-1 && !Set.of("/start","/native_resume").contains(text)) || (!device.isEmpty()&&!device.matches("[0-9a-f]{64}")) || text.startsWith("/app_"))throw new AppService.Failure(400,"invalid_workspace_action");
  var out=J.createObjectNode().put("action","workspace").put("requestId",id).put("expectedVersion",version).put("text",text).put("dialogRevision",revision);
  if(!device.isEmpty())out.put("device",device);
  if(n.has("photo")) {String photo=n.path("photo").asText();if(photo.length()>1200000)throw new AppService.Failure(413,"receipt_too_large");try{byte[] bytes=Base64.getDecoder().decode(photo);if(bytes.length==0 || bytes.length>900000 || !((bytes[0]&255)==255 || (bytes[0]&255)==137))throw new IllegalArgumentException();}catch(IllegalArgumentException invalid){throw new AppService.Failure(400,"invalid_receipt_image");}out.put("photo",photo);}
  return out;
 }
}
