package agent;

import core.engine.ColumnShapes;
import core.engine.FlowEngine;
import core.engine.RunEvent;
import core.model.FlowDocument;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The six shipping agent tools. Reads are honest engine/library reads; the two write tools
 * only stage cards in AgentDrafts - the flow document is untouched until the human
 * confirms. propose_flow validates composition with the engine's own column-shape rules,
 * so a wiring whose upstream cannot carry the columns an evaluation needs is refused at the
 * tool level, before any card exists.
 */
public final class AgentTools {

	private AgentTools() {
	}

	public static void install(ToolRegistry registry, FlowEngine engine, AgentDrafts drafts, Path workDir,
			Supplier<core.model.RequirementThread> threadSource, Supplier<java.util.Set<String>> citableSources) {
		install(registry, engine, drafts, workDir, threadSource, citableSources, null);
	}

	public static void install(ToolRegistry registry, FlowEngine engine, AgentDrafts drafts, Path workDir,
			Supplier<core.model.RequirementThread> threadSource, Supplier<java.util.Set<String>> citableSources,
			LibraryProposals proposals) {
		registry.register(registryDigest(engine));
		registry.register(datasetSchema(workDir));
		registry.register(runLog(engine));
		registry.register(requirementThread(threadSource));
		registry.register(proposeFlow(engine, drafts, workDir, citableSources));
		registry.register(proposeFlowJson(engine, drafts, workDir, threadSource));
		registry.register(proposeDiagnosis(engine, drafts));
		if (proposals != null) {
			registry.register(manageLibrary(proposals));
		}
	}

	/**
	 * Stages a COMPLETE flow document from one JSON object: the preferred path for
	 * "create a flow" asks. The document is validated with the studio's own checks
	 * (registry kinds, required parameters, column shapes) before staging; the errors
	 * come back named so the model can fix them all in one round.
	 */
	private static ToolRegistry.Tool proposeFlowJson(FlowEngine engine, AgentDrafts drafts, Path workDir,
			Supplier<core.model.RequirementThread> threadSource) {
		return new ToolRegistry.Tool() {
			@Override
			public String name() {
				return "propose_flow_json";
			}

			@Override
			public String description() {
				return "Stage a complete flow document from one JSON object ({\"json\": \"...\"}). "
						+ "The document carries name, nodes (id, type, params) and wires (from, to); "
						+ "kinds and required parameters must come from the registry digest. The "
						+ "document is validated before staging; validation errors are returned named. "
						+ "Staging never builds or runs; the human confirms.";
			}

			@Override
			public Map<String, String> params() {
				return Map.of("json", "string", "rationale", "string");
			}

			@Override
			public ToolResult execute(Map<String, Object> args) {
				String json = String.valueOf(args.getOrDefault("json", ""));
				if (json.isBlank() || "null".equals(json)) {
					return ToolResult.refused("the \"json\" argument is required");
				}
				FlowJsonValidator.Result result = FlowJsonValidator.validate(json,
						engine.registryView(), workDir);
				if (!result.ok()) {
					return ToolResult.refused("the flow document is invalid: "
							+ String.join("; ", result.errors()));
				}
				// the v0.5 output contract: the json document is the intermediate - the
				// confirm delivers the flow FILE the library lists as <name>.rmls, so the
				// card carries the save target and the name is checked at stage time
				String flowName = result.document().name() == null ? ""
						: result.document().name().replaceAll("(?i)\\.rmls$", "").trim();
				if (flowName.isBlank()) {
					return ToolResult.refused("the flow document needs a \"name\" - it names "
							+ "the flow file the confirm will save");
				}
				try {
					core.persist.Names.check(flowName);
				} catch (RuntimeException badName) {
					return ToolResult.refused("the flow name \"" + flowName + "\" is not usable "
							+ "as a file name: " + badName.getMessage());
				}
				// a document staged while one is already pending updates THAT card - a
				// model that repeats its block must not flood the panel with duplicates
				String pendingCard = String.valueOf(args.getOrDefault("__pendingCard", ""));
				boolean updatePending = !"null".equals(pendingCard) && !pendingCard.isBlank()
						&& drafts.get(pendingCard) != null && drafts.get(pendingCard).diagnosis() == null;
				String rationale = String.valueOf(args.getOrDefault("rationale",
						"the flow the human asked for"));
				AgentDrafts.Draft draft = updatePending
						? drafts.update(pendingCard, result.document(), rationale)
						: drafts.stage(result.document(), rationale, Map.of("fields", "schema:flow-json"),
								flowName, threadSource.get());
				return ToolResult.ok((updatePending ? "updated card " : "staged card awaiting human confirm: ")
						+ draft.cardId() + " carries the " + result.document().nodes().size() + "-node flow"
						+ "; confirming saves it as " + flowName + ".rmls",
						draft.cardId());
			}
		};
	}

