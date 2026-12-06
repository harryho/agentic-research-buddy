package agent;

import core.persist.Library;
import core.persist.Names;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Staged library proposals: the agent never writes the library. Every proposed management
 * operation lands here as a card that names exactly what will change, together with the
 * library digest taken at staging; the human's confirm - the next batch's landing path - is
 * the only thing that moves a file, through the same Library operations the human's own menu
 * uses. A shipped demo is refused at staging, by name, exactly as the human path refuses it.
 */
public class LibraryProposals {

	/** One staged operation: what will change, and the question a delete asks. */
	public record Proposal(String cardId, String op, Map<String, String> args, String summary,
			String question, String digest, List<String> effects) {

		public boolean destructive() {
			return question != null;
		}
	}

	private final Library library;

	private final Map<String, Proposal> staged = new LinkedHashMap<>();

	private long counter;

	public LibraryProposals(Library library) {
		this.library = library;
	}

	/**
	 * Validates the operation against the live library and stages its card. Staging is
	 * read-only: it computes the effects text from the library's own state and snapshots
	 * the digest, but no file moves, nothing is created, nothing is deleted.
	 */
	public synchronized Proposal stage(String op, Map<String, Object> args) {
		String text = String.valueOf(args.getOrDefault("name", ""));
		String refKey = String.valueOf(args.getOrDefault("ref", ""));
		String newName = String.valueOf(args.getOrDefault("newName", ""));
		String targetGroup = String.valueOf(args.getOrDefault("targetGroup", ""));
		Library.FlowRef ref = refKey.isEmpty() || refKey.equals("null") ? null : Library.ref(refKey);
		String summary;
		String question = null;
		List<String> effects = new ArrayList<>();
		switch (op) {
			case "create-project" -> {
				checkName(text, "project name");
				if (library.exists(Library.FlowRef.of(text))) {
					return refuse("the name '" + text + "' is taken");
				}
				summary = "create project '" + text + "'";
				effects.add("library/projects/" + text + " (empty; the first version lands on save)");
			}
			case "rename-flow" -> {
				Library.FlowRef target = requireFlow(ref);
				checkName(newName, "new name");
				if (library.exists(new Library.FlowRef(target.group(), newName))) {
					return refuse("the name '" + newName + "' is taken in '" + target.group() + "'");
				}
				summary = "rename " + target.key() + " -> " + named(newName, target.group())
						+ " (" + versions(target) + " carried)";
				effects.add(path(target) + " -> " + path(new Library.FlowRef(target.group(), newName)));
			}
			case "move-flow" -> {
				Library.FlowRef target = requireFlow(ref);
				if (target.group().equals(targetGroup == null ? "" : targetGroup.trim())) {
					return refuse("the flow is already in '" + target.group() + "'");
				}
				summary = "move " + target.key() + " -> " + named(target.name(), targetGroup)
						+ " (" + versions(target) + " carried)";
				effects.add(path(target) + " -> "
						+ path(new Library.FlowRef(targetGroup == null ? "" : targetGroup.trim(), target.name())));
			}
			case "duplicate-flow" -> {
				Library.FlowRef target = requireFlow(ref);
				checkName(newName, "copy name");
				String group = targetGroup == null || targetGroup.isBlank() ? target.group() : targetGroup.trim();
				if (library.exists(new Library.FlowRef(group, newName))) {
					return refuse("the name '" + newName + "' is taken in '" + group + "'");
				}
				summary = "duplicate " + target.key() + " -> " + named(newName, group)
						+ " (" + versions(target) + " copied; the source untouched)";
				effects.add(path(target) + " -> " + path(new Library.FlowRef(group, newName)));
			}
			case "delete-flow" -> {
				Library.FlowRef target = requireFlow(ref);
				int count = versions(target);
				summary = "delete " + target.key() + " (" + count + " versions)";
				question = "delete " + target.key() + " and its " + count
						+ (count == 1 ? " version?" : " versions?") + " This cannot be undone.";
				effects.add(path(target) + " (removed)");
			}
			case "rename-folder" -> {
				checkName(newName, "new folder name");
				if (!library.groups().contains(text)) {
					return refuse("no folder named '" + text + "'");
				}
				if (library.exists(Library.FlowRef.of(newName))) {
					return refuse("the name '" + newName + "' is taken");
				}
				List<Library.FlowRef> inside = library.flowsIn(text);
				StringBuilder move = new StringBuilder();
				for (Library.FlowRef flow : inside) {
					effects.add(path(flow) + " -> "
							+ path(new Library.FlowRef(newName, flow.name())));
					move.append(flow.name()).append(", ");
				}
				summary = "rename folder '" + text + "' -> '" + newName + "' ("
						+ inside.size() + (inside.size() == 1 ? " flow moves: " : " flows move: ")
						+ move.substring(0, Math.max(0, move.length() - 2)) + ")";
			}
			case "delete-folder" -> {
				if (!library.groups().contains(text)) {
					return refuse("no folder named '" + text + "'");
				}
				List<Library.FlowRef> inside = library.flowsIn(text);
				int versions = 0;
				StringBuilder names = new StringBuilder();
				for (Library.FlowRef flow : inside) {
					effects.add(path(flow) + " (removed)");
					versions += versions(flow);
					names.append(flow.key()).append(", ");
				}
				summary = "delete folder '" + text + "' (" + inside.size() + " flows, "
						+ versions + " versions)";
				question = "delete the folder '" + text + "' and every flow in it ("
						+ names.substring(0, Math.max(0, names.length() - 2)) + ")? This cannot be undone.";
			}
			default -> {
				return refuse("unknown op: " + op + " (create-project, rename-flow, move-flow,"
						+ " duplicate-flow, delete-flow, rename-folder, delete-folder)");
			}
		}
		return stage(new Proposal(nextCardId(), op, stringArgs(args), summary, question,
				library.digest(), effects));
	}

