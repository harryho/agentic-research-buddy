package core.engine;

import core.model.FlowDocument;
import core.model.FlowVersion;
import core.model.Node;
import core.model.Wire;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import tech.tablesaw.api.Table;
import tech.tablesaw.selection.Selection;

/**
 * The headless engine. Every build/execute entry point is a gated method on the confirm
 * gate — there is no ungated path to a run. The scheduler turns wires into a deterministic
 * topological execution order, run on a virtual thread with run-all / run-to-node / stop
 * controls. Events stream into a RunLog (append-only JSONL archive + bounded dock buffer).
 * An edit landing mid-run cancels the run at the next node boundary.
 */
public class FlowEngine {

	private final java.util.List<RunEvent> sessionEvents =
			new java.util.concurrent.CopyOnWriteArrayList<>();

	private final RunConfig config;

	private final ConfirmGate gate = new ConfirmGate();

	private final core.registry.NodeRegistry registry;

	private final Map<String, String> liveStatuses = new ConcurrentHashMap<>();

	private volatile boolean stopRequested;

	private volatile RunLog lastRunLog;

	private final java.util.concurrent.atomic.AtomicLong runCounter =
			new java.util.concurrent.atomic.AtomicLong();

	private final java.util.List<java.util.function.Consumer<RunEvent>> runListeners =
			new java.util.concurrent.CopyOnWriteArrayList<>();

	/** Subscribes to every run's event stream; each new run log inherits the subscription. */
	public void addRunListener(java.util.function.Consumer<RunEvent> listener) {
		runListeners.add(listener);
	}

	/**
	 * The run counter continues where the workspace's archives left off: a fresh session
	 * must not write over the archives of the previous one, or the record of truth would
	 * lose a run every time the studio is reopened.
	 */
	private long highestExistingRunId() {
		Path runs = config.workDir().resolve("runs");
		if (!java.nio.file.Files.isDirectory(runs)) {
			return 0;
		}
		long highest = 0;
		try (java.util.stream.Stream<Path> entries = java.nio.file.Files.list(runs)) {
			for (Path entry : entries.toList()) {
				String name = entry.getFileName().toString();
				if (name.startsWith("run-") && name.endsWith(".jsonl")) {
					try {
						highest = Math.max(highest,
								Long.parseLong(name.substring("run-".length(), name.length() - ".jsonl".length())));
					} catch (NumberFormatException notANumber) {
						// a file that is not a run archive is simply not counted
					}
				}
			}
		} catch (java.io.IOException e) {
			throw new UncheckedIOException(e);
		}
		return highest;
	}

	public FlowEngine(RunConfig config) {
		this(config, core.registry.NodeRegistry.standard());
	}

	/** A custom registry replaces the standard set wholesale (registry extension proof). */
	public FlowEngine(RunConfig config, core.registry.NodeRegistry registry) {
		gate.setBuildValidator(doc -> ColumnShapes.violations(doc, registry, config.workDir()));
		this.config = config;
		this.registry = registry;
		this.runCounter.set(highestExistingRunId());
	}

	/**
	 * Ad-hoc executor registration for tests and demos — the typed route is
	 * registry.register(descriptor, executor).
	 */
	public synchronized void registerExecutor(String type, NodeExecutor executor) {
		core.registry.NodeDescriptor adhoc = new core.registry.NodeDescriptor(type, "adhoc", "ad-hoc executor",
				java.util.List.of(), 1, 1, false);
		registry.register(adhoc, executor);
	}

	public void propose(FlowDocument draft, String cardId, String actor) {
		gate.propose(draft, cardId, actor);
	}

	public ConfirmEvent userConfirmBuild(String cardId, String actor) {
		return gate.userConfirmBuild(cardId, actor);
	}

	public void discardProposal(String actor) {
		gate.discardProposal(actor);
	}

	public FlowVersion materialize(String actor) {
		return gate.materialize(actor);
	}

	public ConfirmEvent userConfirmRun(String actor) {
		return gate.userConfirmRun(actor);
	}

	public void applyEdit(FlowDocument edited, String actor) {
		gate.applyEdit(stampOrigin(edited, actor), actor);
		if ("agent".equals(actor)) {
			sessionEvents.add(new RunEvent(java.time.Instant.now().toString(), sessionEvents.size() + 1,
					"agent", "", "agent-edit", "agent edit applied to flow '" + edited.name() + "'"));
		}
	}

	/**
	 * The flow's origin follows whoever last built its content: the agent's edit makes it
	 * agent-built, the human's makes it hand-built. The provenance never enters the content
	 * hash, so the version-bump semantics do not move.
	 */
	private static FlowDocument stampOrigin(FlowDocument edited, String actor) {
		String kind = "agent".equals(actor) ? "agent-built" : "hand-built";
		core.model.Provenance current = edited.provenance();
		if (current != null && kind.equals(current.kind())) {
			return edited;
		}
		return new FlowDocument(edited.name(), edited.version(), edited.nodes(), edited.wires(),
				edited.seed(),
				new core.model.Provenance(kind, "agent".equals(actor) ? "agent" : "human",
						current == null ? java.time.Instant.now().toString() : current.createdAt()),
				edited.threadId(), edited.confirmHistory());
	}

