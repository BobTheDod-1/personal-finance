package finance.core;

import finance.model.Wallet;
import java.util.List;

public record Snapshot(int version, List<UserData> users) {
    public record UserData(String login, String salt, String passwordHash, Wallet.Data wallet) { }
    public static Snapshot empty() { return new Snapshot(1, List.of()); }
}
