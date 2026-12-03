package ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JPanel;

/**
 * The agent chat region. The model is the machine-checked part: an ordered transcript with
 * a diagnosis handoff seam - clicking a failing node asks the chat to open the diagnosis
 * surface for that node (the diagnosis content itself arrives with the agent's answer).
 *
 * <p>The region carries one tab per open flow plus a scratch tab. A flow's tab holds that
 * flow's conversation - the requirement thread of record - and switching tabs switches both
 * the transcript on screen and the conversation the agent is given.
 */
public class AgentChatPanel extends JPanel {

	public record Message(String author, String text) {
	}

	public record DiagnosisRequest(String nodeId, String errorText) {
	}

	public static class ChatModel {

		private final List<Message> messages = new ArrayList<>();

		private final List<Consumer<List<Message>>> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

		private final List<Consumer<DiagnosisRequest>> diagnosisListeners =
				new java.util.concurrent.CopyOnWriteArrayList<>();

		public void addListener(Consumer<List<Message>> listener) {
			listeners.add(listener);
			listener.accept(transcript());
		}

		public void onDiagnosisRequest(Consumer<DiagnosisRequest> listener) {
			diagnosisListeners.add(listener);
		}

		public synchronized void addMessage(String author, String text) {
			messages.add(new Message(author, text));
			notifyListeners();
		}

		public synchronized void clear() {
			messages.clear();
			notifyListeners();
		}

		public synchronized List<Message> transcript() {
			return List.copyOf(messages);
		}

		public synchronized void openDiagnosis(String nodeId, String errorText) {
			DiagnosisRequest request = new DiagnosisRequest(nodeId, errorText);
			addMessage("system", "diagnosis requested for node " + nodeId
					+ (errorText == null || errorText.isEmpty() ? "" : ": " + errorText));
			for (Consumer<DiagnosisRequest> listener : diagnosisListeners) {
				listener.accept(request);
			}
		}

		private void notifyListeners() {
			List<Message> transcript = transcript();
			for (Consumer<List<Message>> listener : listeners) {
				listener.accept(transcript);
			}
		}
	}

	/**
	 * What the human attached to a conversation: a dataset (its schema joins the grounding),
	 * a flow (its content joins the grounding), or the node a question is about. The
	 * attachment is a reference the agent can cite - the file itself never moves into the
	 * prompt.
	 */
	public record Attachment(String kind, String id, String label) {
	}

	/** One conversation: a flow's requirement thread, or the scratch conversation. */
	public static class ChatTab {

		private final String key;

		private final String title;

		private final ChatModel model = new ChatModel();

		private final List<Attachment> attachments = new ArrayList<>();

		ChatTab(String key, String title) {
			this.key = key;
			this.title = title;
		}

		public String key() {
			return key;
		}

		public String title() {
			return title;
		}

		public ChatModel model() {
			return model;
		}

		/** Attaches something to this conversation; re-attaching the same thing changes nothing. */
		public void attach(Attachment attachment) {
			for (Attachment existing : attachments) {
				if (existing.kind().equals(attachment.kind())
						&& existing.id().equals(attachment.id())) {
					return;
				}
			}
			attachments.add(attachment);
		}

		public List<Attachment> attachments() {
			return List.copyOf(attachments);
		}

		public List<Attachment> attachmentsOfKind(String kind) {
			List<Attachment> ofKind = new java.util.ArrayList<>();
			for (Attachment attachment : attachments) {
				if (attachment.kind().equals(kind)) {
					ofKind.add(attachment);
				}
			}
			return ofKind;
		}
	}

	private final List<ChatTab> tabs = new java.util.ArrayList<>();

	private ChatTab current;

