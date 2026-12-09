package com.micharski.jerseytraffic.game;

/**
 * What the game knows about the people of a district.
 *
 * @param medianIncome   median household income, dollars per year
 * @param homeownership  share of households that own their home, 0..1
 * @param carOwnership   share of households with at least one vehicle, 0..1
 */
public record Demographics(double medianIncome, double homeownership, double carOwnership) {

    public Demographics {
        if (medianIncome < 0 || homeownership < 0 || homeownership > 1 || carOwnership < 0 || carOwnership > 1) {
            throw new IllegalArgumentException("demographics out of range");
        }
    }

    /** Income mapped linearly from {@code floor..ceiling} onto 0..1. */
    public double incomeNorm(double floor, double ceiling) {
        return Math.max(0, Math.min(1, (medianIncome - floor) / (ceiling - floor)));
    }
}
