package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.FlowDocument;
import core.model.Node;
import core.model.Provenance;
import core.model.RequirementThread;
import core.persist.Library.FlowRef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The flow operations: rename, move, duplicate, delete. Each one keeps the stored
 * versions intact, and each one refuses a shipped demo by name instead of touching it.
 */
class LibraryOpsTest {

	@TempDir
	Path workDir;

	private Library library() throws Exception {
		return new Library(workDir.resolve("workspace"));
	}

	private static FlowDocument flow(String name) {
		return new FlowDocument(name, 1,
				List.of(new Node("import-1", "import-csv", Map.of("path", "data.csv"))),
				List.of(), 42L, new Provenance("hand-built", "human", "2026-12-01T00:00:00Z"),
				"thread-" + name, List.of());
	}

	/** A flow with two versions, so a move or a rename has something to preserve. */
	private FlowRef seededFlow(Library lib, String group, String name) throws IOException {
		FlowRef ref = new FlowRef(group, name);
		lib.saveVersion(ref, flow(name), RequirementThread.fromMarkdown(
				"# thread-" + name + "\n\n- 2026-12-01T00:00:00Z **human**\nthe original thread\n"));
		lib.saveVersion(new FlowRef(group, name), flow(name + "-v2"),
				RequirementThread.fromMarkdown(
						"# thread-" + name + "\n\n- 2026-12-01T00:01:00Z **agent**\nthe rebuilt thread\n"));
		return ref;
	}

	@Test
	void renameKeepsTheVersionsAndTheirThread() throws Exception {
		Library lib = library();
		FlowRef ref = seededFlow(lib, "", "thesis");
		byte[] before = Files.readAllBytes(lib.flowDir(ref).resolve("v1.flow.zip"));

		FlowRef renamed = lib.renameFlow(ref, "thesis-final");

		assertEquals("thesis-final", renamed.name(), "the flow carries its new name");
		assertFalse(Files.exists(lib.flowDir(ref)), "the old name is gone");
		assertEquals(List.of(1, 2), lib.versions(renamed), "every version rode along");
		assertTrue(lib.openVersionThread(renamed, 2).toMarkdown().contains("the rebuilt thread"),
				"the thread rode along");
		assertEquals(java.util.Arrays.toString(before),
				java.util.Arrays.toString(Files.readAllBytes(lib.flowDir(renamed).resolve("v1.flow.zip"))),
				"the stored version is byte-identical - a rename is not a content edit");
	}

	@Test
	void moveCarriesTheFlowToAnotherFolderAndEmptiesTheSource() throws Exception {
		Library lib = library();
		FlowRef ref = seededFlow(lib, "", "thesis");

		FlowRef moved = lib.moveFlow(ref, "Audit-2026");

		assertEquals("Audit-2026", moved.group(), "the flow sits in the folder");
		assertEquals(List.of(1, 2), lib.versions(moved), "the versions moved");
		assertTrue(lib.openVersionThread(moved, 1).toMarkdown().contains("the original thread"),
				"the thread moved");
		assertFalse(Files.exists(lib.flowDir(ref)), "the source folder is empty of it");
		assertTrue(lib.flowsIn("Audit-2026").stream().map(FlowRef::name).toList().contains("thesis"),
				"the target folder lists the flow");

		// and back out of the folder again
		FlowRef out = lib.moveFlow(moved, "");
		assertEquals("", out.group(), "the flow leaves the folder");
		assertEquals(List.of(1, 2), lib.versions(out), "the versions survived the move back");
	}

	@Test
	void duplicateLeavesTheSourceAloneAndGivesTheCopyItsOwnVersions() throws Exception {
		Library lib = library();
		FlowRef ref = seededFlow(lib, "", "thesis");

		FlowRef copy = lib.duplicateFlow(ref, "thesis-copy", "Audit-2026");

		assertEquals("Audit-2026/thesis-copy", copy.key(), "the copy has its own place");
		assertEquals(List.of(1, 2), lib.versions(copy), "the copy carries the versions");
		assertEquals(List.of(1, 2), lib.versions(ref), "the source still has its versions");
		assertTrue(lib.openVersionThread(copy, 1).toMarkdown().contains("the original thread"),
				"the copy carries the thread");
		assertEquals(lib.openVersion(ref, 1).contentHash(), lib.openVersion(copy, 1).contentHash(),
				"the copy has the same content as the source");
	}

