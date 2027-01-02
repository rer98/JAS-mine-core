<!-- badges: start -->
[![](https://jitpack.io/v/jasmineRepo/JAS-mine-core.svg)](https://jitpack.io/#jasmineRepo/JAS-mine-core)
<!-- badges: end -->

# JAS-mine-core
JAS-mine is a Java platform that aims at providing a unique simulation tool for discrete-event simulations, including agent-based and microsimulation models. 
With the aim to develop large-scale, data-driven models, the main architectural choice of JAS-mine is to use whenever possible standard, open-source tools already available in the software development community.

The main value added of the platform lies in the integration with RDBMS (relational database management systems) tools through ad-hoc microsimulation Java libraries.

The management of input data persistence layers and simulation results is performed using standard database management tools, and the platform takes care of the automatic translation of the relational model (which is typical of a database) into the object-oriented simulation model, where each category of individuals or objects that populate the model is represented by a specific class, with its own properties and methods.

JAS-mine allows to separate data representation and management, which is automatically taken care of by the simulation engine, from the implementation of processes and behavioral algorithms, which should be the primary concern of the modeler. This results in quicker, more robust and more transparent model building.

It has built-in utilities for communicating with an underlying relational database. In addition, the platform provides standard tools which are frequently used both in agent-based modelling and dynamic microsimulations, like design of experiments (DOE), run-time monitoring and visualization with plots and graphs (GUI), I/O communication, statistical analysis.

See https://github.com/jasmineRepo for a list of JAS-mine projects including demonstration models.

See www.jas-mine.net for more details.

Categories: Modeling, Simulations, ORM (Object-relational mapping)

License: European Union Public Licence (EUPL)

Features: Artificial Intelligence Simulation Social sciences

## Generated run directories

An ordinary run uses a local timestamp such as `20261231000346`. When the
complete name is occupied, the next run tries `20261231000346-2`, then
`20261231000346-3`, and so on. Each attempt creates the directory exclusively.
Existing entries are left alone. Other filesystem errors stop setup.

MultiRun adds the label supplied by `setupRunLabel()`. For example,
`20261231000346_606_0` and `20261231000346_607_1` can coexist. A second
claim for the first name would use `20261231000346-2_606_0`.

The constructor proposes a name without touching the filesystem. The engine
reserves it before Build listeners run. Direct users of `ExperimentManager`
should read the final path after `setupExperiment`. Always use
`getOutputFolder()` for file access. Explicit output paths are unchanged.

The database keeps the two fields separate. For `20261231000346-2_606_0`,
`RUN_ID` is `20261231000346-2` and `MULTI_RUN_ID` is `606_0`. As in the
original timestamp format, two different labels can share a `RUN_ID`.
Use the numeric experiment ID for joins within a database. Existing folders
and database rows are unchanged.

## Documentation

For web DB Explorer query restrictions, account setup and result limits, see
[Web database queries](WEB_DATABASE_QUERIES.md).

The documentation can be generated locally with the following:
```sh
mvn javadoc:javadoc
```

It is generated in `target/reports/apidocs`.

## Web simulation completion

`GET /simulation/status` includes a boolean `completed` for the current
Build. It starts as `false`. When the engine emits `SystemEventType.End`,
it becomes `true` and stays true until Reset. The existing `status` remains
`paused` both after a manual pause and at the end of a run. A Step can also
reach End. Before Build and after Reset, the server reports
`{"status":"not_initialized","completed":false}`.

The flag records the engine event only. Consumers that depend on exported
files should also validate the outputs. Models that only pause or exhaust
their event queue without emitting End will keep `completed` set to `false`.

Server-side consumers can call `SimulationServer.completedRuns()` to obtain
an immutable session snapshot in completion order. The server records each
Build once at End, even if Reset precedes the next status request. Each record
holds a unique ID, run number, completion time, engine seed, output directory
and the effective annotated Build settings. For runtime edits consult
`GUIparameters.csv`. Models that seed the generator directly may use a
different seed from the engine setting.

This history lives in the web process and ends with the session. Keep it
private, since paths and settings may contain sensitive information. Files
can be cleaned up independently. Before checking or reading a run's files,
use `StorageProtection.protectFiles(...)` in try-with-resources to exclude
those paths from session cleanup until the reader finishes. Validate that
the files are still present after taking the claim. Perform file processing
outside the engine callback.

An optional `SimulationServer.setCompletedRunHandler(...)` consumer can
reserve files and enqueue work at End, before Reset can retire the run.
Register it before starting the web server. The consumer runs on the
engine thread or on the caller of Step. It must return immediately.
A consumer exception leaves the completion record and flag intact.

### Reporting startup failures

A `WebStartupProvider` can give the session owner specific advice through
`StartupErrors.Input` for a rejected choice or `StartupErrors.FileProblem`
for a checked input error. Use a verified location and a correction, for
example `throw new StartupErrors.Input("Choose a whole start year.");`
Keep any technical cause separate from the advice. The progress callback
also writes to the user's console, so send only intended progress messages.

The startup handlers show a reference for unexpected exceptions. The
private server stream records the reference and exception type. The
browser status and console use the same reference for a failed background
step. When upgrading an existing provider, review exceptions deliberately
intended for users. Ordinary Java exceptions now use the general response.

### Serving completed results

Launchers can register a `SimulationServer.RunResults` provider before
startup. The authenticated `GET /simulation/results` endpoint returns
a summary of completed runs, a catalogue for a single `run` UUID, or
a section when `variable`, `stratifier` and `kind` are also supplied.
The provider must supply only approved aggregate content and use
session-local immutable publications. The endpoint takes no engine lock.
Without a provider it returns HTTP 404.

### Waiting for session results before Build

A web launcher can register a `WebBuildQueue` with
`SimulationServer.setBuildQueue(...)` before starting the server. The supplier
must return an in-memory preparation snapshot without taking the engine lock.
Only these sessions advertise `buildScheduling` in `/simulation/status`.
The original Build request waits for up to 12 minutes outside the engine
lock. Clients must allow this time in addition to their usual Build timeout.

Poll `GET /simulation/build-progress` during a scheduled Build. A queued
request can be withdrawn or released early by posting its `ticket` and
an `action` of `cancel` or `now` to `/simulation/build-decision`.
The response gives the current snapshot. Only the original Build request
can start the model. Decisions for old tickets have no effect. The
`checking` phase includes validation and storage checks. The `building`
phase starts when the server commits to running the Build.

## Shared memory monitoring

`microsim.monitoring.MemoryMonitor` supplies the same memory monitoring to the
interactive `SimulationServer` and an explicitly enabled `MultiRun` execution
thread. The web server starts monitoring from its dedicated entry point. Generic
MultiRun execution leaves monitoring disabled by default; hosted launchers opt in
with `-Djasmine.memory.monitor.enabled=true` before the Java main class or `-jar`.
Desktop launchers can use the same option if monitoring is wanted. It samples
every ten seconds and sends heap and container working-set warnings to each
application's current simulation console when usage exceeds 85%, at most once
every thirty seconds for each warning type. The monitor is a daemon and is
stopped on normal shutdown; terminating a MultiRun JVM also ends its monitor.

The public `sample()` method returns a numeric snapshot of used, committed and
maximum Java heap, the current container limit and usage, and inactive file
cache. Container working-set usage subtracts inactive file cache from raw usage,
clamped at zero; if cache measurements are unavailable, it uses raw usage.
Unavailable container measurements remain absent rather than being inferred
from heap measurements. Heap monitoring continues independently. Desktop heap
readings apply to its Java process; any cgroup readings describe the exposed
Linux resource group, not a portable measurement of Java off-heap memory.

The container limit is read again on every sample, so monitoring recognises an
operator-approved live limit increase. Monitoring does not change allocations,
Java heap settings, simulation calculations or retry policy. Automatic resource
growth and resource-specific recovery require separate hosting integration.
The original `microsim.web.server.MemoryMonitor` public class remains available
as a deprecated facade. Rebuild model artifacts with the updated core to include
the shared monitor; existing pinned model releases remain unchanged.


## Session storage protection

The web server supports opt-in usage reporting, build admission and confirmed
run-level cleanup. Configure JASMINE_STORAGE_BYTES, JASMINE_STORAGE_WARN_BYTES,
JASMINE_STORAGE_RESERVE_BYTES and (separately) JASMINE_STORAGE_CLEANUP_ENABLED.
Cleanup also requires detailed-data access and Reset/disposal.

Models register retained H2 databases using
`microsim.data.StorageProtection.protectDatabase(owner, basePath, reason)` and
release each independent owner only when its dependency has ended. Base paths
exclude `.mv.db`. Whole-directory protection remains available for other model
dependencies. Enable cleanup only after reviewing all retained resources.

Selected retired run directories are cleared except protected databases and their
companion files. Necessary paths remain; empty unprotected directories are removed.
Preview tokens are expiring/single-use and deletion rechecks candidates and claims.
Core SQL queries and file/ZIP downloads share the lifecycle lock with cleanup.
No factories are closed by cleanup. See JAS-mine-web `docs/session-storage.md`
for the complete contract, configuration and host quota limitations.
