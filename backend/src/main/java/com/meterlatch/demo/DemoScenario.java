package com.meterlatch.demo;

import com.meterlatch.admission.PlanSnapshot;

/** Predefined policies. Visitors pick a scenario; they never supply their own limits. */
public enum DemoScenario {

    NORMAL(new PlanSnapshot(100, 100, 60), 5, 20, 10),
    QUOTA(new PlanSnapshot(30, 1_000, 60), 50, 100, 5),
    IDEMPOTENCY(new PlanSnapshot(100, 100, 60), 3, 3, 10),
    RATE_LIMIT(new PlanSnapshot(1_000, 10, 20), 20, 50, 5),
    DELAYED(new PlanSnapshot(100, 100, 60), 1, 1, 10);

    private final PlanSnapshot plan;
    private final int defaultRequests;
    private final int maxRequests;
    private final int maxUnits;

    DemoScenario(PlanSnapshot plan, int defaultRequests, int maxRequests, int maxUnits) {
        this.plan = plan;
        this.defaultRequests = defaultRequests;
        this.maxRequests = maxRequests;
        this.maxUnits = maxUnits;
    }

    public PlanSnapshot plan() {
        return plan;
    }

    public int defaultRequests() {
        return defaultRequests;
    }

    public int maxRequests() {
        return maxRequests;
    }

    public int maxUnits() {
        return maxUnits;
    }

    public String planName() {
        return "demo-" + name().toLowerCase().replace('_', '-');
    }
}
