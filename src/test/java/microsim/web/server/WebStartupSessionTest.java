/* (C) Copyright 2026, by Ross Richardson
 * Startup confirmation, cancellation, stale reviews and failure recovery tests.
 * @author ross richardson
 */
package microsim.web.server;

import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class WebStartupSessionTest {
    static class Provider implements WebStartupProvider {
        int version, writes; boolean ready, fail;
        public Map<String, Object> describe() { return Map.of(); }
        public Map<String, Object> review(Map<String, Boolean> choices) { return Map.of("version", version); }
        public void prepare(Map<String, Boolean> choices, Consumer<String> progress) {
            writes++; progress.accept("working");
            if (fail) throw new StartupErrors.Input("import failed");
            ready = true;
        }
        public void validateBuild() { if (!ready) throw new IllegalStateException("not ready"); }
    }
    @Test void reviewAndCancelNeverPrepareAndBuildCannotBypass() throws Exception {
        var p = new Provider(); var s = new WebStartupSession(p);
        s.review(Map.of()); s.status();
        assertEquals(0, p.writes);
        assertThrows(IllegalStateException.class, s::requireReady);
    }
    @Test void changedReviewAndDuplicateConfirmationAreRejected() throws Exception {
        var p = new Provider(); var s = new WebStartupSession(p);
        String token = (String)s.review(Map.of()).get("token");
        p.version++;
        assertThrows(IllegalStateException.class, () -> s.confirm(token, Runnable::run, new ReentrantLock(), x -> {}));
        assertEquals(0, p.writes);
        String fresh = (String)s.review(Map.of()).get("token");
        s.confirm(fresh, Runnable::run, new ReentrantLock(), x -> {});
        assertThrows(IllegalStateException.class, () -> s.confirm(fresh, Runnable::run, new ReentrantLock(), x -> {}));
        s.requireReady(); s.buildStarting();
        assertThrows(IllegalStateException.class, () -> s.review(Map.of()));
        s.requireReady(); // reset/rebuild keeps the confirmed configuration
    }
    @Test void pendingPreparationBlocksBuildAndReportsFailure() throws Exception {
        var p = new Provider(); p.fail = true; var s = new WebStartupSession(p);
        var jobs = new ArrayList<Runnable>();
        String token = (String)s.review(Map.of()).get("token");
        s.confirm(token, jobs::add, new ReentrantLock(), x -> {});
        assertEquals("preparing", s.status().get("state"));
        assertThrows(IllegalStateException.class, s::requireReady);
        jobs.getFirst().run();
        assertEquals("failed", s.status().get("state"));
        assertEquals("import failed", s.status().get("message"));
        assertThrows(IllegalStateException.class, s::requireReady);
        p.fail = false;
        s.confirm((String)s.review(Map.of()).get("token"), Runnable::run, new ReentrantLock(), x -> {});
        s.requireReady();
    }
    @Test void inputsChangingWhileWorkerWaitsPreventWrites() throws Exception {
        var p = new Provider(); var s = new WebStartupSession(p); var jobs = new ArrayList<Runnable>();
        s.confirm((String)s.review(Map.of()).get("token"), jobs::add, new ReentrantLock(), x -> {});
        p.version++;
        jobs.getFirst().run();
        assertEquals(0, p.writes);
        assertEquals("failed", s.status().get("state"));
    }
    @Test void uploadInvalidatesReviewAndCannotRunDuringPreparationOrAfterBuild() throws Exception {
        var p = new Provider() { public void upload(String path, java.io.InputStream body) { version++; } };
        var session = new WebStartupSession(p);
        String stale = (String)session.review(Map.of()).get("token");
        session.upload("file", java.io.InputStream.nullInputStream());
        assertThrows(IllegalStateException.class, () -> session.confirm(stale, Runnable::run, new ReentrantLock(), x -> {}));
        var jobs = new ArrayList<Runnable>();
        session.confirm((String)session.review(Map.of()).get("token"), jobs::add, new ReentrantLock(), x -> {});
        assertThrows(IllegalStateException.class, () -> session.upload("file", java.io.InputStream.nullInputStream()));
        jobs.getFirst().run(); session.buildStarting();
        assertThrows(IllegalStateException.class, () -> session.upload("file", java.io.InputStream.nullInputStream()));
    }

    @Test void unexpectedWorkerFailureUsesOneReferenceAcrossStatusConsoleAndDiagnostics() throws Exception {
        var p = new Provider() {
            @Override public void prepare(Map<String,Boolean> choices, Consumer<String> progress) {
                progress.accept("Validating");
                throw new IllegalStateException("private SQL", new StartupErrors.Input("private nested text"));
            }
        };
        var output = new ByteArrayOutputStream();
        var session = new WebStartupSession(p, new PrintStream(output));
        var console = new ArrayList<String>();
        session.confirm((String) session.review(Map.of()).get("token"), Runnable::run, new ReentrantLock(), console::add);
        var status = session.status();
        assertEquals("failed", status.get("state"));
        String message = (String) status.get("message");
        String id = UUID.fromString(message.substring(message.lastIndexOf(' ') + 1)).toString();
        assertEquals(List.of("Validating", "Startup failed: " + message), console);
        assertEquals(status, session.status());
        assertTrue(output.toString().contains(id));
        assertTrue(SafeDiagnostics.snapshot().toString().contains(id));
        assertFalse((status.toString() + console + output).contains("private"));
        assertThrows(IllegalStateException.class, session::requireReady);
    }

    @Test void badReadyCheckIsReportedOnceAndRequiresAnotherReview() throws Exception {
        var p = new Provider() {
            @Override public void validateBuild() {
                if (fail) throw new IllegalArgumentException("private database location");
                super.validateBuild();
            }
        };
        var session = new WebStartupSession(p);
        session.confirm((String) session.review(Map.of()).get("token"), Runnable::run, new ReentrantLock(), s -> {});
        p.fail = true;
        var status = session.status();
        assertEquals("required", status.get("state"));
        assertFalse(status.toString().contains("private"));
        assertTrue(status.get("message").toString().contains("reference"));
        assertEquals(status, session.status());
        assertThrows(IllegalStateException.class, session::requireReady);
        p.fail = false;
        session.confirm((String) session.review(Map.of()).get("token"), Runnable::run, new ReentrantLock(), s -> {});
        session.requireReady();
    }
}
