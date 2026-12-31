package microsim.data.db;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;
import jakarta.persistence.Transient;

import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;

@Entity
@Table(name = "jasmine_experiment")
public class Experiment {

    @Id
    @Column(name = "id")
    @GeneratedValue(strategy = GenerationType.AUTO)
    public Long id;

    @Column(name = "time_stamp")
    @Temporal(value = TemporalType.TIMESTAMP)
    public Date timestamp;

    /** Timestamp and optional collision suffix. The MultiRun label is stored separately. */
    @Column(name = "run_id")
    public String runId;

    @Column(name = "multi_run_id")
    public String multiRunId;

    @OneToMany(fetch = FetchType.EAGER, mappedBy = "experiment", orphanRemoval = true, cascade = { CascadeType.ALL })
    @Fetch(FetchMode.SELECT)
    public List<ExperimentParameter> parameters;

    @Transient
    public static String inputFolder = "./input";

    @Transient
    public static String outputRootFolder = "./output";

    @Transient
    public static String testOutputFolder;

    @Transient
    private String outputFolder;

    @Transient
    private boolean generatedOutputFolder;

    @Transient
    private boolean outputClaimed;

    public Experiment() {
        initialiseOutputFolder();
    }

    public Experiment(String multiRunId) {

        this.multiRunId = multiRunId;

        initialiseOutputFolder();
    }

    public void setOutputFolder(String outputFolder) {
        this.outputFolder = outputFolder;
        generatedOutputFolder = false;
    }

    /** Automatically named runs must claim a new directory before writing. */
    public boolean isGeneratedOutputFolder() { return generatedOutputFolder; }

    public void initialiseOutputFolder() {
        outputClaimed = false;
        if (null != Experiment.testOutputFolder) {
            outputFolder = Experiment.testOutputFolder;
            generatedOutputFolder = false;
            return;
        }

        // Hibernate constructs Experiment instances too. Propose a name here,
        // but only create a directory when an experiment is actually set up.
        if (runId == null)
            runId = new SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).format(new Date());
        outputFolder = outputRootFolder + File.separatorChar + runId + runLabel();
        generatedOutputFolder = true;
    }

    private String runLabel() {
        return multiRunId == null ? "" : "_" + multiRunId;
    }

    /**
     * Reserve a generated directory once per experiment. The engine calls this
     * before notifying Build listeners. Direct setup callers need the same guarantee.
     */
    public synchronized void claimOutputFolder() throws IOException {
        if (!generatedOutputFolder || outputClaimed) return;
        Path proposed = Path.of(outputFolder);
        String label = runLabel();
        String base = runId;
        if (!proposed.getFileName().toString().equals(base + label))
            throw new IOException("Expected one output directory name with the current run label");
        Path parent = proposed.getParent();
        Files.createDirectories(parent);
        for (long attempt = 1; ; attempt++) {
            String candidate = attempt == 1 ? base : base + "-" + attempt;
            Path directory = parent.resolve(candidate + label);
            try {
                Files.createDirectory(directory);
                runId = candidate;
                outputFolder = directory.toString();
                outputClaimed = true;
                return;
            } catch (FileAlreadyExistsException occupied) {
                // Leave the existing entry alone. All other I/O errors propagate.
            }
        }
    }

    public String getOutputFolder() {
        return outputFolder;
    }

}
