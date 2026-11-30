package com.cloud.riskplacement.model;

import java.time.Instant;

public class FailureEvent {
    public enum Scope { NODE, RACK, ZONE }

    private String id;
    private Scope scope;
    private String target;
    private Instant injectedAt;
    private boolean active;

    public FailureEvent() {}

    public FailureEvent(String id, Scope scope, String target) {
        this.id = id;
        this.scope = scope;
        this.target = target;
        this.injectedAt = Instant.now();
        this.active = true;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public Scope getScope() { return scope; }
    public void setScope(Scope scope) { this.scope = scope; }
    public String getTarget() { return target; }
    public void setTarget(String target) { this.target = target; }
    public Instant getInjectedAt() { return injectedAt; }
    public void setInjectedAt(Instant injectedAt) { this.injectedAt = injectedAt; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
