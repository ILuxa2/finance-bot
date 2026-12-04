package financeos.vk;
import com.fasterxml.jackson.databind.*;import financeos.data.*;import financeos.core.*;import java.time.*;import java.util.*;
public final class NativeCacheActionsTest {
 static final ObjectMapper J=new ObjectMapper();static LocalBotEngine engine;
 static void run(String... commands)throws Exception{try{engine.appTransaction(J.valueToTree(commands));}catch(Exception e){throw new AssertionError("Failed form: "+Arrays.toString(commands),e);}}
 static void check(boolean yes){if(!yes)throw new AssertionError();}
 public static void main(String[] args)throws Exception{
  var at=OffsetDateTime.parse("2026-12-04T10:00:00+03:00");engine=new LocalBotEngine(42,new LegacyUserData(Money.of("1000"),at.minusDays(1),List.of(),List.of()),Clock.fixed(at.toInstant(),ZoneId.of("Europe/Moscow")));
  run("/defaults_setup","/defaults_confirm");run("/section_new","Гараж","/section_confirm");run("/section_pick","Гараж","/category_new","Шины","/section_confirm");
  run("/add_plan","50, Шины");run("/plan_edit_current","Шины","/plan_edit_amount","60","/plan_edit_confirm");
  run("/section_budget","2026-12","Гараж","100","/section_budget_confirm");
  run("/section_pick","Гараж","/section_categories","Шины","/category_rename","Колёса","/section_confirm");
  run("/add_debt","Кредит; 100; 20; 19");run("/edit_debt","Кредит; 90; 20; 19");run("/pay_debt","Кредит; 10");
  run("/add_goal","Отдых; 100; 10");run("/fund_goal","Отдых; 5");run("/close_goal","Отдых");run("/set_limit","20");run("/transfer","3, кошелёк");
  run("/salary_rule","50; 4; synthetic");run("/regular_confirm","rule-1@2026-12-04","/regular_accept");run("/payment_rule","1; 4; Колёса; synthetic");run("/regular_skip","rule-2@2026-12-04");run("/regular_delete","rule-2");
  var before=engine.appSnapshot();check(before.path("resources").path("debts").size()==1);check(before.path("cachedViews").has("/forecast"));check(before.path("monthViews").size()==25);
  var receipt=J.createObjectNode().put("fingerprint","a".repeat(32)).put("total","6").put("date","2026-12-04").put("store","synthetic");receipt.putArray("parts").addObject().put("category","Колёса").put("amount","6");long balance=before.path("balance").asLong();run("/native_receipt",receipt.toString());check(engine.appSnapshot().path("balance").asLong()==balance-600);
  run("/delete_plan","2026-12","Гараж","Колёса","/delete_plan_confirm");run("/undo");
  run("/section_pick","Гараж","/category_new","Летние","/section_confirm");run("/section_pick","Гараж","/section_categories","Летние","/category_merge","Колёса","/section_confirm");
  run("/section_new","Сервис","/section_confirm");run("/section_pick","Гараж","/section_categories","Колёса","/category_move","Сервис","/section_confirm");
  run("/section_pick","Сервис","/section_rename","Обслуживание","/section_confirm");
  run("/section_pick","Обслуживание","/section_delete","Гараж","/section_confirm");
  run("/plan_copy_month","2027-01","/plan_copy_confirm");
  run("/native_plan_edit",J.createObjectNode().put("month","2027-01").put("source","Колёса").put("category","Колёса").put("amount","70").toString());
  run("/edit_debt","Кредит; 0; 20; 19");run("/close_debt","Кредит");run("/close_goal","Отдых");
  var state=engine.exportState();engine.appSnapshot();check(engine.exportState().equals(state));
  // Two financial writes in a single form are rejected; callers discard this temporary engine.
  try{engine.appTransaction(J.valueToTree(List.of("/set_limit","30","/set_limit","40")));throw new AssertionError();}catch(IllegalArgumentException expected){}
  System.out.println("Native cached forms: plans, section budgets, catalog changes, debts, goals, rules, limits, transfers, immutable cached views and partial-write rejection passed");
 }
}
