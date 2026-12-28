# Vault bridge — AETHERIUM Economy 0.12.1

## Scope

AETHERIUM Economy optionally exposes its existing Aether Coins (AC) account system through the Vault Economy service. Vault is an integration API, not a second wallet or currency. The SQLite economy accounts remain the source of truth.

## Runtime behavior

- Vault is an optional dependency. Without the Vault plugin, AETHERIUM Economy starts normally and logs that the bridge is inactive.
- When Vault is present, AETHERIUM registers `net.milkbowl.vault.economy.Economy` at high service priority and unregisters it on shutdown.
- Player balances are read from the existing AC wallet. Vault world-specific calls resolve to the same global account; AETHERIUM does not create per-world balances.
- Vault deposits are audited AC issuance through the existing administrative economy service, under the actor `vault`. Existing per-operation, per-day and maximum-balance limits apply.
- Vault withdrawals are audited AC destruction through the same service.
- Frozen accounts reject Vault deposits and withdrawals.
- AC is an integer currency. Fractional, non-finite, zero and negative transaction amounts are rejected instead of rounded.
- Existing AETHERIUM player savings remain available through `/banco`; named Vault bank accounts are not supported and return `NOT_IMPLEMENTED`. Vault reports `hasBankSupport() = false`.
- Vault is compile-only and is not bundled inside the AETHERIUM JAR. Install Vault separately if another plugin requires it.

## Important integration note

Vault's API is synchronous. Its provider therefore performs the existing SQLite operations during the calling plugin's Vault request. Keep Vault calls short and avoid issuing large bursts of economy operations on the server tick.

## Verification

CI must confirm dependency resolution, compilation, unit tests and the shaded-JAR smoke test. A separate manual Paper 1.21.4 test with Vault and a consumer plugin is still required before production use.
