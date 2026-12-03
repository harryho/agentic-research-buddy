package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.RequirementThread;
import java.util.List;
import javax.swing.JButton;
import org.junit.jupiter.api.Test;

/**
 * The chat's conversations: one tab per open flow plus the scratch tab, a flow's tab
 * carrying that flow's requirement thread, and switching tabs switching the transcript.
 */
class ChatTabsTest {

	private final ui.EdtWatch edtWatch = new ui.EdtWatch();

	@org.junit.jupiter.api.AfterEach
	void theEventThreadStayedClean() {
		edtWatch.assertClean();
		edtWatch.close();
	}

	private static RequirementThread thread(String id, String... lines) {
		List<RequirementThread.Entry> entries = new java.util.ArrayList<>();
		for (int i = 0; i < lines.length; i++) {
			entries.add(new RequirementThread.Entry(i % 2 == 0 ? "harry" : "buddy", lines[i],
					"2026-12-03T00:0" + i + ":00Z"));
		}
		return new RequirementThread(id, entries);
	}

	@Test
	void aFreshChatHasTheScratchTab() {
		AgentChatPanel chat = new AgentChatPanel();
		assertEquals(List.of(AgentChatPanel.SCRATCH), chat.tabKeys(), "the scratch tab is there");
		assertEquals("scratch", chat.currentTab().key(), "the scratch tab is on screen");
	}

	@Test
	void aFlowsTabCarriesThatFlowsRequirementThread() {
		AgentChatPanel chat = new AgentChatPanel();
		RequirementThread persisted = thread("thread-thesis",
				"model gradrate from hours", "proposed an OLS flow", "confirmed");

		chat.openFlow("thesis", "thesis.rmls", persisted);

		assertEquals(List.of(AgentChatPanel.SCRATCH, "thesis"), chat.tabKeys(),
				"the flow opened its own tab");
		assertEquals("thesis", chat.currentTab().key(), "the flow's tab is on screen");
		List<AgentChatPanel.Message> transcript = chat.transcriptOf("thesis");
		assertEquals(3, transcript.size(), "the thread's entries are the conversation: " + transcript);
		assertEquals("model gradrate from hours", transcript.get(0).text(), "the first entry");
		assertEquals("harry", transcript.get(0).author(), "the author carries over");
		assertEquals("buddy", transcript.get(1).author(), "the agent's entries carry over");
	}

	@Test
	void switchingTabsSwitchesTheTranscript() {
		AgentChatPanel chat = new AgentChatPanel();
		chat.openFlow("thesis", "thesis.rmls", thread("thread-thesis", "the thesis question"));
		chat.openFlow("audit", "audit.rmls", thread("thread-audit", "the audit question"));

		assertEquals("audit", chat.currentTab().key(), "the last opened tab is on screen");
		assertEquals("the audit question", chat.transcriptOf("audit").get(0).text(),
				"the audit tab shows the audit conversation");

		assertTrue(chat.selectTab("thesis"), "the thesis tab can be selected");
		assertEquals("thesis", chat.currentTab().key(), "the thesis tab is on screen");
		assertEquals("the thesis question", chat.transcriptOf("thesis").get(0).text(),
				"each tab keeps its own conversation");
		assertFalse(chat.selectTab("no-such-tab"), "selecting a tab that does not exist fails honestly");
	}

	@Test
	void reopeningAFlowKeepsItsConversationAndDoesNotDuplicateTheTab() {
		AgentChatPanel chat = new AgentChatPanel();
		chat.openFlow("thesis", "thesis.rmls", thread("thread-thesis", "the question"));
		chat.currentTab().model().addMessage("user", "a follow-up");

		chat.openFlow("thesis", "thesis.rmls", thread("thread-thesis", "the question"));

		assertEquals(List.of(AgentChatPanel.SCRATCH, "thesis"), chat.tabKeys(),
				"the flow keeps one tab");
		assertEquals(2, chat.transcriptOf("thesis").size(),
				"the conversation continued rather than restarting");
	}

	@Test
	void theStripShowsOneButtonPerTabAndClickingOneSelectsIt() throws Exception {
		AgentChatPanel chat = new AgentChatPanel();
		chat.openFlow("thesis", "thesis.rmls", thread("thread-thesis", "the question"));

		List<JButton> buttons = chat.tabButtons();
		assertEquals(2, buttons.size(), "one button per tab: " + buttons.size());
		assertEquals("scratch", buttons.get(0).getText(), "the scratch tab is first");
		assertEquals("thesis.rmls", buttons.get(1).getText(), "the flow's tab carries its name");

		javax.swing.SwingUtilities.invokeAndWait(() -> buttons.get(0).doClick());
		assertEquals(AgentChatPanel.SCRATCH, chat.currentTab().key(), "clicking a tab selects it");
	}
}
