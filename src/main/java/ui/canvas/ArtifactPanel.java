package ui.canvas;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

/**
 * An in-canvas artifact panel: a blue title bar over real run output - either the
 * residuals plot png or the model summary metrics in monospace with a note line.
 */
public class ArtifactPanel extends JPanel {

	private static final Color TITLE_BAR = new Color(0x2B5BAA);

	private final String title;

	private final ImageIcon plot;

	private final List<String> summaryRows;

	private final String note;

	private ArtifactPanel(String title, ImageIcon plot, List<String> summaryRows, String note) {
		this.title = title;
		this.plot = plot;
		this.summaryRows = summaryRows;
		this.note = note;
		setLayout(new BorderLayout());
		if (plot != null) {
			// the plot scales to the panel: the real artifact image, fit to the visible box
			add(new javax.swing.JComponent() {
				@Override
				protected void paintComponent(java.awt.Graphics g) {
					super.paintComponent(g);
					if (plot != null && plot.getIconWidth() > 0) {
						java.awt.Image image = plot.getImage();
						int w = getWidth();
						int h = getHeight();
						double scale = Math.min((double) w / plot.getIconWidth(),
								(double) h / plot.getIconHeight());
						int dw = (int) (plot.getIconWidth() * scale);
						int dh = (int) (plot.getIconHeight() * scale);
						g.drawImage(image, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
					}
				}
			}, BorderLayout.CENTER);
		} else {
			JTextArea body = new JTextArea(String.join("\n", summaryRows) + "\n\n" + note);
			body.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
			body.setEditable(false);
			body.setBackground(new Color(0xFAFAF8));
			add(body, BorderLayout.CENTER);
		}
	}

	/** Wraps a real plot artifact. */
	public static ArtifactPanel plot(Path png, String title) {
		return new ArtifactPanel(title, new ImageIcon(png.toString()), List.of(), "");
	}

	/** Wraps real summary rows plus a note line. */
	public static ArtifactPanel metrics(List<String> rows, String note, String title) {
		return new ArtifactPanel(title, null, List.copyOf(rows), note);
	}

	/** The eval metrics csv as panel rows. */
	public static List<String> metricRows(Path csv) {
		List<String> rows = new ArrayList<>();
		try {
			List<String> lines = Files.readAllLines(csv);
			for (int i = 1; i < lines.size(); i++) {
				String[] parts = lines.get(i).split(",");
				if (parts.length >= 2) {
					rows.add(unquote(parts[0]) + " = " + unquote(parts[1]));
				}
			}
			if (rows.isEmpty()) {
				rows.add("(no metric rows)");
			}
		} catch (Exception e) {
			rows.add("(metrics unavailable)");
		}
		return rows;
	}

	private static String unquote(String cell) {
		String value = cell.trim();
		if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
			value = value.substring(1, value.length() - 1);
		}
		return value;
	}

	/** The blue title bar and its text, painted directly so it renders the same everywhere. */
	@Override
	protected void paintComponent(java.awt.Graphics g) {
		super.paintComponent(g);
		g.setColor(TITLE_BAR);
		g.fillRect(0, 0, getWidth(), 28);
		g.setColor(Color.WHITE);
		g.setFont(g.getFont().deriveFont(Font.BOLD, 12f));
		g.drawString(title, 8, 19);
	}

	public String titleText() {
		return title;
	}

	public ImageIcon plotImage() {
		return plot;
	}

	public List<String> summaryRows() {
		return summaryRows;
	}

	public String noteText() {
		return note;
	}
}
