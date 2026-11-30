package ui;

import core.engine.RunEvent;
import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JPanel;

/**
 * The log dock: a bounded window over the newest run events with a substring filter. The
 * model (replay from an archive, live push, trimming, filter) is headless-testable; the
 * Swing panel only renders model changes onto the event thread.
 */
public class LogDock extends JPanel {

	public static class LogDockModel {

		private final ArrayDeque<RunEvent> window = new ArrayDeque<>();

		private final List<Consumer<List<RunEvent>>> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

		private final List<java.util.function.Consumer<RunEvent>> errorHandlers =
				new java.util.concurrent.CopyOnWriteArrayList<>();

		private String filter = "";

		/** Error-row clicks hand the referenced event to these handlers. */
		public void onError(java.util.function.Consumer<RunEvent> handler) {
			errorHandlers.add(handler);
		}

		/** The click seam: an error row carries its node reference to the handlers. */
		public void clickEvent(RunEvent event) {
			if (event != null && "error".equals(event.level()) && !event.nodeId().isEmpty()) {
				for (java.util.function.Consumer<RunEvent> handler : errorHandlers) {
					handler.accept(event);
				}
			}
		}

		public void addListener(Consumer<List<RunEvent>> listener) {
			listeners.add(listener);
			listener.accept(visible());
		}

		public synchronized void replay(List<RunEvent> events) {
			window.clear();
			for (RunEvent event : events) {
				push(event);
			}
			notifyListeners();
		}

		public synchronized void onEvent(RunEvent event) {
			push(event);
			notifyListeners();
		}

		public synchronized void setFilter(String text) {
			this.filter = text == null ? "" : text;
			notifyListeners();
		}

		public synchronized List<RunEvent> visible() {
			String f = filter.toLowerCase();
			return window.stream()
					.filter(e -> f.isEmpty()
							|| e.type().toLowerCase().contains(f)
							|| e.nodeId().toLowerCase().contains(f)
							|| e.level().toLowerCase().contains(f)
							|| e.message().toLowerCase().contains(f))
					.toList();
		}

		private void push(RunEvent event) {
			window.addLast(event);
			while (window.size() > core.engine.RunLog.DOCK_BUFFER_CAPACITY) {
				window.pollFirst();
			}
		}

		private void notifyListeners() {
			List<RunEvent> view = visible();
			for (Consumer<List<RunEvent>> listener : listeners) {
				listener.accept(view);
			}
		}
	}

	private final LogDockModel model = new LogDockModel();

	private List<RunEvent> renderedRows = List.of();

	private final javax.swing.DefaultListModel<String> rows = new javax.swing.DefaultListModel<>();

	private final javax.swing.JList<String> list = new javax.swing.JList<>(rows);

	private final javax.swing.JTextField filterField = new javax.swing.JTextField();

	/** The console background: near-black, as the run log reads at a glance. */
	public static final java.awt.Color CONSOLE_BACKGROUND = new java.awt.Color(0x1B1B24);

	private static final java.awt.Color CONSOLE_TEXT = new java.awt.Color(0xD8D8E0);

	private static final java.time.format.DateTimeFormatter STAMP =
			java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
					.withZone(java.time.ZoneId.systemDefault());

	/** The console's timestamp pattern: HH:mm:ss.SSS. */
	public static java.util.regex.Pattern timestampPattern() {
		return java.util.regex.Pattern.compile("\\d{2}:\\d{2}:\\d{2}\\.\\d{3}");
	}

	/** An event time as the console shows it: HH:mm:ss.SSS in the local zone. */
	public static String timestamp(String iso) {
		try {
			return STAMP.format(java.time.Instant.parse(iso));
		} catch (RuntimeException parseFailure) {
			return iso;
		}
	}

	/** Level tag colors: ERROR red, AGENT blue, WARN orange, the rest the console text color. */
	public static java.awt.Color levelColor(String level) {
		return switch (level) {
			case "error" -> java.awt.Color.RED;
			case "agent" -> new java.awt.Color(0x4D9FFF);
			case "warn" -> new java.awt.Color(0xE5A50A);
			default -> CONSOLE_TEXT;
		};
	}

