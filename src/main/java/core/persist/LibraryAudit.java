package core.persist;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The library's append-only audit trail: one JSONL line per landed mutation - who, what,
 * when, from → to - regardless of the actor. The human's menu operations and the agent's
 * confirmed cards write the same rows, so the trail answers "what happened to this library"
 * without trusting anyone's memory.
 */
public class LibraryAudit {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final Path file;

	public LibraryAudit(Path workspace) {
		this.file = workspace.resolve("library").resolve("audit.jsonl");
	}

	public synchronized void append(String actor, String op, String detail) {
		try {
			Files.createDirectories(file.getParent());
			Map<String, String> row = new LinkedHashMap<>();
			row.put("at", Instant.now().toString());
			row.put("actor", actor);
			row.put("op", op);
			row.put("detail", detail);
			file.toFile().createNewFile();
			Files.writeString(file, MAPPER.writeValueAsString(row) + "\n", StandardCharsets.UTF_8,
					StandardOpenOption.APPEND);
		} catch (IOException e) {
			throw new IllegalStateException("the audit trail refuses to lose a row: "
					+ e.getMessage(), e);
		}
	}

	/** The trail so far - the audit is the record, so it must be readable back. */
	public synchronized java.util.List<String> rows() {
		try {
			if (!Files.exists(file)) {
				return java.util.List.of();
			}
			return Files.readAllLines(file, StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException("cannot read the audit trail: " + e.getMessage(), e);
		}
	}
}