	private static ToolRegistry.Tool manageLibrary(LibraryProposals proposals) {		return new ToolRegistry.Tool() {
			@Override
			public String name() {
				return "manage_library";
			}

			@Override
			public String description() {
				return "Stage a library management op (create-project, rename-flow, move-flow, "
						+ "duplicate-flow, delete-flow, rename-folder, delete-folder) as a card. "
						+ "Staging never writes the library; the human confirm applies it. "
						+ "Shipped demos are refused.";
			}

			@Override
			public Map<String, String> params() {
				return Map.of("op", "string", "name", "string", "ref", "string", "newName", "string",
						"targetGroup", "string", "rationale", "string");
			}

			@Override
			public ToolResult execute(Map<String, Object> args) {
				try {
					LibraryProposals.Proposal proposal = proposals.stage(
							String.valueOf(args.get("op")), args);
					return ToolResult.ok("staged card awaiting human confirm: " + proposal.summary(),
							proposal.cardId());
				} catch (IllegalArgumentException e) {
					return ToolResult.refused(e.getMessage());
				}
			}
		};
	}

	private static ToolRegistry.Tool registryDigest(FlowEngine engine) {
		return new ToolRegistry.Tool() {
			@Override
			public String name() {
				return "get_registry_digest";
			}

			@Override
			public String description() {
				return "The node palette with typed parameters, wire arity, seed-awareness, "
						+ "and per-node output columns - the composition contract.";
			}

			@Override
			public Map<String, String> params() {
				return Map.of();
			}

			@Override
			public ToolResult execute(Map<String, Object> args) {
				List<Map<String, Object>> entries = new ArrayList<>();
				for (NodeDescriptor d : engine.registryView().descriptors()) {
					ColumnShapes.OutputContract contract = ColumnShapes.contract(d.type());
					Map<String, Object> entry = new LinkedHashMap<>();
					entry.put("type", d.type());
					entry.put("family", d.family());
					entry.put("purpose", d.purpose());
					entry.put("params", paramList(d));
					entry.put("inputs", d.inputs());
					entry.put("outputs", d.outputs());
					entry.put("seedAware", d.seedAware());
					entry.put("outputColumns", Map.of("kind", contract.kind(), "adds", contract.adds()));
					entry.put("requiresColumns", contract.requires());
					entries.add(entry);
				}
				return ToolResult.ok("node registry digest", entries);
			}
		};
	}

	private static List<Map<String, Object>> paramList(NodeDescriptor d) {
		List<Map<String, Object>> params = new ArrayList<>();
		for (ParamSpec p : d.params()) {
			Map<String, Object> param = new LinkedHashMap<>();
			param.put("name", p.name());
			param.put("type", p.type());
			param.put("required", p.required());
			param.put("constraint", p.constraint());
			params.add(param);
		}
		return params;
	}

