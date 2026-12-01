package financeos.core;
import financeos.data.LegacyUserData;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
/** Durable envelope metadata shares plan storage; it is never a user category.
 * Projection distributes only unallocated envelope money, without rewriting the ledger. */
public final class SectionBudgets {
    private static final String PREFIX="@section-budget:";
    public static boolean internal(String category){return category!=null&&category.strip().regionMatches(true,0,PREFIX,0,PREFIX.length());}
    public static String key(String section){if(section==null||section.isBlank()||section.codePointCount(0,section.length())>40)throw new IllegalArgumentException("Invalid section budget");return PREFIX+section;}
    public static String section(String key){if(!internal(key))throw new IllegalArgumentException("Not a section budget");return key.strip().substring(PREFIX.length());}
    public static String display(String key){return internal(key)?"Нераспределённый бюджет · "+section(key):key;}
    public static Optional<BigDecimal> total(List<BudgetPlan> plans,YearMonth month,String section){var matches=plans.stream().filter(p->p.month().equals(month)&&internal(p.category())&&CategorySections.key(section(p.category())).equals(CategorySections.key(section))).toList();return matches.isEmpty()?Optional.empty():Optional.of(matches.stream().map(BudgetPlan::amount).reduce(BigDecimal.ZERO,BigDecimal::add));}
    public static BigDecimal allocated(List<BudgetPlan> plans,CategorySections config,YearMonth month,String section){return plans.stream().filter(p->p.month().equals(month)&&!internal(p.category())&&config.section(p.category()).equals(section)).map(BudgetPlan::amount).reduce(BigDecimal.ZERO,BigDecimal::add);}
    public static boolean validAllocations(List<BudgetPlan> plans,CategorySections config){for(var p:plans)if(internal(p.category())){String section=section(p.category());if(allocated(plans,config,p.month(),section).compareTo(total(plans,p.month(),section).orElse(BigDecimal.ZERO))>0)return false;}return true;}
    public static LegacyUserData project(LegacyUserData data,CategorySections config,OffsetDateTime now){
        return project(data,config,now,(category,month)->config.section(category));
    }
    public static LegacyUserData project(LegacyUserData data,CategorySections config,OffsetDateTime now,java.util.function.BiFunction<String,YearMonth,String> sectionOf){
        var plans=new ArrayList<>(data.plans().stream().filter(p->!internal(p.category())).toList());
        var envelopes=new TreeMap<YearMonth,Map<String,BigDecimal>>();
        for(var p:data.plans())if(internal(p.category()))envelopes.computeIfAbsent(p.month(),m->new TreeMap<>()).merge(section(p.category()),p.amount(),BigDecimal::add);
        for(var month:envelopes.entrySet())for(var envelope:month.getValue().entrySet()){
            var amounts=new TreeMap<String,BigDecimal>();var names=new HashMap<String,String>();
            for(var p:plans)if(p.month().equals(month.getKey())&&sectionOf.apply(p.category(),month.getKey()).equals(envelope.getKey())){String k=CategorySections.key(p.category());amounts.merge(k,p.amount(),BigDecimal::add);names.putIfAbsent(k,p.category());}
            BigDecimal reserve=envelope.getValue().subtract(amounts.values().stream().reduce(BigDecimal.ZERO,BigDecimal::add)).max(BigDecimal.ZERO);
            var spent=new TreeMap<String,BigDecimal>();for(var t:data.transactions()){var e=t.entry();if(t.timestamp().isAfter(now)||e.kind()!=EntryKind.EXPENSE||!YearMonth.from(e.date()).equals(month.getKey())||!sectionOf.apply(e.category(),month.getKey()).equals(envelope.getKey()))continue;String k=CategorySections.key(e.category());spent.merge(k,e.amount(),BigDecimal::add);names.putIfAbsent(k,e.category());}
            for(var e:spent.entrySet()){BigDecimal excess=e.getValue().subtract(amounts.getOrDefault(e.getKey(),BigDecimal.ZERO)).max(BigDecimal.ZERO),covered=excess.min(reserve);if(covered.signum()>0){plans.add(new BudgetPlan(month.getKey(),names.get(e.getKey()),covered));reserve=reserve.subtract(covered);}}
            plans.add(new BudgetPlan(month.getKey(),key(envelope.getKey()),reserve));
        }
        return new LegacyUserData(data.startingBalance(),data.snapshotTime(),data.transactions(),plans,data.extras());
    }
}
