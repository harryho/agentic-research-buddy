package ui;

import java.awt.BorderLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import ui.chrome.RegionHeader;

/**
 * The studio window: agent chat with proposal cards (left), canvas (center), log dock
 * (bottom), flow tree (right), and the gated run controls. The shell is assembly only -
 * every behavior lives in the panels' models, the agent loop, and the engine, which is why
 * the machine-checked surface stays headless-testable.
 */
public class StudioShell {

	private StudioShell() {
	}

	public static void main(String[] args) throws Exception {
		if (args.length >= 2 && args[0].equals("smoke")) {
			runSmoke(Path.of(args[1]));
			return;
		}
		if (java.awt.GraphicsEnvironment.isHeadless()) {
			System.out.println("headless environment: the studio shell needs a display");
			return;
		}
		Path workDir = Path.of(args.length > 0 ? args[0] : "workspace");
		SwingUtilities.invokeLater(() -> {
			try {
				build(workDir).setVisible(true);
			} catch (RuntimeException e) {
				System.out.println("shell failed to start: " + e.getMessage());
			}
		});
	}

	/**
	 * The packaged smoke pass: no display needed - the same headless engine surface the
	 * machine tests use. Creates a project, ships the demo into it, drives the gated path
	 * through a full run, and prints the artifacts it landed so the smoke script can
	 * assert them in open formats under the workspace root.
	 */
	static void runSmoke(Path workDir) throws Exception {
		core.persist.Library library = new core.persist.Library(workDir);
		library.createProject("smoke");
		core.model.FlowDocument doc = library.copyDemo("gradrate-ols", "smoke");
		Files.writeString(workDir.resolve("gradrate.csv"), "hours,gradrate\n2,50\n4,60\n7,80\n");
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(42L).workDir(workDir));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "smoke");
		engine.userConfirmBuild("card-1", "smoke");
		engine.materialize("smoke");
		engine.userConfirmRun("smoke");
		core.engine.RunHandle handle = engine.startRun("smoke");
		handle.future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		Path versionZip = library.projectDir("smoke").resolve("v" + doc.version() + ".flow.zip");
		Path runLog = workDir.resolve("runs").resolve("run-" + handle.runId() + ".jsonl");
		System.out.println("[smoke] project created: " + library.projectDir("smoke"));
		System.out.println("[smoke] demo copied: v" + doc.version() + " thread attached");
		System.out.println("[smoke] run " + handle.runId() + " completed: "
				+ engine.runLogReplay().size() + " events");
		System.out.println("[smoke] version artifact: " + versionZip + " ("
				+ (Files.exists(versionZip) ? Files.size(versionZip) : -1) + " bytes)");
		System.out.println("[smoke] run log artifact: " + runLog + " ("
				+ (Files.exists(runLog) ? Files.size(runLog) : -1) + " bytes)");
		if (!Files.exists(versionZip) || !Files.exists(runLog)) {
			System.out.println("[smoke] FAIL: expected artifacts missing");
			System.exit(3);
		}
		System.out.println("[smoke] PASS");
	}

	private static StudioActions lastActions;

	private static Runnable lastRefresh;

	/** The shell's state projector - lets tests refresh the same way UI events do. */
	public static Runnable lastRefresh() {
		return lastRefresh == null ? () -> {
		} : lastRefresh;
	}

	/** The actions of the most recently built shell - the render harness drives the real journey. */
	public static StudioActions lastActions() {
		return lastActions;
	}

	/** The render harness assembles the same composition; keep it reachable across packages. */
	public static JFrame buildForRender(Path workDir) {
		return build(workDir);
	}

	static JFrame build(Path workDir) {
		com.formdev.flatlaf.FlatLightLaf.setup();
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(42L).workDir(workDir));
		lastActions = actions;
		AgentChatPanel chat = new AgentChatPanel();
		CanvasPanel canvas = new CanvasPanel();
		LogDock dock = new LogDock();
		ConfirmCardPanel cards = new ConfirmCardPanel();
		core.persist.Library library;
		try {
			library = new core.persist.Library(workDir);
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
		javax.swing.JLabel gateLabel = new javax.swing.JLabel();
		// the projector is defined once every region exists; early callers go through the ref
		final Runnable[] refreshGateRef = new Runnable[] { () -> {
		} };
		Runnable refreshGate = () -> refreshGateRef[0].run();
		core.persist.Storyboards storyboards;
		try {
			storyboards = new core.persist.Storyboards(workDir);
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
		ui.canvas.LayoutStore layoutStore = new ui.canvas.LayoutStore(workDir.resolve("layout"));
		// one live requirement thread per conversation - the flow a tab belongs to, and the
		// scratch conversation; the agent's grounding follows the tab on screen
		java.util.Map<String, agent.SessionThread> sessions = new java.util.LinkedHashMap<>();
		LibraryPanel tree = new LibraryPanel(library, label -> {
			try {
				if (label.startsWith("demo:")) {
					String demo = label.substring("demo:".length());
					actions.openDemo(demo);
					core.persist.FlowStore.LoadedFlow loaded = library.openDemo(demo);
					openConversation(chat, sessions, "demo:" + demo, demo + ".rmls",
							loaded.thread());
				} else if (label.startsWith("version:")) {
					String[] parts = label.split(":");
					core.persist.Library.FlowRef ref = core.persist.Library.ref(parts[1]);
					int version = Integer.parseInt(parts[2]);
					actions.adopt(library.openVersion(ref, version));
					openConversation(chat, sessions, ref.key(), ref.name() + ".rmls",
							library.openVersionThread(ref, version));
				} else if (label.startsWith("flow:")) {
					core.persist.Library.FlowRef ref = core.persist.Library
							.ref(label.substring("flow:".length()));
					java.util.List<Integer> versions = library.versions(ref);
					if (!versions.isEmpty()) {
						int latest = versions.get(versions.size() - 1);
						actions.adopt(library.openVersion(ref, latest));
						openConversation(chat, sessions, ref.key(), ref.name() + ".rmls",
								library.openVersionThread(ref, latest));
					}
				} else if ("chip:new".equals(label)) {
					chat.model().addMessage("system",
							"new flow: open a demo and it copies into your project; the agent can draft from there");
					chat.input().requestFocusInWindow();
				} else if ("chip:agent-draft".equals(label)) {
					chat.input().requestFocusInWindow();
					chat.model().addMessage("system", "ask the agent to draft the flow in the chat");
				}
				canvas.refresh();
			} catch (java.io.IOException e) {
				chat.model().addMessage("system", "open failed: " + e.getMessage());
			}
			refreshGate.run();
		}, actions, storyboards);
		tree.researchMaps().onOpen(name -> {
			storyboards.open(name).ifPresent(board -> {
				actions.adopt(board.flow());
				board.positions().forEach((nodeId, xy) -> layoutStore.move(board.flow().name(), nodeId, xy[0], xy[1]));
				canvas.refresh();
				chat.model().addMessage("system", "opened the saved view '" + name + "' on the canvas");
			});
		});
		tree.researchMaps().onSave(marker -> {
			core.model.FlowDocument open = actions.document();
			if (open == null) {
				chat.model().addMessage("system", "open a flow first - a saved view is a flow's canvas");
				return;
			}
			String name = javax.swing.JOptionPane.showInputDialog(null, "name this view:", open.name());
			if (name == null || name.isBlank()) {
				return;
			}
			try {
				java.util.Map<String, double[]> positions = new java.util.LinkedHashMap<>();
				layoutStore.positions(open.name()).forEach((nodeId, pos) -> positions.put(nodeId,
						new double[] { pos.x(), pos.y() }));
				storyboards.save(name.trim(), open, positions);
				tree.refresh();
				chat.model().addMessage("system", "saved the canvas view as '" + name.trim() + "'");
			} catch (java.io.IOException | IllegalArgumentException e) {
				chat.model().addMessage("system", "save refused: " + e.getMessage());
			}
		});
		tree.selectedFlow().onRun(project -> reportState(gateLabel, actions, () -> actions.startRun()));
		tree.selectedFlow().onStop(project -> reportState(gateLabel, actions, actions::stop));
		tree.selectedFlow().onRename(flowKey -> renameFlow(library, tree, chat, flowKey));
		tree.selectedFlow().onMove(flowKey -> moveFlow(library, tree, chat, flowKey));
		tree.selectedFlow().onDuplicate(flowKey -> duplicateFlow(library, tree, chat, flowKey));
		tree.selectedFlow().onDelete(flowKey -> deleteFlow(library, tree, chat, flowKey));
		tree.selectedFlow().onExport(flowKey -> exportFlow(library, chat, flowKey, workDir));
		tree.selectedFlow().onHistory(flowKey -> {
			java.util.List<Integer> versions = library.versions(core.persist.Library.ref(flowKey));
			chat.model().addMessage("system", flowKey + " history: v" + versions + " · thread "
					+ (actions.document().threadId()));
		});
		tree.selectedFlow().onThread(project -> chat.model().addMessage("system",
				"requirement thread: " + actions.document().threadId()));
		cards.onChange(() -> refreshGateRef[0].run());
		actions.bind(dock.model());
		dock.onError(event -> {
			canvas.errorClick(event.nodeId(), event.message());
			chat.model().openDiagnosis(event.nodeId(), event.message());
		});
		canvas.onRefusal(message -> chat.model().addMessage("system", message));
		canvas.bind(new ui.canvas.FlowGraphAdapter(actions, layoutStore));

		// agent wiring: the provider is configuration the studio reads, the grounded loop
		// stages cards that apply through the gate, and the connection degrades honestly
		agent.ProviderSession providerSession = new agent.ProviderSession(workDir);
		agent.AgentDrafts drafts = new agent.AgentDrafts(actions.engine());
		// one live requirement thread per conversation: the flow a tab belongs to, and the
		// scratch conversation. The agent's grounding follows the tab on screen.
		java.util.function.Supplier<agent.SessionThread> currentSession = () -> {
			String key = chat.currentTab().key();
			return sessions.computeIfAbsent(key,
					k -> new agent.SessionThread("thread-" + k.replaceAll("[^A-Za-z0-9]+", "-")));
		};
		agent.ToolRegistry tools = new agent.ToolRegistry();
		agent.AgentTools.install(tools, actions.engine(), drafts, workDir,
				() -> currentSession.get().snapshot(),
				() -> agent.FlowGraphIds.of(actions.engine()));
		agent.AgentLoop loop = new agent.AgentLoop(providerSession.provider(), tools,
				providerSession.model(),
				() -> agent.Grounding.assembleOrder(actions.engine(), currentSession.get().snapshot(),
						workDir, attachedDatasets(chat), actions.engine().runLogReplay(),
						attachedSources(library, chat, actions)),
				4000);
		actions.attachAgent(loop, drafts);
		// the connection is checked without blocking the studio: the chat works either way
		final String[] announced = { "" };
		Runnable announceBanner = () -> {
			String line = providerSession.bannerLine();
			if (!line.equals(announced[0])) {
				announced[0] = line;
				chat.model().addMessage("system", line);
			}
			chat.input().setEnabled(providerSession.available());
		};
		announceBanner.run();
		providerSession.probeAsync(state -> javax.swing.SwingUtilities.invokeLater(announceBanner));
		cards.bind(drafts, actions.document());
		chat.input().addActionListener(e -> {
			String text = chat.input().getText().trim();
			if (text.isEmpty() || !actions.agentAvailable()) {
				return;
			}
			chat.input().setText("");
			currentSession.get().add("user", text);
			chat.model().addMessage("user", text);
			new Thread(() -> {
				agent.AgentLoop.Outcome outcome = actions.agentLoop().run(text);
				SwingUtilities.invokeLater(() -> {
					if (outcome.kind() == agent.AgentLoop.Kind.PROPOSAL_STAGED) {
						chat.model().addMessage("agent", outcome.message() + " (card " + outcome.cardId() + ")");
					} else {
						chat.model().addMessage("agent", outcome.message());
					}
					cards.refresh();
					canvas.refresh();
				});
			}, "agent-loop").start();
		});

		// gated run controls: every button is one engine primitive in the gated order
		JPanel runControls = new JPanel(new java.awt.FlowLayout());
		JTextField cardField = new JTextField("card-1", 10);
		runControls.add(cardField);
		runControls.add(gateLabel);
		JButton confirmBuild = new JButton("confirm build");
		JButton materialize = new JButton("materialize");
		JButton confirmRun = new JButton("confirm run");
		JButton start = new JButton("start run");
		JButton stop = new JButton("stop");
		runControls.add(confirmBuild);
		runControls.add(materialize);
		runControls.add(confirmRun);
		runControls.add(start);
		runControls.add(stop);
		confirmBuild.addActionListener(e -> reportState(gateLabel, actions, () -> {
			actions.confirmBuild(cardField.getText().trim());
			canvas.refresh();
		}));
		materialize.addActionListener(e -> reportState(gateLabel, actions, () -> {
			actions.materialize();
			canvas.refresh();
		}));
		confirmRun.addActionListener(e -> reportState(gateLabel, actions, actions::confirmRun));
		start.addActionListener(e -> reportState(gateLabel, actions, () -> {
			actions.startRun().future().handle((result, error) -> {
				SwingUtilities.invokeLater(() -> {
					canvas.refresh();
					gateLabel.setText("gate: " + actions.gateState() + "   actor: user");
				});
				return null;
			});
		}));
		stop.addActionListener(e -> reportState(gateLabel, actions, actions::stop));

		JPanel chatColumn = new JPanel(new BorderLayout());
		chatColumn.add(chat, BorderLayout.CENTER);
		JPanel south = new JPanel(new BorderLayout());
		ui.chat.SummaryCardView summaryCard = new ui.chat.SummaryCardView("card-1");
		summaryCard.onConfirm(cardId -> reportState(gateLabel, actions, () -> {
			actions.confirmBuild(cardId);
			canvas.refresh();
		}));
		south.add(summaryCard, BorderLayout.NORTH);
		south.add(cards, BorderLayout.SOUTH);
		JPanel confirmStack = new JPanel(new BorderLayout());
		confirmStack.add(south, BorderLayout.CENTER);
		confirmStack.setVisible(false);
		chatColumn.add(confirmStack, BorderLayout.SOUTH);
		JPanel centerColumn = new JPanel(new BorderLayout());
		centerColumn.add(canvas, BorderLayout.CENTER);
		centerColumn.add(runControls, BorderLayout.SOUTH);

		java.awt.Color headerDark = new java.awt.Color(0x2B2B3A);
		RegionHeader chatHeader = new RegionHeader("①", "AGENT CHAT — clarifies requirements",
				java.awt.Color.RED, headerDark);
		RegionHeader canvasHeader = new RegionHeader("②",
				"FLOW CANVAS — built by the agent after confirmation", "◄ editable by hand afterwards",
				new java.awt.Color(0x6B6B7E), headerDark);
		RegionHeader logHeader = new RegionHeader("③", "RUN LOG — live flow output: info / warn / error",
				new java.awt.Color(0xE8E8F0), new java.awt.Color(0x1F2440));
		RegionHeader flowsHeader = new RegionHeader("④", "RESEARCH FLOWS", java.awt.Color.RED, headerDark);

		JPanel chatRegion = new JPanel(new BorderLayout());
		chatRegion.add(chatHeader, BorderLayout.NORTH);
		chatRegion.add(chatColumn, BorderLayout.CENTER);
		JPanel logRegion = new JPanel(new BorderLayout());
		logRegion.add(logHeader, BorderLayout.NORTH);
		logRegion.add(dock, BorderLayout.CENTER);
		JSplitPane centerSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, centerColumn, logRegion);
		centerSplit.setResizeWeight(0.72);
		JPanel canvasRegion = new JPanel(new BorderLayout());
		canvasRegion.add(canvasHeader, BorderLayout.NORTH);
		canvasRegion.add(centerSplit, BorderLayout.CENTER);
		JPanel flowsRegion = new JPanel(new BorderLayout());
		flowsRegion.add(flowsHeader, BorderLayout.NORTH);
		flowsRegion.add(tree, BorderLayout.CENTER);
		// no region ever collapses to nothing, at any window size or scaling
		chatRegion.setMinimumSize(new java.awt.Dimension(300, 200));
		logRegion.setMinimumSize(new java.awt.Dimension(420, 120));
		canvasRegion.setMinimumSize(new java.awt.Dimension(420, 240));
		flowsRegion.setMinimumSize(new java.awt.Dimension(210, 300));
		JSplitPane inner = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, canvasRegion, flowsRegion);
		inner.setResizeWeight(0.8);
		JSplitPane outer = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, chatRegion, inner);
		outer.setResizeWeight(0.22);

		JFrame frame = new JFrame("Agentic Research Buddy — V0.3");
		frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

		Map<String, Runnable> routes = new java.util.HashMap<>();
		routes.put("workspace.open", () -> {
			javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(workDir.toFile());
			chooser.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
			chooser.showOpenDialog(frame);
		});
		routes.put("workspace.import", () -> {
			javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(workDir.toFile());
			if (chooser.showOpenDialog(frame) == javax.swing.JFileChooser.APPROVE_OPTION) {
				try {
					core.persist.RmlsImportAdapter.Imported imported = core.persist.RmlsImportAdapter
							.importFlow(chooser.getSelectedFile().toPath());
					seedLegacyLayout(layoutStore, imported);
					actions.adopt(imported.document());
					canvas.refresh();
				} catch (java.io.IOException e) {
					chat.model().addMessage("system", "import failed: " + e.getMessage());
				}
			}
		});
		routes.put("workspace.exit", frame::dispose);
		routes.put("view.resetLayout", () -> {
			frame.setSize(1903, 1192);
			frame.validate();
			layoutDividers(frame);
		});
		routes.put("run.confirmBuild", () -> reportState(gateLabel, actions, () -> {
			actions.confirmBuild(cardField.getText().trim());
			canvas.refresh();
		}));
		routes.put("run.materialize", () -> reportState(gateLabel, actions, () -> {
			actions.materialize();
			canvas.refresh();
		}));
		routes.put("run.confirmRun", () -> reportState(gateLabel, actions, actions::confirmRun));
		routes.put("run.start", () -> reportState(gateLabel, actions, () -> {
			actions.startRun().future().handle((result, error) -> {
				SwingUtilities.invokeLater(() -> {
					canvas.refresh();
					gateLabel.setText("gate: " + actions.gateState() + "   actor: user");
				});
				return null;
			});
		}));
		routes.put("run.stop", () -> reportState(gateLabel, actions, actions::stop));
		routes.put("agent.clearChat", () -> chat.model().clear());
		routes.put("agent.modelSetup", () -> openModelSetup(frame, workDir, providerSession, loop, chat));
		routes.put("agent.attachDataset", () -> attachDataset(frame, workDir, chat));
		routes.put("agent.attachFlow", () -> attachFlow(library, chat));
		routes.put("agent.explainNode", () -> explainNode(chat, canvas, actions, currentSession));
		routes.put("tools.exportLog", () -> {
			try {
				java.util.List<String> lines = new java.util.ArrayList<>();
				java.util.Collections.list(dock.rowsForInspection().elements()).forEach(lines::add);
				Files.write(workDir.resolve("runs").resolve("log-export.txt"), lines);
				chat.model().addMessage("system", "run log exported to runs/log-export.txt");
			} catch (java.io.IOException e) {
				chat.model().addMessage("system", "export failed: " + e.getMessage());
			}
		});
		routes.put("window.focusChat", () -> chat.requestFocusInWindow());
		routes.put("window.focusCanvas", () -> canvas.requestFocusInWindow());
		routes.put("window.focusLog", () -> dock.requestFocusInWindow());
		routes.put("window.focusLibrary", () -> tree.requestFocusInWindow());
		routes.put("help.about", () -> javax.swing.JOptionPane.showMessageDialog(frame,
				"Agentic Research Buddy V0.3 — local-first, single process, no telemetry.",
				"about", javax.swing.JOptionPane.INFORMATION_MESSAGE));
		frame.setJMenuBar(ui.chrome.MenuBarFactory.create(routes::get));

		refreshGateRef[0] = () -> {
			core.engine.GateState state = actions.gateState();
			gateLabel.setText("gate: " + state + "   actor: user");
			boolean proposalAwaitingDecision = state == core.engine.GateState.PROPOSED
					|| state == core.engine.GateState.CONFIRMED_BUILD;
			confirmStack.setVisible(proposalAwaitingDecision);
			if (proposalAwaitingDecision) {
				summaryCard.showSummary(actions.document());
			}
			runControls.setVisible(actions.document() != null);
		};
		lastRefresh = refreshGateRef[0];
		refreshGateRef[0].run();
		JPanel content = new JPanel(new BorderLayout());
		content.add(outer, BorderLayout.CENTER);
		content.add(new ui.chrome.FooterStrip(), BorderLayout.SOUTH);
		frame.setContentPane(content);
		frame.getRootPane().putClientProperty("workspace", workDir);
		frame.getRootPane().putClientProperty("confirmStack", confirmStack);
		frame.getRootPane().putClientProperty("runControls", runControls);
		frame.setSize(1903, 1192);
		frame.setLocationRelativeTo(null);
		// the pinned proportions apply once the frame has a real size: on first show and on
		// every resize of the frame or any split
		pinOnResize(frame, outer);
		pinOnResize(frame, inner);
		pinOnResize(frame, centerSplit);
		Runnable pin = () -> javax.swing.SwingUtilities.invokeLater(() -> layoutDividers(frame));
		frame.addWindowListener(new java.awt.event.WindowAdapter() {
			@Override
			public void windowOpened(java.awt.event.WindowEvent e) {
				pin.run();
			}
		});
		frame.addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				pin.run();
			}
		});
		return frame;
	}

	/**
	 * Pins the three splits to the sketch's proportions at the frame's current size. Each
	 * split also carries its own resize listener, so the pin lands with final sizes no
	 * matter when the first layout completes.
	 */
	private static void layoutDividers(JFrame frame) {
		java.util.List<JSplitPane> splits = new java.util.ArrayList<>();
		collectSplits(frame.getContentPane(), splits);
		if (splits.size() < 3) {
			return;
		}
		JSplitPane outer = splits.get(0);
		JSplitPane inner = splits.get(1);
		JSplitPane centerSplit = splits.get(2);
		if (outer.getWidth() <= 0 || inner.getWidth() <= 0 || centerSplit.getHeight() <= 0) {
			return;
		}
		// proportional locations: the split converts them against its own current size, so
		// the sketch's proportions survive maximize, HiDPI scaling, and any window size -
		// no pixel arithmetic that can fall behind a resize
		outer.setDividerLocation(0.22);
		inner.setDividerLocation(0.8077);
		centerSplit.setDividerLocation(0.72);
	}

	private static void pinOnResize(JFrame frame, java.awt.Component component) {
		component.addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				layoutDividers(frame);
			}
		});
	}

	private static void collectSplits(java.awt.Component root, java.util.List<JSplitPane> into) {
		if (root instanceof JSplitPane split) {
			into.add(split);
		}
		if (root instanceof java.awt.Container container) {
			for (java.awt.Component child : container.getComponents()) {
				collectSplits(child, into);
			}
		}
	}

	private static void runQuietly(Runnable action) {
		try {
			action.run();
		} catch (RuntimeException e) {
			// gate refusals are expected user-facing events; the dock/chat carry them
			System.out.println("control refused: " + e.getMessage());
		}
	}

	private static void reportState(javax.swing.JLabel gateLabel, StudioActions actions, Runnable action) {
		runQuietly(action);
		gateLabel.setText("gate: " + actions.gateState() + "   actor: user");
	}

	// ---- the flow operations, each one asking the human first -------------------------

	private static void renameFlow(core.persist.Library library, LibraryPanel tree,
			ui.AgentChatPanel chat, String flowKey) {
		core.persist.Library.FlowRef ref = core.persist.Library.ref(flowKey);
		String name = javax.swing.JOptionPane.showInputDialog(null, "new name for " + flowKey + ":",
				ref.name());
		if (name == null || name.isBlank()) {
			return;
		}
		try {
			core.persist.Library.FlowRef renamed = library.renameFlow(ref, name.trim());
			tree.refresh();
			tree.select(renamed.key());
			chat.model().addMessage("system", "renamed " + flowKey + " to " + renamed.key());
		} catch (java.io.IOException | IllegalArgumentException e) {
			chat.model().addMessage("system", "rename refused: " + e.getMessage());
		}
	}

	private static void moveFlow(core.persist.Library library, LibraryPanel tree,
			ui.AgentChatPanel chat, String flowKey) {
		java.util.List<String> folders = new java.util.ArrayList<>();
		folders.add("(no folder)");
		folders.addAll(library.groups());
		javax.swing.JComboBox<String> choice = new javax.swing.JComboBox<>(folders.toArray(String[]::new));
		int answer = javax.swing.JOptionPane.showConfirmDialog(null, choice,
				"move " + flowKey + " to", javax.swing.JOptionPane.OK_CANCEL_OPTION);
		if (answer != javax.swing.JOptionPane.OK_OPTION) {
			return;
		}
		String target = String.valueOf(choice.getSelectedItem());
		String group = target.startsWith("(") ? "" : target;
		try {
			core.persist.Library.FlowRef moved = library.moveFlow(core.persist.Library.ref(flowKey), group);
			tree.refresh();
			tree.select(moved.key());
			chat.model().addMessage("system", "moved " + flowKey + " to " + moved.key());
		} catch (java.io.IOException | IllegalArgumentException e) {
			chat.model().addMessage("system", "move refused: " + e.getMessage());
		}
	}

	private static void duplicateFlow(core.persist.Library library, LibraryPanel tree,
			ui.AgentChatPanel chat, String flowKey) {
		core.persist.Library.FlowRef ref = core.persist.Library.ref(flowKey);
		String name = javax.swing.JOptionPane.showInputDialog(null, "copy " + flowKey + " as:",
				ref.name() + "-copy");
		if (name == null || name.isBlank()) {
			return;
		}
		try {
			core.persist.Library.FlowRef copy = library.duplicateFlow(ref, name.trim(), ref.group());
			tree.refresh();
			tree.select(copy.key());
			chat.model().addMessage("system", "copied " + flowKey + " to " + copy.key());
		} catch (java.io.IOException | IllegalArgumentException e) {
			chat.model().addMessage("system", "copy refused: " + e.getMessage());
		}
	}

	/**
	 * The datasets the human attached to this conversation. With none attached the studio
	 * still grounds on the workspace's default dataset, as it always has.
	 */
	static List<String> attachedDatasets(ui.AgentChatPanel chat) {
		List<String> datasets = new java.util.ArrayList<>();
		for (ui.AgentChatPanel.Attachment attachment : chat.currentTab().attachmentsOfKind("dataset")) {
			datasets.add(attachment.id());
		}
		return datasets.isEmpty() ? List.of("data.csv") : datasets;
	}

	/**
	 * The attached sources the grounding carries: the attached flows' content and the node
	 * the question is about - both citable, so the agent's answer can point at them.
	 */
	static List<agent.Grounding.Source> attachedSources(core.persist.Library library,
			ui.AgentChatPanel chat, StudioActions actions) {
		List<agent.Grounding.Source> sources = new java.util.ArrayList<>();
		java.util.Map<String, core.model.FlowDocument> flows = new java.util.LinkedHashMap<>();
		for (ui.AgentChatPanel.Attachment attachment : chat.currentTab().attachmentsOfKind("flow")) {
			core.persist.Library.FlowRef ref = core.persist.Library.ref(attachment.id());
			java.util.List<Integer> versions = library.versions(ref);
			if (!versions.isEmpty()) {
				flows.put(attachment.id(),
						library.openVersion(ref, versions.get(versions.size() - 1)));
			}
		}
		sources.addAll(agent.Grounding.flowSources(flows));
		for (ui.AgentChatPanel.Attachment attachment : chat.currentTab().attachmentsOfKind("node")) {
			core.model.Node node = actions.document() == null ? null
					: actions.document().nodes().stream()
							.filter(n -> n.id().equals(attachment.id())).findFirst().orElse(null);
			sources.addAll(agent.Grounding.nodeSource(attachment.id(), node));
		}
		return sources;
	}

	/** Attaches a dataset: its schema joins the grounding, the file itself does not. */
	private static void attachDataset(JFrame frame, Path workDir, ui.AgentChatPanel chat) {
		javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(workDir.toFile());
		chooser.setDialogTitle("attach a dataset");
		if (chooser.showOpenDialog(frame) != javax.swing.JFileChooser.APPROVE_OPTION) {
			return;
		}
		Path picked = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
		Path root = workDir.toAbsolutePath().normalize();
		if (!picked.startsWith(root)) {
			chat.model().addMessage("system",
					"attach refused: the dataset must live in the workspace (" + root + ")");
			return;
		}
		String relative = root.relativize(picked).toString().replace('\\', '/');
		chat.attach(new ui.AgentChatPanel.Attachment("dataset", relative, picked.getFileName().toString()));
		chat.model().addMessage("system", "attached dataset " + relative);
	}

	/** Attaches a flow: its content joins the grounding and stays citable. */
	private static void attachFlow(core.persist.Library library, ui.AgentChatPanel chat) {
		java.util.List<String> keys = new java.util.ArrayList<>();
		for (core.persist.Library.FlowRef ref : library.flows()) {
			keys.add(ref.key());
		}
		if (keys.isEmpty()) {
			chat.model().addMessage("system", "attach refused: there are no flows in the library yet");
			return;
		}
		String chosen = (String) javax.swing.JOptionPane.showInputDialog(null,
				"attach which flow?", "attach flow", javax.swing.JOptionPane.QUESTION_MESSAGE, null,
				keys.toArray(), keys.get(0));
		if (chosen == null) {
			return;
		}
		core.persist.Library.FlowRef ref = core.persist.Library.ref(chosen);
		java.util.List<Integer> versions = library.versions(ref);
		if (versions.isEmpty()) {
			return;
		}
		chat.attach(new ui.AgentChatPanel.Attachment("flow", chosen, ref.name() + ".rmls"));
		chat.model().addMessage("system", "attached flow " + chosen);
	}

	/**
	 * Explains the selected node: the node's parameters join the grounding, so the answer
	 * cites them. It is an ordinary chat turn - no second answer path.
	 */
	private static void explainNode(ui.AgentChatPanel chat, CanvasPanel canvas, StudioActions actions,
			java.util.function.Supplier<agent.SessionThread> currentSession) {
		String nodeId = canvas.selectedNodeId();
		if (nodeId == null || actions.document() == null) {
			chat.model().addMessage("system", "select a node on the canvas first");
			return;
		}
		chat.attach(new ui.AgentChatPanel.Attachment("node", nodeId, nodeId));
		String question = "explain node " + nodeId;
		currentSession.get().add("user", question);
		chat.model().addMessage("user", question);
		new Thread(() -> {
			agent.AgentLoop.Outcome outcome = actions.agentLoop().run(question);
			javax.swing.SwingUtilities.invokeLater(() ->
					chat.model().addMessage("agent", outcome.message()));
		}, "agent-loop").start();
	}

	/**
	 * Opens the conversation of a flow: its tab carries that flow's requirement thread (the
	 * conversation of record), and the live session resumes from the same thread.
	 */
	private static void openConversation(ui.AgentChatPanel chat,
			java.util.Map<String, agent.SessionThread> sessions, String key, String title,
			core.model.RequirementThread thread) {
		chat.openFlow(key, title, thread);
		sessions.computeIfAbsent(key,
				k -> agent.SessionThread.resumed(thread == null ? "thread-" + k : thread.threadId(), thread));
	}

	/**
	 * The model setup: the human picks a provider, the studio saves it locally and swaps
	 * the live provider in place - the next chat turn already uses it, no restart.
	 */
	private static void openModelSetup(JFrame frame, Path workDir, agent.ProviderSession session,
			agent.AgentLoop loop, ui.AgentChatPanel chat) {
		ui.ModelSetupDialog dialog = new ui.ModelSetupDialog(frame, workDir, session.setup(),
				chosen -> {
					session.apply(chosen);
					loop.setProvider(session.provider());
					chat.input().setEnabled(session.available());
					session.probeAsync(state -> javax.swing.SwingUtilities.invokeLater(() -> {
						chat.input().setEnabled(session.available());
						chat.model().addMessage("system", session.bannerLine());
					}));
				});
		dialog.setVisible(true);
	}

	/**
	 * Writes the selected flow as a legacy graph. A kind the legacy graph cannot express
	 * is refused by name — the export never writes a half-expressed flow.
	 */
	private static void exportFlow(core.persist.Library library, ui.AgentChatPanel chat, String flowKey,
			Path workDir) {
		core.persist.Library.FlowRef ref = core.persist.Library.ref(flowKey);
		java.util.List<Integer> versions = library.versions(ref);
		if (versions.isEmpty()) {
			chat.model().addMessage("system", "nothing to export: " + flowKey + " has no version");
			return;
		}
		int latest = versions.get(versions.size() - 1);
		javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(workDir.toFile());
		chooser.setSelectedFile(new java.io.File(ref.name() + ".rmls"));
		if (chooser.showSaveDialog(null) != javax.swing.JFileChooser.APPROVE_OPTION) {
			return;
		}
		try {
			core.persist.RmlsExportAdapter.export(library.openVersion(ref, latest),
					chooser.getSelectedFile().toPath());
			chat.model().addMessage("system", "exported " + flowKey + " to "
					+ chooser.getSelectedFile().getName());
		} catch (java.io.IOException | IllegalArgumentException e) {
			chat.model().addMessage("system", "export refused: " + e.getMessage());
		}
	}

	private static void deleteFlow(core.persist.Library library, LibraryPanel tree,
			ui.AgentChatPanel chat, String flowKey) {		core.persist.Library.FlowRef ref = core.persist.Library.ref(flowKey);
		try {
			boolean deleted = library.deleteFlow(ref, question -> javax.swing.JOptionPane
					.showConfirmDialog(null, question, "delete flow",
							javax.swing.JOptionPane.YES_NO_OPTION) == javax.swing.JOptionPane.YES_OPTION);
			if (deleted) {
				tree.refresh();
				chat.model().addMessage("system", "deleted " + flowKey);
			} else {
				chat.model().addMessage("system", "kept " + flowKey + " - the deletion was not confirmed");
			}
		} catch (java.io.IOException | IllegalArgumentException e) {
			chat.model().addMessage("system", "delete refused: " + e.getMessage());
		}
	}

	/**
	 * The ancestor's coordinates are in its own units with its own (63px) node boxes, so
	 * they cannot sit verbatim under our 150px boxes. A shipped demo keeps its own fitted
	 * cascade; any other legacy flow reflows in the ancestor's reading order (its stored
	 * x positions), wrapped across rows so nothing clips off the canvas.
	 */
	private static void seedLegacyLayout(ui.canvas.LayoutStore layoutStore,
			core.persist.RmlsImportAdapter.Imported imported) {
		String name = imported.document().name();
		if (!layoutStore.shippedPositions(name).isEmpty()) {
			return;
		}
		java.util.List<java.util.Map.Entry<String, double[]>> order = new java.util.ArrayList<>(
				imported.positions().entrySet());
		order.sort(java.util.Comparator.comparingDouble(e -> e.getValue()[0]));
		for (int i = 0; i < order.size(); i++) {
			layoutStore.move(name, order.get(i).getKey(),
					30 + (i % 4) * 210, 40 + (i / 4) * 170);
		}
	}
}
