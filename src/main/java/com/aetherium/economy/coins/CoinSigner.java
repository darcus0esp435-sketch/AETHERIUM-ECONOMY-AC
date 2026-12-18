package com.aetherium.economy.coins;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * Firma HMAC-SHA256 de las monedas físicas. El secreto solo existe en el servidor: un objeto fabricado
 * (/give, NBT editado, otro servidor) no puede llevar una firma válida. La firma cubre serie, denominación y
 * valor, así que cambiar cualquiera de ellos la invalida.
 */
public final class CoinSigner {
    private final SecretKeySpec key;

    public CoinSigner(byte[] secret) {
        if (secret == null || secret.length < 32) throw new IllegalArgumentException("El secreto debe tener al menos 32 bytes");
        this.key = new SecretKeySpec(secret.clone(), "HmacSHA256");
    }

    public String sign(String serial, String denomination, long valueAc) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            byte[] out = mac.doFinal((serial + "|" + denomination + "|" + valueAc).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (GeneralSecurityException e) { throw new IllegalStateException("HmacSHA256 no disponible", e); }
    }

    public boolean verify(CoinService.Token token) {
        if (token == null || token.serial() == null || token.denomination() == null || token.signature() == null) return false;
        byte[] expected = sign(token.serial(), token.denomination(), token.valueAc()).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, token.signature().getBytes(StandardCharsets.UTF_8));
    }
}
