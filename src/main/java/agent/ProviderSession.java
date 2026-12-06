package agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The studio's live provider: which model the chat talks to, and the honest state of that
 * connection. The setup is configuration on disk; this session reads it, builds the
 * provider, and swaps it in place when the human saves a new one — no restart, no rebuild.
 *
 * <p>The states are the ones the banner shows: demo (nothing configured - the studio
 * answers with the honest offline reply), connected (the configured provider answered the
 * probe), offline (it did not). A probe is a tiny ping with a short timeout; the studio
 * never blocks on it.
 */
public final class ProviderSession {

	/** The honest connection state, in the banner's words. */
	public enum State {
		DEMO, CONNECTED, OFFLINE, CHECKING
	}

	private static final String DEMO_MODEL = "budget-model";

	private final Path workspace;

	private volatile ProviderConfig.Setup setup;

	private volatile ModelCatalog.Catalog catalog;

	private volatile Provider provider;

	private volatile String model = DEMO_MODEL;

	private volatile State state = State.DEMO;

	public ProviderSession(Path workspace) {
		this.workspace = workspace;
		load();
	}

	/** Reads the provider catalog and builds the active provider from it — the startup path. */
	public final void load() {
		ModelCatalog.Catalog catalog = ModelCatalog.load(ModelCatalog.defaultPath(workspace),
				ModelCatalog.legacyPath(workspace));
		this.catalog = catalog;
		Optional<ProviderConfig.Setup> active = ModelCatalog.activeSetup(catalog);
		this.setup = active.filter(s -> !isDemo(s)).orElse(null);
		this.provider = ProviderConfig.provider(this.setup, ModelCatalog.retryFor(catalog),
				ModelCatalog.maxTokensFor(catalog));
		this.model = this.setup == null || this.setup.model() == null || this.setup.model().isBlank()
				? DEMO_MODEL
				: this.setup.model();
		this.state = this.setup == null ? State.DEMO : State.OFFLINE;
	}

	/**
	 * Saves a setup and swaps the provider in place. The connection is checked in the
	 * background: the chat starts using the new provider at once, and the state settles
	 * when the probe answers.
	 */
	public void apply(ProviderConfig.Setup chosen) {
		try {
			ModelCatalog.Catalog updated = ModelCatalog.applySetup(catalog, chosen);
			ModelCatalog.save(ModelCatalog.defaultPath(workspace), updated);
			this.catalog = updated;
			ProviderConfig.markFirstRunDone(workspace);
		} catch (IOException e) {
			throw new ModelCatalog.UncheckedIOException(e);
		}
		this.setup = chosen;
		this.provider = ProviderConfig.provider(chosen, ModelCatalog.retryFor(this.catalog),
				ModelCatalog.maxTokensFor(this.catalog));
		this.model = chosen == null || chosen.model() == null || chosen.model().isBlank()
				? DEMO_MODEL
				: chosen.model();
		this.state = isDemo(chosen) ? State.DEMO : State.CHECKING;
	}

	/** Checks the connection on a worker thread and settles the state. */
	public void probeAsync(java.util.function.Consumer<State> onSettled) {
		ProviderConfig.Setup current = this.setup;
		if (current == null || isDemo(current)) {
			this.state = State.DEMO;
			onSettled.accept(State.DEMO);
			return;
		}
		this.state = State.CHECKING;
		Thread worker = new Thread(() -> {
			boolean ok = ProviderConfig.probe(current);
			this.state = ok ? State.CONNECTED : State.OFFLINE;
			onSettled.accept(this.state);
		}, "provider-session-probe");
		worker.setDaemon(true);
		worker.start();
	}

	/** Checks the connection and settles the state on the calling thread. */
	public State probeNow() {
		ProviderConfig.Setup current = this.setup;
		if (current == null || isDemo(current)) {
			this.state = State.DEMO;
			return this.state;
		}
		this.state = ProviderConfig.probe(current) ? State.CONNECTED : State.OFFLINE;
		return this.state;
	}

	private static boolean isDemo(ProviderConfig.Setup setup) {
		return setup == null || setup.provider() == null || setup.provider().isBlank()
				|| "demo".equals(setup.provider());
	}

	public Provider provider() {
		return provider;
	}

	public String model() {
		return model;
	}

	public ProviderConfig.Setup setup() {
		return setup;
	}

	public ModelCatalog.Catalog catalog() {
		return catalog;
	}

	/** Adopts an edited catalog (the dialog's save) and swaps the active provider. */
	public void reload(ModelCatalog.Catalog catalog) {
		this.catalog = catalog;
		Optional<ProviderConfig.Setup> active = ModelCatalog.activeSetup(catalog);
		this.setup = active.filter(s -> !isDemo(s)).orElse(null);
		this.provider = ProviderConfig.provider(this.setup, ModelCatalog.retryFor(catalog),
				ModelCatalog.maxTokensFor(catalog));
		this.model = this.setup == null || this.setup.model() == null || this.setup.model().isBlank()
				? DEMO_MODEL
				: this.setup.model();
	}

	public State state() {
		return state;
	}

	/** The chat is usable whenever the provider answers — the demo reply counts. */
	public boolean available() {
		return state != State.OFFLINE;
	}

	/** The banner line: one honest sentence about the connection, naming the model. */
	public String bannerLine() {
		String using = activeModelName();
		return switch (state) {
			case CONNECTED -> "agent connected" + (using.isEmpty() ? ""
					: " — " + using);
			case DEMO -> "agent offline (demo reply) - set Agent > model setup to talk to a model;"
					+ " studio controls still work";
			case CHECKING -> "agent: checking the connection…"
					+ (using.isEmpty() ? "" : " (" + using + ")");
			case OFFLINE -> "agent unavailable (offline)" + (using.isEmpty() ? ""
					: " — " + using) + "; studio controls still work; agent input disabled";
		};
	}

	/** The active provider and model, in the banner's words ("Z.ai (Zhipu) · glm-5.3-flash"). */
	private String activeModelName() {
		if (catalog == null || catalog.active() == null || isDemo(setup)) {
			return "";
		}
		String id = catalog.active().provider();
		return catalog.providers().stream().filter(p -> p.id().equals(id)).findFirst()
				.map(p -> p.displayName() + " · " + model).orElse(model);
	}
}