	/** One console row: bracketed stamp, bracketed level, bracketed node tag, type, message. */
	public static String rowText(core.engine.RunEvent event) {
		StringBuilder line = new StringBuilder();
		line.append('[').append(timestamp(event.ts())).append(']');
		line.append(" [").append(event.level().toUpperCase()).append(']');
		if (event.nodeId() != null && !event.nodeId().isEmpty()) {
			line.append(" [").append(event.nodeId()).append(']');
		}
		line.append(' ').append(event.type());
		if (event.message() != null && !event.message().isEmpty()) {
			line.append(" - ").append(event.message());
		}
		return line.toString();
	}

	public LogDock() {
		setLayout(new java.awt.BorderLayout());
		add(filterField, java.awt.BorderLayout.NORTH);
		list.setBackground(CONSOLE_BACKGROUND);
		list.setForeground(CONSOLE_TEXT);
		list.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 12));
		list.setCellRenderer(new javax.swing.DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list,
					Object value, int index, boolean selected, boolean focused) {
				javax.swing.JLabel cell = (javax.swing.JLabel) super.getListCellRendererComponent(
						list, value, index, selected, focused);
				cell.setText(styledRow(String.valueOf(value)));
				cell.setBackground(CONSOLE_BACKGROUND);
				cell.setForeground(CONSOLE_TEXT);
				if (selected) {
					cell.setBackground(new java.awt.Color(0x2A2A3A));
				}
				return cell;
			}
		});
		add(new javax.swing.JScrollPane(list), java.awt.BorderLayout.CENTER);
		filterField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
			@Override
			public void insertUpdate(javax.swing.event.DocumentEvent e) {
				applyFilter();
			}

			@Override
			public void removeUpdate(javax.swing.event.DocumentEvent e) {
				applyFilter();
			}

			@Override
			public void changedUpdate(javax.swing.event.DocumentEvent e) {
				applyFilter();
			}
		});
		model.addListener(this::renderOnEventThread);
		list.addMouseListener(new java.awt.event.MouseAdapter() {
			@Override
			public void mouseClicked(java.awt.event.MouseEvent e) {
				int index = list.locationToIndex(e.getPoint());
				if (index >= 0 && index < renderedRows.size()) {
					model.clickEvent(renderedRows.get(index));
				}
			}
		});
	}

	public void onError(java.util.function.Consumer<RunEvent> handler) {
		model.onError(handler);
	}

	private void applyFilter() {
		model.setFilter(filterField.getText());
	}

	public LogDockModel model() {
		return model;
	}

	/** The rendered rows, for inspection by tests and the render harness. */
	public javax.swing.DefaultListModel<String> rowsForInspection() {
		return rows;
	}

	/** The console line for a plain row: HTML colored by level, monospace-safe escaping. */
	static String styledRow(String plain) {
		String safe = plain.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
		StringBuilder out = new StringBuilder("<html><span style='color:#9DA6B4'>");
		int levelStart = safe.indexOf("] [");
		if (levelStart >= 0) {
			int levelEnd = safe.indexOf(']', levelStart + 3);
			if (levelEnd > levelStart) {
				out.append(safe, 0, levelStart + 1).append("</span> ");
				String level = safe.substring(levelStart + 3, levelEnd);
				String color = String.format("#%06X", levelColor(level.toLowerCase()).getRGB() & 0xFFFFFF);
				out.append("<font color='").append(color).append("'>").append(safe, levelStart + 2,
						levelEnd + 1).append("</font>").append(safe, levelEnd + 1, safe.length());
				return out.append("</html>").toString();
			}
		}
		return out.append(safe).append("</span></html>").toString();
	}

	private void renderOnEventThread(List<RunEvent> events) {
		if (javax.swing.SwingUtilities.isEventDispatchThread()) {
			render(events);
		} else {
			javax.swing.SwingUtilities.invokeLater(() -> render(events));
		}
	}

	private void render(List<RunEvent> events) {
		renderedRows = events;
		rows.clear();
		for (RunEvent event : events) {
			rows.addElement(rowText(event));
		}
	}
}