	private static ToolRegistry.Tool datasetSchema(Path workDir) {
		return new ToolRegistry.Tool() {
			@Override
			public String name() {
				return "get_dataset_schema";
			}

			@Override
			public String description() {
				return "Columns and the first rows of a CSV dataset in the workspace, for legal wiring and citation.";
			}

			@Override
			public Map<String, String> params() {
				return Map.of("path", "string");
			}

			@Override
			public ToolResult execute(Map<String, Object> args) {
				String path = String.valueOf(args.getOrDefault("path", ""));
				Path csv;
				try {
					csv = core.persist.Names.safeRelative(workDir, path);
				} catch (IllegalArgumentException e) {
					return ToolResult.refused("dataset path refused: " + e.getMessage());
				}
				if (!Files.exists(csv)) {
					return ToolResult.refused("dataset not found: " + path);
				}
				try {
					List<String> lines = Files.readAllLines(csv);
					if (lines.isEmpty()) {
						return ToolResult.refused("dataset is empty: " + path);
					}
					List<String> columns = new ArrayList<>();
					for (String column : lines.get(0).split(",")) {
						columns.add(column.trim());
					}
					List<List<String>> samples = new ArrayList<>();
					for (String line : lines.subList(1, Math.min(lines.size(), 4))) {
						List<String> row = new ArrayList<>();
						for (String value : line.split(",")) {
							row.add(value.trim());
						}
						samples.add(row);
					}
					Map<String, Object> data = new LinkedHashMap<>();
					data.put("path", path);
					data.put("columns", columns);
					data.put("sampleRows", samples);
					return ToolResult.ok(columns.size() + " columns, " + samples.size() + " sample rows", data);
				} catch (Exception e) {
					return ToolResult.refused("cannot read dataset: " + e.getMessage());
				}
			}
		};
	}

	private static ToolRegistry.Tool runLog(FlowEngine engine) {
		return new ToolRegistry.Tool() {
			@Override
			public String name() {
				return "read_run_log";
			}

			@Override
			public String description() {
				return "The structured event log of an addressed run - node tags, levels, error messages.";
			}

			@Override
			public Map<String, String> params() {
				return Map.of("runId", "number");
			}

			@Override
			public ToolResult execute(Map<String, Object> args) {
				long runId = Long.parseLong(String.valueOf(args.getOrDefault("runId", "0")));
				try {
					List<RunEvent> events = engine.runArchive(runId);
					List<Map<String, Object>> data = new ArrayList<>();
					for (RunEvent event : events) {
						Map<String, Object> row = new LinkedHashMap<>();
						row.put("seq", event.seq());
						row.put("level", event.level());
						row.put("node", event.nodeId());
						row.put("type", event.type());
						row.put("message", event.message());
						data.add(row);
					}
					return ToolResult.ok(events.size() + " events", data);
				} catch (Exception e) {
					return ToolResult.refused("no archive for run " + runId + ": " + e.getMessage());
				}
			}
		};
	}

	private static ToolRegistry.Tool requirementThread(Supplier<core.model.RequirementThread> source) {
		return new ToolRegistry.Tool() {
			@Override
			public String name() {
				return "get_requirement_thread";
			}

			@Override
			public String description() {
				return "The user's requirement thread for the open flow - what they asked for, in order.";
			}

			@Override
			public Map<String, String> params() {
				return Map.of();
			}

			@Override
			public ToolResult execute(Map<String, Object> args) {
				core.model.RequirementThread thread = source.get();
				List<Map<String, Object>> data = new ArrayList<>();
				for (core.model.RequirementThread.Entry entry : thread.entries()) {
					Map<String, Object> row = new LinkedHashMap<>();
					row.put("author", entry.author());
					row.put("text", entry.text());
					row.put("at", entry.at());
					data.add(row);
				}
				return ToolResult.ok(data.size() + " entries", data);
			}
		};
	}