	@Test
	void deleteNeedsTheHumansAnswer() throws Exception {
		Library lib = library();
		FlowRef ref = seededFlow(lib, "", "thesis");

		boolean refused = lib.deleteFlow(ref, question -> false);
		assertFalse(refused, "a refused consent leaves the flow alone");
		assertEquals(List.of(1, 2), lib.versions(ref), "the versions are still there");

		boolean granted = lib.deleteFlow(ref, question -> question.contains("thesis"));
		assertTrue(granted, "a granted consent deletes the flow");
		assertEquals(List.of(), lib.versions(ref), "the versions are gone");
		assertFalse(Files.exists(lib.flowDir(ref)), "the flow directory is gone");
	}

	@Test
	void everyOperationRefusesAShippedDemoByName() throws Exception {
		Library lib = library();
		FlowRef demo = new FlowRef("", "iris-knn");

		assertThrows(IllegalArgumentException.class, () -> lib.renameFlow(demo, "mine"),
				"a demo cannot be renamed");
		assertThrows(IllegalArgumentException.class, () -> lib.moveFlow(demo, "Audit-2026"),
				"a demo cannot be moved");
		assertThrows(IllegalArgumentException.class, () -> lib.duplicateFlow(demo, "mine", ""),
				"a demo cannot be duplicated");
		assertThrows(IllegalArgumentException.class, () -> lib.deleteFlow(demo, question -> true),
				"a demo cannot be deleted");

		assertTrue(lib.demos().contains("iris-knn"), "the demo is untouched");
		assertTrue(Files.exists(lib.demoRoot().resolve("iris-knn.flow.zip")),
				"the shipped demo package is still there");
		assertFalse(Files.exists(lib.flowDir(demo)),
				"no flow was created in the projects tree for the demo");
	}

	@Test
	void theRecentlyRunListNamesTheLastRunsAcrossFlows() throws Exception {
		Library lib = library();
		Path workspace = workDir.resolve("workspace");
		java.nio.file.Files.writeString(workspace.resolve("data.csv"), "hours,gradrate\n2,50\n4,60\n");

		// a real run of a real flow: the archive is the record of truth
		FlowDocument doc = new FlowDocument("thesis", 1,
				List.of(new Node("import-1", "import-csv", Map.of("path", "data.csv"))),
				List.of(), 42L, new Provenance("hand-built", "human", "2026-12-02T00:00:00Z"),
				"thread-thesis", List.of());
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(7L).workDir(workspace));
		engine.restore(doc);
		engine.propose(doc, "card-1", "human");
		engine.userConfirmBuild("card-1", "human");
		engine.materialize("human");
		engine.userConfirmRun("human");
		engine.startRun("human").future().get(120, java.util.concurrent.TimeUnit.SECONDS);

		var runs = lib.recentRuns(5);
		assertEquals(1, runs.size(), "the run is listed: " + runs);
		assertEquals("thesis", runs.get(0).flow(), "the run names its flow");
		assertEquals("green", runs.get(0).state(), "the run says how it ended");
		assertTrue(runs.get(0).runId().startsWith("run-"), "the run is addressable: " + runs.get(0));

		// a second flow's run joins the list, newest first
		FlowDocument other = new FlowDocument("other-flow", 1,
				List.of(new Node("import-1", "import-csv", Map.of("path", "data.csv"))),
				List.of(), 42L, new Provenance("hand-built", "human", "2026-12-02T00:00:00Z"),
				"thread-other", List.of());
		core.engine.FlowEngine second = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(9L).workDir(workspace));
		second.restore(other);
		second.propose(other, "card-1", "human");
		second.userConfirmBuild("card-1", "human");
		second.materialize("human");
		second.userConfirmRun("human");
		second.startRun("human").future().get(120, java.util.concurrent.TimeUnit.SECONDS);

		var both = lib.recentRuns(5);
		assertEquals(2, both.size(), "both runs are listed: " + both);
		assertEquals("other-flow", both.get(0).flow(), "the newest run comes first");
	}

	@Test
	void illegalNamesAndCollisionsAreRefused() throws Exception {
		Library lib = library();
		FlowRef ref = seededFlow(lib, "", "thesis");
		seededFlow(lib, "", "other");

		assertThrows(IllegalArgumentException.class, () -> lib.renameFlow(ref, "../escape"),
				"a traversal name is refused");
		assertThrows(IllegalArgumentException.class, () -> lib.renameFlow(ref, "with space"),
				"a name with a space is refused");
		assertThrows(IllegalArgumentException.class, () -> lib.renameFlow(ref, "other"),
				"renaming onto an existing flow is refused");
		assertThrows(IllegalArgumentException.class, () -> lib.moveFlow(ref, "../escape"),
				"an illegal folder name is refused");
		assertThrows(IllegalArgumentException.class, () -> lib.duplicateFlow(ref, "other", ""),
				"duplicating onto an existing flow is refused");
		assertThrows(IllegalArgumentException.class, () -> lib.renameFlow(new FlowRef("", "ghost"), "x"),
				"a flow that does not exist is refused");
	}
}
