package finance.core;

import finance.model.Wallet;
import finance.model.Wallet.Kind;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FinanceService {
    private record Account(String salt, String hash, Wallet wallet) { }
    private final StateStore store;
    private final Clock clock;
    private final PasswordHasher passwords;
    private Map<String, Account> accounts = new LinkedHashMap<>();
    private String current;
    public FinanceService(StateStore store, Clock clock, PasswordHasher passwords) throws IOException {
        this.store = store;
        this.clock = clock;
        this.passwords = passwords;
        reload();
    }
    private static String loginName(String login) {
        if (login == null || !login.matches("[A-Za-z0-9_-]{3,32}")) {
            throw new IllegalArgumentException("Логин: 3–32 латинских буквы, цифры, _ или -");
        }
        return login;
    }
    private void reload() throws IOException {
        Snapshot data = store.load();
        Map<String, Account> loaded = new LinkedHashMap<>();
        try {
            if (data.version() != 1 || data.users() == null) { throw new IllegalArgumentException("Версия данных"); }
            for (Snapshot.UserData user : data.users()) {
                String login = loginName(user.login());
                if (Base64.getDecoder().decode(user.salt()).length != 16
                        || Base64.getDecoder().decode(user.passwordHash()).length != 32) {
                    throw new IllegalArgumentException("Некорректный хеш пароля");
                }
                if (loaded.putIfAbsent(login, new Account(user.salt(), user.passwordHash(), Wallet.restore(user.wallet()))) != null) {
                    throw new IllegalArgumentException("Повторяющийся логин");
                }
            }
        } catch (RuntimeException ex) { throw new IOException("Некорректные данные кошельков", ex); }
        accounts = loaded;
    }
    public synchronized void register(String login, char[] password) throws IOException {
        if (current != null) { throw new IllegalStateException("Сначала выполните logout"); }
        loginName(login);
        reload();
        if (accounts.containsKey(login)) { throw new IllegalArgumentException("Логин уже занят"); }
        var digest = passwords.hash(password);
        accounts.put(login, new Account(digest.salt(), digest.hash(), new Wallet()));
        try { save(); } catch (IOException ex) { accounts.remove(login); throw ex; }
    }
    public synchronized void login(String login, char[] password) throws IOException {
        if (current != null) { throw new IllegalStateException("Сначала выполните logout"); }
        reload();
        Account account = accounts.get(login);
        if (account == null || !passwords.matches(password, account.salt(), account.hash())) {
            throw new IllegalArgumentException("Неверный логин или пароль");
        }
        current = login;
    }
    private Wallet wallet() {
        if (current == null) { throw new IllegalStateException("Сначала выполните login"); }
        return accounts.get(current).wallet();
    }
    public synchronized void save() throws IOException {
        List<Snapshot.UserData> users = new ArrayList<>();
        accounts.forEach((login, account) -> users.add(new Snapshot.UserData(login, account.salt(), account.hash(), account.wallet().data())));
        store.save(new Snapshot(1, users));
    }
    public synchronized void logout() throws IOException { wallet(); save(); current = null; }
    public synchronized String currentUser() { return current; }
    public synchronized void add(Kind kind, String category, BigDecimal amount, LocalDate date) {
        wallet().add(kind, category, amount, date == null ? LocalDate.now(clock) : date, "");
    }
    public synchronized void addCategory(Kind kind, String name) { wallet().addCategory(kind, name); }
    public synchronized void rename(Kind kind, String oldName, String newName) { wallet().renameCategory(kind, oldName, newName); }
    public synchronized void deleteCategory(Kind kind, String name) { wallet().deleteCategory(kind, name); }
    public synchronized void budget(String category, BigDecimal limit) { wallet().budget(category, limit); }
    public synchronized void removeBudget(String category) { wallet().removeBudget(category); }
    public synchronized Wallet.Data exportData() { return wallet().data(); }
    public synchronized void importData(Wallet.Data data) {
        wallet();
        Wallet restored = Wallet.restore(data);
        Account old = accounts.get(current);
        accounts.put(current, new Account(old.salt(), old.hash(), restored));
    }
    public synchronized void transfer(String recipient, BigDecimal amount) {
        Wallet sender = wallet();
        BigDecimal valid = Wallet.money(amount, false);
        if (current.equals(recipient)) { throw new IllegalArgumentException("Нельзя переводить самому себе"); }
        Account receiver = accounts.get(recipient);
        if (receiver == null) { throw new IllegalArgumentException("Получатель не найден"); }
        if (sender.balance().compareTo(valid) < 0) { throw new IllegalArgumentException("Недостаточно средств"); }
        LocalDate today = LocalDate.now(clock);
        // Build both wallets first: invalid input cannot leave a one-sided transfer.
        Wallet from = Wallet.restore(sender.data());
        Wallet to = Wallet.restore(receiver.wallet().data());
        from.add(Kind.EXPENSE, "Переводы", valid, today, "Получатель: " + recipient);
        to.add(Kind.INCOME, "Переводы", valid, today, "Отправитель: " + current);
        Account owner = accounts.get(current);
        accounts.put(current, new Account(owner.salt(), owner.hash(), from));
        accounts.put(recipient, new Account(receiver.salt(), receiver.hash(), to));
    }
    public synchronized BigDecimal total(Kind kind, Set<String> categories, LocalDate from, LocalDate to) {
        return wallet().total(kind, categories, from, to);
    }
    public synchronized List<String> alerts() { return wallet().alerts(); }
    public synchronized String report() {
        Wallet wallet = wallet();
        StringBuilder out = new StringBuilder("Пользователь: " + current + "\n");
        out.append("Общий доход: ").append(wallet.total(Kind.INCOME)).append('\n');
        out.append("Общие расходы: ").append(wallet.total(Kind.EXPENSE)).append('\n');
        out.append("Баланс: ").append(wallet.balance()).append('\n');
        for (Kind kind : Kind.values()) {
            out.append(kind == Kind.INCOME ? "Доходы по категориям:\n" : "Расходы по категориям:\n");
            wallet.totals(kind).forEach((category, sum) -> out.append(String.format("  %-28s %14s%n", category, sum)));
        }
        out.append("Бюджеты по категориям:\n");
        wallet.budgets().forEach((category, limit) -> {
            BigDecimal spent = wallet.total(Kind.EXPENSE, Set.of(category), null, null);
            out.append(String.format("  %-24s бюджет: %s; расходы: %s; остаток: %s%n", category, limit, spent, limit.subtract(spent)));
        });
        return out.toString();
    }
    public synchronized String history() {
        StringBuilder out = new StringBuilder();
        for (Wallet.Entry entry : wallet().entries()) {
            out.append(entry.date()).append(" | ").append(entry.kind()).append(" | ").append(entry.category())
                    .append(" | ").append(entry.amount()).append(" | ").append(entry.note()).append('\n');
        }
        return out.isEmpty() ? "Операций нет\n" : out.toString();
    }
}