	private static ToolRegistry.Tool proposeFlow(FlowEngine engine, AgentDrafts drafts, Path workDir,
			Supplier<java.util.Set<String>> citableSources) {
		return new ToolRegistry.Tool() {
			@Override
			public String name() {
				return "propose_flow";
			}

			@Override
			public String description() {
				return "Stage a flow change (set-param, rewire, delete, add-node, wire) as a card. "
						+ "add-node works on the open flow, or mints a scratch flow when none is open. "
						+ "Staging never touches the flow; the human confirm applies it. Unknown kinds, "
						+ "missing required parameters and illegal compositions are refused here.";
			}

			@Override
			public Map<String, String> params() {
				return Map.ofEntries(
				Map.entry("op", "string"), Map.entry("nodeId", "string"),
				Map.entry("param", "string"), Map.entry("value", "string"),
				Map.entry("from", "string"), Map.entry("to", "string"),
				Map.entry("kind", "string"), Map.entry("path", "string"),
				Map.entry("separator", "string"), Map.entry("target", "string"),
				Map.entry("features", "string"), Map.entry("actual", "string"),
				Map.entry("predicted", "string"), Map.entry("statistic", "string"),
				Map.entry("dependent", "string"), Map.entry("independent", "string"),
				Map.entry("mode", "string"), Map.entry("out", "string"),
				Map.entry("rationale", "string"), Map.entry("citations", "object"));
			}

			@Override
			public ToolResult execute(Map<String, Object> args) {
				String op = String.valueOf(args.getOrDefault("op", ""));
				// a live model's argument names vary: for add-node the kind arrives as
				// node/type and the id as id/name; the other ops mean nodeId by node/id.
				// The order matters - add-node must not mistake its kind for its id
				if ("add-node".equals(op)) {
					if (args.get("kind") == null) {
						Object kind = args.get("node") != null ? args.get("node")
								: args.get("type");
						if (kind != null) {
							args.put("kind", kind);
						}
					}
					if (args.get("nodeId") == null && args.get("id") != null) {
						args.put("nodeId", args.get("id"));
					}
				} else if (args.get("nodeId") == null && args.get("node") != null) {
					args.put("nodeId", args.get("node"));
				}
				String pendingCard = String.valueOf(args.getOrDefault("__pendingCard", ""));
				boolean updatePending = !"null".equals(pendingCard) && !pendingCard.isBlank()
						&& drafts.get(pendingCard) != null;
				// the pending candidate IS the working document for this conversation: the
				// operations compose onto it until the human confirms the assembled result
				FlowDocument current = updatePending ? drafts.get(pendingCard).edited()
						: engine.document();
				if (current == null) {
					if (!"add-node".equals(op)) {
						return ToolResult.refused("no flow is open - stage an add-node first to "
								+ "mint a scratch flow");
					}
					current = mintScratch();
				}
				FlowDocument candidate;
				try {
					candidate = switch (op) {
						case "set-param" -> core.model.FlowEdits.setParameter(current,
								String.valueOf(args.get("nodeId")), String.valueOf(args.get("param")),
								args.get("value"));
						case "rewire", "wire" -> core.model.FlowEdits.rewire(current, String.valueOf(args.get("from")),
								String.valueOf(args.get("to")));
						case "delete" -> core.model.FlowEdits.deleteNode(current, String.valueOf(args.get("nodeId")));
						case "add-node" -> {
							String kind = String.valueOf(args.getOrDefault("kind", ""));
							var registry = engine.registryView();
							var descriptor = registry.descriptors().stream()
									.filter(d -> d.type().equals(kind)).findFirst().orElse(null);
							if (descriptor == null) {
								throw new IllegalArgumentException("unknown node kind '" + kind
										+ "' - the registry lists: " + registry.descriptors().stream()
										.map(d -> d.type()).sorted().limit(6).toList() + "…");
							}
							// the model calls with FLAT arguments (path=..., target=...) -
							// every non-reserved arg that names a parameter of the kind is
							// one, and an explicit "params" object still wins if present
							Map<String, Object> nodeParams = new java.util.LinkedHashMap<>();
							java.util.Set<String> reserved = java.util.Set.of("op", "kind", "nodeId",
									"rationale", "citations", "__pendingCard", "from", "to",
									"param", "value");
							for (Map.Entry<String, Object> entry : args.entrySet()) {
								if (reserved.contains(entry.getKey())) {
									continue;
								}
								boolean isParam = descriptor.params().stream()
										.anyMatch(spec -> spec.name().equals(entry.getKey()));
								if (isParam) {
									nodeParams.put(entry.getKey(), entry.getValue());
								}
							}
							if (args.get("params") instanceof Map<?, ?> explicit) {
								for (Map.Entry<?, ?> entry : explicit.entrySet()) {
									nodeParams.put(String.valueOf(entry.getKey()), entry.getValue());
								}
							}
							for (ParamSpec spec : descriptor.params()) {
								if (spec.required() && !nodeParams.containsKey(spec.name())) {
									throw new IllegalArgumentException("kind '" + kind
											+ "' needs the required parameter '" + spec.name() + "'");
								}
							}
							String nodeId = String.valueOf(args.getOrDefault("nodeId",
									kind.replaceAll("[^A-Za-z0-9]", "-") + "-"
											+ (current.nodes().size() + 1)));
							yield core.model.FlowEdits.addNode(current,
									new core.model.Node(nodeId, kind, nodeParams));
						}
						default -> throw new IllegalArgumentException("unknown op: " + op);
					};
				} catch (IllegalArgumentException e) {
					return ToolResult.refused(e.getMessage());
				}
				List<String> violations = ColumnShapes.violations(candidate, engine.registryView(), workDir);
				if (!violations.isEmpty()) {
					return ToolResult.refused("illegal composition: " + String.join("; ", violations));
				}
				@SuppressWarnings("unchecked")
				Map<String, String> citations = args.get("citations") instanceof Map<?, ?> m
						? (Map<String, String>) m
						: Map.of();
				if (!"true".equals(String.valueOf(args.get("__salvagedFromText")))) {
					List<String> unverifiable = Citations.verify(citations, citableSources.get());
					if (!unverifiable.isEmpty()) {
						return ToolResult.refused("unverifiable proposal: " + String.join("; ", unverifiable));
					}
				}
				if (updatePending) {
					drafts.update(pendingCard, candidate,
							String.valueOf(args.getOrDefault("rationale", "")));
					return ToolResult.ok("the pending card now carries this operation",
							pendingCard);
				}
				AgentDrafts.Draft draft = drafts.stage(candidate, String.valueOf(args.getOrDefault("rationale", "")),
						citations);
				return ToolResult.ok("staged card awaiting human confirm", draft.cardId());
			}
		};
	}

