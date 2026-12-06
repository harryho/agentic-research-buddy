package ui.library;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * The selected-flow panel: the flow's name, version, attribution and last-run state on one
 * line, then the run/stop/export/history link row, the requirement-thread link, and the
 * management links (rename, move, duplicate, delete). The links route through the
 * caller's actions - nothing here invents behavior.
 */
public class SelectedFlowPanel extends JPanel {

	private final JLabel headline = new JLabel(" ");

	private final JPanel links = new JPanel();
	private final JPanel primaryLinks = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));
	private final JPanel threadRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));
	private final JPanel manageRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));

	private String headlineText = "select a flow to see its live state";

	private final JButton run = new JButton("run");

	private final JButton stop = new JButton("stop");

	private final JButton export = new JButton("export");

	private final JButton history = new JButton("history");

	private final JButton thread = new JButton("open requirement thread");

	private final JButton rename = new JButton("rename");

	private final JButton move = new JButton("move");

	private final JButton duplicate = new JButton("duplicate");

	private final JButton remove = new JButton("delete");

	private final java.util.function.Consumer<String>[] routes = new java.util.function.Consumer[9];

	public SelectedFlowPanel() {
		setLayout(new BorderLayout());
		reflowHeadline(getWidth() > 40 ? getWidth() - 16 : 190);
		headline.setFont(headline.getFont().deriveFont(Font.BOLD, 11f));
		headline.setForeground(new Color(0x2A2A32));
		headline.setVerticalAlignment(javax.swing.SwingConstants.TOP);
		add(headline, BorderLayout.CENTER);
		// the headline wraps to whatever width the column actually is - the old fixed wrap
		// width clipped at narrow sizes and wasted space at wide ones
		addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				reflowHeadline(getWidth() > 40 ? getWidth() - 16 : 190);
			}
		});
		links.setLayout(new javax.swing.BoxLayout(links, javax.swing.BoxLayout.Y_AXIS));
		JButton[] buttons = { run, stop, export, history };
		for (JButton button : buttons) {
			styleLink(button);
			primaryLinks.add(button);
		}
		styleLink(thread);
		threadRow.add(thread);
		JButton[] management = { rename, move, duplicate, remove };
		for (JButton button : management) {
			styleLink(button);
			manageRow.add(button);
		}
		links.add(primaryLinks);
		links.add(threadRow);
		links.add(manageRow);
		// each row stretches to the column's width so its FlowLayout wraps the links
		// instead of running them off the edge at narrow sizes
		java.awt.Dimension stretch = new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE);
		primaryLinks.setMaximumSize(stretch);
		threadRow.setMaximumSize(stretch);
		manageRow.setMaximumSize(stretch);
		links.setMaximumSize(stretch);
		add(links, BorderLayout.SOUTH);
		// cold start: nothing is selected yet, so the links wait for a real selection -
		// disabled here, after the rows exist (disabling before the buttons were added
		// left them live, and a click with no selection crashed the route with an empty name)
		setLinksEnabled(false);
	}

	/** Re-wraps the headline to the given wrap width. */
	public void reflowHeadline(int wrapWidth) {
		int wrap = Math.max(110, wrapWidth);
		headline.setText("<html><div style='width:" + wrap + "px'>" + headlineText + "</div></html>");
	}

	private void styleLink(JButton button) {
		button.setBorderPainted(false);
		button.setContentAreaFilled(false);
		button.setForeground(new Color(0x2B5BAA));
		button.setFont(button.getFont().deriveFont(Font.PLAIN, 11f));
	}

	private void setLinksEnabled(boolean enabled) {
		for (java.awt.Component component : primaryLinks.getComponents()) {
			component.setEnabled(enabled);
		}
		for (java.awt.Component component : threadRow.getComponents()) {
			component.setEnabled(enabled);
		}
		for (java.awt.Component component : manageRow.getComponents()) {
			component.setEnabled(enabled);
		}
	}

	private String flowKey = "";

	/**
	 * The headline line: name, version, attribution, run state. The key names the flow in
	 * the library ("folder/flow" or "flow"); the headline shows the flow's own name.
	 */
	public void show(String flowKey, int version, String attribution, String runState) {
		this.flowKey = flowKey;
		String name = flowKey.contains("/") ? flowKey.substring(flowKey.lastIndexOf('/') + 1) : flowKey;
		String state = runState == null ? "not run" : "last run " + runState;
		setLinksEnabled(true);
		headlineText = name + ".rmls / v" + version + " · " + attribution + " · " + state;
		reflowHeadline(getWidth() > 40 ? getWidth() - 16 : 190);
	}

	public void onRun(java.util.function.Consumer<String> route) {
		routes[0] = route;
		run.addActionListener(e -> fire(0));
	}

	public void onStop(java.util.function.Consumer<String> route) {
		routes[1] = route;
		stop.addActionListener(e -> fire(1));
	}

	public void onExport(java.util.function.Consumer<String> route) {
		routes[2] = route;
		export.addActionListener(e -> fire(2));
	}

	public void onHistory(java.util.function.Consumer<String> route) {
		routes[3] = route;
		history.addActionListener(e -> fire(3));
	}

	public void onThread(java.util.function.Consumer<String> route) {
		routes[4] = route;
		thread.addActionListener(e -> fire(4));
	}

	public void onRename(java.util.function.Consumer<String> route) {
		routes[5] = route;
		rename.addActionListener(e -> fire(5));
	}

	public void onMove(java.util.function.Consumer<String> route) {
		routes[6] = route;
		move.addActionListener(e -> fire(6));
	}

	public void onDuplicate(java.util.function.Consumer<String> route) {
		routes[7] = route;
		duplicate.addActionListener(e -> fire(7));
	}

	public void onDelete(java.util.function.Consumer<String> route) {
		routes[8] = route;
		remove.addActionListener(e -> fire(8));
	}

	private void fire(int index) {
		String flow = flowKey;
		if (flow == null || flow.isBlank()) {
			return;
		}
		java.util.function.Consumer<String> route = routes[index];
		if (route != null) {
			route.accept(flow);
		}
	}

	public String headline() {
		return headline.getText();
	}

	public List<String> linkTexts() {
		return List.of(run.getText(), stop.getText(), export.getText(), history.getText());
	}

	public List<String> managementLinkTexts() {
		return List.of(rename.getText(), move.getText(), duplicate.getText(), remove.getText());
	}

	public List<JButton> managementButtons() {
		return List.of(rename, move, duplicate, remove);
	}

	public String threadLinkText() {
		return thread.getText();
	}

	public JButton runButton() {
		return run;
	}

	public JButton threadButton() {
		return thread;
	}
}
