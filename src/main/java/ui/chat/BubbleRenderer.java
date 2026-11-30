package ui.chat;

import java.awt.Color;
import java.awt.Component;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;
import ui.AgentChatPanel.Message;

/**
 * Chat bubbles: grey "You:" bubbles, light-blue "Agent:" bubbles - rounded, multi-line,
 * left color-coded by author, exactly the sketch's visual language.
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

	@Override
	public java.awt.Dimension getPreferredSize() {
		if (value == null) {
			return new java.awt.Dimension(380, 34);
		}
		java.awt.FontMetrics metrics = getFontMetrics(
				getFont().deriveFont(java.awt.Font.BOLD, 11f));
		int wrapWidth = 340;
		int lines = Math.max(1, (int) Math.ceil(
				(double) metrics.stringWidth(value.text()) / wrapWidth));
		return new java.awt.Dimension(380, lines * (metrics.getHeight() + 3) + 18);
	}

	@Override
	public Component getListCellRendererComponent(JList<? extends Message> list, Message value,
			int index, boolean selected, boolean focused) {
		this.value = value;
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
		Color bubble = bubbleColor(value.author());
		gfx.setColor(bubble);
		int width = Math.min(getWidth() - 16, 360);
		int height = getHeight() - 8;
		gfx.fillRoundRect(8, 4, width, height, 14, 14);
		gfx.setColor(new Color(0x33333C));
		gfx.setFont(gfx.getFont().deriveFont(java.awt.Font.BOLD, 11f));
		FontMetrics metrics = gfx.getFontMetrics();
		int y = 4 + metrics.getAscent();
		gfx.drawString(prefix(value.author()) + " " + value.text().replace("\n", "  "), 18, y);
	}
}
