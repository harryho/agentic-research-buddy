package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.FlowDocument;
import core.model.Node;
import core.model.Provenance;
import core.model.RequirementThread;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The library's folder model: a folder holds several flows, the case-study flows seed into
 * the folders the sketch groups them under, and a workspace written before folders existed
 * migrates without losing a version or a thread.
 */
class LibraryModelTest {

	@TempDir
	Path workDir;

	private static FlowDocument flow(String name) {
		return new FlowDocument(name, 1,
				List.of(new Node("import-1", "import-csv", Map.of("path", "data.csv"))),
				List.of(), 42L, new Provenance("hand-built", "human", "2026-12-01T00:00:00Z"),
				"thread-" + name, List.of());
	}

	@Test
	void aFolderHoldsSeveralFlowsAndTheFlowKeepsItsVersions() throws Exception {
		Library lib = new Library(workDir.resolve("workspace"));

		assertEquals(List.of("Audit-2026", "Enquirer"), lib.groups(), "the seeded folders: "
				+ lib.groups());
		assertEquals(List.of("audit-enrol", "audit-grad"),
				lib.flowsIn("Audit-2026").stream().map(Library.FlowRef::name).toList(),
				"one folder holds several flows");

		Library.FlowRef ref = new Library.FlowRef("Audit-2026", "audit-enrol");
		assertFalse(lib.versions(ref).isEmpty(), "the seeded flow has its version");
		assertEquals("audit-enrol", lib.openVersion(ref, 1).name(), "the version carries its name");

		// a second flow joins the same folder, and the folder count follows
		lib.saveVersion(new Library.FlowRef("Audit-2026", "second-flow"), flow("second-flow"),
				RequirementThread.fromMarkdown("# second\n"));
		assertEquals(List.of("audit-enrol", "audit-grad", "second-flow"),
				lib.flowsIn("Audit-2026").stream().map(Library.FlowRef::name).toList(),
				"the folder holds the new flow too");
		assertEquals(3, lib.flowsIn("Audit-2026").size(), "the folder count is real");
	}

	@Test
	void aWorkspaceWrittenBeforeFoldersMigratesWithoutLosingAnything() throws Exception {
		Path workspace = workDir.resolve("legacy");
		Path projects = workspace.resolve("library").resolve("projects");
		Files.createDirectories(projects.resolve("thesis"));
		Files.createDirectories(projects.resolve("audit-enrol"));
		new FlowStore().save(flow("thesis"), RequirementThread.fromMarkdown("# thesis\n"),
				projects.resolve("thesis").resolve("v1.flow.zip"));
		new FlowStore().save(flow("audit-enrol"), RequirementThread.fromMarkdown("# audit\n"),
				projects.resolve("audit-enrol").resolve("v1.flow.zip"));

		Library lib = new Library(workspace);

		// the human's own project keeps its flat shape, versions and thread included
		assertEquals(List.of(1), lib.versions(Library.FlowRef.of("thesis")),
				"a flat project keeps its version");
		assertTrue(lib.openVersionThread(Library.FlowRef.of("thesis"), 1).toMarkdown().contains("thesis"),
				"the thread rides along with the migration");

		// the seeded case study moves into the folder the sketch groups it under
		assertTrue(Files.notExists(projects.resolve("audit-enrol")),
				"the flat copy of the case study is gone");
		assertEquals(List.of(1), lib.versions(new Library.FlowRef("Audit-2026", "audit-enrol")),
				"the case study kept its version inside its folder");

		// and the migration is idempotent
		Library again = new Library(workspace);
		assertEquals(List.of("Audit-2026", "Enquirer"), again.groups(), "the folders stay");
		assertEquals(List.of(1), again.versions(new Library.FlowRef("Audit-2026", "audit-enrol")),
				"a second launch does not disturb the migrated flow");
	}

	@Test
	void aFlowKeyCarriesItsFolder() throws Exception {
		Library lib = new Library(workDir.resolve("workspace"));
		Library.FlowRef ref = Library.ref("Audit-2026/audit-enrol");
		assertEquals("Audit-2026", ref.group(), "the key names the folder");
		assertEquals("audit-enrol", ref.name(), "the key names the flow");
		assertEquals("Audit-2026/audit-enrol", ref.key(), "the key reads back");
		assertFalse(lib.versions(ref).isEmpty(), "the key resolves to the flow");

		Library.FlowRef flat = Library.ref("thesis");
		assertFalse(flat.inGroup(), "a flat flow has no folder");
		assertEquals("thesis", flat.key(), "a flat flow reads back unchanged");
	}
}
