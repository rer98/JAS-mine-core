/* (C) Copyright 2026, by Ross Richardson
 * Checks model-owned read-only rules and individual workbook restoration.
 * @author ross richardson
 */
package microsim.web;
import io.javalin.http.Context;
import microsim.input.InputEditingPolicy;
import microsim.web.server.WebStartupProvider;
import microsim.web.server.WebStartupSession;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.util.concurrent.atomic.AtomicReference;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InputEditingPolicyTest {
    public static class Policy implements InputEditingPolicy {
        public String inputReadOnlyReason(String path, State state) {
            assertFalse(path.startsWith("input/"));
            return "Read-only test schedule";
        }
    }
    @Test void uploadCannotBypassReadOnlyPolicy() throws Exception {
        Path root = Path.of("input");
        boolean created = !Files.exists(root);
        Files.createDirectories(root);
        Path file = Files.createTempFile(root, "policy-test-", ".xlsx");
        Files.writeString(file, "original workbook bytes");
        var saved = new LinkedHashMap<Field,Object>();
        for (String name : List.of("startClassName", "engine", "requiresAuth")) {
            Field f = SimulationServer.class.getDeclaredField(name); f.setAccessible(true);
            saved.put(f,f.get(null));
            f.set(null, name.equals("startClassName") ? Policy.class.getName() : name.equals("requiresAuth") ? false : null);
        }
        var status = new AtomicInteger();
        Context ctx = (Context) Proxy.newProxyInstance(Context.class.getClassLoader(), new Class<?>[]{Context.class},
            (proxy, method, args) -> switch(method.getName()) {
                case "queryParam" -> file.getFileName().toString();
                case "status" -> { status.set((Integer)args[0]); yield proxy; }
                case "json" -> { assertEquals("input_read_only", ((Map<?,?>)args[0]).get("code")); yield proxy; }
                default -> throw new AssertionError("Must not consume upload body: " + method.getName());
            });
        try {
            Method replace = SimulationServer.class.getDeclaredMethod("handleInputReplacement", Context.class, boolean.class);
            replace.setAccessible(true);
            for (boolean restore : List.of(false,true)) {
                status.set(0);
                replace.invoke(null,ctx,restore);
                assertEquals(403,status.get());
                assertEquals("original workbook bytes",Files.readString(file));
            }
        } finally {
            for(var entry:saved.entrySet()) entry.getKey().set(null,entry.getValue());
            Files.delete(file); if(created) Files.delete(root);
        }
    }

    @Test void listAndRestoreUseOnlyTheProviderCopy() throws Exception {
        Path root = Path.of("input");
        boolean created = !Files.exists(root);
        Files.createDirectories(root);
        Path file = Files.createTempFile(root, "restore-test-", ".xlsx");
        Path original = Files.createTempFile("supplied-", ".xlsx");
        String name = file.getFileName().toString();
        var saved = new LinkedHashMap<Field,Object>();
        try {
            try (var workbook = new XSSFWorkbook(); var out = Files.newOutputStream(original)) {
                workbook.createSheet("Example").createRow(0).createCell(0).setCellValue("Supplied");
                workbook.write(out);
            }
            Files.writeString(file, "modified");
            var provider = new WebStartupProvider() {
                public Map<String,Object> describe() { return Map.of(); }
                public Map<String,Object> review(Map<String,Boolean> choices) { return Map.of(); }
                public void prepare(Map<String,Boolean> choices, java.util.function.Consumer<String> progress) {}
                public void validateBuild() {}
                public Path originalWorkbook(String target) { return target.equals(name) ? original : null; }
            };
            for (String key : List.of("startClassName", "engine", "requiresAuth", "startupSession", "cachedParameters")) {
                Field f = SimulationServer.class.getDeclaredField(key);
                f.setAccessible(true);
                saved.put(f,f.get(null));
                f.set(null, switch (key) {
                    case "startClassName" -> Object.class.getName();
                    case "requiresAuth" -> false;
                    case "startupSession" -> new WebStartupSession(provider);
                    default -> null;
                });
            }
            var target = new AtomicReference<String>();
            var response = new AtomicReference<Map<?,?>>();
            Context ctx = (Context) Proxy.newProxyInstance(Context.class.getClassLoader(), new Class<?>[]{Context.class},
                (proxy, method, args) -> switch(method.getName()) {
                    case "queryParam" -> "path".equals(args[0]) ? target.get() : null;
                    case "json" -> { response.set((Map<?,?>)args[0]); yield proxy; }
                    default -> throw new AssertionError("Unexpected call during restore: " + method.getName());
                });
            var list = SimulationServer.class.getDeclaredMethod("handleInputList", Context.class);
            var replace = SimulationServer.class.getDeclaredMethod("handleInputReplacement", Context.class, boolean.class);
            list.setAccessible(true);
            replace.setAccessible(true);
            for (boolean modified : List.of(true, false)) {
                target.set(null);
                list.invoke(null, ctx);
                var files = (List<?>) response.get().get("files");
                var entry = files.stream().map(Map.class::cast).filter(row -> name.equals(row.get("path")))
                        .findFirst().orElseThrow();
                assertEquals(modified, entry.get("modified"));
                if (modified) {
                    target.set(name);
                    replace.invoke(null, ctx, true);
                    assertEquals("restored", response.get().get("status"));
                    assertEquals(-1, Files.mismatch(original, file));
                }
            }
        } finally {
            for (var entry : saved.entrySet()) entry.getKey().set(null, entry.getValue());
            Files.deleteIfExists(original);
            Files.deleteIfExists(file);
            if (created) Files.delete(root);
        }
    }
}
