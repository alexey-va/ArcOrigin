package ru.arc.origin.api;

import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Host-owned economy operations used by Origin dining and training. Amounts remain in vault units. */
public interface ArcOriginEconomy {
    boolean isAvailable();

    boolean has(Player player, double amount);

    /** Returns true only when the host economy confirms the withdrawal transaction. */
    boolean withdraw(Player player, double amount);

    /** Deposits through the configured default currency and preserves the audit reason. */
    boolean depositDefaultCurrency(UUID playerId, double amount, String reason);

    /**
     * Prepares a default-currency deposit on the server thread without attempting the deposit.
     * The last known player name may be null. Return null if a deposit cannot be attempted safely.
     * The caller invokes a returned action at most once on the same thread and interprets
     * its result like {@link #depositDefaultCurrency(UUID, double, String)}.
     * The default declines because a legacy provider cannot verify the account name.
     */
    default BooleanSupplier prepareDefaultCurrencyDeposit(UUID playerId, String lastKnownName, double amount, String reason) {
        return null;
    }
}
