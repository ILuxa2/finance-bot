package financeos.cloud;
import com.fasterxml.jackson.databind.*;import com.fasterxml.jackson.databind.node.*;import financeos.data.*;import financeos.vk.*;import financeos.core.Screen;
import java.nio.file.*;import java.time.*;import java.util.*;
/** Native interactive client of the existing business workflows, with per-device UI isolation. */
public final class AppWorkspace {
 private static final ObjectMapper J=new ObjectMapper();
 public record Result(byte[] state,ObjectNode dialog){}
 public static Result run(byte[] backup,byte[] state,long owner,long peer,long group,Set<Long> members,Clock clock,JsonNode input,ReceiptReader reader)throws Exception {
  var root=(ObjectNode)J.readTree(state);var sessions=root.withObject("/appSessions");String device=input.path("device").asText();long actor=input.path("actor").asLong();
  if(!device.matches("[0-9a-f]{64}") || !members.contains(actor))throw new financeos.app.AppService.Failure(403,"workspace_forbidden");
  long now=clock.instant().getEpochSecond();var remove=new ArrayList<String>();sessions.fields().forEachRemaining(e->{if(e.getValue().path("expires").asLong()<now)remove.add(e.getKey());});remove.forEach(sessions::remove);
  var prior=sessions.path(device);long revision=prior.path("revision").asLong();
  if(!prior.isMissingNode() && prior.path("actor").asLong()!=actor)throw new financeos.app.AppService.Failure(403,"workspace_forbidden");
  if(prior.isMissingNode() && sessions.size()>=8)throw new financeos.app.AppService.Failure(409,"workspace_device_limit");
  if(input.path("text").asText().equals("/native_resume") && prior.path("dialog").isObject())return new Result(state,((ObjectNode)prior.path("dialog")).deepCopy());
  if(!input.path("text").asText().equals("/native_resume") && input.path("dialogRevision").asLong()!=-1 && input.path("dialogRevision").asLong()!=revision)throw new financeos.app.AppService.Failure(409,"dialog_conflict");
  Path dir=Files.createTempDirectory("financeos-workspace-");Path base=dir.resolve("base.json"),local=dir.resolve("state.json");
  try {
   Files.write(base,backup);var sheets=new LocalSheetBackupReader().read(base);var ids=new TreeSet<String>();for(var row:sheets.get("StartupState")){String id=row.getOrDefault("telegram_user_id","");if(!id.isBlank())ids.add(id);}if(ids.size()!=1)throw new IllegalStateException("Expected one budget");
   var data=new LegacyDataMapper().user(sheets,ids.first());var engine=new LocalBotEngine(owner,Set.of(owner,peer),data,clock,members).receiptReader(reader);
   var file=new LocalStateFile(local,owner,data);file.save(engine.exportState());var defaults=(ObjectNode)J.readTree(Files.readAllBytes(local));
   var prepared=root.deepCopy();SharedChatState.applyUi(prepared,prior.path("ui").isObject()?(ObjectNode)prior.path("ui"):SharedChatState.ui(defaults));
   Files.write(local,J.writeValueAsBytes(prepared));engine.restoreState(file.load().orElseThrow());
   String text=input.path("text").asText();if(text.equals("/native_resume"))text="/start";BotReply reply;
   if(text.startsWith("/app_"))throw new financeos.app.AppService.Failure(400,"unsupported_workspace_action");
   if(text.startsWith("/chat_")) {
    reply=new BotReply("🧹 Переписка VK и её автоочистка управляются в самом VK-боте. В приложении можно очистить защищённый кэш устройства; финансовые данные сохранятся.",Screen.PREFERENCES,null,List.of(new MenuButton("Кэш устройства","client:cache"),new MenuButton("⬅️ Назад","/back"),new MenuButton("🏠 Меню","/start")));
   }else{
    var photos=input.has("photo")?List.of("https://app.invalid/local-receipt"):List.<String>of();
    reply=engine.handle(new VkEvent("message_new",group,actor,peer,"native-"+input.path("requestId").asText(),text,0,photos)).orElseThrow(()->new IllegalStateException("No workspace reply"));
   }
   try{engine.appSnapshot();}catch(ArithmeticException invalid){throw new financeos.app.AppService.Failure(400,"financial_amount_too_large");}
   file.save(engine.exportState());var saved=(ObjectNode)J.readTree(Files.readAllBytes(local));
   // Preserve the VK UI and other members' drafts, replacing only business state/settings.
   saved.fields().forEachRemaining(e->{String k=e.getKey();if(!SharedChatState.uiField(k)&&!Set.of("seenEvents","appSessions","memberSessions","uiActorId","operationAuthors").contains(k))root.set(k,e.getValue().deepCopy());});
   var authors=root.path("operationAuthors").isObject()?(ObjectNode)root.path("operationAuthors"):J.createObjectNode();var existing=new HashSet<String>();for(var e:J.readTree(state).path("entries"))existing.add(e.path("id").asText());for(var e:root.path("entries"))if(!existing.contains(e.path("id").asText()))authors.put(e.path("id").asText(),actor);if(!authors.isEmpty())root.set("operationAuthors",authors);
   var session=J.createObjectNode().put("actor",actor).put("expires",now+7*86400).put("revision",revision+1);session.set("ui",SharedChatState.ui(saved));sessions.set(device,session);
   var dialog=J.createObjectNode().put("revision",revision+1).put("screen",reply.screen().name()).put("text",reply.text()).put("asOf",clock.instant().toString()).put("hasInput",!saved.path("pending").asText().equals("NONE"));
   var buttons=dialog.putArray("buttons");for(var b:reply.buttons()==null?MenuCatalog.buttons(reply.screen()):reply.buttons())buttons.addObject().put("label",b.label()).put("command",b.command());
   var images=dialog.putArray("images");long total=0;for(byte[] image:reply.images()){total+=image.length;if(total>2100000)throw new financeos.app.AppService.Failure(413,"workspace_images_too_large");images.add(Base64.getEncoder().encodeToString(image));}
   var persisted=dialog.deepCopy();persisted.putArray("images");session.set("dialog",persisted);
   return new Result(J.writeValueAsBytes(root),dialog);
  }finally{Files.deleteIfExists(local);Files.deleteIfExists(base);Files.deleteIfExists(dir);}
 }
}
