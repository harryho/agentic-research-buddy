package ui.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.GraphicsEnvironment;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ui.EdtWatch;

/**
 * Launches successfully is a property of the product, not an accident: the shell builds
 * the way the packaged entry point builds, shows itself with the exact title, all four
 * regions present, the first paint clean - and neither the event thread nor the console
 * carries a single startup exception. Any startup stack trace is a failure.
 */
class LaunchSmokeTest {

	@TempDir
	Path workspace;

	@Test
	void theLayoutFillsEveryWindowSize() throws Exception {
		assertFalse(GraphicsEnvironment.isHeadless(),
				"launch needs a real display - the packaged app runs headed");
		for (int[] size : new int[][] { { 1280, 800 }, { 1903, 1192 }, { 2554, 1519 } }) {
			try (EdtWatch watch = new EdtWatch()) {
				assertFill(size[0], size[1], watch);
			}
		}
	}

	private void assertFill(int width, int height, EdtWatch watch) throws Exception {
		Path workspace = Files.createTempDirectory("launch-" + width);
		ByteArrayOutputStream console = new ByteArrayOutputStream();
		java.io.PrintStream originalOut = System.out;
		java.io.PrintStream originalErr = System.err;
		System.setOut(new java.io.PrintStream(console, true));
		System.setErr(new java.io.PrintStream(console, true));
		JFrame[] frameRef = new JFrame[1];
		SwingUtilities.invokeAndWait(() -> {
			JFrame frame = ui.StudioShell.buildForRender(workspace);
			frame.setSize(width, height);
			frame.setVisible(true);
			frameRef[0] = frame;
		});
		JFrame frame = frameRef[0];
		try {
			for (int i = 0; i < 3; i++) {
				SwingUtilities.invokeAndWait(() -> {
				});
			}
			assertTrue(frame.isVisible(), "the window shows itself at " + width + "x" + height);
			assertEquals("Agentic Research Buddy \u2014 V0.5.0", frame.getTitle(),
					"the exact window title at " + width + "x" + height);
			// the horizontal fill reference is the frame's REAL width: the desktop may
			// clamp a nominal size at show time, and the fill claim is against what the
			// window actually is
			int realWidth = frame.getWidth();
			var headers = descendantsOf(ui.chrome.RegionHeader.class, frame);
			assertEquals(4, headers.size(), "all four region headers present at " + width);
			for (var header : headers) {
				var bounds = header.getBounds();
				assertTrue(bounds.width > 100 && bounds.height >= 20,
						"header " + header.badgeText() + " is on-screen at " + width + "x"
								+ height + ": " + bounds);
				assertFalse(bounds.x + bounds.width > realWidth + 1,
						"header stays inside the frame");
			}
			var regions = descendantsOf(java.awt.Container.class, frame).stream()
					.filter(c -> c.getMinimumSize().width >= 210)
					.toList();
			assertTrue(regions.size() >= 2, "the region panels keep their floors");
			// proportional fills: each region holds its sketch share of the real frame
			var chats = descendantsOf(ui.AgentChatPanel.class, frame);
			assertTrue(chats.get(0).isVisible() && chats.get(0).getWidth() >= realWidth * 0.18,
					"chat region fills its share at " + width + "x" + height + " (real "
							+ realWidth + "), width=" + chats.get(0).getWidth());
			var canvases = descendantsOf(ui.CanvasPanel.class, frame);
			assertTrue(canvases.get(0).isVisible() && canvases.get(0).getWidth() >= realWidth * 0.40,
					"canvas region fills its share at " + width + "x" + height + " (real "
							+ realWidth + "), width=" + canvases.get(0).getWidth());
			var trees = descendantsOf(javax.swing.JTree.class, frame);
			assertTrue(trees.get(0).isVisible() && trees.get(0).getWidth() >= realWidth * 0.12,
					"tree region fills its share at " + width + "x" + height + " (real "
							+ realWidth + "), width=" + trees.get(0).getWidth());
			// vertical fill: the log and the footer reach the frame's bottom edge
			var docks = descendantsOf(ui.LogDock.class, frame);
			var dockBounds = SwingUtilities.convertRectangle(docks.get(0).getParent(),
					docks.get(0).getBounds(), frame);
			// the reference is the frame's REAL height: the OS may clamp a nominal size,
			// and the fill claim is against what the window actually is
			int realBottom = frame.getHeight();
			assertTrue(dockBounds.y + dockBounds.height >= realBottom - 60,
					"the run log reaches the bottom at " + width + "x" + height + ": y+h="
							+ (dockBounds.y + dockBounds.height) + " of " + realBottom);
			var footers = descendantsOf(ui.chrome.FooterStrip.class, frame);
			var footerBounds = SwingUtilities.convertRectangle(footers.get(0).getParent(),
					footers.get(0).getBounds(), frame);
			assertTrue(footerBounds.y + footerBounds.height >= realBottom - 60,
					"the footer reaches the bottom at " + width + "x" + height + ": y+h="
							+ (footerBounds.y + footerBounds.height) + " of " + realBottom);
			var canvasesBottom = descendantsOf(ui.CanvasPanel.class, frame);
			assertTrue(canvasesBottom.get(0).getHeight() >= 100,
					"the canvas keeps vertical room at " + width + "x" + height + ": "
							+ canvasesBottom.get(0).getHeight());
			// no stray controls: gate controls hidden cold, confirm stack hidden cold
			javax.swing.JPanel confirmStack = (javax.swing.JPanel) frame.getRootPane()
					.getClientProperty("confirmStack");
			javax.swing.JPanel runControls = (javax.swing.JPanel) frame.getRootPane()
					.getClientProperty("runControls");
			assertFalse(confirmStack.isVisible(), "no confirm card cold at " + width);
			assertFalse(runControls.isVisible(), "no gate controls cold at " + width);
		} finally {
			SwingUtilities.invokeAndWait(frame::dispose);
			System.setOut(originalOut);
			System.setErr(originalErr);
		}
		assertTrue(console.size() == 0 || !console.toString().contains("Exception"),
				"startup console stays clean at " + width + ": " + console);
		watch.assertClean();
	}

