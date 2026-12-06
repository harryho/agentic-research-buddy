package core.persist;

import core.model.FlowDocument;
import core.model.RequirementThread;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * The managed library: a read-only root of shipped demo flows plus user flows holding
 * immutable versions, optionally grouped into folders. The zip files on disk are the truth —
 * listings, search, and versions all derive from the tree, never from an opaque store.
 *
 * <p>On disk a flow is a directory of version packages. A folder is a directory that holds
 * flow directories; a flow that belongs to no folder sits directly under the projects root.
 */
public class Library {

	/** A flow's place in the library: the folder it belongs to ("" = no folder) and its name. */
	public record FlowRef(String group, String name) {

		public boolean inGroup() {
			return group != null && !group.isBlank();
		}

		/** The stable key used in the tree, the routes, and the selection state. */
		public String key() {
			return inGroup() ? group + "/" + name : name;
		}

		public static FlowRef of(String name) {
			return new FlowRef("", name);
		}
	}

	/** Reads a flow back from its key ("group/name" or "name"). */
	public static FlowRef ref(String key) {
		int slash = key.indexOf('/');
		return slash < 0 ? FlowRef.of(key) : new FlowRef(key.substring(0, slash), key.substring(slash + 1));
	}

	private static final List<String> DEMOS = List.of("gradrate-ols", "iris-knn", "colon-svm",
			"alumni", "audit", "enquirer", "x4capital", "xgb-bigmart", "mlr3-iris");

	/** The datasets the shipped demos read; installed into the workspace on first launch. */
	private static final List<String> DEMO_DATA = List.of("gradrate.csv", "colon.csv", "iris.csv",
			"alumni1.txt", "Audit.txt", "Enquirer.txt", "X4capital.txt", "bigmart-train.csv",
			"iris-rmls.csv");

	/** The sketch's case-study flows, seeded so the tree starts populated. */
	private static final List<String> CASE_STUDIES = List.of("audit-enrol", "audit-grad",
			"enquiry-trend");

	/** The folders the sketch groups the case-study flows under (the name gate forbids spaces). */
	private static final java.util.Map<String, String> CASE_STUDY_FOLDERS = java.util.Map.of(
			"audit-enrol", "Audit-2026",
			"audit-grad", "Audit-2026",
			"enquiry-trend", "Enquirer");

	private final Path demoRoot;

	private final LibraryAudit audit;

	private final Path projectsRoot;

	private final FlowStore demoStore;

	public Library(Path workspace) throws IOException {
		this.demoRoot = workspace.resolve("library").resolve("demo");
		this.projectsRoot = workspace.resolve("library").resolve("projects");
		this.audit = new LibraryAudit(workspace);
		Files.createDirectories(demoRoot);
		Files.createDirectories(projectsRoot);
		FlowStore installer = new FlowStore();
		for (String demo : DEMOS) {
			Path target = demoRoot.resolve(demo + ".flow.zip");
			FlowDocument shipped = document(demo);
			RequirementThread shippedThread = thread(demo);
			if (Files.notExists(target) || lagsShipped(target, shipped, shippedThread)) {
				installer.save(shipped, shippedThread, target);
			}
		}
		this.demoStore = new FlowStore(demoRoot);
		installDemoData(workspace);
		migrateCaseStudiesIntoFolders();
		seedCaseStudies();
	}

	/**
	 * Shipped demos are read-only and track the build: a seeded zip whose content lags the
	 * packaged resource (a newer build, or an unreadable zip) is re-seeded at startup.
	 */
	private static boolean lagsShipped(Path zip, FlowDocument shipped, RequirementThread shippedThread) {
		try {
			FlowStore.LoadedFlow seeded = new FlowStore().load(zip);
			return !seeded.document().contentHash().equals(shipped.contentHash())
					|| !seeded.thread().toMarkdown().equals(shippedThread.toMarkdown());
		} catch (Exception unreadable) {
			return true;
		}
	}

	/** Datasets land in the workspace root, where demo import paths expect them. */
	private void installDemoData(Path workspace) {
		for (String file : DEMO_DATA) {
			Path target = workspace.resolve(file);
			if (Files.notExists(target)) {
				try (var in = Library.class.getResourceAsStream("/demo/data/" + file)) {
					if (in != null) {
						Files.copy(in, target);
					}
				} catch (IOException e) {
					throw new UncheckedIOException(e);
				}
			}
		}
	}