	/** Adopts a freshly loaded flow document; the gate state derives from its history. */
	public void restore(FlowDocument persisted) {
		gate.restore(persisted);
	}

	public RunHandle startRun(String actor) {
		return gatedStart(actor, null);
	}

	public RunHandle runTo(String nodeId, String actor) {
		return gatedStart(actor, nodeId);
	}

	public void stop(String actor) {
		if (gate.state() == GateState.RUNNING) {
			stopRequested = true;
		}
	}

	private RunHandle gatedStart(String actor, String runToTarget) {
		gate.startRun(actor);
		FlowDocument runDoc = gate.document();
		for (Node node : runDoc.nodes()) {
			liveStatuses.put(node.id(), "idle");
		}
		stopRequested = false;
		long runId = runCounter.incrementAndGet();
		RunLog log = new RunLog(config.workDir().resolve("runs").resolve("run-" + runId + ".jsonl"));
		runListeners.forEach(log::addListener);
		lastRunLog = log;
		ExecutorService virtual = Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
		CompletableFuture<RunResult> future = CompletableFuture
				.supplyAsync(() -> runDocument(runDoc, runToTarget, log), virtual);
		future.whenComplete((r, t) -> virtual.shutdown());
		return new RunHandle(future, runId);
	}

	/** The live registry - the tool surface reads the digest from the same source the engine executes. */
	public core.registry.NodeRegistry registryView() {
		return registry;
	}

	public GateState gateState() {
		return gate.state();
	}

	public FlowDocument document() {
		return gate.document();
	}

	public List<GateEvent> gateEvents() {
		return gate.events();
	}

	/** The workspace the engine reads data and writes artifacts into. */
	public java.nio.file.Path workDir() {
		return config.workDir();
	}

	public String nodeStatus(String nodeId) {
		return liveStatuses.getOrDefault(nodeId, "unknown");
	}

	public List<RunEvent> runLogReplay() {
		return lastRunLog == null ? List.of() : lastRunLog.replay();
	}

	/**
	 * The log dock's seed: the last run's archive plus the session's agent-edit events, so
	 * agent activity between runs is visible where the runs are.
	 */
	public List<RunEvent> sessionLogReplay() {
		List<RunEvent> all = new java.util.ArrayList<>(runLogReplay());
		all.addAll(sessionEvents);
		return List.copyOf(all);
	}

	public List<RunEvent> runLogDock() {
		return lastRunLog == null ? List.of() : lastRunLog.dockSnapshot();
	}

	/** Replays an addressed run's archive; each run keeps its own file under runs/. */
	public List<RunEvent> runArchive(long runId) {
		return RunLog.replay(config.workDir().resolve("runs").resolve("run-" + runId + ".jsonl"));
	}

	private RunResult runDocument(FlowDocument doc, String runToTarget, RunLog log) {
		Map<String, String> statuses = new LinkedHashMap<>();
		for (Node node : doc.nodes()) {
			statuses.put(node.id(), "idle");
		}
		List<Node> order = runToTarget == null ? Scheduler.executionOrder(doc)
				: Scheduler.orderUpTo(doc, runToTarget);
		Map<String, Object> nodeOutputs = new HashMap<>();
		RunState terminal = runToTarget == null ? RunState.COMPLETED : RunState.STOPPED;
		// the archive names the flow it belongs to, so a run can be attributed later
		log.append("info", "", "run-started", doc.name());
		int index = 0;
		for (Node node : order) {
			if (gate.takeSupersession() != null) {
				log.append("warn", "", "run-invalidated", "superseded");
				terminal = RunState.STOPPED;
				break;
			}
			if (stopRequested) {
				terminal = RunState.STOPPED;
				break;
			}
			statuses.put(node.id(), "running");
			liveStatuses.put(node.id(), "running");
			log.append("info", node.id(), "node-started", null);
			Map<String, Object> inputs = new LinkedHashMap<>();
			for (Wire wire : doc.wires()) {
				if (wire.to().equals(node.id())) {
					inputs.put(wire.from(), nodeOutputs.get(wire.from()));
				}
			}
			NodeContext ctx = new NodeContext(config.seed(), config.workDir(), index, inputs);
			Object output;
			try {
				output = registry.get(node.type()).executor().execute(node, ctx);
			} catch (Exception e) {
				statuses.put(node.id(), "error");
				liveStatuses.put(node.id(), "error");
				log.append("error", node.id(), "node-error", e.getMessage());
				terminal = RunState.FAILED_RUN;
				break;
			}
			nodeOutputs.put(node.id(), output);
			statuses.put(node.id(), "green");
			liveStatuses.put(node.id(), "green");
			log.append("info", node.id(), "node-green", null);
			index++;
		}
		String reason = terminal == RunState.COMPLETED ? "ok"
				: terminal == RunState.FAILED_RUN ? "node failed"
						: stopRequested ? "stop requested"
								: runToTarget != null ? "target reached" : "superseded";
		log.append("info", "",
				terminal == RunState.COMPLETED ? "run-completed"
						: terminal == RunState.FAILED_RUN ? "run-failed" : "run-stopped",
				reason);
		log.close();
		gate.runFinished(terminal);
		return new RunResult(terminal, statuses);
	}


}
