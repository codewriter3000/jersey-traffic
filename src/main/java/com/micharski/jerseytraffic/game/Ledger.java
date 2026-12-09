package com.micharski.jerseytraffic.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The project account: a fixed appropriation, expenses, and incidental revenue.
 * Bonds and debt service are out of scope for the MVP; they would plug in through
 * {@link com.micharski.jerseytraffic.game.ext.Financing}.
 */
public final class Ledger {

    /** One posted line. Expenses are negative. */
    public record Entry(long tick, String memo, double amount) {
    }

    private final double budget;
    private final List<Entry> entries = new ArrayList<>();
    private double expenses;
    private double revenue;

    public Ledger(double budget) {
        this.budget = budget;
    }

    public void charge(long tick, String memo, double amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("charge must not be negative");
        }
        expenses += amount;
        entries.add(new Entry(tick, memo, -amount));
    }

    /** Small continuous income (ticket revenue); not itemized line by line. */
    public void accrueRevenue(double amount) {
        revenue += Math.max(0, amount);
    }

    public double budget() {
        return budget;
    }

    public double expenses() {
        return expenses;
    }

    public double revenue() {
        return revenue;
    }

    /** Money still available. Negative after a cost overrun the budget could not absorb. */
    public double remaining() {
        return budget - expenses + revenue;
    }

    /** Spending the public sees: expenses less revenue, never below zero. */
    public double netSpend() {
        return Math.max(0, expenses - revenue);
    }

    public List<Entry> entries() {
        return Collections.unmodifiableList(entries);
    }
}
