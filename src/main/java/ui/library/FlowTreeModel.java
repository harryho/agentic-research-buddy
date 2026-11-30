package ui.library;

import core.persist.Library;
import java.util.List;
import java.util.function.Function;
import javax.swing.tree.DefaultMutableTreeNode;

/**
 * The research-flows tree over the real library: demo flows, the user's projects with
 * version counts, per-flow run badges read from the engine's live state, the agent-built
 * attribution from the real audit, and the new-flow chips. Node user objects carry both
 * the display text and a behavior key.
 */
public final class FlowTreeModel {

	/** Display text plus behavior key for one tree node. */
	public record Label(String text, String key) {

		@Override
		public String toString() {
			return text;
		}
	}

	private FlowTreeModel() {
	}

	/** Builds the tree: demos, projects, badges, agent-built line, chips. */
	public static DefaultMutableTreeNode build(Library library, String activeFlow, boolean agentBuilt,
			Function<String, String> runBadge, String filter) {
		DefaultMutableTreeNode root = new DefaultMutableTreeNode(new Label("research flows", "root"));
		DefaultMutableTreeNode demos = new DefaultMutableTreeNode(new Label("Demo flows", "group:demos"));
		for (String demo : library.demos()) {
			String text = demo + ".rmls";
			if (demo.equals(activeFlow)) {
				text = "▸ " + text;
			}
			demos.add(new DefaultMutableTreeNode(new Label(text, "demo:" + demo)));
		}
		root.add(demos);
		DefaultMutableTreeNode projects = new DefaultMutableTreeNode(new Label("My projects", "group:projects"));
		for (String project : library.projects()) {
			if (filter != null && !filter.isBlank()
					&& !project.toLowerCase().contains(filter.toLowerCase())) {
				continue;
			}
			int count = library.versions(project).size();
			String countText = count == 1 ? "1 version" : count + " versions";
			projects.add(new DefaultMutableTreeNode(new Label(project + " (" + countText + ")",
					"project:" + project)));
			String flowText = project + ".rmls";
			String badge = runBadge.apply(project);
			if (badge != null) {
				flowText = flowText + " " + badgeText(badge);
			}
			if (project.equals(activeFlow) && agentBuilt) {
				flowText = "✦ " + flowText + " — built by agent just now";
			} else if (project.equals(activeFlow)) {
				flowText = "▸ " + flowText;
			}
			projects.add(new DefaultMutableTreeNode(new Label(flowText, "flow:" + project)));
			for (int version : library.versions(project)) {
				projects.add(new DefaultMutableTreeNode(new Label("  v" + version,
						"version:" + project + ":" + version)));
			}
		}
		root.add(projects);
		return root;
	}

	private static String badgeText(String badge) {
		return switch (badge) {
			case "running" -> "✓running";
			case "green" -> "✓green";
			case "red" -> "✗red";
			case "stopped" -> "⏹stopped";
			default -> badge;
		};
	}
}
