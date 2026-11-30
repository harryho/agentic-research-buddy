package ui.library;

import java.awt.Color;
import java.awt.Font;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * The research-maps card: the "saved canvas views / storyboards" home. The tiles are
 * disabled placeholders - the capability does not exist yet, and the card says so by
 * being inert rather than pretend.
 */
public class ResearchMapsCard extends JPanel {

	private static final List<String> TILES = List.of("map-grad-2024", "map-audit-flow");

	private final List<JButton> tileButtons = new java.util.ArrayList<>();

	public ResearchMapsCard() {
		setLayout(new javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS));
		JLabel caption = new JLabel("<html><div style='width:180px'>saved canvas views / storyboards</div></html>");
		caption.setForeground(new Color(0x66666E));
		caption.setFont(caption.getFont().deriveFont(Font.PLAIN, 11f));
		caption.setAlignmentX(0f);
		add(caption);
		javax.swing.JPanel tileRow = new javax.swing.JPanel(
				new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));
		tileRow.setOpaque(false);
		tileRow.setAlignmentX(0f);
		for (String tile : TILES) {
			JButton button = new JButton(tile);
			button.setEnabled(false);
			button.setBackground(new Color(0xD8D8DE));
			tileButtons.add(button);
			tileRow.add(button);
		}
		add(tileRow);
	}

	public List<String> tileNames() {
		return TILES;
	}

	public boolean tilesDisabled() {
		return tileButtons.stream().noneMatch(javax.swing.JComponent::isEnabled);
	}
}
