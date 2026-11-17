package finance.cli;

import finance.core.FinanceService;
import finance.infra.JsonStateStore;
import finance.infra.Passwords;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;

public final class Main {
    private Main() { }
    public static void main(String[] args) {
        if (args.length > 1) { System.err.println("Использование: java -jar personal-finance-1.0.0.jar [каталог-данных]"); System.exit(2); }
        try {
            Path directory = Path.of(args.length == 1 ? args[0] : "data");
            FinanceService service = new FinanceService(new JsonStateStore(directory.resolve("finance.json")), Clock.systemDefaultZone(), new Passwords());
            BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            Console.PasswordReader passwords = () -> {
                if (System.console() != null) { return System.console().readPassword(); }
                String value = reader.readLine();
                return value == null ? null : value.toCharArray();
            };
            new Console(service, reader, new PrintWriter(System.out, true, StandardCharsets.UTF_8), passwords).run();
        } catch (Exception ex) { System.err.println("Ошибка: " + ex.getMessage()); System.exit(1); }
    }
}
