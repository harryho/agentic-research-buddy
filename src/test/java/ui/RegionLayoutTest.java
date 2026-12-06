package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JFrame;
import javax.swing.JSplitPane;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ui.chrome.FooterStrip;
import ui.chrome.RegionHeader;

/**
 * The window chrome: title, the four region headers with their badges and notes, the
 * literal footer, and the pinned geometry at 1903x1192 (region 1 ~22%, region 4 ~15%,
 * canvas over log ~72/28). Components are traversed out of the real built shell.
 */
class RegionLayoutTest {


	private final EdtWatch edtWatch = new EdtWatch();

	@org.junit.jupiter.api.AfterEach
	void theEventThreadStayedClean() {
		edtWatch.assertClean();
		edtWatch.close();
	}

	@TempDir
	Path workDir;

	static <T extends Component> List<T> findAll(Component root, Class<T> type) {
		List<T> found = new ArrayList<>();
		if (type.isInstance(root)) {
			found.add(type.cast(root));
		}
		if (root instanceof Container container) {
			for (Component child : container.getComponents()) {
				found.addAll(findAll(child, type));
			}
		}
		return found;
	}

	@Test
	void titleHeadersFooterAndGeometryAtPinnedSize() throws Exception {
		Files.writeString(workDir.resolve("data.csv"), "hours,gradrate\n2,50\n");
		JFrame frame = StudioShell.build(workDir);
		try {
			frame.setSize(1903, 1192);
			frame.setVisible(true);
			javax.swing.SwingUtilities.invokeAndWait(() -> {
			});
			javax.swing.SwingUtilities.invokeAndWait(() -> {
			});

			assertEquals("Agentic Research Buddy — V0.5.0", frame.getTitle(), "the window title");

			List<RegionHeader> headers = findAll(frame.getContentPane(), RegionHeader.class);
			assertEquals(4, headers.size(), "one header per region");
			RegionHeader chat = headerWith(headers, "①");
			RegionHeader canvas = headerWith(headers, "②");
			RegionHeader log = headerWith(headers, "③");
			RegionHeader flows = headerWith(headers, "④");
			assertEquals("AGENT CHAT — clarifies requirements", chat.titleText());
			assertEquals("FLOW CANVAS — built by the agent after confirmation", canvas.titleText());
			assertEquals("hand-editable", canvas.noteText(), "the hand-edit side note");
			assertEquals("RUN LOG — live flow output: info / warn / error", log.titleText());
			assertEquals("RESEARCH FLOWS", flows.titleText());
			assertTrue(chat.badgeColor().equals(java.awt.Color.RED), "region 1 badge is red");
			assertTrue(flows.badgeColor().equals(java.awt.Color.RED), "region 4 badge is red");
			java.awt.Color navy = log.headerBackground();
			assertTrue(navy.getRed() < 60 && navy.getBlue() >= navy.getGreen()
					&& navy.getBlue() > navy.getRed(),
					"region 3 header bar is dark navy, got " + navy);

			FooterStrip footer = findAll(frame.getContentPane(), FooterStrip.class).stream().findFirst()
					.orElse(null);
			assertNotNull(footer, "the footer strip exists");
			assertEquals("sketch v0.1 : ① agent chat (clarify → confirm) → ② flow canvas "
					+ "(agent-built, hand-editable) → ③ run log dock (info/error, click-to-diagnose) "
					+ ":: ④ research flow/project management", footer.getText(), "the literal footer");

			List<JSplitPane> splits = findAll(frame.getContentPane(), JSplitPane.class);
			assertEquals(3, splits.size(), "outer columns, inner columns, canvas-over-log");
			JSplitPane outer = splits.get(0);
			JSplitPane inner = splits.get(1);
			JSplitPane centerSplit = splits.get(2);
			double leftShare = (double) outer.getDividerLocation() / outer.getWidth();
			// the human widened the chat column ~18% over the original 0.22 sketch (2026-12-06)
			assertTrue(Math.abs(leftShare - 0.26) < 0.03, "region 1 ~26% of the width, got " + leftShare);
			double rightShare = (double) (inner.getWidth() - inner.getDividerLocation()) / inner.getWidth();
			assertTrue(rightShare > 0.15 && rightShare < 0.28, "region 4 ~15% of the frame, got " + rightShare);
			double canvasShare = (double) centerSplit.getDividerLocation() / centerSplit.getHeight();
			assertTrue(Math.abs(canvasShare - 0.72) < 0.05, "canvas ~72% over log, got " + canvasShare);
		} finally {
			frame.dispose();
		}
	}

	private RegionHeader headerWith(List<RegionHeader> headers, String badge) {
		return headers.stream().filter(h -> h.badgeText().equals(badge)).findFirst().orElseThrow();
	}
}
