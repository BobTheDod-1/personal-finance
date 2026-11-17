package finance;

import finance.cli.Console;
import finance.core.FinanceService;
import finance.core.Snapshot;
import finance.core.StateStore;
import finance.infra.JsonStateStore;
import finance.infra.Passwords;
import finance.model.Wallet;
import finance.model.Wallet.Kind;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FinanceTest {
    @TempDir Path directory;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-01T12:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate DAY = LocalDate.of(2026, 11, 1);
    private static final char[] PASSWORD = "StrongPass123".toCharArray();
    private static final class MemoryStore implements StateStore {
        private Snapshot data = Snapshot.empty();
        @Override public Snapshot load() { return data; }
        @Override public void save(Snapshot snapshot) { data = snapshot; }
    }
    private FinanceService service() throws IOException { return new FinanceService(new MemoryStore(), CLOCK, new Passwords()); }
    private FinanceService signed() throws IOException {
        FinanceService service = service();
        service.register("alice", PASSWORD); service.login("alice", PASSWORD); return service;
    }
    private static BigDecimal cash(String value) { return new BigDecimal(value); }
    private static Wallet wallet() {
        Wallet wallet = new Wallet(); wallet.add(Kind.INCOME, "Зарплата", cash("1000"), DAY, ""); return wallet;
    }
    @Test void registerAndLogin() throws IOException { var s = signed(); assertEquals("alice", s.currentUser()); }
    @Test void wrongPasswordRejected() throws IOException {
        var s = service(); s.register("alice", PASSWORD);
        assertThrows(IllegalArgumentException.class, () -> s.login("alice", "incorrect".toCharArray())); assertNull(s.currentUser());
    }
    @Test void unknownUserRejected() throws IOException {
        var s = service(); assertThrows(IllegalArgumentException.class, () -> s.login("unknown", PASSWORD));
    }
    @Test void duplicateLoginRejected() throws IOException {
        var s = service(); s.register("alice", PASSWORD); assertThrows(IllegalArgumentException.class, () -> s.register("alice", PASSWORD));
    }
    @Test void malformedLoginRejected() throws IOException {
        var s = service(); for (String login : List.of("", "ab", "../alice", "with space")) {
            assertThrows(IllegalArgumentException.class, () -> s.register(login, PASSWORD));
        }
    }
    @Test void shortPasswordRejected() throws IOException {
        var s = service(); assertThrows(IllegalArgumentException.class, () -> s.register("alice", "123".toCharArray()));
    }
    @Test void operationsRequireLogin() throws IOException {
        var s = service(); assertThrows(IllegalStateException.class, () -> s.add(Kind.INCOME, "Зарплата", cash("1"), DAY));
        assertThrows(IllegalStateException.class, s::report);
    }
    @Test void sessionCannotBeSilentlyReplaced() throws IOException {
        var s = signed(); assertThrows(IllegalStateException.class, () -> s.login("alice", PASSWORD));
        assertThrows(IllegalStateException.class, () -> s.register("bob", PASSWORD));
    }
    @Test void usersAreIsolated() throws IOException {
        var s = signed(); s.add(Kind.INCOME, "Зарплата", cash("1000"), DAY); s.logout();
        s.register("bob", PASSWORD); s.login("bob", PASSWORD);
        assertEquals(cash("0.00"), s.total(Kind.INCOME, null, null, null));
    }
    @Test void sampleTotalsMatchSpecification() throws IOException {
        var s = signed();
        s.add(Kind.INCOME, "Зарплата", cash("20000"), DAY);
        s.add(Kind.INCOME, "Зарплата", cash("40000"), DAY);
        s.add(Kind.INCOME, "Бонус", cash("3000"), DAY);
        s.add(Kind.EXPENSE, "Еда", cash("300"), DAY); s.add(Kind.EXPENSE, "Еда", cash("500"), DAY);
        s.add(Kind.EXPENSE, "Развлечения", cash("3000"), DAY);
        s.add(Kind.EXPENSE, "Коммунальные услуги", cash("3000"), DAY);
        s.add(Kind.EXPENSE, "Такси", cash("1500"), DAY);
        s.budget("Еда", cash("4000")); s.budget("Развлечения", cash("3000")); s.budget("Коммунальные услуги", cash("2500"));
        assertEquals(cash("63000.00"), s.total(Kind.INCOME, null, null, null));
        assertEquals(cash("8300.00"), s.total(Kind.EXPENSE, null, null, null));
        String report = s.report();
        assertTrue(report.contains("54800.00") == false); assertTrue(report.contains("54700.00"));
        assertTrue(report.contains("остаток: -500.00")); assertTrue(report.contains("остаток: 3200.00"));
        assertTrue(report.contains("остаток: 0.00")); assertTrue(report.contains("60000.00"));
    }
    @Test void decimalArithmeticIsExact() {
        Wallet w = new Wallet(); w.add(Kind.INCOME, "A", cash("0.10"), DAY, ""); w.add(Kind.INCOME, "A", cash("0.20"), DAY, "");
        assertEquals(cash("0.30"), w.balance());
    }
    @Test void invalidAmountsRejectedWithoutAddingCategory() {
        Wallet w = new Wallet();
        for (String amount : List.of("0", "-1", "0.001", "1e100")) {
            assertThrows(IllegalArgumentException.class, () -> w.add(Kind.INCOME, "A", cash(amount), DAY, ""));
        }
        assertTrue(w.data().incomeCategories().isEmpty()); assertTrue(w.entries().isEmpty());
    }
    @Test void blankCategoryRejected() { assertThrows(IllegalArgumentException.class, () -> wallet().addCategory(Kind.EXPENSE, "  ")); }
    @Test void categoriesHaveSeparateIncomeAndExpenseTypes() {
        Wallet w = wallet(); w.addCategory(Kind.EXPENSE, "Зарплата"); assertEquals(1, w.data().expenseCategories().size());
    }
    @Test void budgetRequiresExistingExpenseCategory() {
        assertThrows(IllegalArgumentException.class, () -> wallet().budget("missing", cash("10")));
    }
    @Test void budgetCanBeEditedAndRemoved() {
        Wallet w = wallet(); w.addCategory(Kind.EXPENSE, "Еда"); w.budget("Еда", cash("50")); w.budget("Еда", cash("100"));
        assertEquals(cash("100.00"), w.budgets().get("Еда")); w.removeBudget("Еда"); assertTrue(w.budgets().isEmpty());
    }
    @Test void budgetRejectsNegativeButAllowsZero() {
        Wallet w = wallet(); w.addCategory(Kind.EXPENSE, "Еда");
        assertThrows(IllegalArgumentException.class, () -> w.budget("Еда", cash("-1"))); w.budget("Еда", cash("0"));
    }
    @Test void renamePreservesOperationsAndBudget() {
        Wallet w = wallet(); w.add(Kind.EXPENSE, "Еда", cash("10"), DAY, ""); w.budget("Еда", cash("50"));
        w.renameCategory(Kind.EXPENSE, "Еда", "Продукты");
        assertEquals(cash("10.00"), w.total(Kind.EXPENSE, Set.of("Продукты"), null, null));
        assertEquals(cash("50.00"), w.budgets().get("Продукты"));
        assertThrows(IllegalArgumentException.class, () -> w.total(Kind.EXPENSE, Set.of("Еда"), null, null));
    }
    @Test void renameToExistingCategoryRejected() {
        Wallet w = wallet(); w.addCategory(Kind.INCOME, "Бонус");
        assertThrows(IllegalArgumentException.class, () -> w.renameCategory(Kind.INCOME, "Зарплата", "Бонус"));
    }
    @Test void deleteOnlyEmptyUnbudgetedCategory() {
        Wallet w = wallet(); w.addCategory(Kind.EXPENSE, "Пустая"); w.deleteCategory(Kind.EXPENSE, "Пустая");
        assertThrows(IllegalArgumentException.class, () -> w.deleteCategory(Kind.INCOME, "Зарплата"));
        w.addCategory(Kind.EXPENSE, "Бюджет"); w.budget("Бюджет", cash("1"));
        assertThrows(IllegalArgumentException.class, () -> w.deleteCategory(Kind.EXPENSE, "Бюджет"));
    }
    @Test void totalsSupportMultipleCategoriesAndInclusiveDates() {
        Wallet w = wallet(); w.add(Kind.INCOME, "Бонус", cash("50"), DAY.plusDays(1), "");
        w.add(Kind.INCOME, "Подарок", cash("30"), DAY.plusDays(2), "");
        assertEquals(cash("1050.00"), w.total(Kind.INCOME, Set.of("Зарплата", "Бонус"), DAY, DAY.plusDays(1)));
        assertEquals(cash("0.00"), w.total(Kind.INCOME, null, DAY.plusDays(3), DAY.plusDays(4)));
    }
    @Test void unknownCategoryAndReversedDatesRejected() {
        Wallet w = wallet();
        assertThrows(IllegalArgumentException.class, () -> w.total(Kind.EXPENSE, Set.of("missing"), null, null));
        assertThrows(IllegalArgumentException.class, () -> w.total(Kind.INCOME, null, DAY.plusDays(1), DAY));
    }
    @Test void eightyPercentNotification() {
        Wallet w = wallet(); w.add(Kind.EXPENSE, "Еда", cash("80"), DAY, ""); w.budget("Еда", cash("100"));
        assertTrue(w.alerts().stream().anyMatch(a -> a.contains("80%")));
    }
    @Test void overBudgetNotification() {
        Wallet w = wallet(); w.add(Kind.EXPENSE, "Еда", cash("101"), DAY, ""); w.budget("Еда", cash("100"));
        assertTrue(w.alerts().stream().anyMatch(a -> a.contains("Превышен бюджет") && a.contains("1.00")));
    }
    @Test void exactBudgetAndZeroBalanceNotifications() {
        Wallet w = wallet(); w.add(Kind.EXPENSE, "Еда", cash("1000"), DAY, ""); w.budget("Еда", cash("1000"));
        assertTrue(w.alerts().stream().anyMatch(a -> a.contains("исчерпан")));
        assertTrue(w.alerts().stream().anyMatch(a -> a.contains("нулю")));
    }
    @Test void expensesExceedingIncomeNotification() {
        Wallet w = wallet(); w.add(Kind.EXPENSE, "Еда", cash("1001"), DAY, "");
        assertTrue(w.alerts().stream().anyMatch(a -> a.contains("Расходы превысили доходы")));
    }
    @Test void realFilePersistsWalletBudgetsAndCredentialsAcrossRestart() throws IOException {
        Path file = directory.resolve("finance.json");
        FinanceService a = new FinanceService(new JsonStateStore(file), CLOCK, new Passwords());
        a.register("alice", PASSWORD); a.login("alice", PASSWORD); a.add(Kind.INCOME, "Зарплата", cash("1000"), DAY);
        a.addCategory(Kind.EXPENSE, "Еда"); a.budget("Еда", cash("200")); a.save();
        FinanceService b = new FinanceService(new JsonStateStore(file), CLOCK, new Passwords()); b.login("alice", PASSWORD);
        assertEquals(cash("1000.00"), b.total(Kind.INCOME, null, null, null)); assertEquals(cash("200.00"), b.exportData().budgets().get("Еда"));
        assertFalse(Files.readString(file).contains(new String(PASSWORD)));
    }
    @Test void passwordHashesAreSalted() {
        Passwords passwords = new Passwords(); var a = passwords.hash(PASSWORD); var b = passwords.hash(PASSWORD);
        assertNotEquals(a.salt(), b.salt()); assertNotEquals(a.hash(), b.hash()); assertTrue(passwords.matches(PASSWORD, a.salt(), a.hash()));
    }
    @Test void corruptedStorageDoesNotGetOverwritten() throws IOException {
        Path file = directory.resolve("finance.json"); Files.writeString(file, "{broken");
        assertThrows(IOException.class, () -> new FinanceService(new JsonStateStore(file), CLOCK, new Passwords()));
        assertEquals("{broken", Files.readString(file));
    }
    @Test void jsonExportImportRoundTrip() throws IOException {
        var s = signed(); s.add(Kind.INCOME, "Зарплата", cash("1000"), DAY);
        Path file = directory.resolve("wallet.json"); JsonStateStore.exportWallet(file, s.exportData());
        var restored = JsonStateStore.importWallet(file);
        var other = signed(); other.importData(restored); assertEquals(s.exportData(), other.exportData());
        assertFalse(Files.readString(file).contains("passwordHash"));
    }
    @Test void invalidImportLeavesWalletUnchanged() throws IOException {
        var s = signed(); s.add(Kind.INCOME, "Зарплата", cash("10"), DAY); var before = s.exportData();
        assertThrows(IllegalArgumentException.class, () -> s.importData(new Wallet.Data(Set.of(), Set.of(), Map.of(), before.entries())));
        assertEquals(before, s.exportData());
    }
    @Test void transferRecordsBothSidesAndPreservesTotalMoney() throws IOException {
        var s = service(); s.register("alice", PASSWORD); s.register("bob", PASSWORD); s.login("alice", PASSWORD);
        s.add(Kind.INCOME, "Зарплата", cash("100"), DAY); s.transfer("bob", cash("35"));
        assertTrue(s.history().contains("Получатель: bob")); assertTrue(s.report().contains("Баланс: 65.00")); s.logout();
        s.login("bob", PASSWORD); assertTrue(s.report().contains("Баланс: 35.00")); assertTrue(s.history().contains("Отправитель: alice"));
    }
    @Test void invalidTransferDoesNotChangeEitherWallet() throws IOException {
        var s = service(); s.register("alice", PASSWORD); s.register("bob", PASSWORD); s.login("alice", PASSWORD);
        s.add(Kind.INCOME, "Зарплата", cash("10"), DAY); var before = s.exportData();
        assertThrows(IllegalArgumentException.class, () -> s.transfer("bob", cash("11")));
        assertThrows(IllegalArgumentException.class, () -> s.transfer("unknown", cash("1")));
        assertThrows(IllegalArgumentException.class, () -> s.transfer("alice", cash("1")));
        assertThrows(IllegalArgumentException.class, () -> s.transfer("bob", cash("-1")));
        assertEquals(before, s.exportData()); s.logout(); s.login("bob", PASSWORD); assertTrue(s.exportData().entries().isEmpty());
    }
    @Test void parserHandlesQuotesAndRejectsUnterminatedInput() {
        assertEquals(List.of("expense", "Коммунальные услуги", "3000"), Console.split("expense \"Коммунальные услуги\" 3000"));
        assertThrows(IllegalArgumentException.class, () -> Console.split("expense \"broken"));
        assertTrue(Console.split("   ").isEmpty());
    }
    private String cli(FinanceService service, String commands, String... passwords) throws IOException {
        StringWriter output = new StringWriter();
        ArrayDeque<String> queue = new ArrayDeque<>(List.of(passwords));
        new Console(service, new BufferedReader(new StringReader(commands)), new PrintWriter(output), () -> queue.remove().toCharArray()).run();
        return output.toString();
    }
    @Test void cliEndToEndIncomeExpenseBudgetReportsAndExit() throws IOException {
        var s = service(); Path report = directory.resolve("report.txt"); Path json = directory.resolve("wallet.json");
        String output = cli(s, "register alice\nlogin alice\nincome Зарплата 1000\nexpense Еда 80\nbudget Еда 100\nsummary\nreport " + report
                + "\nexport " + json + "\nimport " + json + "\ntotal expense * * Еда\nhistory\nexit\n", new String(PASSWORD), new String(PASSWORD));
        assertTrue(output.contains("Баланс: 920.00")); assertTrue(output.contains("80%")); assertTrue(output.contains("Итого: 80.00"));
        assertTrue(Files.readString(report).contains("Общий доход: 1000.00")); assertTrue(output.contains("Данные сохранены"));
    }
    @Test void cliSurvivesInvalidInputAndUnknownCategories() throws IOException {
        var s = signed(); String output = cli(s, "expense Еда -1\nexpense Еда abc\nexpense Еда 1.001\nexpense Еда 1 2026-13-01\ntotal expense * * Missing\nunknown\nhelp\nexit\n");
        assertTrue(output.contains("Категория не найдена")); assertTrue(output.contains("Неизвестная команда"));
        assertTrue(output.contains("Неверное") || output.contains("Сумма:")); assertTrue(s.exportData().entries().isEmpty());
    }
    @Test void eofSavesWithoutExplicitExit() throws IOException {
        MemoryStore store = new MemoryStore(); var s = new FinanceService(store, CLOCK, new Passwords());
        s.register("alice", PASSWORD); s.login("alice", PASSWORD); s.add(Kind.INCOME, "Зарплата", cash("7"), DAY); cli(s, "");
        var restarted = new FinanceService(store, CLOCK, new Passwords()); restarted.login("alice", PASSWORD);
        assertEquals(cash("7.00"), restarted.total(Kind.INCOME, null, null, null));
    }
    @Test void walletSnapshotsCannotMutateServiceState() throws IOException {
        var s = signed(); s.add(Kind.INCOME, "Зарплата", cash("10"), DAY); Wallet.Data exported = s.exportData();
        exported.incomeCategories().clear(); exported.budgets().put("foreign", cash("10"));
        assertEquals(cash("10.00"), s.total(Kind.INCOME, Set.of("Зарплата"), null, null)); assertTrue(s.exportData().budgets().isEmpty());
    }
    @Test void historyIncludesAllOperationDates() throws IOException {
        var s = signed(); s.add(Kind.INCOME, "A", cash("1"), null); assertTrue(s.history().contains("2026-11-01"));
    }
}
