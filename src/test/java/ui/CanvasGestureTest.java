package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ui.canvas.CanvasGestures;
import ui.canvas.FlowGraphAdapter;
import ui.canvas.LayoutStore;

/**
 * The canvas gestures and their law: apply is a semantic edit (edit lands, gate to IDLE,
 * audit row), a move is presentation only (layout file, gate untouched, no audit row),
 * a rewire drag is semantic and refuses fan-in with the single-upstream message, and
 * delete is semantic. This discharges the close-note gesture residual.
 */
class CanvasGestureTest {

	@TempDir
	Path workDir;

	private StudioActions actionsWithBuiltFlow() throws Exception {
		Files.writeString(workDir.resolve("data.csv"), "hours,gradrate\n2,50\n4,60\n");
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(9L).workDir(workDir));
		core.model.FlowDocument doc = new core.model.FlowDocument("gestures", 1,
				List.of(
						new core.model.Node("import-1", "import-csv", Map.of("path", "data.csv")),
						new core.model.Node("ols-1", "ols-regression",
								Map.of("target", "gradrate", "features", "hours")),
						new core.model.Node("rf-1", "random-forest",
								Map.of("target", "gradrate", "features", "hours")),
						new core.model.Node("eval-1", "eval-regression",
								Map.of("actual", "gradrate", "predicted", "predicted"))),
				List.of(new core.model.Wire("import-1", "ols-1"), new core.model.Wire("import-1", "rf-1"),
						new core.model.Wire("rf-1", "eval-1")),
				9L, new core.model.Provenance("hand-built", "harry", "2026-11-24T10:00:00Z"),
				"thread-1", List.of());
		actions.propose(doc, "card-1");
		actions.confirmBuild("card-1");
		actions.materialize();
		return actions;
	}

	private long editRows(StudioActions actions) {
		return actions.engine().gateEvents().stream()
				.filter(e -> "edit".equals(e.action()))
				.count();
	}

	@Test
	void applyIsASemanticEditThroughTheGate() throws Exception {
		StudioActions actions = actionsWithBuiltFlow();
		FlowGraphAdapter adapter = new FlowGraphAdapter(actions,
				new LayoutStore(workDir.resolve("layout")));
		assertEquals(core.engine.GateState.BUILT, actions.engine().gateState());
		long before = editRows(actions);
		adapter.setParameter("ols-1", "target", "gradrate");
		assertEquals(core.engine.GateState.IDLE, actions.engine().gateState(),
				"a semantic edit returns the gate to IDLE");
		assertEquals(before + 1, editRows(actions), "the edit lands one audit row");
		assertEquals("gradrate", actions.document().nodes().stream()
				.filter(n -> n.id().equals("ols-1")).findFirst().orElseThrow()
				.params().get("target"));
	}

	@Test
	void moveIsPresentationOnly() throws Exception {
		StudioActions actions = actionsWithBuiltFlow();
		FlowGraphAdapter adapter = new FlowGraphAdapter(actions,
				new LayoutStore(workDir.resolve("layout")));
		long before = editRows(actions);
		adapter.moveNode("ols-1", 300, 120);
		assertEquals(core.engine.GateState.BUILT, actions.engine().gateState(),
				"a move leaves the gate exactly where it was");
		assertEquals(before, editRows(actions), "a move writes no audit row");
		assertTrue(Files.exists(workDir.resolve("layout").resolve("gestures.layout.json")),
				"the move lands in the layout side file");
	}

	@Test
	void rewireDragIsSemanticAndRefusesFanIn() throws Exception {
		StudioActions actions = actionsWithBuiltFlow();
		FlowGraphAdapter adapter = new FlowGraphAdapter(actions,
				new LayoutStore(workDir.resolve("layout")));
		CanvasGestures gestures = new CanvasGestures(adapter, refusal -> { });
		long before = editRows(actions);

		// eval-1 already consumes rf-1: a drag from ols-1 to eval-1 is a fan-in attempt
		String[] refusal = new String[1];
		CanvasGestures guarded = new CanvasGestures(adapter, message -> refusal[0] = message);
		guarded.rewire("ols-1", "eval-1");
		assertNotNull(refusal[0], "the fan-in drag is refused");
		assertTrue(refusal[0].contains("single upstream") && refusal[0].contains("fan-in"),
				"the refusal says why: " + refusal[0]);
		assertTrue(actions.document().wires().stream()
				.noneMatch(w -> w.from().equals("ols-1") && w.to().equals("eval-1")),
				"the refused wire never lands");
		assertEquals(before, editRows(actions), "a refusal writes no audit row");

		// the endpoint-to-endpoint drag moves an existing wire's source: legal and semantic
		guarded.moveWireEnd("ols-1", "eval-1");
		assertTrue(actions.document().wires().stream()
				.anyMatch(w -> w.from().equals("ols-1") && w.to().equals("eval-1")),
				"the wire re-sources");
		assertTrue(actions.document().wires().stream()
				.noneMatch(w -> w.from().equals("rf-1") && w.to().equals("eval-1")),
				"the old wire is gone");
		assertEquals(core.engine.GateState.IDLE, actions.engine().gateState(),
				"a semantic wire move returns the gate to IDLE");
	}

	@Test
	void deleteIsSemantic() throws Exception {
		StudioActions actions = actionsWithBuiltFlow();
		FlowGraphAdapter adapter = new FlowGraphAdapter(actions,
				new LayoutStore(workDir.resolve("layout")));
		adapter.deleteNode("rf-1");
		assertNull(actions.document().nodes().stream()
				.filter(n -> n.id().equals("rf-1")).findFirst().orElse(null), "the node is gone");
		assertEquals(core.engine.GateState.IDLE, actions.engine().gateState(),
				"a delete is a semantic edit");
		assertFalse(actions.document().wires().stream()
				.anyMatch(w -> w.from().equals("rf-1") || w.to().equals("rf-1")),
				"its wires are gone too");
	}
}
