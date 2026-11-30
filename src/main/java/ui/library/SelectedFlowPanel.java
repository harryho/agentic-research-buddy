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
 * line, then the run/stop/export/history link row and the requirement-thread link. The
 * links route through the caller's actions - nothing here invents behavior.
 */
public class SelectedFlowPanel extends JPanel {

	private final JLabel headline = new JLabel(" ");

	private final JPanel links = new JPanel();
	private final JPanel primaryLinks = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));
	private final JPanel threadRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));

	private final JButton run = new JButton("run");

	private final JButton stop = new JButton("stop");

	private final JButton export = new JButton("export");

	private final JButton history = new JButton("history");

	private final JButton thread = new JButton("open requirement thread");

	private final java.util.function.Consumer<String>[] routes = new java.util.function.Consumer[5];

	public SelectedFlowPanel() {
		setLayout(new BorderLayout());
		headline.setText("<html><div style='width:190px'>select a flow to see its live state</div></html>");
		headline.setFont(headline.getFont().deriveFont(Font.BOLD, 11f));
		headline.setForeground(new Color(0x2A2A32));
		add(headline, BorderLayout.CENTER);
		// cold start: nothing is selected yet, so the links wait for a real selection
		setLinksEnabled(false);
		links.setLayout(new javax.swing.BoxLayout(links, javax.swing.BoxLayout.Y_AXIS));
		JButton[] buttons = { run, stop, export, history };
		for (JButton button : buttons) {
			styleLink(button);
			primaryLinks.add(button);
		}
		styleLink(thread);
		threadRow.add(thread);
		links.add(primaryLinks);
		links.add(threadRow);
		add(links, BorderLayout.SOUTH);
	}

	private void styleLink(JButton button) {
		button.setBorderPainted(false);
		button.setContentAreaFilled(false);
		button.setForeground(new Color(0x2B5BAA));
		button.setFont(button.getFont().deriveFont(Font.PLAIN, 11f));
	}

	/** The headline line: name, version, attribution, run state. */
	private void setLinksEnabled(boolean enabled) {
		for (java.awt.Component component : primaryLinks.getComponents()) {
			component.setEnabled(enabled);
		}
		for (java.awt.Component component : threadRow.getComponents()) {
			component.setEnabled(enabled);
		}
	}

	private String flowName = "";

	public void show(String flowName, int version, String attribution, String runState) {
		this.flowName = flowName;
		String state = runState == null ? "not run" : "last run " + runState;
		setLinksEnabled(true);
		headline.setText("<html><div style='width:190px'>" + flowName + ".rmls / v" + version
				+ " · " + attribution + " · " + state + "</div></html>");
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

	private void fire(int index) {
		String flow = flowName;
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
