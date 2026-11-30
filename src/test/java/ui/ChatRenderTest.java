package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ui.chat.BubbleRenderer;
import ui.chat.SummaryCardView;

/**
 * The chat reads like the sketch: grey You bubbles and light-blue Agent bubbles, the green
 * requirements-summary card wired to the real gate confirm, and the input with its
 * placeholder and green send dot.
 */
class ChatRenderTest {


	private final EdtWatch edtWatch = new EdtWatch();

	@org.junit.jupiter.api.AfterEach
	void theEventThreadStayedClean() {
		edtWatch.assertClean();
		edtWatch.close();
	}

	@Test
	void bubblesColorAndPrefixByAuthor() {
		assertEquals(new java.awt.Color(0xE4E4E9), BubbleRenderer.bubbleColor("user"));
		assertEquals(new java.awt.Color(0xD6E9FF), BubbleRenderer.bubbleColor("agent"));
		assertEquals("You:", BubbleRenderer.prefix("user"));
		assertEquals("Agent:", BubbleRenderer.prefix("agent"));
	}

	@Test
	void bubblesPaintRoundedAndColored() throws Exception {
		AgentChatPanel chat = new AgentChatPanel();
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			chat.model().addMessage("user", "two lines\nof question");
			chat.model().addMessage("agent", "a longer agent reply\nthat wraps over lines");
		});
		javax.swing.SwingUtilities.invokeAndWait(() -> {
		});
		javax.swing.JFrame host = new javax.swing.JFrame();
		host.getContentPane().add(chat);
		host.setUndecorated(true);
		host.setSize(420, 220);
		host.setVisible(true);
		BufferedImage shot = new BufferedImage(420, 220, BufferedImage.TYPE_INT_RGB);
		chat.paint(shot.getGraphics());
		int grey = 0;
		int blue = 0;
		for (int y = 0; y < 220; y++) {
			for (int x = 0; x < 420; x++) {
				int rgb = shot.getRGB(x, y) & 0xFFFFFF;
				int r = rgb >> 16;
				int g = (rgb >> 8) & 0xFF;
				int b = rgb & 0xFF;
				if (Math.abs(r - 0xE4) < 12 && Math.abs(g - 0xE4) < 12 && Math.abs(b - 0xE9) < 12) {
					grey++;
				}
				if (b > 200 && r < 235 && g > 200 && b - r > 12) {
					blue++;
				}
			}
		}
		assertTrue(grey > 200, "the You bubble paints grey, found " + grey);
		host.dispose();
		assertTrue(blue > 200, "the Agent bubble paints light blue, found " + blue
				+ "; list bounds=" + chat.listBoundsForProbe()
				+ " sample(30,20)=" + Integer.toHexString(shot.getRGB(30, 20))
				+ " sample(30,70)=" + Integer.toHexString(shot.getRGB(30, 70)));
	}

	@Test
	void summaryCardCarriesTheFiveBulletsAndWiresTheGateConfirm() throws Exception {
		core.model.FlowDocument doc = new core.model.FlowDocument("gradrate", 1,
				List.of(
						new core.model.Node("import-1", "import-csv", Map.of("path", "data/GradRate.csv")),
						new core.model.Node("clean-1", "clean-drop-missing", Map.of("mode", "fill")),
						new core.model.Node("rf-1", "random-forest",
								Map.of("target", "gradrate", "features", "budget,enrol,staff")),
						new core.model.Node("eval-1", "eval-regression",
								Map.of("actual", "gradrate", "predicted", "predicted")),
						new core.model.Node("plot-1", "residuals-plot",
								Map.of("actual", "gradrate", "predicted", "predicted"))),
				List.of(), 3L, new core.model.Provenance("hand-built", "harry", "2026-11-24T09:00:00Z"),
				"thread-1", List.of());
		SummaryCardView card = new SummaryCardView("card-1");
		card.showSummary(doc);
		assertEquals("✓ Requirements confirmed — summary", card.titleText());
		List<String> bullets = card.bullets();
		assertEquals(5, bullets.size());
		assertTrue(bullets.get(0).startsWith("data:") && bullets.get(0).contains("GradRate"),
				"the data bullet names the dataset: " + bullets.get(0));
		assertTrue(bullets.get(1).startsWith("window:"), "the window bullet exists");
		assertTrue(bullets.get(2).startsWith("models:") && bullets.get(2).contains("random-forest"),
				"the models bullet names the model: " + bullets.get(2));
		assertTrue(bullets.get(3).startsWith("evaluation:") && bullets.get(3).contains("eval-regression"),
				"the evaluation bullet names the eval: " + bullets.get(3));
		assertTrue(bullets.get(4).startsWith("outputs:"), "the outputs bullet exists");
		assertEquals("Confirm & build ▶", card.buttonText());
		assertEquals("(nothing runs before this)", card.noteText());

		String[] confirmed = new String[1];
		card.onConfirm(cardId -> confirmed[0] = cardId);
		javax.swing.SwingUtilities.invokeAndWait(() -> card.confirmButton().doClick());
		assertEquals("card-1", confirmed[0], "the green button routes to the gate confirm");

		javax.swing.JFrame cardHost = new javax.swing.JFrame();
		cardHost.getContentPane().add(card);
		cardHost.setUndecorated(true);
		cardHost.setSize(340, 200);
		cardHost.setVisible(true);
		BufferedImage shot = new BufferedImage(340, 200, BufferedImage.TYPE_INT_RGB);
		card.paint(shot.getGraphics());
		// the button's green, painted alone so the check is deterministic
		javax.swing.JButton confirm = card.confirmButton();
		BufferedImage buttonShot = new BufferedImage(160, 40, BufferedImage.TYPE_INT_RGB);
		confirm.setSize(160, 40);
		confirm.paint(buttonShot.getGraphics());
		int green = 0;
		int connector = 0;
		for (int y = 0; y < 40; y++) {
			for (int x = 0; x < 160; x++) {
				int rgb = buttonShot.getRGB(x, y) & 0xFFFFFF;
				int r = rgb >> 16;
				int g = (rgb >> 8) & 0xFF;
				int b = rgb & 0xFF;
				if (g > 130 && g - r > 40 && g - b > 40) {
					green++;
				}
			}
		}
		for (int y = 0; y < 200; y++) {
			for (int x = 320; x < 340; x++) {
				int rgb = shot.getRGB(x, y) & 0xFFFFFF;
				if (((rgb >> 16) < 120) && (rgb & 0xFF) < 120) {
					connector++;
				}
			}
		}
		cardHost.dispose();
		assertTrue(green > 150, "the confirm button paints green, found " + green
				+ "; button bounds=" + card.confirmButton().getBounds()
				+ " sample=" + Integer.toHexString(
						shot.getRGB(Math.max(0, card.confirmButton().getX() + 10),
								Math.max(0, card.confirmButton().getY() + 12))));
		assertTrue(connector > 5, "a connector line reaches toward the canvas, found " + connector);
	}

	@Test
	void inputHasTheSketchPlaceholderAndGreenSendDot() {
		AgentChatPanel chat = new AgentChatPanel();
		assertEquals("Message the agent…", chat.getPlaceholder());
		java.awt.Color send = chat.sendColor();
		assertTrue(send.getGreen() > 130 && send.getRed() < 110 && send.getBlue() < 130,
				"the send dot is green: " + send);
	}
}
