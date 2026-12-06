package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.FlowDocument;
import core.model.Node;
import core.model.Provenance;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ui.library.SelectedFlowPanel;

/**
 * The metadata card: the flow's name, version, origin, last run state and the link to its
 * requirement thread — the four things the card promises to carry.
 */
class SelectedFlowPanelTest {

	@TempDir
	Path workDir;

	@Test
	void theCardCarriesNameVersionOriginRunStateAndTheThreadLink() {
		SelectedFlowPanel card = new SelectedFlowPanel();

		card.show("Audit-2026/audit-enrol", 3, "agent-built", "green");

		String inner = card.headline().replace("<html><div style='width:190px'>", "")
				.replace("</div></html>", "");
		assertTrue(inner.contains("audit-enrol.rmls"), "the card names the flow: " + inner);
		assertTrue(inner.contains("v3"), "the card carries the version: " + inner);
		assertTrue(inner.contains("agent-built"), "the card carries the origin: " + inner);
		assertTrue(inner.contains("last run green"), "the card carries the run state: " + inner);
		assertEquals("open requirement thread", card.threadLinkText(),
				"the card links to the requirement thread");
	}

	@Test
	void aFlowThatNeverRanSaysSo() {
		SelectedFlowPanel card = new SelectedFlowPanel();
		card.show("thesis", 1, "hand-built", null);
		assertTrue(card.headline().contains("not run"),
				"a flow with no run says so instead of claiming one: " + card.headline());
	}

	@Test
	void theOriginComesFromTheProvenanceAndDefaultsToHandBuilt() {
		assertEquals("agent-built", new Provenance("agent-built", "agent", "now").origin());
		assertEquals("imported", new Provenance("imported", "legacy:x.rmls", "now").origin());
		assertEquals("demo", new Provenance("demo", "buddy", "now").origin());
		assertEquals("hand-built", new Provenance(null, "", "").origin(),
				"a package with no recorded origin reads as hand-built");
		assertEquals("hand-built", new Provenance("something-else", "", "").origin(),
				"an unknown origin reads as hand-built");
	}

	@Test
	void theAgentStampMarksTheFlowAgentBuilt() {
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(3L).workDir(workDir));
		FlowDocument doc = new FlowDocument("thesis", 1,
				List.of(new Node("import-1", "import-csv", Map.of("path", "data.csv"))),
				List.of(), 5L, new Provenance("hand-built", "human", "2026-12-02T00:00:00Z"),
				"thread-1", List.of());
		engine.restore(doc);
		FlowDocument edited = core.model.FlowEdits.setParameter(doc, "import-1", "path", "other.csv");

		engine.applyEdit(edited, "agent");
		assertEquals("agent-built", engine.document().provenance().origin(),
				"the agent's edit makes the flow agent-built");

		engine.applyEdit(core.model.FlowEdits.setParameter(engine.document(), "import-1", "path",
				"third.csv"), "human");
		assertEquals("hand-built", engine.document().provenance().origin(),
				"the human's edit makes it hand-built again");
	}

	@Test
	void theHeadlineReWrapsToTheColumnWidthAndTheLinksFlow() {
		SelectedFlowPanel card = new SelectedFlowPanel();
		card.show("Audit-2026/audit-enrol", 3, "demo", "green");
		card.reflowHeadline(400);
		assertTrue(card.headline().contains("width:400px"),
				"a wide column wraps wide: " + card.headline());
		card.reflowHeadline(120);
		assertTrue(card.headline().contains("width:120px"),
				"a narrow column wraps narrower, not clipped: " + card.headline());
		assertTrue(card.headline().contains("audit-enrol"), "the content survives the re-wrap");
		java.awt.LayoutManager manageLayout = card.managementButtons().get(0).getParent().getLayout();
		assertTrue(manageLayout instanceof java.awt.FlowLayout,
				"the management links flow and wrap instead of truncating: "
						+ manageLayout.getClass().getSimpleName());
	}


	@Test
	void theColdPanelDisablesEveryLinkAndIgnoresClicks() {
		SelectedFlowPanel card = new SelectedFlowPanel();
		for (javax.swing.JButton button : card.managementButtons()) {
			org.junit.jupiter.api.Assertions.assertFalse(button.isEnabled(),
					"management links wait for a selection: " + button.getText());
		}
		assertTrue(card.headline().contains("select a flow"),
				"the cold state says so: " + card.headline());
	}
}
