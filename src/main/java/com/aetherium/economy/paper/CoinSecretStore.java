package com.aetherium.economy.paper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.HexFormat;

/** Carga (o crea una sola vez) la clave secreta de 32 bytes con la que se firman las monedas. */
public final class CoinSecretStore {
    private CoinSecretStore() {}

    public static byte[] loadOrCreate(Path file) throws IOException {
        if (Files.exists(file)) {
            byte[] secret = HexFormat.of().parseHex(Files.readString(file, StandardCharsets.UTF_8).trim());
            if (secret.length < 32) throw new IOException("coin-secret.key debe tener al menos 32 bytes");
            return secret;
        }
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        Files.createDirectories(file.toAbsolutePath().getParent());
        // CREATE_NEW: nunca sobrescribe una clave existente (perderla invalidaría todas las monedas emitidas).
        Files.writeString(file, HexFormat.of().formatHex(secret), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        try { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------")); }
        catch (UnsupportedOperationException | IOException ignored) { /* sistema sin permisos POSIX */ }
        return secret;
    }
}
