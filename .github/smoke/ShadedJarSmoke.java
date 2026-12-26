import com.aetherium.economy.service.EconomyService;
import com.aetherium.economy.storage.SqliteStorage;

import java.io.File;
import java.nio.file.Files;
import java.util.UUID;

/**
 * Se ejecuta en CI contra el JAR FINAL (shadowJar), no contra las clases de test: comprueba que el driver
 * SQLite empaquetado carga su biblioteca nativa y que una transferencia real funciona.
 */
public class ShadedJarSmoke {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("aetherium-smoke").toFile();
        SqliteStorage storage = new SqliteStorage(new File(dir, "economy.db"));
        storage.initialize();
        EconomyService economy = new EconomyService(storage, 9_000_000_000_000_000_000L);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        economy.ensureAccount(a, 500);
        economy.ensureAccount(b, 0);
        economy.transfer(a, b, 200, "smoke");
        if (economy.getBalance(a) != 300 || economy.getBalance(b) != 200) {
            throw new AssertionError("unexpected balances " + economy.getBalance(a) + "/" + economy.getBalance(b));
        }
        System.out.println("SHADED JAR SMOKE OK (sqlite native library loaded, transfer committed)");
    }
}
