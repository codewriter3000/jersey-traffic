package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.CongestionMetric;
import com.micharski.jerseytraffic.sim.SimConfig;

/** Every tunable a session needs, gathered from the five config files. */
public record GameConfig(SimConfig sim, CongestionMetric congestion, RiskRules risk, Favorability.Config favorability,
                         Safety.Config safety) {

    public static GameConfig load() {
        return new GameConfig(SimConfig.load(), CongestionMetric.load(), RiskRules.load(), Favorability.Config.load(),
                Safety.Config.load());
    }
}
