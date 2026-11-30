package ui.chrome;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * One region's header strip: a colored badge glyph plus the region title, and optionally a
 * right-aligned side note. The badge and background colors come from the sketch - red
 * badges for the agent-chat and research-flows regions, a dark navy bar for the run log.
 */
public class RegionHeader extends JPanel {

	private final JLabel badge = new JLabel();

	private final JLabel title = new JLabel();

	private final JLabel note = new JLabel("");

	private final Color badgeColor;

	private final Color background;

	public RegionHeader(String badgeText, String titleText, Color badgeColor, Color background) {
		this(badgeText, titleText, "", badgeColor, background);
	}

	public RegionHeader(String badgeText, String titleText, String noteText, Color badgeColor,
			Color background) {
		this.badgeColor = badgeColor;
		this.background = background;
		setLayout(new BorderLayout());
		setBackground(background);
		badge.setText(badgeText);
		badge.setForeground(badgeColor);
		badge.setFont(badge.getFont().deriveFont(Font.BOLD, 15f));
		title.setText(titleText);
		title.setForeground(new Color(0xE8E8F0));
		title.setFont(title.getFont().deriveFont(Font.BOLD, 12f));
		note.setText(noteText);
		note.setForeground(new Color(0xC0C0CC));
		JPanel left = new JPanel(new BorderLayout());
		left.setOpaque(false);
		left.add(badge, BorderLayout.WEST);
		left.add(title, BorderLayout.CENTER);
		add(left, BorderLayout.WEST);
		add(note, BorderLayout.EAST);
	}

	public String badgeText() {
		return badge.getText();
	}

	public String titleText() {
		return title.getText();
	}

	public String noteText() {
		return note.getText();
	}

	public Color badgeColor() {
		return badgeColor;
	}

	public Color headerBackground() {
		return background;
	}
}
