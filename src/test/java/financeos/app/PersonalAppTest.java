package financeos.app;
import java.time.*;
import java.util.*;
import java.security.*;
import com.fasterxml.jackson.databind.*;
import financeos.core.*;
import financeos.data.*;
import financeos.vk.*;
public final class PersonalAppTest {
 public static void main(String[] args)throws Exception {
  var clock=Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"),ZoneId.of("Europe/Moscow"));
  var entries=List.of(new LegacyUserData.TimedEntry(OffsetDateTime.parse("2026-12-03T11:00:00+03:00"),new LedgerEntry("one",LocalDate.of(2026,12,3),EntryKind.EXPENSE,Money.of("125.50"),"Еда","synthetic",false)));
  var data=new LegacyUserData(Money.of("1000"),OffsetDateTime.parse("2026-12-01T10:00:00+03:00"),entries,List.of(new BudgetPlan(YearMonth.of(2026,12),"Еда",Money.of("400"))),LegacyExtras.empty());
  var engine=new LocalBotEngine(123,data,clock);var before=engine.exportState();var projection=engine.appSnapshot();
  AppServiceTest.check(engine.exportState().equals(before));
  var expected=new LegacyReportService().calculate(data,OffsetDateTime.now(clock));
  AppServiceTest.check(projection.path("balance").asLong()==expected.actualBalance().movePointRight(2).longValueExact());
  AppServiceTest.check(projection.path("remainingPlans").asLong()==expected.remainingPlans().movePointRight(2).longValueExact());
  AppServiceTest.check(projection.path("operations").size()==1 && projection.path("readOnly").asBoolean());
  var db=new AppServiceTest.Memory();var service=new AppService(db,new byte[32],clock,Set.of(123L),2000000001L).personal(()->projection.deepCopy().put("revision",1));
  byte[] raw=new byte[32];new SecureRandom().nextBytes(raw);String proof=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
  String code=clock.instant().getEpochSecond()+"."+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
  var event=new VkEvent("message_new",99,123,2000000001L,"personal-link","/app_link_main "+code);
  AppServiceTest.check(AppVkCommands.matches(event.text()));
  AppServiceTest.check(AppVkCommands.handle(service,event).text().contains("Основной бюджет подключён"));
  String token=service.session(proof).path("accessToken").asText();
  AppServiceTest.check(service.snapshot(token,AppService.MAIN).path("balance").equals(projection.path("balance")));
  int count=db.objects.size();
  AppServiceTest.denied(403,()->service.write(token,AppService.MAIN,new ObjectMapper().createObjectNode()));
  AppServiceTest.denied(403,()->service.snapshot(token,AppService.BUDGET));
  AppServiceTest.denied(409,()->service.confirm(code,123,2000000001L));
  AppServiceTest.check(count==db.objects.size());service.revoke(token);
  AppServiceTest.denied(401,()->service.snapshot(token,AppService.MAIN));
  System.out.println("Personal read-only scope and projection checks passed");
 }
}