	/**
	 * A workspace written before folders existed keeps its case-study flows flat; they move
	 * into the folders the sketch groups them under. Idempotent, and it never touches a
	 * flow the human renamed away from the seeded names.
	 */
	private void migrateCaseStudiesIntoFolders() {
		for (java.util.Map.Entry<String, String> entry : CASE_STUDY_FOLDERS.entrySet()) {
			Path flat = projectsRoot.resolve(entry.getKey());
			if (!Files.isDirectory(flat) || !containsVersions(flat)) {
				continue;
			}
			Path grouped = projectsRoot.resolve(entry.getValue()).resolve(entry.getKey());
			if (Files.exists(grouped)) {
				continue;
			}
			try {
				Files.createDirectories(grouped.getParent());
				Files.move(flat, grouped);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	/** Seeding of the case-study flows the sketch's tree names, into their folders. */
	private void seedCaseStudies() {
		for (String name : CASE_STUDIES) {
			FlowRef ref = new FlowRef(CASE_STUDY_FOLDERS.get(name), name);
			try {
				if (Files.exists(flowDir(ref))) {
					continue;
				}
				Files.createDirectories(flowDir(ref));
				FlowDocument doc = document("demo/case/" + name + ".flow.json");
				RequirementThread thread = RequirementThread
						.fromMarkdown(resource("demo/case/" + name + ".thread.md"));
				saveVersion(ref, doc, thread);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	private static boolean containsVersions(Path dir) {
		try (Stream<Path> entries = Files.list(dir)) {
			return entries.map(p -> p.getFileName().toString())
					.anyMatch(n -> n.matches("v\\d+\\.flow\\.zip"));
		} catch (IOException e) {
			return false;
		}
	}

	public List<String> demos() {
		try (Stream<Path> entries = Files.list(demoRoot)) {
			return entries.map(p -> p.getFileName().toString())
					.filter(n -> n.endsWith(".flow.zip"))
					.map(n -> n.substring(0, n.length() - ".flow.zip".length()))
					.sorted()
					.toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public FlowStore.LoadedFlow openDemo(String name) {
		return demoStore.load(safeChild(demoRoot, name + ".flow.zip"));
	}

	public Path demoRoot() {
		return demoRoot;
	}

	/**
	 * The folders in the library: a directory under the projects root that holds flow
	 * directories. A directory that holds only version packages is a flow, not a folder.
	 */
	public List<String> groups() {
		try (Stream<Path> entries = Files.list(projectsRoot)) {
			return entries.filter(Files::isDirectory)
					.filter(Library::holdsFlows)
					.map(p -> p.getFileName().toString())
					.sorted()
					.toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static boolean holdsFlows(Path dir) {
		try (Stream<Path> entries = Files.list(dir)) {
			return entries.anyMatch(Files::isDirectory);
		} catch (IOException e) {
			return false;
		}
	}

	/** Every flow in the library, grouped ones and flat ones alike. */
	public List<FlowRef> flows() {
		List<FlowRef> refs = new ArrayList<>();
		for (String group : groups()) {
			refs.addAll(flowsIn(group));
		}
		refs.addAll(flowsIn(""));
		return refs;
	}

	/**
	 * A digest of the mutation-relevant state: folders, flow keys, version counts. A staged
	 * proposal carries the digest taken at staging; a confirm recomputes it, and any drift
	 * between the two refuses the landing before a file moves.
	 */
	public String digest() {
		StringBuilder b = new StringBuilder();
		for (String group : groups()) {
			b.append("folder ").append(group).append('\n');
			for (FlowRef flow : flowsIn(group)) {
				b.append("  ").append(flow.name()).append('#').append(versions(flow).size()).append('\n');
			}
		}
		for (FlowRef flow : flowsIn("")) {
			b.append("flow ").append(flow.key()).append('#').append(versions(flow).size()).append('\n');
		}
		return b.toString();
	}

	/** The flows of one group; the empty group is the flows that belong to no folder. */
	public List<FlowRef> flowsIn(String group) {
		Path base = group == null || group.isBlank() ? projectsRoot : safeChild(projectsRoot, group);
		try (Stream<Path> entries = Files.list(base)) {
			return entries.filter(Files::isDirectory)
					.filter(p -> !holdsFlows(p))
					.map(p -> new FlowRef(group == null || group.isBlank() ? "" : group,
							p.getFileName().toString()))
					.sorted(java.util.Comparator.comparing(FlowRef::key))
					.toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** The directory holding one flow's version packages. */
	public Path flowDir(FlowRef ref) {
		if (ref.inGroup()) {
			return safeChild(safeChild(projectsRoot, ref.group()), ref.name());
		}
		return safeChild(projectsRoot, ref.name());
	}

	/** The flows that belong to no folder (each keeps its own directory under the root). */
	public List<String> projects() {
		return flowsIn("").stream().map(FlowRef::name).toList();
	}

	/**
	 * Creates a flow's own directory. The name must be free: a name already used by a
	 * flow or by a folder is refused rather than merged into, so a flow never ends up
	 * sharing a directory with something else.
	 */
	public void createProject(String name) throws IOException {
		createProject(name, "human");
	}

	public void createProject(String name, String actor) throws IOException {
		if (Files.exists(projectDir(name))) {
			throw new IllegalArgumentException("a flow or folder named " + name + " already exists");
		}
		Files.createDirectories(projectDir(name));
		audit.append(actor, "create-project", name);
	}

	public FlowDocument copyDemo(String demo, String project) throws IOException {
		FlowStore.LoadedFlow loaded = openDemo(demo);
		return saveVersion(project, loaded.document(), loaded.thread());
	}

	// ---- the flow operations: rename, move, duplicate, delete -------------------------

	/** One past run: the flow it belongs to, how it ended, and when. */
	public record RecentRun(String runId, String flow, String state, String startedAt) {
	}

	/** The workspace's run archives - the record of truth for what ran. */
	/** Whether a workspace-root file is one the studio installed as a dataset itself. */
	public static boolean isShippedDataset(String fileName) {
		return DEMO_DATA.contains(fileName);
	}

	public Path runsRoot() {
		return projectsRoot.getParent().getParent().resolve("runs");
	}

	/**
	 * The most recent runs across the workspace's flows, newest first. The archives are the
	 * record of truth; a run names its flow in the archive's first event.
	 */
	public List<RecentRun> recentRuns(int limit) {
		Path runs = runsRoot();
		if (!Files.isDirectory(runs)) {
			return List.of();
		}
		List<RecentRun> found = new ArrayList<>();
		try (Stream<Path> entries = Files.list(runs)) {
			for (Path archive : entries.filter(p -> p.getFileName().toString().endsWith(".jsonl"))
					.sorted().toList()) {
				RecentRun run = readRun(archive);
				if (run != null) {
					found.add(run);
				}
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		found.sort(java.util.Comparator.comparing(RecentRun::startedAt).reversed());
		return found.stream().limit(limit).toList();
	}

	/**
	 * The state of the last recorded run of a flow, by the name the run archive carries.
	 * Null when the flow has never run.
	 */
	public String lastRunState(String flowName) {
		for (RecentRun run : recentRuns(50)) {
			if (run.flow().equals(flowName)) {
				return run.state();
			}
		}
		return null;
	}

	private static RecentRun readRun(Path archive) {		try {
			List<core.engine.RunEvent> events = core.engine.RunLog.replay(archive);
			if (events.isEmpty()) {
				return null;
			}
			core.engine.RunEvent first = events.get(0);
			String flow = first.message() == null || first.message().isBlank() ? "(unnamed flow)"
					: first.message();
			String state = "running";
			for (core.engine.RunEvent event : events) {
				if ("run-completed".equals(event.type())) {
					state = "green";
				} else if ("run-failed".equals(event.type())) {
					state = "red";
				} else if ("run-stopped".equals(event.type())) {
					state = "stopped";
				}
			}
			String runId = archive.getFileName().toString().replace(".jsonl", "");
			return new RecentRun(runId, flow, state, first.ts());
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * Renames a flow. The flow's identity on disk is its directory, so the rename moves
	 * that directory and every version package inside it rides along byte for byte - the
	 * stored versions stay immutable, and the manifest keeps naming the content as it was
	 * authored (the same rule a demo copy follows).
	 */
	public FlowRef renameFlow(FlowRef ref, String newName) throws IOException {
		return renameFlow(ref, newName, "human");
	}

	public FlowRef renameFlow(FlowRef ref, String newName, String actor) throws IOException {
		requireUserFlow(ref);
		Names.check(newName);
		FlowRef renamed = new FlowRef(ref.group(), newName);
		if (renamed.equals(ref)) {
			return ref;
		}
		requireFree(renamed);
		Files.move(flowDir(ref), flowDir(renamed));
		audit.append(actor, "rename-flow", ref.key() + " -> " + renamed.key());
		return renamed;
	}

	/**
	 * Moves a flow into another folder, or out of its folder when the target group is
	 * empty. The versions and their threads travel with it; the source folder is left
	 * empty. A target folder that does not exist yet is created.
	 */
	public FlowRef moveFlow(FlowRef ref, String targetGroup) throws IOException {
		return moveFlow(ref, targetGroup, "human");
	}

	public FlowRef moveFlow(FlowRef ref, String targetGroup, String actor) throws IOException {
		requireUserFlow(ref);
		String group = targetGroup == null ? "" : targetGroup.trim();
		if (!group.isEmpty()) {
			Names.check(group);
		}
		FlowRef moved = new FlowRef(group, ref.name());
		if (moved.equals(ref)) {
			return ref;
		}
		requireFree(moved);
		Files.createDirectories(flowDir(moved).getParent());
		Files.move(flowDir(ref), flowDir(moved));
		audit.append(actor, "move-flow", ref.key() + " -> " + moved.key());
		return moved;
	}

	/**
	 * Copies a flow's versions into a new flow. The source is untouched; the copy keeps
	 * every version package, so the copy has its own history rather than a single version.
	 */
	public FlowRef duplicateFlow(FlowRef ref, String newName, String targetGroup) throws IOException {
		return duplicateFlow(ref, newName, targetGroup, "human");
	}

	public FlowRef duplicateFlow(FlowRef ref, String newName, String targetGroup, String actor)
			throws IOException {
		requireUserFlow(ref);
		Names.check(newName);
		String group = targetGroup == null ? "" : targetGroup.trim();
		if (!group.isEmpty()) {
			Names.check(group);
		}
		FlowRef copy = new FlowRef(group, newName);
		requireFree(copy);
		Path target = flowDir(copy);
		Files.createDirectories(target);
		for (int version : versions(ref)) {
			Files.copy(flowDir(ref).resolve("v" + version + ".flow.zip"),
					target.resolve("v" + version + ".flow.zip"));
		}
		audit.append(actor, "duplicate-flow",
				ref.key() + " -> " + copy.key() + " (" + versions(ref).size() + " versions copied)");
		return copy;
	}

	/**
	 * Deletes a flow's version packages - but only after the human agrees. The library
	 * asks through the supplied consent, so there is no path that deletes without asking.
	 */
	public boolean deleteFlow(FlowRef ref, Consent consent) throws IOException {
		return deleteFlow(ref, consent, "human");
	}

	public boolean deleteFlow(FlowRef ref, Consent consent, String actor) throws IOException {
		requireUserFlow(ref);
		int count = versions(ref).size();
		String question = "delete " + ref.key() + " and its " + count
				+ (count == 1 ? " version?" : " versions?");
		if (!consent.granted(question)) {
			return false;
		}
		deleteRecursively(flowDir(ref));
		audit.append(actor, "delete-flow", ref.key() + " (" + count + " versions removed)");
		return true;
	}

	private static void deleteRecursively(Path dir) throws IOException {
		try (Stream<Path> entries = Files.walk(dir)) {
			entries.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
				try {
					Files.deleteIfExists(path);
				} catch (IOException e) {
					throw new UncheckedIOException(e);
				}
			});
		}
	}

	/** A shipped demo is read-only: every operation names it instead of touching it. */
	private void requireUserFlow(FlowRef ref) {
		if (Files.isDirectory(flowDir(ref))) {
			return;
		}
		if (demos().contains(ref.name())) {
			throw new IllegalArgumentException(
					"the shipped demo " + ref.name() + " is read-only - copy it into a project first");
		}
		throw new IllegalArgumentException("no such flow: " + ref.key());
	}

	private void requireFree(FlowRef ref) {
		if (Files.exists(flowDir(ref))) {
			throw new IllegalArgumentException("a flow named " + ref.key() + " already exists");
		}
	}

	/**
	 * Version bump semantics: a re-confirm whose content hash changed materializes a NEW
	 * immutable version and bumps the document's version number; an unchanged re-confirm is a
	 * no-op. Version 1 is the initial save.
	 */
	public FlowDocument saveVersion(String project, FlowDocument document, RequirementThread thread)
			throws IOException {
		return saveVersion(FlowRef.of(project), document, thread);
	}

	/** The version bump, for a flow in any folder. */
	public FlowDocument saveVersion(FlowRef ref, FlowDocument document, RequirementThread thread)
			throws IOException {
		Path dir = flowDir(ref);
		Files.createDirectories(dir);
		List<Integer> existing = versions(ref);
		if (!existing.isEmpty()) {
			FlowDocument last = openVersion(ref, existing.get(existing.size() - 1));
			if (last.contentHash().equals(document.contentHash())) {
				return document;
			}
		}
		int next = existing.isEmpty() ? 1 : existing.get(existing.size() - 1) + 1;
		FlowDocument versioned = new FlowDocument(document.name(), next, document.nodes(), document.wires(),
				document.seed(), document.provenance(), document.threadId(), document.confirmHistory());
		new FlowStore().save(versioned, thread, dir.resolve("v" + next + ".flow.zip"));
		return versioned;
	}

	public List<Integer> versions(String project) {
		return versions(FlowRef.of(project));
	}

	public List<Integer> versions(FlowRef ref) {
		Path dir = flowDir(ref);
		if (!Files.isDirectory(dir)) {
			return List.of();
		}
		try (Stream<Path> entries = Files.list(dir)) {
			return entries.map(p -> p.getFileName().toString())
					.filter(n -> n.matches("v\\d+\\.flow\\.zip"))
					.map(n -> Integer.parseInt(n.substring(1, n.indexOf('.'))))
					.sorted()
					.toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public FlowDocument openVersion(String project, int version) {
		return openVersion(FlowRef.of(project), version);
	}

	public FlowDocument openVersion(FlowRef ref, int version) {
		return openVersionFlow(ref, version).document();
	}

	public RequirementThread openVersionThread(String project, int version) {
		return openVersionThread(FlowRef.of(project), version);
	}

	public RequirementThread openVersionThread(FlowRef ref, int version) {
		return openVersionFlow(ref, version).thread();
	}

	private FlowStore.LoadedFlow openVersionFlow(FlowRef ref, int version) {
		return new FlowStore().load(flowDir(ref).resolve("v" + version + ".flow.zip"));
	}

	/** Case-insensitive search over demo names, flow names, and thread text. */
	public List<String> search(String query) {
		String q = query.toLowerCase();
		List<String> hits = new ArrayList<>();
		for (String demo : demos()) {
			FlowStore.LoadedFlow loaded = openDemo(demo);
			if (demo.toLowerCase().contains(q) || loaded.thread().toMarkdown().toLowerCase().contains(q)) {
				hits.add("demo:" + demo);
			}
		}
		for (FlowRef ref : flows()) {
			boolean hit = ref.name().toLowerCase().contains(q) || ref.group().toLowerCase().contains(q);
			for (int version : versions(ref)) {
				FlowStore.LoadedFlow loaded = new FlowStore()
						.load(flowDir(ref).resolve("v" + version + ".flow.zip"));
				if (!hit && (loaded.document().name().toLowerCase().contains(q)
						|| loaded.thread().toMarkdown().toLowerCase().contains(q))) {
					hit = true;
				}
			}
			if (hit) {
				hits.add("project:" + ref.key());
			}
		}
		return hits;
	}

	/** The project folder - tests and the packaged smoke assert artifacts against it. */
	public Path projectDir(String project) {
		return flowDir(FlowRef.of(project));
	}

	/** The projects root - the audit and the proposals read it, never write it directly. */
	public Path projectsRoot() {
		return projectsRoot;
	}

	/** Whether the flow's directory exists (flat, grouped, or a folder name). */
	public boolean exists(FlowRef ref) {
		return Files.isDirectory(flowDir(ref));
	}


	private static Path safeChild(Path base, String name) {
		return Names.safeChild(base, name);
	}

	private FlowDocument document(String demo) {
		String json = resource(demo.endsWith(".flow.json") || demo.contains("/")
				? demo : "demo/" + demo + ".flow.json");
		return FlowDocument.fromJson(json);
	}

	private RequirementThread thread(String demo) {
		return RequirementThread.fromMarkdown(resource("demo/" + demo + ".thread.md"));
	}

	private String resource(String name) {
		try (var in = Library.class.getResourceAsStream("/" + name)) {
			if (in == null) {
				throw new IOException("missing classpath resource: " + name);
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
