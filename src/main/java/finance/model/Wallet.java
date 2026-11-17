package finance.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Operations are immutable; the wallet owns all category and budget mutations. */
public final class Wallet {
    public enum Kind { INCOME, EXPENSE }
    public record Entry(UUID id, Kind kind, String category, BigDecimal amount, LocalDate date, String note) { }
    public record Data(Set<String> incomeCategories, Set<String> expenseCategories,
                       Map<String, BigDecimal> budgets, List<Entry> entries) { }
    private final Set<String> incomeCategories = new LinkedHashSet<>();
    private final Set<String> expenseCategories = new LinkedHashSet<>();
    private final Map<String, BigDecimal> budgets = new LinkedHashMap<>();
    private final List<Entry> entries = new ArrayList<>();

    public static String name(String value) {
        if (value == null || value.isBlank() || value.trim().length() > 80
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Название категории: от 1 до 80 символов");
        }
        return value.trim();
    }
    public static BigDecimal money(BigDecimal value, boolean zeroAllowed) {
        if (value == null || value.signum() < 0 || (!zeroAllowed && value.signum() == 0)
                || value.precision() > 16 || value.compareTo(new BigDecimal("99999999999999.99")) > 0) {
            throw new IllegalArgumentException("Сумма должна быть положительной, бюджет — неотрицательным");
        }
        try { return value.setScale(2, RoundingMode.UNNECESSARY); }
        catch (ArithmeticException ex) { throw new IllegalArgumentException("Не более двух знаков после точки", ex); }
    }
    private Set<String> categories(Kind kind) {
        Objects.requireNonNull(kind, "Тип операции обязателен");
        return kind == Kind.INCOME ? incomeCategories : expenseCategories;
    }
    public void addCategory(Kind kind, String value) {
        if (!categories(kind).add(name(value))) { throw new IllegalArgumentException("Категория уже существует"); }
    }
    public void renameCategory(Kind kind, String oldValue, String newValue) {
        String oldName = name(oldValue);
        String newName = name(newValue);
        if (!categories(kind).contains(oldName)) { throw new IllegalArgumentException("Категория не найдена: " + oldName); }
        if (categories(kind).contains(newName)) { throw new IllegalArgumentException("Категория уже существует: " + newName); }
        categories(kind).remove(oldName);
        categories(kind).add(newName);
        if (kind == Kind.EXPENSE && budgets.containsKey(oldName)) { budgets.put(newName, budgets.remove(oldName)); }
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e.kind() == kind && e.category().equals(oldName)) {
                entries.set(i, new Entry(e.id(), e.kind(), newName, e.amount(), e.date(), e.note()));
            }
        }
    }
    public void deleteCategory(Kind kind, String value) {
        String category = name(value);
        if (!categories(kind).contains(category)) { throw new IllegalArgumentException("Категория не найдена: " + category); }
        if (entries.stream().anyMatch(e -> e.kind() == kind && e.category().equals(category))
                || (kind == Kind.EXPENSE && budgets.containsKey(category))) {
            throw new IllegalArgumentException("Нельзя удалить категорию с операциями или бюджетом");
        }
        categories(kind).remove(category);
    }
    public void budget(String category, BigDecimal limit) {
        category = name(category);
        if (!expenseCategories.contains(category)) { throw new IllegalArgumentException("Категория расходов не найдена: " + category); }
        budgets.put(category, money(limit, true));
    }
    public void removeBudget(String category) {
        if (budgets.remove(name(category)) == null) { throw new IllegalArgumentException("Бюджет не установлен"); }
    }
    public void add(Kind kind, String category, BigDecimal amount, LocalDate date, String note) {
        BigDecimal validAmount = money(amount, false);
        String validCategory = name(category);
        Objects.requireNonNull(date, "Дата обязательна");
        categories(kind).add(validCategory);
        entries.add(new Entry(UUID.randomUUID(), kind, validCategory, validAmount, date, note == null ? "" : note));
    }
    public List<Entry> select(Kind kind, Set<String> names, LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) { throw new IllegalArgumentException("Начало периода позже конца"); }
        Set<String> selected = new LinkedHashSet<>();
        if (names != null) {
            for (String value : names) {
                String category = name(value);
                if (!categories(kind).contains(category)) { throw new IllegalArgumentException("Категория не найдена: " + category); }
                selected.add(category);
            }
        }
        return entries.stream().filter(e -> e.kind() == kind)
                .filter(e -> selected.isEmpty() || selected.contains(e.category()))
                .filter(e -> from == null || !e.date().isBefore(from))
                .filter(e -> to == null || !e.date().isAfter(to)).toList();
    }
    public BigDecimal total(Kind kind, Set<String> names, LocalDate from, LocalDate to) {
        return select(kind, names, from, to).stream().map(Entry::amount).reduce(new BigDecimal("0.00"), BigDecimal::add);
    }
    public BigDecimal total(Kind kind) { return total(kind, null, null, null); }
    public BigDecimal balance() { return total(Kind.INCOME).subtract(total(Kind.EXPENSE)); }
    public Map<String, BigDecimal> totals(Kind kind) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (String category : categories(kind)) { result.put(category, total(kind, Set.of(category), null, null)); }
        return result;
    }
    public Map<String, BigDecimal> budgets() { return new LinkedHashMap<>(budgets); }
    public List<Entry> entries() { return List.copyOf(entries); }
    public List<String> alerts() {
        List<String> messages = new ArrayList<>();
        for (var item : budgets.entrySet()) {
            BigDecimal spent = total(Kind.EXPENSE, Set.of(item.getKey()), null, null);
            if (spent.compareTo(item.getValue()) > 0) {
                messages.add("Превышен бюджет «" + item.getKey() + "» на " + spent.subtract(item.getValue()));
            } else if (spent.compareTo(item.getValue()) == 0) {
                messages.add("Бюджет «" + item.getKey() + "» исчерпан");
            } else if (spent.compareTo(item.getValue().multiply(new BigDecimal("0.8"))) >= 0) {
                messages.add("Использовано не менее 80% бюджета «" + item.getKey() + "»");
            }
        }
        if (balance().signum() < 0) { messages.add("Расходы превысили доходы на " + balance().negate()); }
        if (balance().signum() == 0) { messages.add("Баланс кошелька равен нулю"); }
        return List.copyOf(messages);
    }
    public Data data() {
        return new Data(new LinkedHashSet<>(incomeCategories), new LinkedHashSet<>(expenseCategories),
                new LinkedHashMap<>(budgets), List.copyOf(entries));
    }
    public static Wallet restore(Data data) {
        if (data == null || data.incomeCategories() == null || data.expenseCategories() == null
                || data.budgets() == null || data.entries() == null) { throw new IllegalArgumentException("Неполные данные кошелька"); }
        Wallet wallet = new Wallet();
        for (String category : data.incomeCategories()) { wallet.addCategory(Kind.INCOME, category); }
        for (String category : data.expenseCategories()) { wallet.addCategory(Kind.EXPENSE, category); }
        for (var item : data.budgets().entrySet()) { wallet.budget(item.getKey(), item.getValue()); }
        Set<UUID> ids = new HashSet<>();
        for (Entry e : data.entries()) {
            if (e == null || e.id() == null || !ids.add(e.id()) || e.kind() == null || e.date() == null
                    || e.note() == null || !wallet.categories(e.kind()).contains(e.category())) {
                throw new IllegalArgumentException("Некорректная операция в файле");
            }
            wallet.entries.add(new Entry(e.id(), e.kind(), name(e.category()), money(e.amount(), false), e.date(), e.note()));
        }
        return wallet;
    }
}
