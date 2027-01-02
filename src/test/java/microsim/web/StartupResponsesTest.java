/* (C) Copyright 2027, by Ross Richardson
 * Exercise the SingleRun startup and Build handlers with synthetic provider failures.
 * @author ross richardson
 */
package microsim.web;

import io.javalin.http.Context;
import microsim.web.server.*;
import java.io.*;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class StartupResponsesTest {
    private static final String PRIVATE = "private row, /private/work/input, SELECT 1";
    private static final String ADVICE = "carer_hourly_wage!B14. Replace the formula using Paste Values.";
    private final Map<Field,Object> saved = new LinkedHashMap<>();
    private int status;
    private Map<?,?> reply;
    private Map<?,?> body = Map.of("choices", Map.of());
    private Exception failure;
    private boolean brokenDescription;

    private final WebStartupSession session = new WebStartupSession(new WebStartupProvider() {
        public Map<String,Object> describe() {
            if (brokenDescription) throw new UncheckedIOException(new IOException(PRIVATE));
            return Map.of();
        }
        public void upload(String path, InputStream input) throws Exception { throw failure; }
        public void discardUploads() throws Exception { throw failure; }
        public Map<String,Object> review(Map<String,Boolean> choices) throws Exception {
            if (failure != null) throw failure;
            return Map.of();
        }
        public void prepare(Map<String,Boolean> choices, Consumer<String> progress) {}
        public void validateBuild() throws Exception { if (failure != null) throw failure; }
    });

    @BeforeEach void install() throws Exception {
        for (String key : List.of("startupSession","requiresAuth","engine","buildQueue","cachedParameters")) {
            Field f = SimulationServer.class.getDeclaredField(key);
            f.setAccessible(true);
            saved.put(f,f.get(null));
            f.set(null, switch (key) {
                case "startupSession" -> session;
                case "requiresAuth" -> false;
                default -> null;
            });
        }
    }

    @AfterEach void restore() throws Exception {
        for (var entry : saved.entrySet()) entry.getKey().set(null,entry.getValue());
    }

    private void request(String handler, int expected, boolean... confirm) throws Exception {
        status = 200;
        reply = null;
        Context context = (Context) Proxy.newProxyInstance(Context.class.getClassLoader(), new Class<?>[]{Context.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "bodyInputStream" -> InputStream.nullInputStream();
                    case "queryParam" -> "economic_time_series.xlsx";
                    case "bodyAsClass" -> {
                        if (body == null) throw new IllegalArgumentException(PRIVATE);
                        yield body;
                    }
                    case "status" -> { status = (Integer)args[0]; yield proxy; }
                    case "json" -> { reply = (Map<?,?>) args[0]; yield proxy; }
                    default -> throw new AssertionError(method.getName());
                });
        var method = confirm.length == 0 ? SimulationServer.class.getDeclaredMethod(handler, Context.class)
                : SimulationServer.class.getDeclaredMethod(handler, Context.class, boolean.class);
        method.setAccessible(true);
        if (confirm.length == 0) method.invoke(null, context);
        else method.invoke(null, context, confirm[0]);
        assertEquals(expected, status);
        assertNotNull(reply);
        assertFalse(reply.toString().contains(PRIVATE));
        if (expected == 500) {
            assertEquals(Set.of("error", "errorId"),reply.keySet());
            String id = UUID.fromString((String)reply.get("errorId")).toString();
            assertTrue(reply.get("error").toString().contains(id));
            assertTrue(SafeDiagnostics.snapshot().toString().contains(id));
        }
    }

    @Test void preserveKnownErrorsAndLimitsEvenIfTheCauseIsPrivate() throws Exception {
        failure = new StartupErrors.Input(ADVICE, new IOException(PRIVATE));
        request("handleStartupUpload",400);
        assertEquals(Map.of("error",ADVICE),reply);
        failure = new StartupErrors.FileProblem(ADVICE, new IOException(PRIVATE));
        request("handleStartup",409,false);
        assertEquals(Map.of("error",ADVICE),reply);
        for (int code : List.of(408,413,507)) {
            failure = new UploadLimits.LimitException(code, "Upload limit");
            request("handleStartupUpload",code);
            assertEquals(Map.of("error","Upload limit"),reply);
        }
        body = Map.of("token","stale");
        request("handleStartup",409,true);
        assertTrue(reply.get("error").toString().contains("expired"));
        body = null;
        request("handleStartup",400,false);
    }

    @Test void uploadDiscardReviewAndConfirmationWithUnexpectedErrors() throws Exception {
        failure = new IOException(PRIVATE);
        request("handleStartupUpload",500);
        request("handleStartupDiscard",500);
        failure = new IllegalArgumentException(PRIVATE);
        request("handleStartup",500,false);
        failure = null;
        body = Map.of("token",session.review(Map.of()).get("token"));
        failure = new IllegalStateException(PRIVATE);
        request("handleStartup",500,true);
        brokenDescription = true;
        request("handleStartupStatus",500);
    }

    @Test void buildRechecksTheInputsWithoutPublishingUnexpectedErrors() throws Exception {
        request("handleBuild",409);
        assertTrue(reply.get("error").toString().contains("Complete model startup"));
        session.confirm((String)session.review(Map.of()).get("token"), Runnable::run, new ReentrantLock(), s -> {});
        failure = new StartupErrors.Input("Review the changed dataset.");
        request("handleBuild",409);
        assertEquals(Map.of("error","Review the changed dataset."),reply);
        failure = new IOException(PRIVATE);
        request("handleBuild",500);
    }
}
