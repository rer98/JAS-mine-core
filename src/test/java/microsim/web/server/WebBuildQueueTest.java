/* (C) Copyright 2026, by Ross Richardson
 * Exercise queue admission and competing decisions without running a model.
 * @author ross richardson
 */
package microsim.web.server;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static microsim.web.server.WebBuildQueue.Phase.*;
import microsim.web.server.WebBuildQueue.Preparation;

class WebBuildQueueTest {
    private final AtomicReference<Preparation> state = new AtomicReference<>(new Preparation(true, true, false));
    private final WebBuildQueue queue = new WebBuildQueue(state::get);

    private String reserve() {
        assertTrue(queue.reserve());
        assertFalse(queue.reserve());
        return (String) queue.progress().get("ticket");
    }

    @Test void noPreparationRunsImmediately() throws Exception {
        state.set(new Preparation(false, false, false));
        reserve();
        assertEquals(CHECKING, queue.awaitPermission());
        queue.started();
        assertEquals("building", queue.progress().get("phase"));
    }

    @Test void finishesAutomaticallyOnSuccessOrFailure() throws Exception {
        for (boolean failed : new boolean[]{false, true}) {
            state.set(new Preparation(true, true, false));
            String ticket = reserve();
            try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
                var waiting = tasks.submit(queue::awaitPermission);
                assertEquals("queued", queue.progress().get("phase"));
                assertFalse(waiting.isDone());
                state.set(new Preparation(false, false, failed));
                assertEquals(CHECKING, waiting.get(2, TimeUnit.SECONDS));
                assertEquals(failed, queue.progress().get("preparationFailed"));
                assertEquals("checking", queue.decide(ticket, "cancel").get("phase"));
                queue.started();
                assertEquals("building", queue.decide(ticket, "cancel").get("phase"));
                assertThrows(IllegalStateException.class, queue::started);
                queue.release();
            }
        }
    }

    @Test void rechecksResourcePermissionAndIgnoresAnOldTicket() throws Exception {
        String first = reserve();
        state.set(new Preparation(true, false, false));
        assertEquals("queued", queue.decide(first, "now").get("phase"));
        queue.decide(first, "cancel");
        assertEquals(CANCELLED, queue.awaitPermission());
        queue.release();
        state.set(new Preparation(true, true, false));
        String next = reserve();
        assertNotEquals(first, next);
        assertEquals("queued", queue.decide(first, "cancel").get("phase"));
        assertEquals("queued", queue.decide(first, "now").get("phase"));
        assertEquals("checking", queue.decide(next, "now").get("phase"));
        assertEquals(CHECKING, queue.awaitPermission());
        assertTrue(state.get().active());
    }

    @Test void simultaneousReleaseAndDecisionHaveOneOutcome() throws Exception {
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int n = 0; n < 50; n++) {
                state.set(new Preparation(true, true, false));
                String id = reserve();
                var waiter = tasks.submit(queue::awaitPermission);
                var now = tasks.submit(() -> queue.decide(id, "now"));
                var cancel = tasks.submit(() -> queue.decide(id, "cancel"));
                state.set(new Preparation(false, false, false));
                now.get(); cancel.get();
                var outcome = waiter.get(2, TimeUnit.SECONDS);
                if (outcome == CHECKING) queue.started();
                else assertEquals(CANCELLED, outcome);
                assertEquals(outcome == CHECKING ? "building" : "cancelled", queue.progress().get("phase"));
                queue.release();
            }
        }
    }
}
