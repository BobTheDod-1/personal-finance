package finance.cli;

import finance.core.FinanceService;
import finance.infra.JsonStateStore;
import finance.model.Wallet.Kind;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class Console {
    @FunctionalInterface public interface PasswordReader { char[] read() throws IOException; }
    private final FinanceService service;
    private final BufferedReader input;
    private final PrintWriter output;
    private final PasswordReader passwords;
    public Console(FinanceService service, BufferedReader input, PrintWriter output, PasswordReader passwords) {
        this.service = service; this.input = input; this.output = output; this.passwords = passwords;
    }
    public static List<String> split(String line) {
        List<String> result = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        boolean quoted = false;
        boolean started = false;
        for (char ch : line.toCharArray()) {
            if (ch == '"') { quoted = !quoted; started = true; }
            else if (Character.isWhitespace(ch) && !quoted) {
                if (started) { result.add(token.toString()); token.setLength(0); started = false; }
            } else { token.append(ch); started = true; }
        }
        if (quoted) { throw new IllegalArgumentException("Не закрыта кавычка"); }
        if (started) { result.add(token.toString()); }
        return result;
    }
    private static final String HELP = """
            register <login>                 — создать пользователя; пароль вводится отдельно
            login <login>                    — войти; пароль вводится отдельно
            logout                           — сохранить данные и выйти из аккаунта
            income <категория> <сумма> [дата] — добавить доход
            expense <категория> <сумма> [дата] — добавить расход
            category <income|expense> <имя>   — создать категорию
            rename <income|expense> <старое> <новое>
            delete-category <income|expense> <имя> — удалить пустую категорию без бюджета
            budget <категория> <сумма>        — задать или изменить бюджет
            remove-budget <категория>        — убрать бюджет
            summary                          — общие суммы, категории и остатки бюджетов
            history                          — все операции текущего пользователя
            total <income|expense> <с|*> <по|*> [категории...]
            report <файл.txt>                — сохранить сводку в файл
            export <файл.json>               — экспортировать свой кошелёк
            import <файл.json>               — заменить свой кошелёк из JSON
            transfer <login> <сумма>          — перевод другому пользователю
            help                             — справка
            exit                             — сохранить данные и завершить приложение
            Дата: ГГГГ-ММ-ДД. Суммы: 1500.50. Имена с пробелами — в двойных кавычках.
            Пример: expense "Коммунальные услуги" 3000 2026-11-01
            """;
    private static Kind kind(String value) {
        return switch (value) {
            case "income" -> Kind.INCOME;
            case "expense" -> Kind.EXPENSE;
            default -> throw new IllegalArgumentException("Тип: income или expense");
        };
    }
    private static BigDecimal amount(String value) {
        if (!value.matches("[0-9]+([.,][0-9]{1,2})?")) { throw new IllegalArgumentException("Сумма: положительное число, не более двух десятичных знаков"); }
        return new BigDecimal(value.replace(',', '.'));
    }
    private static void count(List<String> words, int n) {
        if (words.size() != n) { throw new IllegalArgumentException("Неверное число аргументов. Введите help"); }
    }
    private void authenticate(List<String> words, boolean register) throws IOException {
        count(words, 2);
        output.print("Пароль: "); output.flush();
        char[] password = passwords.read();
        if (password == null) { throw new IllegalArgumentException("Пароль не введён"); }
        try {
            if (register) { service.register(words.get(1), password); output.println("Пользователь зарегистрирован. Выполните login"); }
            else { service.login(words.get(1), password); output.println("Вход выполнен: " + service.currentUser()); }
        } finally { Arrays.fill(password, '\0'); }
    }
    public void run() throws IOException {
        output.println("Система управления личными финансами. Введите help для списка команд.");
        for (;;) {
            output.print("> "); output.flush();
            String line = input.readLine();
            if (line == null) { service.save(); output.flush(); return; }
            try {
                List<String> w = split(line);
                if (w.isEmpty()) { continue; }
                boolean notify = false;
                switch (w.get(0)) {
                    case "help" -> { count(w, 1); output.println(HELP); }
                    case "exit" -> { count(w, 1); service.save(); output.println("Данные сохранены"); output.flush(); return; }
                    case "register" -> authenticate(w, true);
                    case "login" -> { authenticate(w, false); notify = true; }
                    case "logout" -> { count(w, 1); service.logout(); output.println("Данные сохранены. Выход из аккаунта выполнен"); }
                    case "income", "expense" -> {
                        if (w.size() != 3 && w.size() != 4) { throw new IllegalArgumentException("Ожидаются категория, сумма и необязательная дата"); }
                        service.add(kind(w.get(0)), w.get(1), amount(w.get(2)), w.size() == 4 ? LocalDate.parse(w.get(3)) : null);
                        output.println("Операция добавлена"); notify = true;
                    }
                    case "category" -> { count(w, 3); service.addCategory(kind(w.get(1)), w.get(2)); output.println("Категория создана"); }
                    case "rename" -> { count(w, 4); service.rename(kind(w.get(1)), w.get(2), w.get(3)); output.println("Категория переименована"); }
                    case "delete-category" -> { count(w, 3); service.deleteCategory(kind(w.get(1)), w.get(2)); output.println("Категория удалена"); }
                    case "budget" -> { count(w, 3); service.budget(w.get(1), amount(w.get(2))); output.println("Бюджет установлен"); notify = true; }
                    case "remove-budget" -> { count(w, 2); service.removeBudget(w.get(1)); output.println("Бюджет удалён"); }
                    case "summary" -> { count(w, 1); output.print(service.report()); }
                    case "history" -> { count(w, 1); output.print(service.history()); }
                    case "total" -> {
                        if (w.size() < 4) { throw new IllegalArgumentException("total <income|expense> <с|*> <по|*> [категории...]"); }
                        Kind type = kind(w.get(1));
                        LocalDate from = w.get(2).equals("*") ? null : LocalDate.parse(w.get(2));
                        LocalDate to = w.get(3).equals("*") ? null : LocalDate.parse(w.get(3));
                        Set<String> categories = new LinkedHashSet<>(w.subList(4, w.size()));
                        BigDecimal total = service.total(type, categories, from, to);
                        output.println("Итого: " + total);
                        if (total.signum() == 0) { output.println("За выбранный период в указанных категориях операций нет"); }
                    }
                    case "report" -> { count(w, 2); Files.writeString(Path.of(w.get(1)), service.report(), StandardCharsets.UTF_8); output.println("Отчёт сохранён"); }
                    case "export" -> { count(w, 2); JsonStateStore.exportWallet(Path.of(w.get(1)), service.exportData()); output.println("Кошелёк экспортирован"); }
                    case "import" -> { count(w, 2); service.importData(JsonStateStore.importWallet(Path.of(w.get(1)))); output.println("Кошелёк импортирован"); notify = true; }
                    case "transfer" -> { count(w, 3); service.transfer(w.get(1), amount(w.get(2))); output.println("Перевод выполнен"); notify = true; }
                    default -> throw new IllegalArgumentException("Неизвестная команда. Введите help");
                }
                if (notify && service.currentUser() != null) {
                    for (String message : service.alerts()) { output.println("Уведомление: " + message); }
                }
            } catch (IOException ex) { output.println("Ошибка файла: " + ex.getMessage()); }
            catch (RuntimeException ex) { output.println("Ошибка: " + ex.getMessage()); }
        }
    }
}
