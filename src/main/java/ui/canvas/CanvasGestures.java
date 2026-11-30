package ui.canvas;

import java.util.function.Consumer;

/**
 * The canvas gestures and their law: a move is presentation only (layout side file, the
 * gate untouched, no audit row); apply, rewire, and delete are semantic edits through the
 * document API. A rewire drag onto a node that already has an upstream is refused with the
 * single-upstream message before anything is written - the fan-in refusal surfaced where
 * the hand is.
 */
public class CanvasGestures {

	private final FlowGraphAdapter adapter;

	private final Consumer<String> refusal;

	private String dragSource;

	public CanvasGestures(FlowGraphAdapter adapter, Consumer<String> refusal) {
		this.adapter = adapter;
		this.refusal = refusal;
	}

	/** A drag that starts at a node's output edge is a rewire; anything else is a move. */
	public void beginDrag(String nodeId, int offsetXInNode, int offsetYInNode) {
		dragSource = nodeId;
	}

	/** A move lands in the layout store: presentation, never the document. */
	public void moveTo(String nodeId, double x, double y) {
		if (nodeId.equals(dragSource)) {
			adapter.moveNode(nodeId, x, y);
		}
	}

	/**
	 * The wire-drag gesture onto an empty input: the dragged output feeds the target. A
	 * target that is already fed from a different node is refused - nothing lands, the gate
	 * does not move, and the message says why (the engine's law, surfaced at the hand).
	 */
	public void rewire(String fromId, String toId) {
		core.model.FlowDocument doc = adapter.document();
		String existing = doc.wires().stream()
				.filter(w -> w.to().equals(toId))
				.map(core.model.Wire::from)
				.findFirst()
				.orElse(null);
		if (existing != null && !existing.equals(fromId)) {
			String type = doc.nodes().stream()
					.filter(n -> n.id().equals(toId))
					.map(core.model.Node::type)
					.findFirst().orElse("this");
			refusal.accept(type + " node '" + toId + "' accepts a single upstream - fan-in refused");
			return;
		}
		if (existing == null) {
			adapter.rewire(fromId, toId);
		}
	}

	/** The endpoint-to-endpoint drag: an existing wire re-sources to a new upstream. */
	public void moveWireEnd(String newFromId, String toId) {
		core.model.FlowDocument doc = adapter.document();
		boolean exists = doc.wires().stream().anyMatch(w -> w.to().equals(toId));
		if (!exists) {
			refusal.accept("no wire into '" + toId + "' to move");
			return;
		}
		adapter.rewire(newFromId, toId);
	}

	/** Delete is semantic: the node and its wires leave the document through the gate. */
	public void delete(String nodeId) {
		adapter.deleteNode(nodeId);
	}
}
