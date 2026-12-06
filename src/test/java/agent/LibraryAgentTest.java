package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.FlowEngine;
import core.engine.RunConfig;
import core.model.FlowDocument;
import core.model.Node;
import core.model.Provenance;
import core.persist.Library;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The staged library tool: staging a management op is read-only - nothing touches disk
 * before the human confirms - the card names exactly what will change, and a shipped demo
 * is refused by name at staging, exactly as the human path refuses it.
 */
class LibraryAgentTest {

	@TempDir
	Path workDir;

	private record Fixture(Library library, LibraryProposals proposals) {
	}

	private Fixture fixture() throws IOException {
		Library library = new Library(workDir);
		FlowDocument doc = new FlowDocument("thesis-draft", 1,
				List.of(new Node("import-1", "import-csv", Map.of("path", "data.csv"))),
				List.of(), 7L, new Provenance("hand-built", "harry", "2026-12-04T09:00:00Z"),
				"thread-thesis", List.of());
		library.createProject("thesis");
		library.saveVersion(Library.FlowRef.of("thesis"), doc,
				new core.model.RequirementThread("thread-thesis", List.of()));
		// the seeded case studies supply the folder: Audit-2026/audit-enrol exists with one version
		return new Fixture(library, new LibraryProposals(library));
	}

