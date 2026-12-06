package ui;

import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JPanel;
import ui.canvas.ArtifactPanel;
import ui.canvas.CanvasGestures;
import ui.canvas.FlowGraphAdapter;
import ui.canvas.LayoutStore;
import ui.canvas.NodeCell;
import ui.canvas.PropertyEditor;
import ui.canvas.WireRenderer;

/**
 * The canvas region: the JGraphT projection of the gate's document, painted with Java2D
 * (nodes at their layout positions, wires as edges). Clicks select nodes for the property
 * editor; error clicks highlight the failing node.
 */
public class CanvasPanel extends JPanel {

	private FlowGraphAdapter adapter;

	private final PropertyEditor propertyEditor = new PropertyEditor();

	private final JPanel artifactStack = new JPanel();

	private final List<ArtifactPanel> artifacts = new java.util.ArrayList<>();

	private String selectedNodeId;

	private String errorNodeId;

	/** The status dot's color: idle grey, running blue, ok green, error red. */
	public static java.awt.Color statusColor(String status) {
		return switch (status) {
			case "running" -> new java.awt.Color(0x4D9FFF);
			case "ok" -> new java.awt.Color(0x34A853);
			case "error" -> java.awt.Color.RED;
			default -> java.awt.Color.GRAY;
		};
	}

	private java.util.function.Consumer<String> selectHandler = id -> {
	};

	private CanvasGestures gestures;

	private java.util.function.Consumer<String> refusalHandler = message -> {
	};

	private boolean pressWasOnPort;

	public CanvasPanel() {
		setLayout(new java.awt.BorderLayout());
		artifactStack.setLayout(new javax.swing.BoxLayout(artifactStack, javax.swing.BoxLayout.Y_AXIS));
		add(artifactStack, java.awt.BorderLayout.EAST);
		add(propertyEditor, java.awt.BorderLayout.SOUTH);
		addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				NodeCell hit = hitTest(e.getX(), e.getY());
				if (hit != null) {
					selectedNodeId = hit.id();
					propertyEditor.show(node(hit.id()));
					selectHandler.accept(hit.id());
				} else {
					selectedNodeId = null;
					propertyEditor.show(null);
				}
				repaint();
			}

			@Override
			public void mousePressed(MouseEvent e) {
				NodeCell hit = hitTest(e.getX(), e.getY());
				pressWasOnPort = hit != null && e.getX() > layoutPoints().get(hit.id()).x() + NODE_W - 16;
			}

