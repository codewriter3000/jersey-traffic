package com.micharski.jerseytraffic.game.ext;

/**
 * The hooks a session is built with. {@link #mvp()} is the only configuration the MVP ships.
 * Multiplayer needs no hook here: every state change already goes through a recorded
 * {@link com.micharski.jerseytraffic.game.GameCommand}, which is what a lockstep protocol would send.
 */
public record Extensions(Procurement procurement, Financing financing, Oversight oversight) {

    public static Extensions mvp() {
        return new Extensions(Procurement.LIST_PRICE, Financing.CASH_ONLY, Oversight.NONE);
    }
}