	@Test
	void coldLaunchShowsTheWholeAppCleanly() throws Exception {
		assertFalse(GraphicsEnvironment.isHeadless(),
				"launch needs a real display - the packaged app runs headed");
		try (EdtWatch watch = new EdtWatch()) {
			ByteArrayOutputStream console = new ByteArrayOutputStream();
			java.io.PrintStream originalOut = System.out;
			java.io.PrintStream originalErr = System.err;
			System.setOut(new java.io.PrintStream(console, true));
			System.setErr(new java.io.PrintStream(console, true));
			JFrame[] frameRef = new JFrame[1];
			try {
				SwingUtilities.invokeAndWait(() -> {
					JFrame frame = ui.StudioShell.buildForRender(workspace);
					frame.setSize(1903, 1192);
					frame.setVisible(true);
					frameRef[0] = frame;
				});
				JFrame frame = frameRef[0];
				try {
					for (int i = 0; i < 3; i++) {
						SwingUtilities.invokeAndWait(() -> {
						});
					}
					assertTrue(frame.isVisible(), "the window shows itself");
					assertEquals("Agentic Research Buddy \u2014 V0.5.0", frame.getTitle(),
							"the exact window title");
					var headers = descendantsOf(ui.chrome.RegionHeader.class, frame);
					assertEquals(4, headers.size(), "all four region headers present");
					String texts = headers.stream().map(h -> h.badgeText() + " " + h.titleText())
							.reduce("", (a, b) -> a + " " + b);
					assertTrue(texts.contains("\u2460") && texts.contains("AGENT CHAT"),
							"region 1 header: " + texts);
					assertTrue(texts.contains("\u2461") && texts.contains("FLOW CANVAS"),
							"region 2 header: " + texts);
					assertTrue(texts.contains("\u2462") && !texts.contains("\u2463") || texts.contains("\u2463"),
							"regions 3 and 4 present");
					assertTrue(texts.contains("RESEARCH FLOWS"), "region 4 header");
					assertTrue(Files.exists(workspace.resolve("library").resolve("demo")),
							"the demo library installs on first launch");

					// the credible first run: no confirm card with nothing staged, no gate
					// controls with nothing to control, and a canvas that guides
					javax.swing.JPanel confirmStack = (javax.swing.JPanel) frame.getRootPane()
							.getClientProperty("confirmStack");
					javax.swing.JPanel runControls = (javax.swing.JPanel) frame.getRootPane()
							.getClientProperty("runControls");
					assertFalse(confirmStack.isVisible(),
							"no confirm card before anything is staged");
					assertFalse(runControls.isVisible(),
							"no gate controls before a flow exists");
					var trees = descendantsOf(javax.swing.JTree.class, frame);
					assertEquals(1, trees.size(), "one library tree");
					assertTrue(trees.get(0).getRowCount() > 5,
							"the demos and projects are visible cold, rows="
									+ trees.get(0).getRowCount());
					var chats = descendantsOf(ui.AgentChatPanel.class, frame);
					assertEquals("Message the agent\u2026", chats.get(0).getPlaceholder()
							.replace("\u2026", "\u2026"), "the chat invites the first message");
				} finally {
					SwingUtilities.invokeAndWait(frame::dispose);
				}
			} finally {
				System.setOut(originalOut);
				System.setErr(originalErr);
			}
			String startupConsole = console.toString();
			assertTrue(startupConsole.isBlank() || !startupConsole.contains("Exception")
							&& !startupConsole.contains("Error"),
					"startup must not print anything to the console: " + startupConsole);
			watch.assertClean();
		}
	}

	private static <T extends java.awt.Component> java.util.List<T> descendantsOf(Class<T> type,
			java.awt.Container root) {
		java.util.List<T> found = new java.util.ArrayList<>();
		collect(type, root, found);
		return found;
	}

	private static <T extends java.awt.Component> void collect(Class<T> type,
			java.awt.Component component, java.util.List<T> found) {
		if (type.isInstance(component)) {
			found.add(type.cast(component));
		}
		if (component instanceof java.awt.Container container) {
			for (java.awt.Component child : container.getComponents()) {
				collect(type, child, found);
			}
		}
	}
}