	private static String treeHash(Path root) throws Exception {
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		TreeSet<String> paths = new TreeSet<>();
		try (Stream<Path> walk = Files.walk(root)) {
			walk.filter(Files::isRegularFile).forEach(p -> paths.add(root.relativize(p).toString()));
		}
		for (String relative : paths) {
			digest.update(relative.getBytes("UTF-8"));
			digest.update(Files.readAllBytes(root.resolve(relative)));
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	@Test
	void stagingEveryOperationWritesNothingToDisk() throws Exception {
		Fixture f = fixture();
		String before = treeHash(workDir);

		f.proposals().stage("rename-flow",
				Map.of("ref", "thesis", "newName", "thesis-2027"));
		f.proposals().stage("move-flow",
				Map.of("ref", "Audit-2026/audit-enrol", "targetGroup", "Enquirer"));
		f.proposals().stage("duplicate-flow",
				Map.of("ref", "thesis", "newName", "thesis-copy"));
		f.proposals().stage("create-project", Map.of("name", "scratch-pad"));
		f.proposals().stage("delete-flow", Map.of("ref", "Audit-2026/audit-enrol"));
		f.proposals().stage("rename-folder",
				Map.of("name", "Audit-2026", "newName", "Audit-2027"));
		f.proposals().stage("delete-folder", Map.of("name", "Audit-2026"));

		assertEquals(before, treeHash(workDir),
				"staging is read-only: the workspace bytes did not move");
	}

	@Test
	void theCardNamesExactlyWhatWillChange() throws Exception {
		Fixture f = fixture();
		LibraryProposals.Proposal card = f.proposals().stage("rename-flow",
				Map.of("ref", "Audit-2026/audit-enrol", "newName", "audit-enrol-2027"));

		assertTrue(card.summary().contains("audit-enrol") && card.summary().contains("audit-enrol-2027"),
				"the summary names old and new: " + card.summary());
		assertTrue(card.effects().get(0).contains("Audit-2026/audit-enrol")
				&& card.effects().get(0).contains("audit-enrol-2027"),
				"the effects name both paths: " + card.effects());
		assertNull(card.question(), "a rename is not destructive");
		assertEquals(f.library().digest(), card.digest(),
				"the card carries the digest taken at staging");

		LibraryProposals.Proposal delete = f.proposals().stage("delete-flow",
				Map.of("ref", "Audit-2026/audit-enrol"));
		assertNotNull(delete.question(), "a delete carries the destructive question");
		assertTrue(delete.question().contains("cannot be undone"), "the question says so: "
				+ delete.question());
	}

	@Test
	void refusalsNameTheirReasonsAtStaging() throws Exception {
		Fixture f = fixture();

		IllegalArgumentException demo = assertThrows(IllegalArgumentException.class,
				() -> f.proposals().stage("rename-flow",
						Map.of("ref", "gradrate-ols", "newName", "renamed")));
		assertTrue(demo.getMessage().contains("read-only"),
				"a shipped demo is refused by name: " + demo.getMessage());

		IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
				() -> f.proposals().stage("rename-flow",
						Map.of("ref", "no-such-flow", "newName", "x")));
		assertTrue(missing.getMessage().contains("no flow named"));

		IllegalArgumentException taken = assertThrows(IllegalArgumentException.class,
				() -> f.proposals().stage("rename-flow",
						Map.of("ref", "Audit-2026/audit-enrol", "newName", "audit-grad")));
		assertTrue(taken.getMessage().contains("taken"),
				"a name the target folder already holds is taken: " + taken.getMessage());

		IllegalArgumentException crossGroup = assertThrows(IllegalArgumentException.class,
				() -> f.proposals().stage("duplicate-flow",
						Map.of("ref", "thesis", "newName", "audit-enrol", "targetGroup", "Audit-2026")));
		assertTrue(crossGroup.getMessage().contains("taken"),
				"a copy into a folder that holds the name is refused: " + crossGroup.getMessage());

		// the library allows the same name in different folders - staging must not be stricter
		f.proposals().stage("rename-flow",
				Map.of("ref", "Audit-2026/audit-enrol", "newName", "thesis"));

		IllegalArgumentException project = assertThrows(IllegalArgumentException.class,
				() -> f.proposals().stage("create-project", Map.of("name", "Audit-2026")));
		assertTrue(project.getMessage().contains("taken"));
	}

	@Test
	void theToolRegistersAndStagesWithoutTouchingTheOldSurface() throws Exception {
		Fixture f = fixture();
		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry plain = new ToolRegistry();
		AgentTools.install(plain, engine, new AgentDrafts(engine), workDir,
				() -> new core.model.RequirementThread("t", List.of()), () -> java.util.Set.of());
		assertTrue(plain.tools().stream().noneMatch(t -> t.name().equals("manage_library")),
				"without a library the surface is unchanged");

		ToolRegistry registry = new ToolRegistry();
		AgentTools.install(registry, engine, new AgentDrafts(engine), workDir,
				() -> new core.model.RequirementThread("t", List.of()), () -> java.util.Set.of(),
				f.proposals());
		ToolRegistry.Tool tool = registry.get("manage_library");
		String before = treeHash(workDir);

		ToolResult ok = tool.execute(Map.of("op", "rename-flow", "ref", "thesis",
				"newName", "thesis-2027", "rationale", "the year moved"));
		assertTrue(ok.ok(), "the tool stages: " + ok.summary());
		assertNotNull(f.proposals().get(String.valueOf(ok.data())), "the card id travels back");
		assertEquals(before, treeHash(workDir), "the tool staging wrote nothing");

		ToolResult refused = tool.execute(Map.of("op", "rename-flow", "ref", "gradrate-ols",
				"newName", "x"));
		assertTrue(!refused.ok() && refused.refusalReason().contains("read-only"),
				"the refusal carries its reason: " + refused.refusalReason());
	}

	@Test
	void confirmLandsThroughTheLibraryOpsAndCarriesTheVersions() throws Exception {
		Fixture f = fixture();
		LibraryProposals.Proposal card = f.proposals().stage("rename-flow",
				Map.of("ref", "Audit-2026/audit-enrol", "newName", "audit-enrol-2027"));

		String report = f.proposals().confirm(card.cardId());

		assertTrue(report.startsWith("landed:"), "the confirm reports the landing: " + report);
		assertTrue(f.library().exists(new Library.FlowRef("Audit-2026", "audit-enrol-2027")),
				"the renamed flow exists through the Library's own operation");
		assertTrue(!f.library().exists(new Library.FlowRef("Audit-2026", "audit-enrol")),
				"the old name is gone");
		assertEquals(1, f.library().versions(new Library.FlowRef("Audit-2026", "audit-enrol-2027")).size(),
				"the versions carried");
		assertTrue(f.library().openVersionThread(new Library.FlowRef("Audit-2026", "audit-enrol-2027"), 1)
				.toMarkdown().contains("audit"), "the thread carried");
		assertTrue(!f.proposals().stagedCards().contains(card.cardId()), "the card is spent");
	}

	@Test
	void aDeleteCardSConfirmIsTheConsentAndLandsWithoutAskingTwice() throws Exception {
		Fixture f = fixture();
		LibraryProposals.Proposal card = f.proposals().stage("delete-flow",
				Map.of("ref", "Audit-2026/audit-enrol"));

		String report = f.proposals().confirm(card.cardId());

		assertTrue(!f.library().exists(new Library.FlowRef("Audit-2026", "audit-enrol")),
				"the delete landed on the card's own confirm - no second question");
		assertTrue(report.contains("deleted"), report);
	}

	@Test
	void folderOpsComposeTheFlowOps() throws Exception {
		Fixture f = fixture();
		LibraryProposals.Proposal rename = f.proposals().stage("rename-folder",
				Map.of("name", "Audit-2026", "newName", "Audit-2027"));
		f.proposals().confirm(rename.cardId());
		assertTrue(f.library().groups().contains("Audit-2027"), "the folder carries under the new name");
		assertTrue(f.library().exists(new Library.FlowRef("Audit-2027", "audit-enrol")),
				"every flow moved with it");
		assertTrue(f.library().groups().stream().noneMatch(g -> g.equals("Audit-2026")),
				"the empty old folder is gone");

		LibraryProposals.Proposal delete = f.proposals().stage("delete-folder",
				Map.of("name", "Audit-2027"));
		f.proposals().confirm(delete.cardId());
		assertTrue(!f.library().groups().contains("Audit-2027"), "the folder is gone");
		assertTrue(f.library().flows().stream().noneMatch(r -> r.group().equals("Audit-2027")),
				"every flow under it went with the one consent");
	}

	@Test
	void aStaleCardIsRefusedItStaysStagedAndNothingPartialLands() throws Exception {
		Fixture f = fixture();
		LibraryProposals.Proposal card = f.proposals().stage("rename-flow",
				Map.of("ref", "Audit-2026/audit-enrol", "newName", "audit-enrol-2027"));
		// the human moves the same flow while the card sits there
		f.library().moveFlow(new Library.FlowRef("Audit-2026", "audit-enrol"), "Enquirer");

		IllegalStateException stale = assertThrows(IllegalStateException.class,
				() -> f.proposals().confirm(card.cardId()));
		assertTrue(stale.getMessage().contains("stale"), "the refusal names the drift");
		assertNotNull(f.proposals().get(card.cardId()), "the card stays staged for re-decision");
		assertTrue(f.library().exists(new Library.FlowRef("Enquirer", "audit-enrol")),
				"the human's move stands - nothing partial landed");
		assertTrue(!f.library().exists(new Library.FlowRef("Audit-2026", "audit-enrol-2027")),
				"the stale rename never ran");

		// re-staging against live state works
		LibraryProposals.Proposal fresh = f.proposals().stage("rename-flow",
				Map.of("ref", "Enquirer/audit-enrol", "newName", "audit-enrol-2027"));
		f.proposals().confirm(fresh.cardId());
		assertTrue(f.library().exists(new Library.FlowRef("Enquirer", "audit-enrol-2027")));
	}

	@Test
	void theAuditTrailRecordsBothActors() throws Exception {
		Fixture f = fixture();
		// the human's own menu path
		f.library().renameFlow(Library.FlowRef.of("thesis"), "thesis-final");
		// the agent's card
		LibraryProposals.Proposal card = f.proposals().stage("duplicate-flow",
				Map.of("ref", "Audit-2026/audit-enrol", "newName", "audit-enrol-copy"));
		f.proposals().confirm(card.cardId());

		core.persist.LibraryAudit audit = new core.persist.LibraryAudit(workDir);
		List<String> rows = audit.rows();
		// the fixture's create-project, the human's rename, the agent's duplicate
		assertEquals(3, rows.size(), "one row per landed mutation: " + rows);
		assertTrue(rows.get(1).contains("\"human\"") && rows.get(1).contains("rename-flow"),
				"the human row: " + rows.get(1));
		assertTrue(rows.get(2).contains("\"agent\"") && rows.get(2).contains("duplicate-flow"),
				"the agent row: " + rows.get(2));
		assertTrue(rows.get(2).contains("audit-enrol-copy"), "the row names what it did");
	}

	@Test
	void theLibraryToolFeedsTheGroundingDigest() throws Exception {
		Fixture f = fixture();
		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry registry = new ToolRegistry();
		AgentTools.install(registry, engine, new AgentDrafts(engine), workDir,
				() -> new core.model.RequirementThread("t", List.of()), () -> java.util.Set.of(),
				f.proposals());
		String schemas = registry.schemas().toString();
		assertTrue(schemas.contains("manage_library"),
				"the tool's descriptor reaches the grounding digest like any other");
	}
}
