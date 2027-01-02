/* (C) Copyright 2027, by Ross Richardson
 * Startup failures shared by the web endpoints, status polling and preparation console.
 * @author ross richardson
 */
package microsim.web.server;

import io.javalin.http.Context;
import java.io.IOException;
import java.io.PrintStream;
import java.util.Map;
import java.util.UUID;

public final class StartupErrors {
    private StartupErrors() {}

    /** Reviewed advice for the current user. Never pass in a library exception's message. */
    public static class Input extends IllegalArgumentException {
        public Input(String advice) { super(advice); }
        public Input(String advice, Throwable cause) { super(advice, cause); }
    }

    /** Checked equivalent for file validation and preparation. Only the advice is public. */
    public static class FileProblem extends IOException {
        public FileProblem(String advice) { super(advice); }
        public FileProblem(String advice, Throwable cause) { super(advice, cause); }
    }

    static final class Conflict extends IllegalStateException {
        Conflict(String advice) { super(advice); }
    }

    record Notice(String message, String errorId) {}

    static Notice notice(Exception failure, PrintStream diagnostics) {
        // Only the failure the provider deliberately reports can supply advice.
        // Do not search causes, suppressed exceptions or exception text for a match.
        if (failure instanceof Input || failure instanceof FileProblem
                || failure instanceof Conflict || failure instanceof UploadLimits.LimitException) {
            String advice = failure.getMessage();
            if (advice != null && !advice.isBlank()) return new Notice(advice, null);
        }
        String id = UUID.randomUUID().toString();
        SafeDiagnostics.incident(id);
        // Parser messages and stack traces may contain input rows. The sink must
        // be the server's private stream captured before console redirection.
        if (diagnostics != null)
            diagnostics.printf("[JAS-mine Web startup] errorId=%s type=%s%n", id, failure.getClass().getName());
        return new Notice("The server could not complete this startup step. "
                + "Please retry. If the problem persists, quote reference " + id, id);
    }

    public static void respond(Context ctx, int validationStatus, Exception failure, PrintStream diagnostics) {
        var notice = notice(failure, diagnostics);
        if (notice.errorId() != null) {
            // Some clients show only the error string, others also record the ID.
            ctx.status(500).json(Map.of("error", notice.message(), "errorId", notice.errorId()));
        } else {
            int status = failure instanceof UploadLimits.LimitException limit ? limit.status : validationStatus;
            ApiErrors.jsonError(ctx, status, notice.message());
        }
    }
}
