package ui;

import core.engine.FlowEngine;
import core.engine.GateState;
import core.engine.RunConfig;
import core.engine.RunEvent;
import core.engine.RunHandle;
import core.model.FlowDocument;

/**
 * The shell's run controls as one headless-testable object: every user click maps to the
 * same engine primitive the agent uses, in the gated order, as the human actor.
 */
public class StudioActions {

	private final FlowEngine engine;

	public StudioActions(RunConfig config) {
		try {
			this.library = new core.persist.Library(config.workDir());
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
		this.engine = new FlowEngine(config);
	}

	/** Wires a dock to every run's event stream and seeds it from the last run's archive. */
	public void bind(LogDock.LogDockModel dock) {
		engine.addRunListener(dock::onEvent);
		// the dock starts clean: a fresh session shows nothing from previous runs -
		// the last run's archive lives in Research Flows (open the flow, then history)
	}

	/** What to click next, for the gate's current state — the gate label's guidance line. */
	public String nextStepHint() {
		return switch (engine.gateState()) {
			case IDLE -> "click 'confirm build' — it proposes the canvas flow and confirms the build";
			case PROPOSED -> "click 'confirm build'";
			case CONFIRMED_BUILD -> "click 'materialize'";
			case BUILT -> "click 'confirm run', then 'start run'";
			case CONFIRMED_RUN -> "click 'start run'";
			case RUNNING -> "running — 'stop' halts at the next node boundary";
			case COMPLETED -> "run complete — 'start run' re-runs it, or apply another card to change it";
			case FAILED_RUN, STOPPED -> "halted — 'start run' resumes, or apply another card to change it";
		};
	}

	public void propose(FlowDocument draft, String cardId) {
		engine.propose(draft, cardId, "user");
	}

	public void confirmBuild(String cardId) {
		// the gate starts IDLE: the proposal that names this build is the document now on
		// the canvas - an agent card just applied, or a hand edit. Propose it, then the
		// same press confirms; an existing proposal keeps its own confirm unchanged.
		// The walk refusal "gate refused confirm-build in state IDLE" was this missing
		// propose step, not a wrong button order.
		if (engine.gateState() == GateState.IDLE && engine.document() != null) {
			engine.propose(engine.document(), cardId, "user");
		}
		engine.userConfirmBuild(cardId, "user");
	}

	public void materialize() {
		engine.materialize("user");
	}

	public void confirmRun() {
		engine.userConfirmRun("user");
	}

	public RunHandle startRun() {
		return engine.startRun("user");
	}

	public void stop() {
		engine.stop("user");
	}

	public void applyEdit(FlowDocument edited) {
		engine.applyEdit(edited, "user");
	}

	public void discardProposal() {
		engine.discardProposal("user");
	}

	public GateState gateState() {
		return engine.gateState();
	}

	public FlowDocument document() {
		return engine.document();
	}

	public FlowEngine engine() {
		return engine;
	}

	private agent.AgentLoop agentLoop;

	private agent.AgentDrafts agentDrafts;

	private final core.persist.Library library;

	/** A demo opened from the library: copied into the working library, restored into the engine. */
	public core.model.FlowDocument openDemo(String name) throws java.io.IOException {
		core.model.FlowDocument doc = library.copyDemo(name, "active");
		adopt(doc);
		return engine.document();
	}

	/**
	 * Adopts a loaded flow document through the one legal route: restore from idle, a
	 * gated edit otherwise - opening another flow over a built or run one invalidates the
	 * old confirm chain instead of being refused into silence.
	 */
	public void adopt(core.model.FlowDocument doc) {
		if (engine.gateState() == core.engine.GateState.IDLE) {
			engine.restore(doc);
		} else {
			engine.applyEdit(doc, "user");
		}
	}

	/** The flow's live run badge for the tree: running/green/red/stopped, null when idle. */
	public String runBadge(String flowKey) {
		if (document() == null) {
			return null;
		}
		String name = flowKey.contains("/") ? flowKey.substring(flowKey.lastIndexOf('/') + 1) : flowKey;
		if (!flowKey.equals(document().name()) && !name.equals(document().name())) {
			return null;
		}
		return switch (engine.gateState()) {
			case RUNNING -> "running";
			case COMPLETED -> "green";
			case FAILED_RUN -> "red";
			case STOPPED -> "stopped";
			default -> null;
		};
	}

	/** Whether the last landed edit was the agent's, straight from the gate's audit. */
	public boolean agentBuiltActive() {
		core.engine.GateEvent last = null;
		for (core.engine.GateEvent event : engine.gateEvents()) {
			if ("edit".equals(event.action())) {
				last = event;
			}
		}
		return last != null && "agent".equals(last.actor());
	}

	/** The workspace root: data in, artifacts out. */
	public java.nio.file.Path workDir() {
		return engine.workDir();
	}

	/** The studio's agent half: the grounded loop and its staged drafts. */
	public void attachAgent(agent.AgentLoop loop, agent.AgentDrafts drafts) {
		this.agentLoop = loop;
		this.agentDrafts = drafts;
	}

	public boolean agentAvailable() {
		return agentLoop != null;
	}

	public agent.AgentLoop agentLoop() {
		return agentLoop;
	}

	public agent.AgentDrafts agentDrafts() {
		return agentDrafts;
	}

	/** One honest probe: a provider that answers is up; one that throws degrades the studio. */
	public boolean probeAgent() {
		if (agentLoop == null) {
			return false;
		}
		return agentLoop.run("studio availability probe").kind() != agent.AgentLoop.Kind.DEGRADED;
	}

	/** The human confirm of a staged card - the only write path the agent's work has. */
	public core.model.FlowDocument applyCard(String cardId) {
		if (agentDrafts == null) {
			throw new IllegalStateException("no agent attached");
		}
		return agentDrafts.apply(cardId);
	}
}
