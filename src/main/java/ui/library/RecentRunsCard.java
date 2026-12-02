package ui.library;

import java.awt.Color;
import java.awt.Font;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * The recently-run list: the workspace's last runs, newest first, each naming the flow it
 * belongs to and how it ended. The rows come from the run archives - the record of truth -
 * not from anything the panel remembers.
 */
public class RecentRunsCard extends JPanel {

	private final JLabel headline = new JLabel("recently run");

	private final JLabel rows = new JLabel(" ");

	public RecentRunsCard() {
		setLayout(new javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS));
		headline.setFont(headline.getFont().deriveFont(Font.BOLD, 11f));
		headline.setForeground(new Color(0x2A2A32));
		rows.setFont(rows.getFont().deriveFont(Font.PLAIN, 10f));
		rows.setForeground(new Color(0x4A4A54));
		add(headline);
		add(rows);
	}

	/** Shows the given runs, newest first; an empty list says so. */
	public void show(List<core.persist.Library.RecentRun> runs) {
		if (runs.isEmpty()) {
			rows.setText("nothing has run yet");
			return;
		}
		StringBuilder text = new StringBuilder("<html>");
		for (core.persist.Library.RecentRun run : runs) {
			text.append(run.flow()).append(" · ").append(run.state()).append("<br>");
		}
		text.append("</html>");
		rows.setText(text.toString());
	}

	public String headline() {
		return headline.getText();
	}

	public String rowsText() {
		return rows.getText();
	}
}
