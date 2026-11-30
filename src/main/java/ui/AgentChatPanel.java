package ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JPanel;

/**
 * The agent chat region. The model is the machine-checked part: an ordered transcript with
 * a diagnosis handoff seam - clicking a failing node asks the chat to open the diagnosis
 * surface for that node (the diagnosis content itself arrives with the agent milestone).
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

	private final ChatModel model = new ChatModel();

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
				model.addMessage("user", text);
				input.setText("");
			}
		});
		model.addListener(this::renderOnEventThread);
	}

	/** The send dot's green. */
	public static java.awt.Color sendColor() {
		return new java.awt.Color(0x2FA84F);
	}

	private void setPlaceholder(String text) {
		this.placeholder = text;
		input.putClientProperty("placeholder", text);
	}

	public ChatModel model() {
		return model;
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

	private void renderOnEventThread(List<Message> messages) {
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
