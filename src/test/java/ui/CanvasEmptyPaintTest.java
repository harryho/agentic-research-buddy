package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ui.canvas.FlowGraphAdapter;
import ui.canvas.LayoutStore;

/**
 * The empty first-run state: a canvas bound to a studio with no document open paints an
 * empty canvas - the paint path never throws and never draws phantom nodes. Painted on
 * the event thread under a watcher, because a thrown paint defect surfaces there.
 */
class CanvasEmptyPaintTest {

	@TempDir
	Path workDir;

	@Test
	void canvasWithNoDocumentPaintsCleanAndEmpty() throws Exception {
		try (EdtWatch watch = new EdtWatch()) {
			Files.writeString(workDir.resolve("gradrate.csv"), "hours,gradrate\n2,50\n4,60\n");
			StudioActions actions = new StudioActions(
					core.engine.RunConfig.seeded(3L).workDir(workDir));
			ui.CanvasPanel canvas = new ui.CanvasPanel();
			canvas.bind(new FlowGraphAdapter(actions, new LayoutStore(workDir.resolve("layout"))));

			javax.swing.JFrame host = new javax.swing.JFrame();
			host.setUndecorated(true);
			host.add(canvas);
			host.setSize(400, 300);
			SwingUtilities.invokeAndWait(() -> host.setVisible(true));
			for (int i = 0; i < 2; i++) {
				SwingUtilities.invokeAndWait(() -> {
				});
			}

			BufferedImage image = new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB);
			SwingUtilities.invokeAndWait(() -> canvas.paint(image.getGraphics()));

			assertEquals(0, canvas.paintedNodeCount(),
					"no document open means no nodes on the canvas");
			assertTrue(canvas.artifactPanels().isEmpty(),
					"no document open means no artifact panels");
			int background = image.getRGB(200, 150) & 0xFFFFFF;
			assertTrue(background > 0xE0E0E0,
					"the empty canvas is the plain background, got " + Integer.toHexString(background));

			SwingUtilities.invokeAndWait(host::dispose);
			watch.assertClean();
		}
	}
}
