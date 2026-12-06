package ui.library;

import java.awt.Color;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * The research-maps card: the "saved canvas views / storyboards" home. Each tile is a
 * saved view; clicking one puts that view back on the canvas. The card says so when
 * nothing is saved yet rather than showing an empty shelf.
 */
public class ResearchMapsCard extends JPanel {

	private final JLabel caption = new JLabel("<html><div style='width:180px'>saved canvas views / storyboards</div></html>");

	{
		// the caption wraps to the card's real width, re-stated on resize
		addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				int wrap = Math.max(110, getWidth() - 16);
				caption.setText("<html><div style='width:" + wrap + "px'>saved canvas views / storyboards</div></html>");
			}
		});
	}

	private final JPanel tileRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));

	private final List<JButton> tileButtons = new ArrayList<>();

	private final JButton save = new JButton("+ save view");

	private java.util.function.Consumer<String> onOpen = name -> {
	};

	private java.util.function.Consumer<String> onSave = name -> {
	};

	public ResearchMapsCard() {
		setLayout(new javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS));
		caption.setForeground(new Color(0x66666E));
		caption.setFont(caption.getFont().deriveFont(Font.PLAIN, 11f));
		caption.setAlignmentX(0f);
		add(caption);
		tileRow.setOpaque(false);
		tileRow.setAlignmentX(0f);
		tileRow.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, 30));
		add(tileRow);
		save.setFont(save.getFont().deriveFont(Font.PLAIN, 10f));
		save.setAlignmentX(0f);
		add(save);
	}

	/** Shows the saved views; the tiles open them. */
	public void show(List<String> names) {
		tileRow.removeAll();
		tileButtons.clear();
		if (names.isEmpty()) {
			JLabel empty = new JLabel("nothing saved yet");
			empty.setForeground(new Color(0x8A8A94));
			empty.setFont(empty.getFont().deriveFont(Font.PLAIN, 10f));
			tileRow.add(empty);
		}
		for (String name : names) {
			JButton button = new JButton(name);
			button.setFont(button.getFont().deriveFont(Font.PLAIN, 10f));
			button.setMargin(new java.awt.Insets(1, 4, 1, 4));
			button.addActionListener(e -> onOpen.accept(name));
			tileButtons.add(button);
			tileRow.add(button);
		}
		tileRow.revalidate();
		tileRow.repaint();
	}

	public void onOpen(java.util.function.Consumer<String> route) {
		this.onOpen = route;
	}

	public void onSave(java.util.function.Consumer<String> route) {
		this.onSave = route;
		save.addActionListener(e -> onSave.accept("save-view"));
	}

	public List<String> tileNames() {
		List<String> names = new ArrayList<>();
		for (JButton button : tileButtons) {
			names.add(button.getText());
		}
		return names;
	}

	public boolean tilesDisabled() {
		return tileButtons.stream().noneMatch(javax.swing.JComponent::isEnabled);
	}

	/** The card's own text, for the render checks. */
	public String rowsText() {
		StringBuilder text = new StringBuilder();
		for (java.awt.Component component : tileRow.getComponents()) {
			text.append(component instanceof JButton button ? button.getText()
					: ((JLabel) component).getText()).append(" ");
		}
		return text.toString().trim();
	}

	public String saveButtonText() {
		return save.getText();
	}
}