	private final javax.swing.JPanel strip = new javax.swing.JPanel(
			new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));

	private final List<javax.swing.JButton> tabButtons = new java.util.ArrayList<>();

	private final javax.swing.DefaultListModel<Message> rows = new javax.swing.DefaultListModel<>();

	private final javax.swing.JList<Message> list = new javax.swing.JList<>(rows);

	private final javax.swing.JTextField input = new javax.swing.JTextField() {
		@Override
		protected void paintComponent(java.awt.Graphics g) {
			super.paintComponent(g);
			if (getText().isEmpty() && placeholder != null) {
				g.setColor(new java.awt.Color(0x8A8A94));
				g.setFont(g.getFont().deriveFont(java.awt.Font.ITALIC));
				g.drawString(placeholder, getInsets().left + 4,
						getInsets().top + g.getFontMetrics().getAscent());
			}
		}
	};

	private String placeholder;

	public AgentChatPanel() {
		setLayout(new java.awt.BorderLayout());
		list.setCellRenderer(new ui.chat.BubbleRenderer());
		strip.setOpaque(false);
		add(strip, java.awt.BorderLayout.NORTH);
		add(new javax.swing.JScrollPane(list), java.awt.BorderLayout.CENTER);
		JPanel inputRow = new JPanel(new java.awt.BorderLayout());
		inputRow.add(input, java.awt.BorderLayout.CENTER);
		JButton send = new javax.swing.JButton("➤") {
			@Override
			protected void paintComponent(java.awt.Graphics g) {
				g.setColor(getBackground());
				g.fillOval(0, 0, getWidth(), getHeight());
				super.paintComponent(g);
			}
		};
		send.setBackground(sendColor());
		send.setForeground(java.awt.Color.WHITE);
		send.setContentAreaFilled(false);
		send.setOpaque(false);
		java.awt.Dimension dot = new java.awt.Dimension(34, 34);
		send.setPreferredSize(dot);
		send.setMinimumSize(dot);
		send.addActionListener(e -> {
			for (java.awt.event.ActionListener listener : input.getActionListeners()) {
				listener.actionPerformed(new java.awt.event.ActionEvent(input,
						java.awt.event.ActionEvent.ACTION_FIRST, "send"));
			}
		});
		inputRow.add(send, java.awt.BorderLayout.EAST);
		add(inputRow, java.awt.BorderLayout.SOUTH);
		setPlaceholder("Message the agent…");
		input.addActionListener(e -> {
			String text = input.getText().trim();
			if (!text.isEmpty()) {
				current().model().addMessage("user", text);
				input.setText("");
			}
		});
		openScratch();
	}

	// ---- the tabs -----------------------------------------------------------------

	/**
	 * Opens (or selects) the tab of a flow and seeds it with that flow's requirement
	 * thread - the conversation of record. The tab's key is the flow's key in the library.
	 */
	public ChatTab openFlow(String key, String title, core.model.RequirementThread thread) {
		ChatTab tab = tabFor(key);
		if (tab == null) {
			tab = new ChatTab(key, title);
			tabs.add(tab);
			if (thread != null) {
				for (core.model.RequirementThread.Entry entry : thread.entries()) {
					tab.model().addMessage(entry.author(), entry.text());
				}
			}
			final ChatTab opened = tab;
			tab.model().addListener(messages -> renderOnEventThread(opened, messages));
		}
		selectTab(key);
		return tab;
	}

	/** Opens (or selects) the scratch conversation: no flow, so nothing can be proposed. */
	public ChatTab openScratch() {
		ChatTab tab = tabFor(SCRATCH);
		if (tab == null) {
			tab = new ChatTab(SCRATCH, "scratch");
			tabs.add(tab);
			final ChatTab opened = tab;
			tab.model().addListener(messages -> renderOnEventThread(opened, messages));
		}
		selectTab(SCRATCH);
		return tab;
	}

	/** The key of the scratch conversation. */
	public static final String SCRATCH = "scratch";

	private ChatTab tabFor(String key) {
		for (ChatTab tab : tabs) {
			if (tab.key().equals(key)) {
				return tab;
			}
		}
		return null;
	}

	/** Selects a tab by key; false when there is no such tab. */
	public boolean selectTab(String key) {
		ChatTab tab = tabFor(key);
		if (tab == null) {
			return false;
		}
		current = tab;
		render(tab.model().transcript());
		rebuildStrip();
		return true;
	}

	/** The tab on screen. */
	public ChatTab currentTab() {
		return current();
	}

	/** Attaches something to the conversation on screen. */
	public void attach(Attachment attachment) {
		current().attach(attachment);
	}

	private ChatTab current() {
		if (current == null) {
			current = openScratch();
		}
		return current;
	}

	public List<String> tabKeys() {
		List<String> keys = new java.util.ArrayList<>();
		for (ChatTab tab : tabs) {
			keys.add(tab.key());
		}
		return keys;
	}

	public List<String> tabTitles() {
		List<String> titles = new java.util.ArrayList<>();
		for (ChatTab tab : tabs) {
			titles.add(tab.title());
		}
		return titles;
	}

	/** The tab strip's buttons, for the render checks and the tests. */
	public List<javax.swing.JButton> tabButtons() {
		return List.copyOf(tabButtons);
	}

	private void rebuildStrip() {
		strip.removeAll();
		tabButtons.clear();
		for (ChatTab tab : tabs) {
			javax.swing.JButton button = new javax.swing.JButton(tab.title());
			button.setFont(button.getFont().deriveFont(java.awt.Font.PLAIN, 10f));
			button.setContentAreaFilled(false);
			button.setBorderPainted(false);
			button.setForeground(tab == current ? new java.awt.Color(0x2A2A32)
					: new java.awt.Color(0x6A6A74));
			button.addActionListener(e -> selectTab(tab.key()));
			tabButtons.add(button);
			strip.add(button);
		}
		strip.revalidate();
		strip.repaint();
	}

	public static java.awt.Color sendColor() {
		return new java.awt.Color(0x2FA84F);
	}

	private void setPlaceholder(String text) {
		this.placeholder = text;
		input.putClientProperty("placeholder", text);
	}

	public ChatModel model() {
		return current().model();
	}

	/** The transcript of a tab by key; empty for a tab that does not exist. */
	public List<Message> transcriptOf(String key) {
		ChatTab tab = tabFor(key);
		return tab == null ? List.of() : tab.model().transcript();
	}

	public javax.swing.JTextField input() {
		return input;
	}

	public String getPlaceholder() {
		return placeholder;
	}

	/** Probe seam for render tests: the transcript list's bounds. */
	public java.awt.Rectangle listBoundsForProbe() {
		return list.getBounds();
	}

	private void renderOnEventThread(ChatTab tab, List<Message> messages) {
		if (tab != current()) {
			return;
		}
		if (javax.swing.SwingUtilities.isEventDispatchThread()) {
			render(messages);
		} else {
			javax.swing.SwingUtilities.invokeLater(() -> render(messages));
		}
	}

	private void render(List<Message> messages) {
		rows.clear();
		for (Message message : messages) {
			rows.addElement(message);
		}
	}
}
