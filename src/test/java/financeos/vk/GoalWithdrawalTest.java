package financeos.vk;

import com.fasterxml.jackson.databind.ObjectMapper;
import financeos.core.*;
import financeos.data.*;
import java.time.*;
import java.util.*;

public final class GoalWithdrawalTest {
    static final ObjectMapper J = new ObjectMapper();
    static final OffsetDateTime AT = OffsetDateTime.parse("2026-12-07T12:00:00+03:00");
    static LocalBotEngine engine;
    static void run(String... commands) throws Exception { engine.appTransaction(J.valueToTree(commands)); }
    static void check(boolean yes) { if (!yes) throw new AssertionError(); }
    static long balance() throws Exception { return engine.appSnapshot().path("balance").asLong(); }
    static String current() { return engine.exportState().goals().getFirst().current().toPlainString(); }
    public static void main(String[] args) throws Exception {
        var base = new LegacyUserData(Money.of("1000"), AT.minusDays(1), List.of(), List.of());
        var clock = Clock.fixed(AT.toInstant(), ZoneId.of("Europe/Moscow"));
        engine = new LocalBotEngine(42, base, clock);
        run("/add_goal", "Отдых; 1000; 100");
        run("/fund_goal", "Отдых; 300");
        check(balance() == 70000);
        run("/withdraw_goal", "Отдых; 125.50", "/withdraw_goal_confirm");
        check(balance() == 82550 && Money.of(current()).compareTo(Money.of("174.50")) == 0);
        var state = engine.exportState();
        var statePath = java.nio.file.Files.createTempFile("goal-withdrawal-qa-", ".json");
        try {
            var file = new LocalStateFile(statePath, 42, base);
            file.save(state);
            state = file.load().orElseThrow();
        } finally { java.nio.file.Files.deleteIfExists(statePath); }
        var last = state.entries().getLast().entry();
        check(last.kind() == EntryKind.GOAL_WITHDRAWAL);
        check(state.operationLinks().get(last.id()).type() == OperationLink.Type.GOAL_WITHDRAWAL);
        var totals = new HistoryService().totals(state.entries().stream().map(LegacyUserData.TimedEntry::entry).toList(), AT.toLocalDate(), AT.toLocalDate());
        check(totals.income().signum() == 0 && totals.expense().compareTo(Money.of("300")) == 0);
        var restored = new LocalBotEngine(42, base, clock); restored.restoreState(state); engine = restored;
        check(balance() == 82550);
        var editor = new OperationEditor();
        var edited = editor.change(base, state.entries(), state.debts(), state.goals(), state.operationLinks(), last.id(), OperationEditor.Field.AMOUNT, "150", AT);
        check(edited.goals().getFirst().current().compareTo(Money.of("150")) == 0);
        var deleted = editor.delete(base, state.entries(), state.debts(), state.goals(), state.operationLinks(), Set.of(), last.id());
        check(deleted.goals().getFirst().current().compareTo(Money.of("300")) == 0);
        var combined = editor.combined(base, state.entries(), List.of(), deleted.debts(), deleted.goals(), Map.of(), state.operationLinks(), deleted.deletedIds());
        check(new BalanceService().actualBalance(combined, AT).compareTo(Money.of("700")) == 0);
        run("/undo"); check(balance() == 70000 && Money.of(current()).compareTo(Money.of("300")) == 0);
        var before = engine.exportState();
        engine.handle(new VkEvent("message_new", 1, 42, 42, "qa-start-withdraw", "/withdraw_goal"));
        engine.handle(new VkEvent("message_new", 1, 42, 42, "qa-choose-withdraw", "Отдых; 10"));
        engine.handle(new VkEvent("message_new", 1, 42, 42, "qa-cancel-withdraw", "/withdraw_goal_cancel"));
        check(engine.exportState().entries().equals(before.entries()));
        check(balance() == 70000);
        for (String amount : List.of("0", "-1", "300.01", "no")) {
            var temp = new LocalBotEngine(42, base, clock); temp.restoreState(before);
            try { temp.appTransaction(J.valueToTree(List.of("/withdraw_goal", "Отдых; " + amount, "/withdraw_goal_confirm"))); throw new AssertionError(amount); }
            catch (IllegalArgumentException expected) { check(temp.exportState().entries().equals(before.entries())); check(temp.exportState().goals().equals(before.goals())); }
        }
        run("/close_goal", "Отдых");
        run("/withdraw_goal", "Отдых; всё", "/withdraw_goal_confirm");
        check(balance() == 100000 && Money.of(current()).signum() == 0 && !engine.exportState().goals().getFirst().active());
        // A duplicate confirmation cannot create another withdrawal.
        engine.handle(new VkEvent("message_new", 1, 42, 42, "duplicate-confirm", "/withdraw_goal_confirm"));
        check(balance() == 100000);
        // Pre-snapshot date edits retain the balance contribution exactly once.
        var all = engine.exportState(); var withdrawal = all.entries().getLast().entry();
        var dated = editor.change(base, all.entries(), all.debts(), all.goals(), all.operationLinks(), withdrawal.id(), OperationEditor.Field.DATE, "2026-12-01", AT);
        var datedData = editor.combined(base, dated.entries(), List.of(), dated.debts(), dated.goals(), Map.of(), all.operationLinks());
        check(new BalanceService().actualBalance(datedData, AT).compareTo(Money.of("1000")) == 0);
        System.out.println("Goal withdrawal: partial, full, closed goal, invalid amounts, restore, undo, edit/delete, no income and pre-snapshot balance passed");
    }
}
