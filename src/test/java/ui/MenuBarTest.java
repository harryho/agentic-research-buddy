package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JFrame;
import javax.swing.JMenuItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The menu bar: eight menus in the sketch's order, and no dead items - every item either
 * routes to a real action or is explicitly disabled with a tooltip saying why.
 */
class MenuBarTest {

	@TempDir
	Path workDir;

	@Test
	void eightMenusInSketchOrderAndNoDeadItems() throws Exception {
		Files.writeString(workDir.resolve("data.csv"), "hours,gradrate\n2,50\n");
		JFrame frame = StudioShell.build(workDir);
		try {
			javax.swing.JMenuBar bar = frame.getJMenuBar();
			assertNotNull8(bar);
			assertEquals(8, bar.getMenuCount());
			assertEquals("File", bar.getMenu(0).getText());
			assertEquals("Edit", bar.getMenu(1).getText());
			assertEquals("View", bar.getMenu(2).getText());
			assertEquals("Agent", bar.getMenu(3).getText());
			assertEquals("Run", bar.getMenu(4).getText());
			assertEquals("Tools", bar.getMenu(5).getText());
			assertEquals("Windows", bar.getMenu(6).getText());
			assertEquals("Help", bar.getMenu(7).getText());

			int wired = 0;
			for (int m = 0; m < bar.getMenuCount(); m++) {
				javax.swing.JMenu menu = bar.getMenu(m);
				assertTrue(menu.getItemCount() > 0, menu.getText() + " is not empty");
				for (int i = 0; i < menu.getItemCount(); i++) {
					JMenuItem item = menu.getItem(i);
					if (item == null) {
						continue; // separators
					}
					if (item.isEnabled()) {
						assertTrue(item.getActionListeners().length > 0,
								item.getText() + " is enabled but routes nowhere");
						wired++;
					} else {
						assertFalse(item.getToolTipText() == null || item.getToolTipText().isBlank(),
								item.getText() + " is disabled without an honest tooltip");
					}
				}
			}
			assertTrue(wired >= 10, "the useful menus route to real actions, got " + wired);
		} finally {
			frame.dispose();
		}
	}

	private static void assertNotNull8(Object value) {
		if (value == null) {
			throw new AssertionError("menu bar missing");
		}
		assertTrue(true);
	}
}
