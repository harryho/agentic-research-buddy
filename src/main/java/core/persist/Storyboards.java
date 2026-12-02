package core.persist;

import com.fasterxml.jackson.databind.ObjectMapper;
import core.model.FlowDocument;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Saved canvas views: a named snapshot of a flow's nodes, wires and node positions. A
 * storyboard is a view, not a document kind — reopening one puts that view back on the
 * canvas, and the JSON package stays the store of record.
 */
public class Storyboards {

	/** One saved view: the flow it was taken from, and where its nodes sat. */
	public record Storyboard(String name, FlowDocument flow, Map<String, double[]> positions) {
	}

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final Path dir;

	public Storyboards(Path workspace) throws IOException {
		this.dir = workspace.resolve("library").resolve("storyboards");
		Files.createDirectories(dir);
	}

	/** The saved views, by name. */
	public List<String> names() {
		try (Stream<Path> entries = Files.list(dir)) {
			return entries.map(p -> p.getFileName().toString())
					.filter(n -> n.endsWith(".storyboard.json"))
					.map(n -> n.substring(0, n.length() - ".storyboard.json".length()))
					.sorted()
					.toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * Saves a view. The name is gated like every other name in the library, so a
	 * storyboard can never be written outside the storyboards folder.
	 */
	public void save(String name, FlowDocument flow, Map<String, double[]> positions) throws IOException {
		Names.check(name);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("name", name);
		out.put("flow", MAPPER.readTree(flow.toJson()));
		Map<String, Object> points = new LinkedHashMap<>();
		for (Map.Entry<String, double[]> entry : positions.entrySet()) {
			points.put(entry.getKey(), Map.of("x", entry.getValue()[0], "y", entry.getValue()[1]));
		}
		out.put("positions", points);
		Files.createDirectories(dir);
		MAPPER.writerWithDefaultPrettyPrinter()
				.writeValue(dir.resolve(name + ".storyboard.json").toFile(), out);
	}

	/** Opens a saved view; empty when there is none by that name. */
	public java.util.Optional<Storyboard> open(String name) {
		Path file;
		try {
			file = Names.safeChild(dir, name + ".storyboard.json");
		} catch (IllegalArgumentException illegal) {
			return java.util.Optional.empty();
		}
		if (!Files.exists(file)) {
			return java.util.Optional.empty();
		}
		try {
			Map<?, ?> raw = MAPPER.readValue(file.toFile(), Map.class);
			FlowDocument flow = FlowDocument.fromJson(MAPPER.writeValueAsString(raw.get("flow")));
			Map<String, double[]> positions = new LinkedHashMap<>();
			Object rawPositions = raw.get("positions");
			if (rawPositions instanceof Map<?, ?> map) {
				for (Map.Entry<?, ?> entry : map.entrySet()) {
					if (!(entry.getValue() instanceof Map<?, ?> xy)) {
						continue;
					}
					double x = ((Number) xy.get("x")).doubleValue();
					double y = ((Number) xy.get("y")).doubleValue();
					positions.put(String.valueOf(entry.getKey()), new double[] { x, y });
				}
			}
			return java.util.Optional.of(new Storyboard(name, flow, positions));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** The saved views, newest name first - the list the maps card shows. */
	public List<Storyboard> all() {
		List<Storyboard> boards = new ArrayList<>();
		for (String name : names()) {
			open(name).ifPresent(boards::add);
		}
		return boards;
	}
}
