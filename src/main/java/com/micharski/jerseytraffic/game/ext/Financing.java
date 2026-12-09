package com.micharski.jerseytraffic.game.ext;

import com.micharski.jerseytraffic.game.Ledger;

/**
 * Extension point: whether an expense can be funded. The MVP only spends cash on hand.
 * Bonds and debt would be implemented here.
 */
@FunctionalInterface
public interface Financing {

    boolean canFund(Ledger ledger, double amount);

    Financing CASH_ONLY = (ledger, amount) -> amount <= ledger.remaining() + 1e-6;
}