			@Override
			public void mouseReleased(MouseEvent e) {
				if (gestures == null || !pressWasOnPort) {
					return;
				}
				NodeCell releaseHit = hitTest(e.getX(), e.getY());
				pressWasOnPort = false;
				if (releaseHit != null && !releaseHit.id().equals(selectedNodeId)) {
					gestures.rewire(selectedNodeId, releaseHit.id());
					refresh();
				}
			}
		});
		addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
			@Override
			public void mouseDragged(MouseEvent e) {
				if (gestures == null || pressWasOnPort || selectedNodeId == null) {
					return;
				}
				LayoutStore.Pos p = layoutPoints().get(selectedNodeId);
				if (p != null && Math.abs(e.getX() - p.x()) + Math.abs(e.getY() - p.y()) > 3) {
					gestures.moveTo(selectedNodeId, e.getX() - NODE_W / 2.0, e.getY() - NODE_H / 2.0);
					repaint();
				}
			}
		});
		setFocusable(true);
		addKeyListener(new java.awt.event.KeyAdapter() {
			@Override
			public void keyPressed(java.awt.event.KeyEvent e) {
				if (e.getKeyCode() == java.awt.event.KeyEvent.VK_DELETE
						&& gestures != null && selectedNodeId != null) {
					gestures.delete(selectedNodeId);
					selectedNodeId = null;
					propertyEditor.show(null);
					refresh();
				}
			}
		});
	}

	/** How many nodes the current paint would draw - zero for the empty first-run state. */
	public int paintedNodeCount() {
		return layoutPoints().size();
	}

	/** Where a gesture refusal goes (the shell routes it to the chat). */
	public void onRefusal(java.util.function.Consumer<String> handler) {
		this.refusalHandler = handler;
	}

	/** Binds the canvas to an adapter (engine document + layout) and repaints. */
	public void bind(FlowGraphAdapter adapter) {
		this.adapter = adapter;
		this.gestures = new CanvasGestures(adapter, message -> {
			refusalHandler.accept(message);
			repaint();
		});
		refresh();
	}

	/** Re-projects the document; called after any edit or run-state change. */
	public void refresh() {
		if (adapter != null && node(selectedNodeId) == null) {
			selectedNodeId = null;
			propertyEditor.show(null);
		}
		if (adapter != null && errorNodeId != null && "green".equals(adapter.statusOf(errorNodeId))) {
			errorNodeId = null;
		}
		discoverArtifacts();
		repaint();
	}

	/** The run's artifact panels, discovered from the workspace's real output files. */
	public List<ArtifactPanel> artifactPanels() {
		return List.copyOf(artifacts);
	}

	private void discoverArtifacts() {
		if (adapter == null) {
			return;
		}
		java.nio.file.Path workDir = adapter.workDir();
		artifacts.clear();
		artifactStack.removeAll();
		// the artifacts belong to a run of THIS session: the stale metrics.csv or plot
		// a previous session left in the workspace must not resurrect at startup -
		// that old output block was the human's ask to remove
		core.engine.GateState state = adapter.gateState();
		boolean runInThisSession = state == core.engine.GateState.RUNNING
				|| state == core.engine.GateState.COMPLETED
				|| state == core.engine.GateState.FAILED_RUN
				|| state == core.engine.GateState.STOPPED;
		if (!runInThisSession) {
			artifactStack.revalidate();
			return;
		}
		java.nio.file.Path plot = workDir.resolve("residuals.png");
		if (java.nio.file.Files.exists(plot)) {
			ArtifactPanel panel = ArtifactPanel.plot(plot,
					"R.Graph — Residuals vs Fitted (OLS)");
			artifacts.add(panel);
			artifactStack.add(panel);
		}
		java.nio.file.Path metrics = workDir.resolve("metrics.csv");
		if (java.nio.file.Files.exists(metrics)) {
			ArtifactPanel panel = ArtifactPanel.metrics(
					ArtifactPanel.metricRows(metrics),
					"from the last run's eval output", "R.Display — model summary");
			artifacts.add(panel);
			artifactStack.add(panel);
		}
		artifactStack.revalidate();
	}

	public PropertyEditor propertyEditor() {
		return propertyEditor;
	}

	public void onSelect(java.util.function.Consumer<String> handler) {
		this.selectHandler = handler;
	}

	/** Highlights a failing node (from an error click or error event); null clears. */
	public void highlightError(String nodeId) {
		this.errorNodeId = nodeId;
		repaint();
	}

	public String selectedNodeId() {
		return selectedNodeId;
	}

	/** An error click selects AND highlights the failing node. */
	public String errorClick(String nodeId, String errorText) {
		this.selectedNodeId = nodeId;
		highlightError(nodeId);
		return nodeId;
	}

	public String errorNodeId() {
		return errorNodeId;
	}

	/** Where the line from the source center crosses the target box's border. */
	private static double[] boxEdge(double cx, double cy, double ox, double oy) {
		double dx = ox - cx;
		double dy = oy - cy;
		double k = Math.min(dx == 0 ? Double.MAX_VALUE : (NODE_W / 2.0) / Math.abs(dx),
				dy == 0 ? Double.MAX_VALUE : (NODE_H / 2.0) / Math.abs(dy));
		if (Double.isInfinite(k)) {
			return new double[] { cx, cy };
		}
		return new double[] { cx + dx * k, cy + dy * k };
	}

	private Map<String, Object> paramsOf(String nodeId) {
		core.model.Node n = node(nodeId);
		return n == null ? Map.of() : n.params();
	}

	private core.model.Node node(String nodeId) {
		if (adapter == null || nodeId == null || adapter.document() == null) {
			return null;
		}
		return adapter.document().nodes().stream()
				.filter(n -> n.id().equals(nodeId))
				.findFirst()
				.orElse(null);
	}

	private NodeCell hitTest(int x, int y) {
		if (adapter == null) {
			return null;
		}
		Map<String, LayoutStore.Pos> points = layoutPoints();
		for (NodeCell cell : adapter.graph().vertexSet()) {
			LayoutStore.Pos p = points.get(cell.id());
			if (p != null && x >= p.x() && x <= p.x() + NODE_W && y >= p.y() && y <= p.y() + NODE_H) {
				return cell;
			}
		}
		return null;
	}

	private static final int NODE_W = 150;

	private static final int NODE_H = 50;

	private Map<String, LayoutStore.Pos> layoutPoints() {
		Map<String, LayoutStore.Pos> points = new LinkedHashMap<>();
		if (adapter == null) {
			return points;
		}
		Map<String, LayoutStore.Pos> saved = adapter.positions();
		int i = 0;
		for (NodeCell cell : adapter.graph().vertexSet()) {
			LayoutStore.Pos sp = saved.get(cell.id());
			if (sp != null) {
				points.put(cell.id(), sp);
			} else {
				points.put(cell.id(), new LayoutStore.Pos(40 + (i % 3) * (NODE_W + 40),
						40 + (i / 3) * (NODE_H + 50)));
			}
			i++;
		}
		return points;
	}

	@Override
	protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		Graphics2D gfx = (Graphics2D) g;
		if (adapter == null || layoutPoints().isEmpty()) {
			// the guided first-run state: the canvas says what to do next
			gfx.setColor(new java.awt.Color(0x8A8A96));
			java.awt.FontMetrics metrics = gfx.getFontMetrics();
			String line1 = "no flow on the canvas yet";
			String line2 = "pick a demo flow from Research Flows, or ask the agent in chat to draft one";
			int cx = Math.max(80, getWidth() / 2);
			int cy = Math.max(40, getHeight() / 3);
			gfx.drawString(line1, cx - metrics.stringWidth(line1) / 2, cy);
			gfx.drawString(line2, cx - metrics.stringWidth(line2) / 2, cy + metrics.getHeight() + 6);
			return;
		}
		Map<String, LayoutStore.Pos> points = layoutPoints();
		for (String edge : adapter.graph().edgeSet()) {
			NodeCell from = adapter.graph().getEdgeSource(edge);
			NodeCell to = adapter.graph().getEdgeTarget(edge);
			LayoutStore.Pos a = points.get(from.id());
			LayoutStore.Pos b = points.get(to.id());
			if (a != null && b != null) {
				double sx = a.x() + NODE_W / 2;
				double sy = a.y() + NODE_H / 2;
				double tx = b.x() + NODE_W / 2;
				double ty = b.y() + NODE_H / 2;
				double[] start = boxEdge(sx, sy, tx, ty);
				double[] end = boxEdge(tx, ty, sx, sy);
				WireRenderer.drawWire(gfx, start[0], start[1], end[0], end[1]);
			}
		}
		for (Map.Entry<String, LayoutStore.Pos> e : points.entrySet()) {
			NodeCell cell = adapter.graph().vertexSet().stream()
					.filter(v -> v.id().equals(e.getKey()))
					.findFirst()
					.orElse(null);
			if (cell == null) {
				continue;
			}
			String status = adapter.statusOf(e.getKey());
			if (e.getKey().equals(errorNodeId)) {
				gfx.setPaint(new java.awt.Color(200, 60, 60));
			} else if (e.getKey().equals(selectedNodeId)) {
				gfx.setPaint(new java.awt.Color(60, 100, 200));
			} else {
				gfx.setPaint(new java.awt.Color(70, 130, 100));
			}
			gfx.fillRoundRect((int) e.getValue().x(), (int) e.getValue().y(), NODE_W, NODE_H, 12, 12);
			gfx.setPaint(java.awt.Color.WHITE);
			gfx.drawString(NodeCell.titleFor(cell.type(), paramsOf(e.getKey())),
					(int) e.getValue().x() + 24, (int) e.getValue().y() + 20);
			gfx.setPaint(new java.awt.Color(0x3A3A44));
			String subtitle = NodeCell.subtitleFor(cell.type(),
					paramsOf(e.getKey()));
			gfx.drawString(subtitle, (int) e.getValue().x() + 24, (int) e.getValue().y() + 38);
			gfx.setPaint(statusColor(status));
			gfx.fillOval((int) e.getValue().x() + 8, (int) e.getValue().y() + 10, 10, 10);
		}
	}

}
