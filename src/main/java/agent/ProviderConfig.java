package agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The model setup: which provider the studio talks to, persisted as local-only
 * configuration in the workspace. The API key lives only in this file - never in a flow,
 * a run log, or a requirement thread. The banner states and the first-run marker live
 * here too, so the honest states are one place.
 */
public final class ProviderConfig {

	/**
	 * The saved setup. provider: demo | openai-compat. The key is stored in the local
	 * config file only; the UI masks it.
	 */
	public record Setup(String provider, String baseUrl, String model, String apiKey) {

		public String maskedKey() {
			return apiKey == null || apiKey.isEmpty() ? ""
					: apiKey.substring(0, Math.min(3, apiKey.length())) + "…";
		}
	}

	public static final List<String> PRESETS = List.of(
			"demo (offline, no key)",
			"lm-studio (http://localhost:1234/v1)",
			"ollama (http://localhost:11434/v1)",
			"openai (https://api.openai.com/v1)",
			"custom…");

	private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
			new com.fasterxml.jackson.databind.ObjectMapper();

	private ProviderConfig() {
	}

	public static Path defaultPath(Path workspace) {
		return workspace.resolve("config").resolve("model-setup.json");
	}

	public static void save(Path path, Setup setup) throws IOException {
		Files.createDirectories(path.getParent());
		MAPPER.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), setup);
	}

	public static Optional<Setup> load(Path path) {
		if (!Files.exists(path)) {
			return Optional.empty();
		}
		try {
			return Optional.of(MAPPER.readValue(path.toFile(), Setup.class));
		} catch (IOException e) {
			return Optional.empty();
		}
	}

	/**
	 * The provider for a setup: the shipped demo reply, the OpenAI-compatible HTTP
	 * adapter, or - until the anthropic-messages adapter ships - an adapter that refuses
	 * honestly, so the probe reports offline instead of pretending a connection.
	 */
	public static Provider provider(Setup setup) {
		return provider(setup, ModelCatalog.RETRY_TRANSIENT, 8192);
	}

	/** The provider for a setup with the catalog's retry policy and output budget. */
	public static Provider provider(Setup setup, String retry, int maxTokens) {
		if (setup == null || "demo".equals(setup.provider())) {
			String reply = "no model endpoint configured - running offline: describe the change and "
					+ "configure a provider to stage cards; studio controls still work";
			return request -> Provider.Response.text(reply);
		}
		if (ModelCatalog.API_ANTHROPIC_MESSAGES.equals(setup.provider())) {
			return new AnthropicMessagesProvider(setup.baseUrl(),
					setup.apiKey() == null ? "" : setup.apiKey(), retry, maxTokens);
		}
		return new OpenAiCompatProvider(setup.baseUrl(),
				setup.apiKey() == null ? "" : setup.apiKey(), retry);
	}

	/**
	 * The real probe: one tiny completion, honest about the outcome, patient for fifteen
	 * seconds (a real model call with a small output budget takes seconds, not
	 * milliseconds - a three-second patience declared real providers offline).
	 */
	public static boolean probe(Setup setup) {
		return probe(setup, 15_000);
	}

	public static boolean probe(Setup setup, int patienceMillis) {
		java.util.concurrent.FutureTask<Boolean> attempt = new java.util.concurrent.FutureTask<>(
				() -> {
					// a real budget: 1024 could be consumed by a reasoning model's
					// thinking phase alone, which made the probe say "answered nothing"
					// while the chat - on the full budget - worked fine
					Provider provider = provider(setup, ModelCatalog.RETRY_OFF, 4096);
					Provider.Response response = provider.complete(new Provider.Request(
							setup.model() == null ? "test" : setup.model(),
							List.of(Provider.Turn.of("user", "ping")), List.of()));
					// a parseable completion of any shape proves the connection - a
					// reasoning model may answer with thinking only (max_tokens, no text)
					return response != null && response.connected();
				});
		Thread worker = new Thread(attempt, "provider-probe");
		worker.setDaemon(true);
		worker.start();
		try {
			return attempt.get(patienceMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
		} catch (Exception timeoutOrFailure) {
			return false;
		}
	}

	/** The banner state machine: demo (no setup) / connected (probe ok) / offline (probe failed). */
	public static String bannerFor(boolean setupSaved, boolean probeOk) {
		if (!setupSaved) {
			return "demo";
		}
		return probeOk ? "connected" : "offline";
	}

	/** First-run guidance shows until the first success or an explicit skip clears it. */
	public static Path firstRunMarker(Path workspace) {
		return workspace.resolve("config").resolve("first-run-done");
	}

	public static boolean firstRunPending(Path workspace) {
		return !Files.exists(firstRunMarker(workspace));
	}

	public static void markFirstRunDone(Path workspace) {
		try {
			Files.createDirectories(firstRunMarker(workspace).getParent());
			Files.writeString(firstRunMarker(workspace),
					java.time.Instant.now().toString());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public static class UncheckedIOException extends RuntimeException {

		public UncheckedIOException(IOException cause) {
			super(cause);
		}
	}
}
