package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.persist.Library;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.swing.tree.DefaultMutableTreeNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ui.library.FlowTreeModel;
import ui.library.ResearchMapsCard;
import ui.library.SelectedFlowPanel;

/**
 * Region 4's panels: the tree over the real library with live run badges and agent-built
 * attribution, the search box, the research-maps placeholder card, and the selected-flow
 * panel whose links route to real actions.
 */
class LibraryPanelTest {


	private final EdtWatch edtWatch = new EdtWatch();

	@org.junit.jupiter.api.AfterEach
	void theEventThreadStayedClean() {
		edtWatch.assertClean();
		edtWatch.close();
	}

	@TempDir
	Path workDir;

	private Library seedLibrary() throws Exception {
		Library library = new Library(workDir);
		for (String project : List.of("audit-enrol", "audit-grad", "enquiry-trend", "custom-ols-rf")) {
			library.createProject(project);
			library.copyDemo("gradrate-ols", project);
		}
		return library;
	}

	private StudioActions ranActions() throws Exception {
		Files.writeString(workDir.resolve("data.csv"), "hours,gradrate\n2,50\n4,60\n");
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(5L).workDir(workDir));
		core.model.FlowDocument doc = new core.model.FlowDocument("audit-enrol", 1,
				List.of(new core.model.Node("import-1", "import-csv", java.util.Map.of("path", "data.csv"))),
				List.of(), 5L,
				new core.model.Provenance("imported", "agent", "2026-11-24T10:00:00Z"), "thread-1",
				List.of());
		actions.engine().restore(doc);
		actions.propose(doc, "card-1");
		actions.confirmBuild("card-1");
		actions.materialize();
		actions.confirmRun();
		actions.startRun().future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		return actions;
	}

	@Test
	void treeShowsDemosProjectsBadgesAndAgentBuilt() throws Exception {
		Library library = seedLibrary();
		StudioActions actions = ranActions();
		assertEquals("green", actions.runBadge("audit-enrol"), "the real completed run shows green");
		assertEquals(null, actions.runBadge("no-such-flow"));

		List<String> afterRun = textsOf(FlowTreeModel.build(library, "audit-enrol",
				false, actions::runBadge, null));
		assertTrue(afterRun.stream().anyMatch(
				t -> t.contains("audit-enrol.rmls") && t.contains("✓green")),
				"the flow leaf shows the real run badge: " + afterRun);
		assertTrue(afterRun.stream().noneMatch(t -> t.startsWith("audit-grad.rmls ✓")),
				"flows without runs show no badge: " + afterRun);

		// the agent lands an edit through the gate: the audit now shows the agent attribution
		core.model.FlowDocument edited = core.model.FlowEdits.setParameter(actions.document(),
				"import-1", "path", "data.csv");
		actions.engine().applyEdit(edited, "agent");
		assertTrue(actions.agentBuiltActive(), "the audit shows the agent edit");

		List<String> texts = textsOf(FlowTreeModel.build(library, "gradrate-ols", false,
				actions::runBadge, null));
		assertTrue(texts.contains("Demo flows"), "the demos group exists: " + texts);
		assertTrue(texts.stream().anyMatch(t -> t.contains("gradrate-ols.rmls") && t.contains("▸")),
				"the active demo is highlighted: " + texts);
		assertTrue(texts.contains("iris-knn.rmls"), "all demos listed: " + texts);
		assertTrue(texts.contains("colon-svm.rmls"), "all demos listed: " + texts);
		assertTrue(texts.contains("My projects"), "the projects group exists: " + texts);
		assertTrue(texts.stream().anyMatch(t -> t.startsWith("Audit-2026 (") && t.contains("flow")),
				"folder nodes carry their flow count: " + texts);
		assertTrue(texts.stream().anyMatch(t -> t.contains("audit-enrol.rmls")),
				"flows live under their folder: " + texts);

		List<String> live = textsOf(FlowTreeModel.build(library, "audit-enrol",
				actions.agentBuiltActive(), actions::runBadge, null));
		assertTrue(live.stream().anyMatch(t -> t.startsWith("✦ audit-enrol.rmls")
				&& t.contains("built by agent just now")),
				"agent-built attribution from the real audit: " + live);
	}

	private List<String> textsOf(DefaultMutableTreeNode node) {
		List<String> out = new java.util.ArrayList<>();
		for (int i = 0; i < node.getChildCount(); i++) {
			DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
			out.add(String.valueOf(child.getUserObject()));
			out.addAll(textsOf(child));
		}
		return out;
	}

	@Test
	void panelsChromeAndLinksWireThrough() throws Exception {
		Library library = seedLibrary();
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(5L).workDir(workDir));
		core.model.FlowDocument doc = library.openVersion("audit-enrol", 1);
		actions.engine().restore(doc);
		core.persist.Storyboards storyboards = new core.persist.Storyboards(workDir);
		LibraryPanel panel = new LibraryPanel(library, key -> {
		}, actions, storyboards);
		panel.refresh();
		assertEquals("search flows…", panel.searchPrompt());
		ResearchMapsCard maps = panel.researchMaps();
		assertEquals(List.of(), maps.tileNames(), "no saved view means no tile");
		assertTrue(maps.rowsText().contains("nothing saved yet"),
				"the card says so instead of showing an empty shelf: " + maps.rowsText());

		SelectedFlowPanel selected = panel.selectedFlow();
		panel.select("audit-enrol");
		String headline = selected.headline();
		// the headline wraps for the narrow column, so the inner text is what carries meaning
		String inner = headline.replace("<html><div style='width:190px'>", "")
				.replace("</div></html>", "");
		// the version number follows the project's real run history, so the shape is the claim
		assertTrue(inner.startsWith("audit-enrol.rmls / v"), "the headline line: " + headline);
		assertTrue(inner.contains(" · "), "the headline carries the separator: " + inner);
		assertTrue(headline.contains("last run") || headline.contains("not run"),
				"the headline carries the run state: " + headline);
		assertEquals(List.of("run", "stop", "export", "history"), selected.linkTexts());
		assertEquals("open requirement thread", selected.threadLinkText());
		assertEquals(List.of("rename", "move", "duplicate", "delete"), selected.managementLinkTexts(),
				"the management links are on the card");

		String[] routed = new String[2];
		selected.onRun(id -> routed[0] = id);
		selected.onThread(id -> routed[1] = id);
		javax.swing.SwingUtilities.invokeAndWait(() -> selected.runButton().doClick());
		assertEquals("audit-enrol", routed[0], "the run link routes to the action");
		javax.swing.SwingUtilities.invokeAndWait(() -> selected.threadButton().doClick());
		assertEquals("audit-enrol", routed[1], "the thread link routes with the flow");

		assertTrue(panel.chipTexts().containsAll(List.of("[+] new", "let agent draft")),
				"the new-flow chips exist");
	}

	@Test
	void theManagementLinksRouteTheSelectedFlowKey() throws Exception {
		Library library = seedLibrary();
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(5L).workDir(workDir));
		LibraryPanel panel = new LibraryPanel(library, key -> {
		}, actions);
		panel.refresh();

		// a flow inside a folder routes its key, so an operation knows the folder too
		panel.select("Audit-2026/audit-enrol");
		SelectedFlowPanel selected = panel.selectedFlow();
		String[] routed = new String[4];
		selected.onRename(id -> routed[0] = id);
		selected.onMove(id -> routed[1] = id);
		selected.onDuplicate(id -> routed[2] = id);
		selected.onDelete(id -> routed[3] = id);
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			for (javax.swing.JButton button : selected.managementButtons()) {
				button.doClick();
			}
		});
		assertEquals("Audit-2026/audit-enrol", routed[0], "rename routes the flow key");
		assertEquals("Audit-2026/audit-enrol", routed[1], "move routes the flow key");
		assertEquals("Audit-2026/audit-enrol", routed[2], "duplicate routes the flow key");
		assertEquals("Audit-2026/audit-enrol", routed[3], "delete routes the flow key");
	}

	@Test
	void theRightColumnTracksItsViewportWidthOnResize() throws Exception {
		Library library = new Library(workDir.resolve("workspace"));
		LibraryPanel panel = new LibraryPanel(library, key -> { });
		javax.swing.JFrame host = new javax.swing.JFrame();
		host.getContentPane().add(panel);
		host.setUndecorated(true);
		javax.swing.SwingUtilities.invokeAndWait(() -> host.setSize(600, 400));
		host.setVisible(true);
		javax.swing.SwingUtilities.invokeAndWait(() -> host.doLayout());
		Thread.sleep(150);
		javax.swing.JScrollPane south = findSouthScroll(panel);
		int wide = south.getViewport().getWidth();
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			host.setSize(380, 400);
			host.doLayout();
		});
		Thread.sleep(150);
		int narrow = south.getViewport().getWidth();
		java.awt.Component column = south.getViewport().getView();
		host.dispose();
		assertTrue(column.getWidth() <= narrow && column.getWidth() >= narrow - 2,
				"the column body takes exactly the viewport's width after the resize: "
						+ column.getWidth() + " vs " + narrow);
		assertTrue(narrow < wide, "the viewport followed the narrower window");
	}

	private static javax.swing.JScrollPane findSouthScroll(java.awt.Component component) {
		if (component instanceof javax.swing.JScrollPane scroll) {
			return scroll;
		}
		for (java.awt.Component child : component instanceof java.awt.Container container
				? container.getComponents() : new java.awt.Component[0]) {
			javax.swing.JScrollPane found = findSouthScroll(child);
			if (found != null) {
				return found;
			}
		}
		return null;
	}
}
