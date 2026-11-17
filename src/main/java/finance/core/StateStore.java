package finance.core;

import java.io.IOException;

public interface StateStore {
    Snapshot load() throws IOException;
    void save(Snapshot snapshot) throws IOException;
}
