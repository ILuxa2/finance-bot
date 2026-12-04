package financeos.app;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.function.Supplier;
public final class PrivateAppEditor implements AppService.PersonalEditor {
 private final byte[] key;private final Supplier<String> iam;
 public PrivateAppEditor(byte[] key,Supplier<String> iam){this.key=key.clone();this.iam=iam;}
 public ObjectNode edit(long actor,JsonNode input)throws Exception {
  var j=new ObjectMapper();var body=j.createObjectNode();body.set("appEdit",EditCommand.sign(key,actor,input,Clock.systemUTC()));
  var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
  var request=HttpRequest.newBuilder(URI.create("https://functions.yandexcloud.net/d4ep8ea2jl4ldogoilcm?integration=raw")).timeout(Duration.ofSeconds(75)).header("Authorization","Bearer "+iam.get()).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(j.writeValueAsBytes(body))).build();
  var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());byte[] bytes;
  try(var stream=response.body()){bytes=stream.readNBytes(4*1024*1024+1);}
  if(response.statusCode()!=200 || bytes.length>4*1024*1024)throw new AppService.Failure(503,"edit_result_pending");
  JsonNode result=j.readTree(bytes);if(result.isTextual())result=j.readTree(result.asText());
  if(result.has("error"))throw new AppService.Failure(result.path("status").asInt(503),result.path("error").asText());
  if(!result.isObject() || (!AppService.MAIN.equals(result.path("budgetId").asText()) && !AppService.MAIN.equals(result.path("snapshot").path("budgetId").asText())))throw new AppService.Failure(503,"edit_result_pending");
  return (ObjectNode)result;
 }
}
