package financeos.vk;
import financeos.core.*;import financeos.data.*;import java.time.*;import java.nio.file.*;import java.util.*;import java.math.BigDecimal;
public final class SectionBudgetTest {
 static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"),ZoneId.of("Europe/Moscow"));static long seq;
 static BotReply send(LocalBotEngine e,String s){var r=e.handle(new VkEvent("message_new",99,42,42,"sb-"+(++seq),s)).orElseThrow();new VkKeyboardFactory().keyboard(r.buttons()==null?MenuCatalog.buttons(r.screen()):r.buttons());return r;}
 static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
 static void has(BotReply r,String s){check(r.text().contains(s),"Missing "+s+" in "+r.text());}
 static void budget(LocalBotEngine e,String month,String section,String amount){send(e,"/section_budget");send(e,month);send(e,section);send(e,amount);}
 static LocalBotEngine reload(LocalBotEngine e,LegacyUserData data,Path file)throws Exception{var store=new LocalStateFile(file,42,data);store.save(e.exportState());var n=new LocalBotEngine(42,data,CLOCK);n.restoreState(store.load().orElseThrow());return n;}
 static void category(LocalBotEngine e,String name){send(e,"/sections");send(e,"/section_pick");send(e,"Машина");send(e,"/category_new");send(e,name);send(e,"/section_confirm");}
 public static void main(String[] args)throws Exception{
  var at=OffsetDateTime.now(CLOCK);var month=YearMonth.from(at);var data=new LegacyUserData(Money.of("20000"),at.minusDays(1),List.of(),List.of(new BudgetPlan(month,"Продукты",Money.of("1000"))));
  var config=new CategorySections(List.of("Машина","Питание"),Map.of("Продукты","Питание"),Map.of(),Set.of());var e=new LocalBotEngine(42,data,CLOCK);var f=LocalBotEngine.class.getDeclaredField("categorySections");f.setAccessible(true);f.set(e,config);
  var dir=Files.createTempDirectory("section-budget-");var file=dir.resolve("state.json");try{
   budget(e,"2026-12","Машина","10000");check(e.exportState().plans().isEmpty(),"Preview saved envelope");e=reload(e,data,file);has(send(e,"/section_budget_confirm"),"сохранён");has(send(e,"/report"),"Свободные деньги · 9000.00");check(e.exportState().categorySections().assignments().size()==1,"Fake category created");
   var pf=send(e,"/plan_fact_current");has(pf,"МАШИНА");has(pf,"Нераспределённый бюджет · 10 000 ₽");check(!pf.text().contains("@section-budget:"),"Internal storage leaked");
   var sections=send(e,"/expense");check(sections.buttons().stream().anyMatch(b->b.label().equals("Машина")),"Empty budgeted section hidden");send(e,"Машина");send(e,"Бензин");has(send(e,"2000, заправка"),"сохранён");has(send(e,"/report"),"Фактический баланс · 18000.00");has(send(e,"/report"),"Свободные деньги · 9000.00");has(send(e,"/plan_fact_current"),"Нераспределённый бюджет · 8 000 ₽");
   send(e,"/add_plan");send(e,"3000, Бензин");has(send(e,"/report"),"Планы за месяц · 11000.00");has(send(e,"/plan_fact_current"),"Нераспределённый бюджет · 7 000 ₽");
   category(e,"Мойка");send(e,"/add_plan");has(send(e,"9000, Мойка"),"не помещается");check(e.exportState().plans().stream().noneMatch(p->p.category().equals("Мойка")),"Overflow saved silently");
   budget(e,"2026-12","Машина","12000");send(e,"/section_budget_confirm");send(e,"/add_plan");send(e,"9000, Мойка");has(send(e,"/report"),"Планы за месяц · 13000.00");has(send(e,"/report"),"Свободные деньги · 7000.00");
   budget(e,"2027-01","Машина","5000");e=reload(e,data,file);send(e,"/section_budget_confirm");has(send(e,"/report"),"Планы за месяц · 13000.00");send(e,"/undo");check(SectionBudgets.total(e.exportState().plans(),month.plusMonths(1),"Машина").isEmpty(),"Future budget undo");
   send(e,"/sections");send(e,"/section_pick");send(e,"Машина");send(e,"/section_rename");send(e,"Автомобиль");send(e,"/section_confirm");has(send(e,"/plan_fact_current"),"АВТОМОБИЛЬ");has(send(e,"/report"),"Планы за месяц · 13000.00");send(e,"/undo");
   send(e,"/plan_copy_next");has(send(e,"/plan_copy_confirm"),"План скопирован");send(e,"/plan_fact_month");has(send(e,"2027-01"),"План · 13 000");
   var copied=e.exportState();check(SectionBudgets.total(copied.plans(),month.plusMonths(1),"Машина").orElseThrow().compareTo(Money.of("12000"))==0,"Full envelope not copied");
   send(e,"/delete_plan");send(e,"2027-01");send(e,"Машина");var delete=send(e,"/delete_plan_section_all");has(delete,"Сумма · 12000.00");check(!delete.text().contains("@section-budget:"),"Delete leaked metadata");has(send(e,"/section_confirm"),"План удалён");
   var rawAfterDelete=new PlanEditService().apply(new LegacyUserData(data.startingBalance(),data.snapshotTime(),data.transactions(),java.util.stream.Stream.concat(data.plans().stream(),e.exportState().plans().stream()).toList()),e.exportState().planEdits());check(SectionBudgets.total(rawAfterDelete.plans(),month.plusMonths(1),"Машина").isEmpty(),"Section deletion retained budget");send(e,"/undo");send(e,"/undo");
   send(e,"/plan_edit_current");send(e,"Машина");send(e,"Бензин");send(e,"/plan_edit_name");has(send(e,"Топливо"),"Сохранить изменение");send(e,"/plan_edit_confirm");has(send(e,"/report"),"Планы за месяц · 13000.00");has(send(e,"/plan_fact_current"),"МАШИНА");send(e,"/undo");
   var before=e.exportState();send(e,"/section_budget");has(send(e,"2026-11"),"текущего");check(e.exportState().plans().equals(before.plans()),"Past month changed");
   var raw=new LegacyUserData(Money.of("20000"),at,List.of(new LegacyUserData.TimedEntry(at,new LedgerEntry("x",at.toLocalDate(),EntryKind.EXPENSE,Money.of("2000"),"Бензин","",false))),List.of(new BudgetPlan(month,SectionBudgets.key("Машина"),Money.of("10000")),new BudgetPlan(month,"Бензин",Money.of("3000"))));
   var cfg=config.assign("Бензин","Машина");var projected=SectionBudgets.project(raw,cfg,at);var totals=new BudgetService().calculate(month,projected.plans(),projected.transactions().stream().map(LegacyUserData.TimedEntry::entry).toList());check(totals.planned().compareTo(Money.of("10000"))==0,"Envelope counted twice");check(totals.remaining().compareTo(Money.of("8000"))==0,"Spend debited twice");
   check(raw.plans().size()==2&&projected.transactions().equals(raw.transactions()),"Projection mutated raw ledger");check(cfg.renameSection("Машина","Авто").renameSection("Авто","Машина").canonical(SectionBudgets.key("Машина")).equals(SectionBudgets.key("Машина")),"Envelope rename cycle");
   check(new ChartService().prepare(ChartKind.PLAN,projected,at).labels().stream().noneMatch(SectionBudgets::internal),"Chart leaked storage key");
   var pruned=CategoryMaintenance.prune(config,List.of(SectionBudgets.key("Машина")),Set.of());check(pruned.allSections().contains("Машина"),"Empty budgeted section pruned");
  }finally{Files.deleteIfExists(file);Files.deleteIfExists(dir);}
  System.out.println("Section budgets: empty setup, no fake categories, allocation, expense, overflow, months, rename, restart/undo and stable balance passed.");
 }
}
