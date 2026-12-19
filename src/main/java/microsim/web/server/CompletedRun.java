/* (C) Copyright 2026, by Ross Richardson
 * Immutable session metadata for one web simulation that reached End.
 * @author ross richardson
 */
package microsim.web.server;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import microsim.data.GUIParameterHistory.ParameterValue;

/**
 * Server-side only. Parameters are the effective Build settings, including defaults.
 * The directory can be absent or subsequently cleaned up. A completed run does
 * not imply that any particular output was exported or is still available.
 */
public record CompletedRun(UUID id, int runNumber, long engineSeed, Instant completedAt,
                           Path directory, List<ParameterValue> buildParameters) {
    public CompletedRun {
        buildParameters = List.copyOf(buildParameters);
        if (directory != null) directory = directory.toAbsolutePath().normalize();
    }
}
