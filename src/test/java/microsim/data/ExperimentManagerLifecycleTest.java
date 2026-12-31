/* (C) Copyright 2026, by Ross Richardson
 *
 * Experiment Manager Lifecycle Test.
 *
 * @author ross richardson
 *
 */

package microsim.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import jakarta.persistence.EntityManager;
import microsim.annotation.GUIparameter;
import microsim.data.db.DatabaseUtils;
import microsim.data.db.Experiment;
import microsim.engine.SimulationEngine;
import microsim.event.SystemEventType;

class ExperimentManagerLifecycleTest {

    static class ModelFixture {
        @GUIparameter
        int value;

        ModelFixture(int value) {
            this.value = value;
        }
    }

    @TempDir
    Path temporaryDirectory;

    private final ExperimentManager manager = ExperimentManager.getInstance();
    private boolean originalCopyInputFolderStructure;
    private boolean originalSaveExperimentOnDatabase;
    private boolean originalMultiRun;
    private String originalInputFolder;
    private String originalOutputRootFolder;
    private String originalTestOutputFolder;
    private String originalInputUrl;

    @BeforeEach
    void setUp() throws Exception {
        DatabaseUtils.closeOutputEntityManagerFactory();
        originalCopyInputFolderStructure = manager.copyInputFolderStructure;
        originalSaveExperimentOnDatabase = manager.saveExperimentOnDatabase;
        originalMultiRun = manager.isMultiRun;
        originalInputFolder = Experiment.inputFolder;
        originalOutputRootFolder = Experiment.outputRootFolder;
        originalTestOutputFolder = Experiment.testOutputFolder;
        originalInputUrl = DatabaseUtils.databaseInputUrl;

        Path inputDirectory = temporaryDirectory.resolve("input");
        Files.createDirectories(inputDirectory);
        Experiment.inputFolder = inputDirectory.toString();
        Experiment.outputRootFolder = temporaryDirectory.resolve("output").toString();
        Experiment.testOutputFolder = null;
        manager.copyInputFolderStructure = true;
        manager.saveExperimentOnDatabase = true;
        manager.isMultiRun = false;
    }

    @AfterEach
    void tearDown() {
        DatabaseUtils.closeOutputEntityManagerFactory();
        manager.copyInputFolderStructure = originalCopyInputFolderStructure;
        manager.saveExperimentOnDatabase = originalSaveExperimentOnDatabase;
        manager.isMultiRun = originalMultiRun;
        Experiment.inputFolder = originalInputFolder;
        Experiment.outputRootFolder = originalOutputRootFolder;
        Experiment.testOutputFolder = originalTestOutputFolder;
        DatabaseUtils.databaseInputUrl = originalInputUrl;
        ExportCSV.directory = null;
    }

    private static final String SECOND = "20261231000346";

    private Experiment atSameSecond(String label) {
        Experiment experiment = manager.createExperiment(label);
        experiment.runId = SECOND;
        experiment.initialiseOutputFolder();
        return experiment;
    }

    @Test
    void buildListenerAndModelSeeTheSameReservedDirectory() {
        manager.copyInputFolderStructure = false;
        manager.saveExperimentOnDatabase = false;
        var engine = new SimulationEngine() {};
        engine.setMultiRunId("606_0");
        List<String> observed = new ArrayList<>();
        engine.addEngineListener(event -> {
            if (event == SystemEventType.Build) {
                Experiment run = engine.getCurrentExperiment();
                assertTrue(Files.isDirectory(Path.of(run.getOutputFolder())));
                observed.add(run.getOutputFolder());
            }
        });
        try {
            engine.buildModels();
            assertEquals(List.of(engine.getCurrentExperiment().getOutputFolder()), observed);
            assertEquals(Path.of(observed.getFirst(), "csv"), Path.of(ExportCSV.directory));
        } finally {
            engine.disposeModels();
        }
    }

    @Test
    void failedReservationDoesNotExposeAnExistingFileAsTheCurrentRun() throws Exception {
        Path existing = Files.writeString(temporaryDirectory.resolve("blocked"), "keep");
        Experiment.outputRootFolder = existing.toString();
        var engine = new SimulationEngine() {};
        engine.addEngineListener(event -> {
            if (event == SystemEventType.Build) throw new AssertionError("Unreserved run");
        });
        var failure = assertThrows(microsim.exception.ExperimentSetupException.class, engine::buildModels);
        assertTrue(failure.getCause() instanceof IOException);
        assertNull(engine.getCurrentExperiment());
        assertEquals("keep", Files.readString(existing));
    }

