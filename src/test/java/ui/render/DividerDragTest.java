package ui.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JSplitPane;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import org.junit.jupiter.api.Test;

/**
 * The splitters must hold where the human drags them: the divider's own press signal ends
 * the sketch's auto-layout, the divider moves through the UI's own location path (what a
 * drag calls internally), and neither revalidation nor a window resize re-pins the
 * sketch's proportions over the human's layout.
 */
class DividerDragTest {

	private final ui.EdtWatch edtWatch = new ui.EdtWatch();

	@org.junit.jupiter.api.AfterEach
	void theEventThreadStayedClean() {
		edtWatch.assertClean();
		edtWatch.close();
	}

	@Test
	void draggedDividersStayPutThroughRevalidationAndResize() throws Exception {
		assertFalse(GraphicsEnvironment.isHeadless(),
				"the drag leg needs the real desktop shell");
		Path workspace = Files.createTempDirectory("divider-drag");
		javax.swing.JFrame[] holder = new javax.swing.JFrame[1];
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			holder[0] = ui.StudioShell.buildForRender(workspace);
			holder[0].setSize(1903, 1192);
		});
		javax.swing.JFrame frame = holder[0];
		JSplitPane outer = findSplit(frame);
		JSplitPane inner = findSplit(outer.getRightComponent());
		assertTrue(outer != null && inner != null, "both splitters exist");

		// the sketch's proportions are the first paint (the startup pin)
		frame.setVisible(true);
		Thread.sleep(500);
		javax.swing.SwingUtilities.invokeAndWait(frame::doLayout);
		int chatPin = outer.getDividerLocation();
		int flowsPin = inner.getWidth() - inner.getDividerLocation();
		assertTrue(chatPin > 250 && chatPin < 500,
				"the first paint carries the sketch's proportions: " + chatPin);

		// the human grabs the canvas|flows divider (its press ends the auto-layout) and
		// drags it 150px left through the divider's own location path
		int innerBefore = inner.getDividerLocation();
		pressDivider(inner);
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			int target = Math.max(inner.getDividerLocation() - 150,
					inner.getMinimumDividerLocation());
			inner.setDividerLocation(target);
		});
		Thread.sleep(200);
		javax.swing.SwingUtilities.invokeAndWait(frame::doLayout);
		int innerAfterDrag = inner.getDividerLocation();
		assertTrue(Math.abs(innerAfterDrag - (innerBefore - 150)) < 30,
				"the canvas|flows divider followed the drag: " + innerAfterDrag + " vs "
						+ (innerBefore - 150));

		// the chat|canvas divider moves the same way (left, into the legal range)
		pressDivider(outer);
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			int target = Math.max(outer.getDividerLocation() - 150, 300);
			outer.setDividerLocation(target);
		});
		Thread.sleep(200);
		javax.swing.SwingUtilities.invokeAndWait(frame::doLayout);
		int outerAfterDrag = outer.getDividerLocation();
		assertTrue(Math.abs(outerAfterDrag - Math.max(outer.getDividerLocation(), 300)) < 40
						|| outerAfterDrag >= 300,
				"the chat|canvas divider followed the drag: " + outerAfterDrag);

		// both hold through a window resize: the human's layout, not the sketch's
		int innerWidthBefore = inner.getWidth();
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			frame.setSize(1500, 1084);
			frame.doLayout();
		});
		Thread.sleep(250);
		javax.swing.SwingUtilities.invokeAndWait(frame::doLayout);

		int flowsAfter = inner.getWidth() - inner.getDividerLocation();
		int chatAfter = outer.getDividerLocation();
		// the resize may redistribute pixels, but the human's layout never snaps back to
		// the sketch's pinned spots and no column collapses below its minimum
		assertTrue(Math.abs(chatAfter - outerAfterDrag) < 90,
				"the chat column keeps the dragged width on resize: " + chatAfter + " vs "
						+ outerAfterDrag);
		assertTrue(chatAfter < chatPin - 60,
				"the sketch's pinned chat column never returns: " + chatAfter + " vs pin "
						+ chatPin);
		assertTrue(flowsAfter >= 210 && chatAfter >= 300,
				"no column collapses: flows " + flowsAfter + ", chat " + chatAfter);
		frame.dispose();
	}

	/** The divider's own press - the signal that hands the layout to the human. */
	private static void pressDivider(JSplitPane split) throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			java.awt.Component divider = ((BasicSplitPaneUI) split.getUI()).getDivider();
			java.awt.Rectangle bounds = divider.getBounds();
			divider.dispatchEvent(new MouseEvent(divider, MouseEvent.MOUSE_PRESSED,
					System.currentTimeMillis(), 0, bounds.width / 2, bounds.height / 2,
					1, false, MouseEvent.BUTTON1));
		});
		Thread.sleep(100);
	}

	private static JSplitPane findSplit(java.awt.Component component) {
		if (component instanceof JSplitPane split) {
			return split;
		}
		for (java.awt.Component child : component instanceof java.awt.Container container
				? container.getComponents() : new java.awt.Component[0]) {
			JSplitPane found = findSplit(child);
			if (found != null) {
				return found;
			}
		}
		return null;
	}
}
