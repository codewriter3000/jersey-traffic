package com.micharski.jerseytraffic.game.ext;

import com.micharski.jerseytraffic.game.District;
import com.micharski.jerseytraffic.game.MeasureType;

/**
 * Extension point: how a list price becomes a contract price. The MVP pays list price.
 * Competitive bidding and corruption would be implemented here without touching the session.
 */
@FunctionalInterface
public interface Procurement {

    double price(MeasureType type, District district, double listPrice);

    Procurement LIST_PRICE = (type, district, listPrice) -> listPrice;
}