    @Test
    void onlyCollisionsAreNumberedAndExistingOutputsAreUntouched() throws Exception {
        manager.saveExperimentOnDatabase = false;
        manager.copyInputFolderStructure = false;
        assertTrue(manager.createExperiment(null).runId.matches("[0-9]{14}"));
        assertTrue(manager.createExperiment("606_0").runId.matches("[0-9]{14}"));
        Path root = Path.of(Experiment.outputRootFolder);
        assertFalse(Files.exists(root));
        for (int n = 1; n <= 12; n++) {
            Experiment run = manager.setupExperiment(atSameSecond(null), new ModelFixture(n));
            String name = SECOND + (n == 1 ? "" : "-" + n);
            assertEquals(name, run.runId);
            assertEquals(root.resolve(name), Path.of(run.getOutputFolder()));
            assertEquals(root.resolve(name).resolve("csv"), Path.of(ExportCSV.directory));
            assertTrue(microsim.web.server.PathSafety.isSafeTimestamp(name));
            assertTrue(Files.exists(root.resolve(name).resolve("GUIparameters.csv")));
            if (n == 1)
                Files.writeString(root.resolve(name).resolve("GUIparameters.csv"), "earlier run must survive");
        }
        assertEquals("earlier run must survive", Files.readString(root.resolve(SECOND).resolve("GUIparameters.csv")));
    }

    @Test
    void onlyIdenticalFullNamesCollideAndDatabaseKeepsLabelsSeparate() throws Exception {
        String[] labels = {null, "606_0", "607_0", "606_1", "606_0", null};
        List<String> expectedIds = List.of(SECOND, SECOND, SECOND, SECOND, SECOND + "-2", SECOND + "-2");
        Path root = Path.of(Experiment.outputRootFolder);
        for (int i = 0; i < labels.length; i++) {
            Experiment run = manager.setupExperiment(atSameSecond(labels[i]), new ModelFixture(8));
            assertEquals(labels[i], run.multiRunId);
            assertEquals(expectedIds.get(i), run.runId);
            String name = run.runId + (labels[i] == null ? "" : "_" + labels[i]);
            assertEquals(root.resolve(name), Path.of(run.getOutputFolder()));
            assertTrue(Files.isDirectory(root.resolve(name)));
        }
        EntityManager em = DatabaseUtils.getOutEntityManger();
        try {
            List<Experiment> rows = em.createQuery("from Experiment order by id", Experiment.class).getResultList();
            assertEquals(expectedIds, rows.stream().map(row -> row.runId).toList());
            assertEquals(java.util.Arrays.asList(labels), rows.stream().map(row -> row.multiRunId).toList());
            assertEquals(labels.length, rows.stream().map(row -> row.id).distinct().count());
        } finally {
            em.close();
        }
    }

    @Test
    void concurrentClaimsAllocateEachNameOnce() throws Exception {
        // Exercise just the allocation. Simultaneous model builds would also share engine globals.
        int count = 16;
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<String>>();
        try (var pool = Executors.newFixedThreadPool(count)) {
            for (int i = 0; i < count; i++) {
                Experiment run = atSameSecond("606_0");
                results.add(pool.submit(() -> {
                    start.await();
                    run.claimOutputFolder();
                    return Path.of(run.getOutputFolder()).getFileName().toString();
                }));
            }
            start.countDown();
            var names = new HashSet<String>();
            for (var result : results)
                assertTrue(names.add(result.get(10, TimeUnit.SECONDS)));
            for (int i = 1; i <= count; i++) {
                String name = SECOND + (i == 1 ? "" : "-" + i) + "_606_0";
                assertTrue(names.contains(name));
                assertTrue(Files.isDirectory(Path.of(Experiment.outputRootFolder, name)));
            }
        }
    }

    @Test
    void occupiedFilesAreSkippedAndOtherIoFailuresPropagate() throws Exception {
        Path root = Files.createDirectory(Path.of(Experiment.outputRootFolder));
        Path existing = Files.writeString(root.resolve(SECOND), "keep");
        Experiment run = atSameSecond(null);
        run.claimOutputFolder();
        assertEquals(SECOND + "-2", run.runId);
        Experiment.outputRootFolder = existing.toString();
        assertThrows(IOException.class, () -> atSameSecond(null).claimOutputFolder());
        assertEquals("keep", Files.readString(existing));
    }

