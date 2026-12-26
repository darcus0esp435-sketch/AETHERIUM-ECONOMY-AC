package com.aetherium.economy.coins;

public final class CoinException extends RuntimeException {
    public enum Reason { INVALID_COIN, ALREADY_REDEEMED, TOO_MANY_COINS }
    private final Reason reason;
    public CoinException(Reason reason, String message) { super(message); this.reason = reason; }
    public Reason reason() { return reason; }
}
