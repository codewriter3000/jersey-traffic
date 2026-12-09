package com.micharski.jerseytraffic.game;

/** A municipality the corridor passes through. */
public record District(String id, String name, String note, int population, Demographics demographics) {
}
