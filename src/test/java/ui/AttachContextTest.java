package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import agent.Grounding;
import core.persist.Library;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What the human attaches to a conversation: a dataset's schema, a flow's content, and the
 * node a question is about all become citable grounding sources — the reference travels,
 * the file does not.
 */
class AttachContextTest {

	@TempDir
	Path workDir;

	private Path workspace() throws Exception {
		Path workspace = workDir.resolve("workspace");
		Files.createDirectories(workspace);
		Files.writeString(workspace.resolve("sales.csv"), "month,revenue\n2026-01,120\n2026-02,140\n");
		return workspace;
	}

	@Test
	void anAttachedDatasetJoinsTheGroundingAsACitableSource() throws Exception {
		Path workspace = workspace();
		Library library = new Library(workspace);
		AgentChatPanel chat = new AgentChatPanel();

		assertEquals(List.of("data.csv"), StudioShell.attachedDatasets(chat),
				"with nothing attached the studio grounds on its default dataset");

		chat.attach(new AgentChatPanel.Attachment("dataset", "sales.csv", "sales.csv"));
		assertEquals(List.of("sales.csv"), StudioShell.attachedDatasets(chat),
				"the attached dataset replaces the default");

		List<Grounding.Source> sources = Grounding.schemaSources(workspace,
				StudioShell.attachedDatasets(chat));
		assertTrue(sources.stream().anyMatch(s -> s.id().equals("schema:sales.csv:rows")),
				"the attached dataset's rows are citable: " + sources.stream().map(Grounding.Source::id).toList());
		assertTrue(sources.stream().anyMatch(s -> s.id().equals("schema:sales.csv:revenue")),
				"the attached dataset's columns are citable");
		assertTrue(sources.stream().noneMatch(s -> s.id().startsWith("schema:data.csv")),
				"the default dataset is not dragged in once another one is attached");
	}

	@Test
	void anAttachedFlowJoinsTheGroundingWithItsContent() throws Exception {
		Path workspace = workspace();
		Library library = new Library(workspace);
		library.createProject("thesis");
		library.copyDemo("gradrate-ols", "thesis");
		AgentChatPanel chat = new AgentChatPanel();
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(5L).workDir(workspace));

		chat.attach(new AgentChatPanel.Attachment("flow", "thesis", "thesis.rmls"));
		List<Grounding.Source> sources = StudioShell.attachedSources(library, chat, actions);

		Grounding.Source flow = sources.stream().filter(s -> s.id().equals("flow:thesis"))
				.findFirst().orElseThrow(() -> new AssertionError("the flow is citable: "
						+ sources.stream().map(Grounding.Source::id).toList()));
		assertTrue(flow.text().contains("node "), "the flow's nodes travel: " + flow.text());
		assertTrue(flow.text().contains("wire "), "the flow's wires travel: " + flow.text());
	}

	@Test
	void theNodeAQuestionIsAboutIsCitableWithItsParameters() throws Exception {
		Path workspace = workspace();
		Library library = new Library(workspace);
		AgentChatPanel chat = new AgentChatPanel();
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(5L).workDir(workspace));
		core.model.FlowDocument doc = library.openVersion(new Library.FlowRef("Audit-2026", "audit-enrol"), 1);
		actions.engine().restore(doc);
		String nodeId = doc.nodes().get(0).id();

		chat.attach(new AgentChatPanel.Attachment("node", nodeId, nodeId));
		List<Grounding.Source> sources = StudioShell.attachedSources(library, chat, actions);

		Grounding.Source node = sources.stream().filter(s -> s.id().equals("node:" + nodeId))
				.findFirst().orElseThrow(() -> new AssertionError("the node is citable"));
		assertTrue(node.text().contains(nodeId), "the node names itself: " + node.text());
		assertTrue(node.text().contains(doc.nodes().get(0).type()),
				"the node's type travels: " + node.text());
		assertTrue(node.text().contains("="),
				"the node's parameters travel: " + node.text());
	}

	@Test
	void attachingTheSameThingTwiceChangesNothing() {
		AgentChatPanel chat = new AgentChatPanel();
		chat.attach(new AgentChatPanel.Attachment("dataset", "sales.csv", "sales.csv"));
		chat.attach(new AgentChatPanel.Attachment("dataset", "sales.csv", "sales.csv"));
		chat.attach(new AgentChatPanel.Attachment("flow", "thesis", "thesis.rmls"));

		assertEquals(2, chat.currentTab().attachments().size(), "each attachment is listed once");
		assertEquals(1, chat.currentTab().attachmentsOfKind("dataset").size(), "one dataset");
		assertEquals(1, chat.currentTab().attachmentsOfKind("flow").size(), "one flow");
	}
}
