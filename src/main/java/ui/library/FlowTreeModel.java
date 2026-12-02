package ui.library;

import core.persist.Library;
import core.persist.Library.FlowRef;
import java.util.List;
import java.util.function.Function;
import javax.swing.tree.DefaultMutableTreeNode;

/**
 * The research-flows tree over the real library: demo flows, the user's folders holding
 * their flows, the flows that belong to no folder, per-flow run badges read from the
 * engine's live state, the agent-built attribution from the real audit, and the new-flow
 * chips. Node user objects carry both the display text and a behavior key.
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

	/** Builds the tree: demos, folders, flows, badges, agent-built line, chips. */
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
		for (String group : library.groups()) {
			List<FlowRef> flows = library.flowsIn(group);
			if (hidden(flows, filter)) {
				continue;
			}
			String countText = flows.size() == 1 ? "1 flow" : flows.size() + " flows";
			DefaultMutableTreeNode groupNode = new DefaultMutableTreeNode(
					new Label(group + " (" + countText + ")", "folder:" + group));
			projects.add(groupNode);
			for (FlowRef flow : flows) {
				groupNode.add(flowNode(library, flow, activeFlow, agentBuilt, runBadge));
			}
		}
		for (FlowRef flow : library.flowsIn("")) {
			if (hidden(List.of(flow), filter)) {
				continue;
			}
			projects.add(flowNode(library, flow, activeFlow, agentBuilt, runBadge));
		}
		root.add(projects);
		return root;
	}

	private static DefaultMutableTreeNode flowNode(Library library, FlowRef flow, String activeFlow,
			boolean agentBuilt, Function<String, String> runBadge) {
		String text = flow.name() + ".rmls";
		String badge = runBadge.apply(flow.key());
		if (badge != null) {
			text = text + " " + badgeText(badge);
		}
		if (matches(flow, activeFlow) && agentBuilt) {
			text = "✦ " + text + " — built by agent just now";
		} else if (matches(flow, activeFlow)) {
			text = "▸ " + text;
		}
		DefaultMutableTreeNode node = new DefaultMutableTreeNode(new Label(text, "flow:" + flow.key()));
		for (int version : library.versions(flow)) {
			node.add(new DefaultMutableTreeNode(new Label("  v" + version,
					"version:" + flow.key() + ":" + version)));
		}
		return node;
	}

	/** The active flow is named either by its key ("folder/flow") or by its plain name. */
	private static boolean matches(FlowRef flow, String activeFlow) {
		return activeFlow != null && (flow.key().equals(activeFlow) || flow.name().equals(activeFlow));
	}

	/** A filter that names neither the folder nor the flow hides the whole branch. */
	private static boolean hidden(List<FlowRef> flows, String filter) {
		if (filter == null || filter.isBlank()) {
			return false;
		}
		String q = filter.toLowerCase();
		return flows.stream().noneMatch(f -> f.name().toLowerCase().contains(q)
				|| f.group().toLowerCase().contains(q));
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