	private Proposal refuse(String reason) {
		throw new IllegalArgumentException(reason);
	}

	private Library.FlowRef requireFlow(Library.FlowRef ref) {
		if (ref == null) {
			throw new IllegalArgumentException("no flow named (the op needs a ref)");
		}
		if (library.exists(ref)) {
			return ref;
		}
		if (library.demos().contains(ref.name())) {
			throw new IllegalArgumentException("the shipped demo " + ref.name()
					+ " is read-only - copy it into a project first");
		}
		throw new IllegalArgumentException("no flow named '" + ref.key() + "'");
	}

	private void checkName(String name, String what) {
		if (name == null || name.isBlank() || "null".equals(name)) {
			throw new IllegalArgumentException("missing " + what);
		}
		Names.check(name);
	}

	private int versions(Library.FlowRef ref) {
		return library.versions(ref).size();
	}

	private static String named(String name, String group) {
		return group == null || group.isBlank() ? name : group + "/" + name;
	}

	private static String path(Library.FlowRef ref) {
		return "library/projects/" + named(ref.name(), ref.group());
	}

	private static Map<String, String> stringArgs(Map<String, Object> args) {
		Map<String, String> out = new LinkedHashMap<>();
		for (Map.Entry<String, Object> entry : args.entrySet()) {
			if (entry.getValue() != null) {
				out.put(entry.getKey(), String.valueOf(entry.getValue()));
			}
		}
		return out;
	}

	public synchronized Proposal stage(Proposal proposal) {
		staged.put(proposal.cardId(), proposal);
		return proposal;
	}

	/**
	 * The human confirm: the card's operation lands through the same Library operations the
	 * human's own menu uses, attributed to the agent. A card whose digest no longer matches
	 * the live library is stale - it stays staged and the refusal names the drift, because
	 * landing it would act on state the human never saw. A delete lands without a second
	 * question: the card printed the destructive question and this confirm is the consent.
	 */
	public synchronized String confirm(String cardId) {
		Proposal card = staged.get(cardId);
		if (card == null) {
			throw new IllegalArgumentException("no such staged card: " + cardId);
		}
		String live = library.digest();
		if (!live.equals(card.digest())) {
			throw new IllegalStateException("staged card " + cardId + " is stale: the library"
					+ " moved since staging - re-stage against the live state (the card was"
					+ " staged against:\n" + card.digest() + "\nthe library is now:\n" + live + ")");
		}
		try {
			String report = land(card);
			staged.remove(cardId);
			return report;
		} catch (IllegalStateException stale) {
			throw stale;
		} catch (Exception failed) {
			staged.remove(cardId);
			throw new IllegalStateException("landing " + cardId + " failed: " + failed.getMessage(),
					failed);
		}
	}

	private String land(Proposal card) throws IOException {
		Map<String, String> args = card.args();
		String name = args.getOrDefault("name", "");
		String newName = args.getOrDefault("newName", "");
		String targetGroup = args.getOrDefault("targetGroup", "");
		String refKey = args.getOrDefault("ref", "");
		Library.FlowRef ref = refKey.isEmpty() || "null".equals(refKey) ? null : Library.ref(refKey);
		switch (card.op()) {
			case "create-project" -> {
				library.createProject(name, "agent");
				return "landed: created project '" + name + "'";
			}
			case "rename-flow" -> {
				Library.FlowRef renamed = library.renameFlow(ref, newName, "agent");
				return "landed: renamed to " + renamed.key();
			}
			case "move-flow" -> {
				Library.FlowRef moved = library.moveFlow(ref, targetGroup, "agent");
				return "landed: moved to " + moved.key();
			}
			case "duplicate-flow" -> {
				Library.FlowRef copy = library.duplicateFlow(ref, newName, targetGroup, "agent");
				return "landed: duplicated to " + copy.key();
			}
			case "delete-flow" -> {
				library.deleteFlow(ref, question -> true, "agent");
				return "landed: deleted " + ref.key();
			}
			case "rename-folder" -> {
				for (Library.FlowRef flow : library.flowsIn(name)) {
					library.moveFlow(flow, newName, "agent");
				}
				removeEmptyFolder(name);
				return "landed: renamed folder '" + name + "' to '" + newName + "'";
			}
			case "delete-folder" -> {
				for (Library.FlowRef flow : library.flowsIn(name)) {
					library.deleteFlow(flow, question -> true, "agent");
				}
				removeEmptyFolder(name);
				return "landed: deleted the folder '" + name + "' and every flow in it";
			}
			default -> throw new IllegalStateException("unknown op: " + card.op());
		}
	}

	/** A folder whose flows moved or went holds nothing; its empty directory is removed. */
	private void removeEmptyFolder(String name) throws IOException {
		try {
			Files.deleteIfExists(Paths.get(String.valueOf(library.projectsRoot()), name));
		} catch (IOException occupied) {
			// a non-empty folder is somebody's content; leave it, never force
		}
	}

	public synchronized Proposal get(String cardId) {
		return staged.get(cardId);
	}

	public synchronized List<String> stagedCards() {
		return new ArrayList<>(staged.keySet());
	}

	public synchronized void discard(String cardId) {
		staged.remove(cardId);
	}

	private String nextCardId() {
		return "lib-" + ++counter;
	}
}
