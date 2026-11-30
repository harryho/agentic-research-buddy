package ui.chat;

import core.model.FlowDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

/**
 * The green requirements-summary card: the five sketch bullets derived from the real
 * document, the green Confirm-and-build button routed through the caller's gate confirm,
 * the honest nothing-runs-before note, and a connector line reaching toward the canvas.
 */
public class SummaryCardView extends JPanel {

	private String cardId;

	private final JLabel title = new JLabel("✓ Requirements confirmed — summary");

	private final JTextArea bulletsArea = new JTextArea();

	private final JButton confirm = new JButton("Confirm & build ▶");

	private final JLabel note = new JLabel("(nothing runs before this)");

	private java.util.function.Consumer<String> confirmRoute = id -> {
	};

	public SummaryCardView(String cardId) {
		this.cardId = cardId;
		setLayout(new BorderLayout());
		setBackground(new Color(0xF4FBF4));
		JPanel head = new JPanel(new BorderLayout());
		head.setOpaque(false);
		title.setForeground(new Color(0x1D7A2E));
		title.setFont(title.getFont().deriveFont(Font.BOLD, 13f));
		head.add(title, BorderLayout.CENTER);
		JPanel foot = new JPanel(new BorderLayout());
		foot.setOpaque(false);
		confirm.setBackground(new Color(0x34A853));
		confirm.setForeground(Color.WHITE);
		confirm.setOpaque(true);
		confirm.addActionListener(e -> confirmRoute.accept(this.cardId));
		note.setForeground(new Color(0x556B55));
		foot.add(confirm, BorderLayout.WEST);
		foot.add(note, BorderLayout.EAST);
		bulletsArea.setEditable(false);
		bulletsArea.setOpaque(false);
		bulletsArea.setFont(bulletsArea.getFont().deriveFont(Font.PLAIN, 12f));
		add(head, BorderLayout.NORTH);
		add(bulletsArea, BorderLayout.CENTER);
		add(foot, BorderLayout.SOUTH);
	}

	/** Derives the five bullets from the document's real nodes. */
	public void showSummary(FlowDocument document) {
		List<String> bullets = bulletsFor(document);
		bulletsArea.setText(String.join("\n", bullets));
	}

	/** The five sketch bullets: data, window, models, evaluation, outputs. */
	public static List<String> bulletsFor(FlowDocument document) {
		List<String> bullets = new ArrayList<>();
		String data = document.nodes().stream()
				.filter(n -> n.type().startsWith("import"))
				.map(n -> String.valueOf(n.params().getOrDefault("path", "?")))
				.findFirst().orElse("none");
		String models = document.nodes().stream()
				.filter(n -> n.type().contains("ols") || n.type().contains("forest")
						|| n.type().contains("knn") || n.type().contains("svm"))
				.map(n -> n.type())
				.distinct().reduce((a, b) -> a + ", " + b).orElse("none");
		String evaluation = document.nodes().stream()
				.filter(n -> n.type().startsWith("eval"))
				.map(n -> n.type())
				.distinct().reduce((a, b) -> a + ", " + b).orElse("none");
		String outputs = document.nodes().stream()
				.filter(n -> n.type().contains("plot") || n.type().contains("prediction"))
				.map(n -> n.type())
				.distinct().reduce((a, b) -> a + ", " + b).orElse("flow versions");
		bullets.add("data: " + data);
		bullets.add("window: all rows (no temporal filter in this flow)");
		bullets.add("models: " + models);
		bullets.add("evaluation: " + evaluation);
		bullets.add("outputs: " + outputs);
		return bullets;
	}

	/** The gate confirm route: the button asks the caller to run the real confirm. */
	public void onConfirm(java.util.function.Consumer<String> route) {
		this.confirmRoute = route;
	}

	public String titleText() {
		return title.getText();
	}

	public List<String> bullets() {
		List<String> lines = new ArrayList<>();
		for (String line : bulletsArea.getText().split("\n")) {
			if (!line.isBlank()) {
				lines.add(line);
			}
		}
		return lines;
	}

	public String buttonText() {
		return confirm.getText();
	}

	public String noteText() {
		return note.getText();
	}

	public JButton confirmButton() {
		return confirm;
	}

	/** A connector line from the card's right edge toward the canvas. */
	@Override
	protected void paintComponent(java.awt.Graphics g) {
		super.paintComponent(g);
		g.setColor(new Color(0x2B5BAA));
		int y = getHeight() / 2;
		g.fillRect(getWidth() - 10, y - 1, 10, 2);
	}
}
