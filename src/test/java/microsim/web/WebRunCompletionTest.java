/* (C) Copyright 2026, by Ross Richardson
 * Exercise web completion tracking with real scheduled engine events across builds.
 * @author ross richardson
 */
package microsim.web;

import io.javalin.http.Context;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import microsim.annotation.GUIparameter;
import microsim.web.server.CompletedRun;
import microsim.web.server.WebBuildQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import microsim.data.ExperimentManager;
import microsim.data.ExportCSV;
import microsim.data.db.Experiment;
import microsim.engine.AbstractSimulationManager;
import microsim.engine.ExperimentBuilder;
import microsim.engine.SimulationEngine;
import microsim.event.Event;
import microsim.event.SystemEvent;
import microsim.event.SystemEventType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class WebRunCompletionTest {
    public static class Builder implements ExperimentBuilder {
        public void buildExperiment(SimulationEngine engine) {
            engine.addSimulationManager(new Model());
        }
    }

    public static class Model extends AbstractSimulationManager {
        @GUIparameter private int population = 42;
        public String getId() { return Model.class.getName(); }
        public void buildObjects() {}
        public void buildSchedule() {
            var queue = getEngine().getEventQueue();
            queue.scheduleOnce(new SystemEvent(getEngine(), SystemEventType.Stop), 2026, 0);
            queue.scheduleOnce(new SystemEvent(getEngine(), SystemEventType.End), 2027, 0);
        }
    }

    private static Map<?, ?> request(String handler) throws Exception {
        return request(handler, Map.of());
    }

    private static Map<?, ?> request(String handler, Map<?, ?> body) throws Exception {
        var response = new AtomicReference<Map<?, ?>>();
        Context ctx = (Context) Proxy.newProxyInstance(Context.class.getClassLoader(),
                new Class<?>[]{Context.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "bodyAsClass" -> body;
                    case "status" -> proxy;
                    case "json" -> { response.set((Map<?, ?>) args[0]); yield proxy; }
                    default -> throw new AssertionError("Unexpected context call: " + method.getName());
                });
        var method = SimulationServer.class.getDeclaredMethod(handler, Context.class);
        method.setAccessible(true);
        method.invoke(null, ctx);
        return response.get();
    }

    private final Map<Field, Object> saved = new LinkedHashMap<>();

    private void replace(Class<?> owner, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        saved.put(field, field.get(null));
        field.set(null, value);
    }

    @Test
    void resultsAcceptOnlyARunAndChartLabelsAndNeverForwardPaths() throws Exception {
        UUID id = UUID.randomUUID();
        var query = new LinkedHashMap<String, List<String>>();
        var response = new AtomicReference<Object>();
        var reads = new java.util.ArrayList<Map<String, String>>();
        var content = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Context ctx = (Context) Proxy.newProxyInstance(Context.class.getClassLoader(),
                new Class<?>[]{Context.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "queryParamMap" -> query;
                    case "queryParam" -> query.get(args[0]).getFirst();
                    case "status", "contentType" -> proxy;
                    case "header" -> { assertEquals("private, no-store", args[1]); yield proxy; }
                    case "json", "result" -> { response.set(args[0]); yield proxy; }
                    default -> throw new AssertionError(method.getName());
                });
        var handler = SimulationServer.class.getDeclaredMethod("handleRunResults", Context.class);
        handler.setAccessible(true);
        replace(SimulationServer.class, "runResults", new SimulationServer.RunResults() {
            public List<Map<String,Object>> runs(List<CompletedRun> completed) { return List.of(); }
            public byte[] read(UUID selected, Map<String,String> labels) {
                assertEquals(id, selected);
                reads.add(labels);
                return content;
            }
        });
        try {
            handler.invoke(null, ctx);
            assertEquals(Map.of("runs", List.of()), response.get());
            query.put("run", List.of(id.toString()));
            handler.invoke(null, ctx);
            assertSame(content, response.get());
            query.put("path", List.of("Person.csv"));
            handler.invoke(null, ctx);
            assertTrue(((Map<?,?>) response.get()).containsKey("error"));
            query.remove("path");
            var selection = Map.of("variable","Age","kind","pyramid_bin","stratifier","Gender");
            selection.forEach((name, value) -> query.put(name, List.of(value)));
            handler.invoke(null, ctx);
            assertSame(content, response.get());
            query.put("run", List.of(id.toString(), id.toString()));
            handler.invoke(null, ctx);
            assertTrue(((Map<?,?>) response.get()).containsKey("error"));
            assertEquals(List.of(Map.of(), selection), reads);
        } finally {
            for (var entry : saved.entrySet()) entry.getKey().set(null, entry.getValue());
        }
    }

    @Test
    void cancellingThroughTheServerReleasesTheOriginalRequestWithoutStartingTheModel() throws Exception {
        var reserved = new CountDownLatch(1);
        var queue = new WebBuildQueue(() -> {
            reserved.countDown();
            return new WebBuildQueue.Preparation(true, false, false);
        });
        replace(SimulationServer.class, "buildQueue", queue);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var build = executor.submit(() -> request("handleBuild"));
            try {
                assertTrue(reserved.await(2, TimeUnit.SECONDS));
                assertEquals(true, request("handleStatus").get("buildScheduling"));
                var ticket = queue.progress().get("ticket");
                assertEquals("queued", request("handleBuildDecision",
                        Map.of("ticket", ticket, "action", "now")).get("phase"));
                assertFalse(build.isDone());
                assertEquals("cancelled", request("handleBuildDecision",
                        Map.of("ticket", ticket, "action", "cancel")).get("phase"));
                assertEquals("build_cancelled", build.get(2, TimeUnit.SECONDS).get("code"));
                assertFalse(queue.reserved());
            } finally {
                build.cancel(true);
            }
        } finally {
            for (var entry : saved.entrySet()) entry.getKey().set(null, entry.getValue());
        }
    }

    @Test
    void startAndStatusReturnWhileTheFirstEventIsStillRunning() throws Exception {
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var failed = new AtomicReference<Throwable>();
        // Use the real synchronized step and Start notification. Run just one
        // event so no engine thread or simulation data survives the test.
        class OneStepEngine extends SimulationEngine {
            @Override public void run() {
                try {
                    synchronized (this) {
                        while (!getRunningStatus()) wait();
                    }
                    step();
                } catch (Throwable t) { failed.set(t); }
            }
            @Override public void setRunningStatus(boolean running) {
                super.setRunningStatus(running);
                // Exercise the previously possible interleaving deterministically.
                if (running && !Thread.holdsLock(this)) {
                    try { assertTrue(entered.await(3, TimeUnit.SECONDS)); }
                    catch (InterruptedException e) { throw new AssertionError(e); }
                }
            }
        }
        replace(SimulationEngine.class, "instance", null);
        replace(SimulationEngine.class, "rnd", null);
        var engine = new OneStepEngine();
        engine.setDaemon(true);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            replace(SimulationServer.class, "engine", engine);
            replace(SimulationServer.class, "model", new Model());
            replace(SimulationServer.class, "completion", null);
            var built = SimulationEngine.class.getDeclaredField("modelBuild");
            built.setAccessible(true);
            built.setBoolean(engine, true);
            engine.getEventQueue().scheduleOnce(new Event() {
                @Override public void fireEvent() {
                    entered.countDown();
                    try { assertTrue(finish.await(10, TimeUnit.SECONDS)); }
                    catch (InterruptedException e) { throw new AssertionError(e); }
                }
            }, 2021, 0);
            try {
                var start = executor.submit(() -> request("handleStart"));
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                assertEquals(Map.of("status", "started", "time", 0.0), start.get(2, TimeUnit.SECONDS));
                var status = executor.submit(() -> request("handleStatus")).get(2, TimeUnit.SECONDS);
                assertEquals("running", status.get("status"));
                assertEquals(2021.0, status.get("time"));
                assertFalse((Boolean) status.get("completed"));
                assertTrue(engine.isAlive());
            } finally {
                finish.countDown();
                engine.join(3000);
            }
            assertFalse(engine.isAlive());
            assertNull(failed.get());
        } finally {
            for (var entry : saved.entrySet()) entry.getKey().set(null, entry.getValue());
        }
    }

    @Test
    void completionBelongsOnlyToTheCurrentBuild(@TempDir Path temp) throws Exception {
        Field historyField = SimulationServer.class.getDeclaredField("completedRuns");
        historyField.setAccessible(true);
        var history = (List<?>) historyField.get(null);
        int initialCount = history.size();
        var experiments = ExperimentManager.getInstance();
        boolean saveDatabase = experiments.saveExperimentOnDatabase;
        try {
            replace(SimulationEngine.class, "instance", null);
            replace(SimulationEngine.class, "rnd", null);
            replace(SimulationServer.class, "engine", null);
            replace(SimulationServer.class, "model", null);
            replace(SimulationServer.class, "collector", null);
            replace(SimulationServer.class, "completion", null);
            replace(SimulationServer.class, "completedRunHandler", null);
            var delivered = new java.util.ArrayList<CompletedRun>();
            SimulationServer.setCompletedRunHandler(run -> {
                delivered.add(run);
                if (delivered.size() == 2) throw new IllegalStateException("consumer failed");
            });
            replace(SimulationServer.class, "collectorClassName", null);
            replace(SimulationServer.class, "inputPolicyBuildStarted", false);
            replace(SimulationServer.class, "startClassName", Builder.class.getName());
            replace(SimulationServer.class, "modelClassName", Model.class.getName());
            replace(Experiment.class, "outputRootFolder", temp.resolve("output").toString());
            replace(Experiment.class, "inputFolder", temp.resolve("input").toString());
            replace(ExportCSV.class, "directory", null);
            experiments.saveExperimentOnDatabase = false;
            var engine = SimulationEngine.getInstance();
            var idle = Map.of("status", "not_initialized", "completed", false);
            assertEquals(idle, request("handleStatus"));
            // Resetting before End must detach the listener too.
            request("handleBuild");
            request("handleReset");
            assertTrue(engine.getEngineListeners().isEmpty());
            assertEquals(idle, request("handleStatus"));

            assertEquals(initialCount, SimulationServer.completedRuns().size());
            request("handleBuild");
            engine.getEventQueue().scheduleOnce(new Event() {
                @Override public void fireEvent() { throw new IllegalStateException("failed simulation"); }
            }, 2025, 0);
            assertThrows(IllegalStateException.class, engine::step);
            assertEquals(false, request("handleStatus").get("completed"));
            request("handleReset");
            assertEquals(initialCount, SimulationServer.completedRuns().size());

            for (int run = 0; run < 2; run++) {
                assertEquals("built", request("handleBuild").get("status"));
                assertEquals(1, engine.getEngineListeners().size());
                assertEquals(false, request("handleStatus").get("completed"));
                ((Model) engine.getManager(Model.class.getName())).population = 99;
                request("handlePause");
                assertEquals(false, request("handleStatus").get("completed"));
                request("handleStep");
                assertEquals(Map.of("status", "paused", "time", 2026.0, "built", true,
                        "completed", false), request("handleStatus"));
                assertEquals(initialCount + run, SimulationServer.completedRuns().size());
                assertEquals(run, delivered.size());
                Path directory = Path.of(engine.getCurrentExperiment().getOutputFolder());
                int number = engine.getCurrentRunNumber();
                request("handleStep");
                // The first run is reset without any status poll. A repeated End for
                // the second build must not add a second record.
                if (run == 1) {
                    engine.performAction(SystemEventType.End);
                    var ended = Map.of("status", "paused", "time", 0.0, "built", true, "completed", true);
                    assertEquals(ended, request("handleStatus"));
                    assertEquals(ended, request("handleSafeDiagnostics").get("state"));
                }
                request("handleReset");
                assertEquals(idle, request("handleStatus"));
                assertTrue(engine.getEngineListeners().isEmpty());
                var runs = SimulationServer.completedRuns();
                assertEquals(initialCount + run + 1, runs.size());
                CompletedRun last = runs.getLast();
                assertEquals(run + 1, delivered.size());
                assertSame(last, delivered.getLast());
                assertEquals(directory, last.directory());
                assertEquals(number, last.runNumber());
                assertEquals("42", last.buildParameters().getFirst().value());
                assertThrows(UnsupportedOperationException.class, runs::clear);
                assertThrows(UnsupportedOperationException.class, last.buildParameters()::clear);
                if (run == 1) {
                    assertNotEquals(runs.get(initialCount).id(), last.id());
                    assertNotEquals(runs.get(initialCount).directory(), last.directory());
                }
            }
        } finally {
            history.subList(initialCount, history.size()).clear();
            experiments.saveExperimentOnDatabase = saveDatabase;
            for (var entry : saved.entrySet()) entry.getKey().set(null, entry.getValue());
        }
    }
}
