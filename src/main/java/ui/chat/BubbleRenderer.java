package ui.chat;

import java.awt.Color;
import java.awt.Component;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;
import ui.AgentChatPanel.Message;

/**
 * Chat bubbles: grey "You:" bubbles, light-blue "Agent:" bubbles - rounded, word-wrapped to
 * the bubble's actual width, taller when the column is narrower, left color-coded by author,
 * exactly the sketch's visual language.
 */
public class BubbleRenderer extends JPanel implements ListCellRenderer<Message> {

	public static Color bubbleColor(String author) {
		return switch (author) {
			case "user" -> new Color(0xE4E4E9);
			case "agent" -> new Color(0xD6E9FF);
			default -> new Color(0xF2F2E9);
		};
	}

	public static String prefix(String author) {
		return switch (author) {
			case "user" -> "You:";
			case "agent" -> "Agent:";
			default -> "Studio:";
		};
	}

	private Message value;

	private int listWidth = 380;

	@Override
	public java.awt.Dimension getPreferredSize() {
		if (value == null) {
			return new java.awt.Dimension(380, 34);
		}
		FontMetrics metrics = getFontMetrics(getFont().deriveFont(java.awt.Font.BOLD, 11f));
		// the height is wrapped one margin narrower than the paint uses, so a stale layout
		// can only over-allocate the bubble, never clip the text under the next cell; the
		// preferred WIDTH stays tiny so the list always takes the viewport's own width -
		// a cell that claims the column's width makes the list outgrow it and clip mid-word
		int inner = Math.max(80, listWidth - 56);
		List<String> lines = wrapLines(prefix(value.author()) + " " + value.text(), inner, metrics);
		return new java.awt.Dimension(60, lines.size() * (metrics.getHeight() + 3) + 18);
	}

	@Override
	public Component getListCellRendererComponent(JList<? extends Message> list, Message value,
			int index, boolean selected, boolean focused) {
		this.value = value;
		if (list.getWidth() > 40) {
			this.listWidth = list.getWidth();
		}
		setToolTipText(value.text());
		return this;
	}

	@Override
	protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		if (value == null) {
			return;
		}
		Graphics2D gfx = (Graphics2D) g;
		gfx.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
				java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
		gfx.setColor(bubbleColor(value.author()));
		int width = getWidth() - 16;
		int height = getHeight() - 8;
		gfx.fillRoundRect(8, 4, width, height, 14, 14);
		gfx.setColor(new Color(0x33333C));
		gfx.setFont(gfx.getFont().deriveFont(java.awt.Font.BOLD, 11f));
		FontMetrics metrics = gfx.getFontMetrics();
		int inner = Math.max(80, width - 40);
		List<String> lines = wrapLines(prefix(value.author()) + " " + value.text(), inner, metrics);
		int y = 4 + metrics.getAscent();
		for (String line : lines) {
			gfx.drawString(line, 20, y);
			y += metrics.getHeight() + 3;
		}
	}

	/**
	 * Word-wraps one paragraph into lines that each fit the width; a forced newline breaks,
	 * and a word wider than the whole line is broken at the last character that fits.
	 */
	public static List<String> wrapLines(String text, int width, FontMetrics metrics) {
		List<String> lines = new ArrayList<>();
		for (String paragraph : text.split("\n", -1)) {
			String line = "";
			for (String word : paragraph.split(" ", -1)) {
				String candidate = line.isEmpty() ? word : line + " " + word;
				if (metrics.stringWidth(candidate) <= width) {
					line = candidate;
					continue;
				}
				if (!line.isEmpty()) {
					lines.add(line);
					line = "";
				}
				while (metrics.stringWidth(word) > width && word.length() > 1) {
					int cut = word.length() - 1;
					while (cut > 1 && metrics.stringWidth(word.substring(0, cut)) > width) {
						cut--;
					}
					lines.add(word.substring(0, cut));
					word = word.substring(cut);
				}
				line = word;
			}
			lines.add(line);
		}
		return lines;
	}
}