	private static ToolRegistry.Tool proposeDiagnosis(FlowEngine engine, AgentDrafts drafts) {
		return new ToolRegistry.Tool() {
			@Override
			public String name() {
				return "propose_diagnosis";
			}

			@Override
			public String description() {
				return "Stage a diagnosis card for a failing node: either a concrete confirmable fix "
						+ "(fixOp) or an explicit no-fix statement - never silence.";
			}

			@Override
			public Map<String, String> params() {
				return Map.of("nodeId", "string", "errorText", "string", "fixOp", "object",
						"noFixStatement", "string", "rationale", "string");
			}

			@Override
			public ToolResult execute(Map<String, Object> args) {
				String nodeId = String.valueOf(args.getOrDefault("nodeId", ""));
				String errorText = String.valueOf(args.getOrDefault("errorText", ""));
				FlowDocument fix = null;
				if (args.get("fixOp") instanceof Map<?, ?> op) {
					try {
						fix = applyFixOp(engine.document(), op);
					} catch (IllegalArgumentException e) {
						return ToolResult.refused("the proposed fix does not compose: " + e.getMessage());
					}
				}
				String noFix = args.get("noFixStatement") == null ? null
						: String.valueOf(args.get("noFixStatement"));
				if (fix == null && (noFix == null || noFix.isBlank())) {
					return ToolResult.refused("a diagnosis needs a concrete fix or an explicit no-fix statement");
				}
				if (fix != null && noFix != null && !noFix.isBlank()) {
					return ToolResult.refused("offer exactly one of fix or no-fix statement");
				}
				AgentDrafts.Draft draft = drafts.stageDiagnosis(nodeId, errorText, fix, noFix,
						String.valueOf(args.getOrDefault("rationale", "")));
				return ToolResult.ok("staged diagnosis card", draft.cardId());
			}

			private FlowDocument applyFixOp(FlowDocument doc, Map<?, ?> op) {
				String kind = String.valueOf(op.get("op"));
				Object value = op.get("value");
				if ("set-param".equals(kind) && value == null) {
					throw new IllegalArgumentException("set-param needs a value");
				}
				return switch (kind) {
					case "set-param" -> core.model.FlowEdits.setParameter(doc, String.valueOf(op.get("nodeId")),
							String.valueOf(op.get("param")), value);
					case "rewire" -> core.model.FlowEdits.rewire(doc, String.valueOf(op.get("from")),
							String.valueOf(op.get("to")));
					case "delete" -> core.model.FlowEdits.deleteNode(doc, String.valueOf(op.get("nodeId")));
					default -> throw new IllegalArgumentException("unknown fix op: " + kind);
				};
			}
		};
	}

	private static FlowDocument mintScratch() {
		return new FlowDocument("scratch", 1, List.of(), List.of(), 7L,
				new core.model.Provenance("agent", "agent", java.time.Instant.now().toString()),
				"thread-scratch", List.of());
	}
}
