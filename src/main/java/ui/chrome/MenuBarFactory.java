package ui.chrome;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;

/**
 * The application menu bar: the eight sketch menus in sketch order. Menu items route
 * through the route table; an id without a route means the capability does not exist yet,
 * and the item ships disabled with an honest tooltip - never a dead listener.
 */
public class MenuBarFactory {

	private MenuBarFactory() {
	}

	public static JMenuBar create(Function<String, Runnable> routes) {
		Map<String, String[]> structure = new LinkedHashMap<>();
		structure.put("File", new String[] { "workspace.open", "workspace.import", null, "workspace.exit" });
		structure.put("Edit", new String[] { "edit.undo", "edit.redo", "edit.selectedNode" });
		structure.put("View", new String[] { "view.resetLayout", "view.zoomIn", "view.zoomOut" });
		structure.put("Agent", new String[] { "agent.modelSetup", "agent.clearChat", null,
				"agent.attachDataset", "agent.attachFlow", "agent.explainNode" });
		structure.put("Run", new String[] { "run.confirmBuild", "run.materialize", "run.confirmRun",
				"run.start", "run.stop" });
		structure.put("Tools", new String[] { "tools.exportLog", "tools.openArtifacts" });
		structure.put("Windows", new String[] { "window.focusChat", "window.focusCanvas",
				"window.focusLog", "window.focusLibrary" });
		structure.put("Help", new String[] { "help.about" });

		Map<String, String> labels = new LinkedHashMap<>();
		labels.put("workspace.open", "open workspace…");
		labels.put("workspace.import", "import legacy flow…");
		labels.put("workspace.exit", "exit");
		labels.put("edit.undo", "undo");
		labels.put("edit.redo", "redo");
		labels.put("edit.selectedNode", "edit selected node");
		labels.put("view.resetLayout", "reset layout");
		labels.put("view.zoomIn", "zoom in");
		labels.put("view.zoomOut", "zoom out");
		labels.put("agent.modelSetup", "model setup…");
		labels.put("agent.clearChat", "clear chat");
		labels.put("agent.attachDataset", "attach dataset…");
		labels.put("agent.attachFlow", "attach flow…");
		labels.put("agent.explainNode", "explain selected node");
		labels.put("run.confirmBuild", "confirm build");
		labels.put("run.materialize", "materialize");
		labels.put("run.confirmRun", "confirm run");
		labels.put("run.start", "start run");
		labels.put("run.stop", "stop");
		labels.put("tools.exportLog", "export run log…");
		labels.put("tools.openArtifacts", "open artifacts folder");
		labels.put("window.focusChat", "focus chat");
		labels.put("window.focusCanvas", "focus canvas");
		labels.put("window.focusLog", "focus log");
		labels.put("window.focusLibrary", "focus library");
		labels.put("help.about", "about");

		JMenuBar bar = new JMenuBar();
		for (Map.Entry<String, String[]> menuEntry : structure.entrySet()) {
			JMenu menu = new JMenu(menuEntry.getKey());
			for (String id : menuEntry.getValue()) {
				if (id == null) {
					menu.addSeparator();
					continue;
				}
				JMenuItem item = new JMenuItem(labels.get(id));
				Runnable route = routes.apply(id);
				if (route == null) {
					item.setEnabled(false);
					item.setToolTipText("lands in a later round of this milestone");
				} else {
					item.addActionListener(e -> route.run());
				}
				menu.add(item);
			}
			bar.add(menu);
		}
		return bar;
	}
}
