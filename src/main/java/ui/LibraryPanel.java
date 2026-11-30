package ui;

import core.persist.FlowStore;
import core.persist.Library;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import ui.library.FlowTreeModel;
import ui.library.ResearchMapsCard;
import ui.library.SelectedFlowPanel;

/**
 * The flow tree region: the library's read-only demos, user projects, and their immutable
 * versions. The model is a plain projection of the library tree; the Swing tree renders it.
 */
public class LibraryPanel extends JPanel {

	public static class LibraryTreeModel {

		private final Library library;

		public LibraryTreeModel(Library library) {
			this.library = library;
		}

		public List<String> rows() {
			List<String> rows = new ArrayList<>();
			for (String demo : library.demos()) {
				rows.add("demo:" + demo);
			}
			for (String project : library.projects()) {
				rows.add("project:" + project);
				for (int version : library.versions(project)) {
					rows.add("version:" + project + ":" + version);
				}
			}
			return rows;
		}

		public LibraryTreeModel reload() {
			return this;
		}
	}

	private final Library library;

	private final JTree tree = new javax.swing.JTree();

	private final javax.swing.JTextField searchField = new javax.swing.JTextField() {
		@Override
		protected void paintComponent(java.awt.Graphics g) {
			super.paintComponent(g);
			if (getText().isEmpty() && prompt != null) {
				g.setColor(new java.awt.Color(0x8A8A94));
				g.setFont(g.getFont().deriveFont(java.awt.Font.ITALIC));
				g.drawString(prompt, getInsets().left + 4,
						getInsets().top + g.getFontMetrics().getAscent());
			}
		}
	};

	private final String prompt = "search flows…";

	private final ResearchMapsCard mapsCard = new ui.library.ResearchMapsCard();

	private final SelectedFlowPanel selectedFlow = new ui.library.SelectedFlowPanel();

	private java.util.function.Consumer<String> onOpen = name -> {
	};

	private StudioActions actions;

	private String selectedProject;

	public LibraryPanel(Library library) {
		this(library, name -> {
		});
	}

	/** Two-arg form keeps the plain open gesture; the shell passes actions for badges. */
	public LibraryPanel(Library library, java.util.function.Consumer<String> onOpen) {
		this(library, onOpen, null);
	}

	/** Region 4: search, the tree, the maps card, the selected-flow panel, the chips. */
	public LibraryPanel(Library library, java.util.function.Consumer<String> onOpen,
			StudioActions actions) {
		this.library = library;
		this.onOpen = onOpen;
		this.actions = actions;
		setLayout(new java.awt.BorderLayout());
		searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
			@Override
			public void insertUpdate(javax.swing.event.DocumentEvent e) {
				refresh();
			}

			@Override
			public void removeUpdate(javax.swing.event.DocumentEvent e) {
				refresh();
			}

			@Override
			public void changedUpdate(javax.swing.event.DocumentEvent e) {
				refresh();
			}
		});
		JPanel north = new JPanel(new java.awt.BorderLayout());
		north.add(searchField, java.awt.BorderLayout.NORTH);
		add(north, java.awt.BorderLayout.NORTH);
		add(new JScrollPane(tree), java.awt.BorderLayout.CENTER);
		JPanel south = new JPanel();
		south.setLayout(new javax.swing.BoxLayout(south, javax.swing.BoxLayout.Y_AXIS));
		// the strip stays narrow so the region's share of the split is not dragged wider
		mapsCard.setAlignmentX(0f);
		selectedFlow.setAlignmentX(0f);
		mapsCard.setMaximumSize(new java.awt.Dimension(220, 60));
		selectedFlow.setMaximumSize(new java.awt.Dimension(220, 88));
		south.add(mapsCard);
		south.add(selectedFlow);
		JPanel chips = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));
		JButton newChip = new JButton("[+] new");
		JButton draftChip = new JButton("let agent draft");
		newChip.addActionListener(e -> onOpen.accept("chip:new"));
		draftChip.addActionListener(e -> onOpen.accept("chip:agent-draft"));
		chips.add(newChip);
		chips.add(draftChip);
		chips.setMaximumSize(new java.awt.Dimension(220, 32));
		south.add(chips);
		javax.swing.JScrollPane southScroll = new javax.swing.JScrollPane(south,
				javax.swing.JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
				javax.swing.JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		add(southScroll, java.awt.BorderLayout.SOUTH);
		tree.addMouseListener(new java.awt.event.MouseAdapter() {
			@Override
			public void mouseClicked(java.awt.event.MouseEvent e) {
				javax.swing.tree.TreePath path = tree.getPathForLocation(e.getX(), e.getY());
				if (path == null) {
					return;
				}
				Object userObject = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
				String key = userObject instanceof FlowTreeModel.Label label
						? label.key()
						: String.valueOf(userObject);
				if (e.getClickCount() == 2) {
					open(key);
				} else {
					selectByKey(key);
				}
			}
		});
		refresh();
	}

	private String activeFlow() {
		return actions != null && actions.document() != null ? actions.document().name() : "";
	}

	private void open(String key) {
		try {
			if (key.startsWith("demo:")) {
				onOpen.accept(key);
			} else if (key.startsWith("version:")) {
				onOpen.accept(key);
			} else if (key.startsWith("flow:")) {
				onOpen.accept(key);
			} else {
				onOpen.accept(key);
			}
		} catch (RuntimeException ignored) {
			// the shell reports open failures; the tree stays put
		}
	}

	private void selectByKey(String key) {
		if (key.startsWith("flow:") || key.startsWith("project:")) {
			select(key.substring(key.indexOf(':') + 1));
		}
	}

	/** Shows the project's flow in the selected-flow panel from real library state. */
	public void select(String project) {
		selectedProject = project;
		try {
			java.util.List<Integer> versions = library.versions(project);
			if (versions.isEmpty()) {
				return;
			}
			int latest = versions.get(versions.size() - 1);
			core.model.FlowDocument doc = library.openVersion(project, latest);
			String author = doc.provenance() != null ? doc.provenance().author() : "";
			String attribution = "agent".equals(author) ? "agent-built" : "hand-built";
			String badge = actions != null ? actions.runBadge(project) : null;
			selectedFlow.show(project, latest, attribution, badge);
		} catch (RuntimeException e) {
			selectedFlow.show(project, 0, "?", null);
		}
	}

	/** Re-projects the library into the tree; called after installs, copies, and saves. */
	public final void refresh() {
		DefaultMutableTreeNode root = FlowTreeModel.build(library, activeFlow(),
				actions != null && actions.agentBuiltActive(), actions != null
						? actions::runBadge
						: name -> null,
				searchField.getText());
		tree.setModel(new DefaultTreeModel(root));
		for (int row = tree.getRowCount() - 1; row >= 0; row--) {
			tree.expandRow(row);
		}
		if (selectedProject != null) {
			select(selectedProject);
		}
	}

	public FlowStore.LoadedFlow openDemo(String name) {
		return library.openDemo(name);
	}

	/** The search prompt, for the render checks. */
	public String searchPrompt() {
		return prompt;
	}

	public ResearchMapsCard researchMaps() {
		return mapsCard;
	}

	public SelectedFlowPanel selectedFlow() {
		return selectedFlow;
	}

	public java.util.List<String> chipTexts() {
		return java.util.List.of("[+] new", "let agent draft");
	}
}
