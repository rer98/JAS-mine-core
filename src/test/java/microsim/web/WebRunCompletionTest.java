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
import java.util.concurrent.atomic.AtomicReference;
import microsim.data.ExperimentManager;
import microsim.data.ExportCSV;
import microsim.data.db.Experiment;
import microsim.engine.AbstractSimulationManager;
import microsim.engine.ExperimentBuilder;
import microsim.engine.SimulationEngine;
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
        public String getId() { return Model.class.getName(); }
        public void buildObjects() {}
        public void buildSchedule() {
            var queue = getEngine().getEventQueue();
            queue.scheduleOnce(new SystemEvent(getEngine(), SystemEventType.Stop), 2026, 0);
            queue.scheduleOnce(new SystemEvent(getEngine(), SystemEventType.End), 2027, 0);
        }
    }

    private static Map<?, ?> request(String handler) throws Exception {
        var response = new AtomicReference<Map<?, ?>>();
        Context ctx = (Context) Proxy.newProxyInstance(Context.class.getClassLoader(),
                new Class<?>[]{Context.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "bodyAsClass" -> Map.of();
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
    void completionBelongsOnlyToTheCurrentBuild(@TempDir Path temp) throws Exception {
        var experiments = ExperimentManager.getInstance();
        boolean saveDatabase = experiments.saveExperimentOnDatabase;
        try {
            replace(SimulationEngine.class, "instance", null);
            replace(SimulationEngine.class, "rnd", null);
            replace(SimulationServer.class, "engine", null);
            replace(SimulationServer.class, "model", null);
            replace(SimulationServer.class, "collector", null);
            replace(SimulationServer.class, "completion", null);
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

            for (int run = 0; run < 2; run++) {
                assertEquals("built", request("handleBuild").get("status"));
                assertEquals(1, engine.getEngineListeners().size());
                assertEquals(false, request("handleStatus").get("completed"));
                request("handlePause");
                assertEquals(false, request("handleStatus").get("completed"));
                request("handleStep");
                assertEquals(Map.of("status", "paused", "time", 2026.0, "built", true,
                        "completed", false), request("handleStatus"));
                request("handleStep");
                var ended = Map.of("status", "paused", "time", 0.0, "built", true, "completed", true);
                assertEquals(ended, request("handleStatus"));
                assertEquals(ended, request("handleSafeDiagnostics").get("state"));
                request("handleReset");
                assertEquals(idle, request("handleStatus"));
                assertTrue(engine.getEngineListeners().isEmpty());
            }
        } finally {
            experiments.saveExperimentOnDatabase = saveDatabase;
            for (var entry : saved.entrySet()) entry.getKey().set(null, entry.getValue());
        }
    }
}