    @Test
    void explicitTestFolderKeepsItsName() throws Exception {
        Experiment.testOutputFolder = temporaryDirectory.toString();
        Experiment run = manager.createExperiment("606_0");
        run.claimOutputFolder();
        assertEquals(Experiment.testOutputFolder, run.getOutputFolder());
        assertFalse(run.isGeneratedOutputFolder());
    }

    @Test
    void repeatedBuildsShareDatabaseAndKeepPerRunOutputDirectories() throws Exception {
        Path firstRunDirectory = temporaryDirectory.resolve("output/run-a");
        Path secondRunDirectory = temporaryDirectory.resolve("output/run-b");
        Files.createDirectories(firstRunDirectory);
        Files.createDirectories(secondRunDirectory);

        Experiment first = manager.createExperiment(null);
        first.runId = "run-a";
        first.setOutputFolder(firstRunDirectory.toString());
        first = manager.setupExperiment(first, new ModelFixture(1));

        String sessionDatabaseUrl = DatabaseUtils.databaseOutputUrl;
        assertNotNull(first.id);
        assertEquals(firstRunDirectory.toString(), first.getOutputFolder());
        assertEquals(firstRunDirectory.resolve("csv").toString(), ExportCSV.directory);
        assertEquals(firstRunDirectory.resolve("input/input").toString(), DatabaseUtils.databaseInputUrl);
        assertEquals(firstRunDirectory.resolve("database/out").toString(), sessionDatabaseUrl);
        assertTrue(DatabaseUtils.isOutputInitialized());
        assertTrue(Files.exists(Path.of(sessionDatabaseUrl + ".mv.db")));
        assertEquals(List.of(
                GUIParameterHistory.HEADER,
                "0.0," + ModelFixture.class.getCanonicalName() + ",value,1"),
                Files.readAllLines(firstRunDirectory.resolve(GUIParameterHistory.FILE_NAME)));


        Experiment second = manager.createExperiment(null);
        second.runId = "run-b";
        second.setOutputFolder(secondRunDirectory.toString());
        second = manager.setupExperiment(second, new ModelFixture(2));

        assertEquals(List.of(
                GUIParameterHistory.HEADER,
                "0.0," + ModelFixture.class.getCanonicalName() + ",value,2"),
                Files.readAllLines(secondRunDirectory.resolve(GUIParameterHistory.FILE_NAME)));

        assertNotNull(second.id);
        assertNotEquals(first.id, second.id);
        assertEquals(secondRunDirectory.toString(), second.getOutputFolder());
        assertEquals(secondRunDirectory.resolve("csv").toString(), ExportCSV.directory);
        assertEquals(secondRunDirectory.resolve("input/input").toString(), DatabaseUtils.databaseInputUrl);
        assertEquals(sessionDatabaseUrl, DatabaseUtils.databaseOutputUrl);
        assertFalse(Files.exists(secondRunDirectory.resolve("database")));

        EntityManager entityManager = DatabaseUtils.getOutEntityManger();
        try {
            List<String> runIds = entityManager.createQuery(
                    "select experiment.runId from Experiment experiment order by experiment.id", String.class)
                    .getResultList();
            assertEquals(List.of("run-a", "run-b"), runIds);
        } finally {
            entityManager.close();
        }

        DatabaseUtils.closeEntityManagerFactories();
        DatabaseUtils.closeEntityManagerFactories();

        assertFalse(DatabaseUtils.isOutputInitialized());
        assertNull(DatabaseUtils.databaseOutputUrl);
        assertNull(DatabaseUtils.databaseInputUrl);
    }


    @Test
    void initialParameterHistoryIsWrittenWhenDatabasePersistenceIsDisabled() throws Exception {
        manager.saveExperimentOnDatabase = false;
        manager.copyInputFolderStructure = false;
        Path runDirectory = temporaryDirectory.resolve("output/no-database");

        Experiment experiment = manager.createExperiment(null);
        experiment.runId = "no-database";
        experiment.setOutputFolder(runDirectory.toString());
        experiment = manager.setupExperiment(experiment, new ModelFixture(7));

        assertNull(experiment.id);
        assertFalse(DatabaseUtils.isOutputInitialized());
        assertEquals(List.of(
                GUIParameterHistory.HEADER,
                "0.0," + ModelFixture.class.getCanonicalName() + ",value,7"),
                Files.readAllLines(runDirectory.resolve(GUIParameterHistory.FILE_NAME)));
    }
}
