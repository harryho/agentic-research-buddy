package agent;

import core.engine.FlowEngine;
import core.model.FlowDocument;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Staged writes: the agent never mutates the flow document. Every proposed change lands
 * here as a card; the human's confirm is the only path that applies it - through the same
 * engine edit path a human edit uses, attributed to the agent.
 */
public class AgentDrafts {

	public record Diagnosis(String nodeId, String errorText, FlowDocument fix, String noFixStatement) {

		public boolean hasFix() {
			return fix != null;
		}
	}

	public record Draft(String cardId, FlowDocument edited, Diagnosis diagnosis, String rationale,
			Map<String, String> citations, String baseHash, String saveTo,
			core.model.RequirementThread thread) {

		/** The pre-file-era shape: a card without a library save intent. */
		public Draft(String cardId, FlowDocument edited, Diagnosis diagnosis, String rationale,
				Map<String, String> citations, String baseHash) {
			this(cardId, edited, diagnosis, rationale, citations, baseHash, null, null);
		}
	}

	private final FlowEngine engine;

	private final core.persist.Library library;

	private final Map<String, Draft> staged = new LinkedHashMap<>();

	private long counter;

	public AgentDrafts(FlowEngine engine) {
		this(engine, null);
	}

	/** The studio wiring: apply can deliver the flow file into the library. */
	public AgentDrafts(FlowEngine engine, core.persist.Library library) {
		this.engine = engine;
		this.library = library;
	}

	public Draft stage(FlowDocument edited, String rationale, Map<String, String> citations) {
		return stage(new Draft(nextCardId(), edited, null, rationale, citations, baseHash()));
	}

	/** The create path: the card carries the flow file the confirm will deliver. */
	public Draft stage(FlowDocument edited, String rationale, Map<String, String> citations,
			String saveTo, core.model.RequirementThread thread) {
		return stage(new Draft(nextCardId(), edited, null, rationale, citations, baseHash(), saveTo, thread));
	}

	public Draft stageDiagnosis(String nodeId, String errorText, FlowDocument fix, String noFixStatement,
			String rationale) {
		return stage(new Draft(nextCardId(), null,
				new Diagnosis(nodeId, errorText, fix, noFixStatement), rationale, Map.of(), baseHash()));
	}

	private String baseHash() {
		FlowDocument current = engine.document();
		return current == null ? null : current.contentHash();
	}

	/**
	 * Re-stages an already-pending card with a newer candidate: a conversation that
	 * assembles a flow op by op updates the SAME card, so the human confirms the
	 * assembled result once, not every intermediate step.
	 */
	public synchronized Draft update(String cardId, FlowDocument edited, String rationale) {
		Draft old = staged.get(cardId);
		if (old == null) {
			throw new IllegalArgumentException("no such staged card: " + cardId);
		}
		Draft updated = new Draft(cardId, edited, null, rationale, old.citations(), baseHash(),
				old.saveTo(), old.thread());
		staged.put(cardId, updated);
		return updated;
	}

	public synchronized Draft stage(Draft draft) {
		staged.put(draft.cardId(), draft);
		return draft;
	}

	public synchronized Draft get(String cardId) {
		return staged.get(cardId);
	}

	public synchronized List<String> stagedCards() {
		return new ArrayList<>(staged.keySet());
	}

	public synchronized void discard(String cardId) {
		staged.remove(cardId);
	}

	/** The human confirm: an edit lands through the engine path, attributed to the agent. */
	public synchronized FlowDocument apply(String cardId) {
		Draft draft = staged.remove(cardId);
		if (draft == null) {
			throw new IllegalArgumentException("no such staged card: " + cardId);
		}
		// a human edit between stage and confirm invalidates the staged document - applying it
		// would silently revert that edit, so the card must be re-staged against the new base
		String liveHash = baseHash();
		if (draft.baseHash() != null && liveHash != null && !draft.baseHash().equals(liveHash)) {
			staged.put(cardId, draft);
			throw new IllegalStateException("staged card " + cardId + " is stale: staged against "
					+ draft.baseHash() + " but the flow is now " + liveHash
					+ " - re-stage the proposal against the edited flow");
		}
		if (draft.edited() != null) {
			engine.applyEdit(draft.edited(), "agent");
			saveIfTargeted(draft, draft.edited());
			return draft.edited();
		}
		if (draft.diagnosis() != null && draft.diagnosis().hasFix()) {
			engine.applyEdit(draft.diagnosis().fix(), "agent");
			return draft.diagnosis().fix();
		}
		return engine.document();
	}

	/**
	 * The v0.5 output contract: the json document is the intermediate - the confirm
	 * delivers the flow FILE the library lists as {@code <name>.rmls}, in the same
	 * confirm that lands the canvas edit. The save is part of the staged proposal,
	 * so the human confirms exactly one thing: the flow, and its file.
	 */
	private void saveIfTargeted(Draft draft, FlowDocument landed) {
		if (library == null || draft.saveTo() == null || draft.saveTo().isBlank()) {
			return;
		}
		try {
			library.saveVersion(core.persist.Library.FlowRef.of(draft.saveTo()), landed, draft.thread());
		} catch (IOException e) {
			throw new java.io.UncheckedIOException(
					"the flow landed in the canvas but the library save failed: " + e.getMessage(), e);
		}
	}

	private String nextCardId() {
		return "agent-" + ++counter;
	}
}
