/* (C) Copyright 2026, by Ross Richardson
 * Coordinate a single pending web Build with session-local result preparation.
 * @author ross richardson
 */
package microsim.web.server;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Only the original Build request can start the engine. Decisions release or
 * withdraw that request and never issue another Build. No engine lock is held
 * while waiting. The provider supplies an in-memory snapshot.
 */
public final class WebBuildQueue {
    public record Preparation(boolean active, boolean canOverlap, boolean failed) {}
    public enum Phase { IDLE, QUEUED, CHECKING, BUILDING, CANCELLED, EXPIRED }

    private final Supplier<Preparation> preparation;
    private Phase phase = Phase.IDLE;
    private String id = "";

    public WebBuildQueue(Supplier<Preparation> preparation) {
        this.preparation = preparation;
    }

    public synchronized boolean reserve() {
        if (phase != Phase.IDLE) return false;
        id = UUID.randomUUID().toString();
        phase = preparation.get().active() ? Phase.QUEUED : Phase.CHECKING;
        return true;
    }

    public synchronized Phase awaitPermission() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(12);
        while (phase == Phase.QUEUED) {
            if (!preparation.get().active()) phase = Phase.CHECKING;
            else if (System.nanoTime() >= deadline) phase = Phase.EXPIRED;
            else wait(200);
        }
        return phase;
    }

    public synchronized Map<String, Object> decide(String ticket, String action) {
        if (phase == Phase.QUEUED && id.equals(ticket)) {
            if ("cancel".equals(action)) phase = Phase.CANCELLED;
            else if ("now".equals(action) && preparation.get().canOverlap()) phase = Phase.CHECKING;
            notifyAll();
        }
        return progress();
    }

    public synchronized Map<String, Object> progress() {
        var state = preparation.get();
        return Map.of("phase", phase.name().toLowerCase(java.util.Locale.ROOT), "ticket", id,
                "canOverlap", phase == Phase.QUEUED && state.canOverlap(), "preparationFailed", state.failed());
    }

    public synchronized void started() {
        if (phase != Phase.CHECKING) throw new IllegalStateException("Build has no reservation");
        phase = Phase.BUILDING;
    }

    public synchronized void release() {
        phase = Phase.IDLE;
        id = "";
    }

    public synchronized boolean reserved() { return phase != Phase.IDLE; }
}
