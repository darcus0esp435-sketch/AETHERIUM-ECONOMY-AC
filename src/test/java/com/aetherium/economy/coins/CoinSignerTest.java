package com.aetherium.economy.coins;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoinSignerTest {
    private final CoinSigner signer = new CoinSigner(new byte[32]);

    private CoinService.Token token(String serial, String denomination, long value) {
        return new CoinService.Token(serial, denomination, value, signer.sign(serial, denomination, value));
    }

    @Test void validSignatureVerifiesAndIsDeterministic() {
        var t = token("s1", "gold", 1_000_000L);
        assertTrue(signer.verify(t));
        assertEquals(t.signature(), signer.sign("s1", "gold", 1_000_000L));
    }

    @Test void anyChangedFieldInvalidatesTheSignature() {
        var t = token("s1", "gold", 1_000_000L);
        assertFalse(signer.verify(new CoinService.Token("s2", "gold", 1_000_000L, t.signature())));
        assertFalse(signer.verify(new CoinService.Token("s1", "silver", 1_000_000L, t.signature())));
        assertFalse(signer.verify(new CoinService.Token("s1", "gold", 1_000_001L, t.signature())));
        assertFalse(signer.verify(new CoinService.Token("s1", "gold", 1_000_000L, "AAAA")));
        assertFalse(signer.verify(null));
    }

    @Test void anotherSecretCannotForgeCoins() {
        byte[] other = new byte[32];
        other[0] = 1;
        var forged = new CoinService.Token("s1", "gold", 5L, new CoinSigner(other).sign("s1", "gold", 5L));
        assertFalse(signer.verify(forged));
    }

    @Test void shortSecretsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new CoinSigner(new byte[16]));
    }
}
