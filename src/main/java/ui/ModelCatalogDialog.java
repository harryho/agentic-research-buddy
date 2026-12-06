package ui;

import agent.ModelCatalog;
import agent.Provider;
import agent.ProviderConfig;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * The model setup as a provider catalog: the provider list on the left, the selected
 * provider's editor on the right (display name, api shape, base url, masked key, retry
 * policy, and its model catalog with add and remove), plus restore-defaults and a real
 * test-connection probe. Saving hands the whole catalog back - the caller persists it and
 * decides how the running studio picks it up.
 */
public class ModelCatalogDialog extends JDialog {

	private ModelCatalog.Catalog working;

	private int selected;

	private final DefaultListModel<String> providerRows = new DefaultListModel<>();

	private final JList<String> providers = new JList<>(providerRows);

	private final JTextField displayName = new JTextField(18);

	private final JComboBox<String> api = new JComboBox<>(
			new String[]{ModelCatalog.API_OPENAI_COMPAT, ModelCatalog.API_ANTHROPIC_MESSAGES});

	private final JTextField baseUrl = new JTextField(24);

	private final JPasswordField apiKey = new JPasswordField(18);

	private final JComboBox<String> retry = new JComboBox<>(
			new String[]{ModelCatalog.RETRY_TRANSIENT, ModelCatalog.RETRY_OFF});

	private final DefaultListModel<String> modelRows = new DefaultListModel<>();

	private final JList<String> models = new JList<>(modelRows);

	private final JTextField modelId = new JTextField(10);

	private final JTextField modelDisplay = new JTextField(12);

	private final JTextField modelWindow = new JTextField(8);

	private final JTextField modelMaxTokens = new JTextField(8);

	private final JLabel status = new JLabel(" ");

	private final JButton test = new JButton("test connection");

	private final JButton save = new JButton("save");

	private final JButton restoreDefaults = new JButton("restore defaults");

	private final JButton addProvider = new JButton("+ add provider");

	private final JButton addModel = new JButton("+ add model");

	private final JButton removeModel = new JButton("remove model");

	private final JButton close = new JButton("close");

	private final java.util.function.Consumer<ModelCatalog.Catalog> onSaved;

	public ModelCatalogDialog(java.awt.Window owner, ModelCatalog.Catalog catalog,
			java.util.function.Consumer<ModelCatalog.Catalog> onSaved) {
		super(owner, "model setup — providers", ModalityType.MODELESS);
		this.onSaved = onSaved;
		this.working = catalog;
		setLayout(new BorderLayout());

		JPanel left = new JPanel(new BorderLayout());
		left.setBorder(javax.swing.BorderFactory.createTitledBorder("providers"));
		left.add(new JScrollPane(providers), BorderLayout.CENTER);
		JPanel leftButtons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
		leftButtons.add(addProvider);
		left.add(leftButtons, BorderLayout.SOUTH);

		JPanel editor = new JPanel(new GridLayout(0, 2, 6, 4));
		editor.add(new JLabel("display name"));
		editor.add(displayName);
		editor.add(new JLabel("api"));
		editor.add(api);
		editor.add(new JLabel("base url"));
		editor.add(baseUrl);
		editor.add(new JLabel("api key (stored locally only)"));
		editor.add(apiKey);
		editor.add(new JLabel("retry policy"));
		editor.add(retry);
		editor.setBorder(javax.swing.BorderFactory.createTitledBorder("provider"));

		JPanel modelCatalog = new JPanel(new BorderLayout());
		modelCatalog.setBorder(javax.swing.BorderFactory.createTitledBorder("models"));
		modelCatalog.add(new JScrollPane(models), BorderLayout.CENTER);
		JPanel modelForm = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2));
		modelForm.add(new JLabel("id"));
		modelForm.add(modelId);
		modelForm.add(new JLabel("name"));
		modelForm.add(modelDisplay);
		modelForm.add(new JLabel("ctx"));
		modelForm.add(modelWindow);
		modelForm.add(new JLabel("max"));
		modelForm.add(modelMaxTokens);
		modelForm.add(addModel);
		modelForm.add(removeModel);
		modelCatalog.add(modelForm, BorderLayout.SOUTH);

		JPanel right = new JPanel(new BorderLayout());
		right.add(editor, BorderLayout.NORTH);
		right.add(modelCatalog, BorderLayout.CENTER);

		JPanel south = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
		south.add(test);
		south.add(save);
		south.add(restoreDefaults);
		south.add(close);
		south.add(status);

		JPanel body = new JPanel(new BorderLayout());
		body.add(left, BorderLayout.WEST);
		body.add(right, BorderLayout.CENTER);
		add(body, BorderLayout.CENTER);
		add(south, BorderLayout.SOUTH);

		providers.addListSelectionListener(e -> {
			if (!e.getValueIsAdjusting() && providers.getSelectedIndex() >= 0) {
				selectProvider(providers.getSelectedIndex());
			}
		});
		models.addListSelectionListener(e -> {
			if (!e.getValueIsAdjusting()) {
				loadModelRow();
			}
		});
		addProvider.addActionListener(e -> addProvider());
		addModel.addActionListener(e -> addModelFromRow());
		removeModel.addActionListener(e -> removeSelectedModel());
		restoreDefaults.addActionListener(e -> restoreDefaultsForSelected());
		test.addActionListener(e -> runProbe());
		save.addActionListener(e -> save());
		close.addActionListener(e -> dispose());

		selected = indexOfActive();
		refresh();
		pack();
		setLocationRelativeTo(owner);
	}

	private int indexOfActive() {
		String active = working.active() == null ? "demo" : working.active().provider();
		for (int i = 0; i < working.providers().size(); i++) {
			if (working.providers().get(i).id().equals(active)) {
				return i;
			}
		}
		return 0;
	}

	private void refresh() {
		providerRows.clear();
		String activeId = working.active() == null ? "" : working.active().provider();
		for (ModelCatalog.Provider provider : working.providers()) {
			providerRows.addElement(provider.displayName() + "  [" + provider.api() + "]"
					+ (provider.id().equals(activeId) ? "  — active" : ""));
		}
		providers.setSelectedIndex(Math.min(selected, working.providers().size() - 1));
		loadProviderIntoEditor(selected);
	}

	private void selectProvider(int index) {
		selected = index;
		loadProviderIntoEditor(index);
	}

	private void loadProviderIntoEditor(int index) {
		ModelCatalog.Provider provider = working.providers().get(index);
		displayName.setText(provider.displayName());
		api.setSelectedItem(provider.api());
		baseUrl.setText(provider.baseUrl());
		apiKey.setText(provider.apiKey() == null ? "" : provider.apiKey());
		retry.setSelectedItem(provider.retry());
		modelRows.clear();
		for (ModelCatalog.ModelSpec model : provider.models()) {
			modelRows.addElement(model.id() + "  ·  " + model.displayName() + "  ·  "
					+ model.contextWindow() + "  ·  " + model.maxTokens() + "  ·  "
					+ String.join("/", model.input()));
		}
	}

	/** Loads the selected model back into the add-model row for editing. */
	private void loadModelRow() {
		int index = models.getSelectedIndex();
		ModelCatalog.Provider provider = working.providers().get(selected);
		if (index < 0 || index >= provider.models().size()) {
			return;
		}
		ModelCatalog.ModelSpec model = provider.models().get(index);
		modelId.setText(model.id());
		modelDisplay.setText(model.displayName());
		modelWindow.setText(String.valueOf(model.contextWindow()));
		modelMaxTokens.setText(String.valueOf(model.maxTokens()));
	}

	/** Writes the editor fields into the working catalog's selected provider. */
	public void applyEdits() {
		ModelCatalog.Provider existing = working.providers().get(selected);
		ModelCatalog.Provider updated = new ModelCatalog.Provider(existing.id(),
				displayName.getText().trim(), String.valueOf(api.getSelectedItem()),
				baseUrl.getText().trim(), new String(apiKey.getPassword()),
				retry.getSelectedItem().toString(), existing.models());
		java.util.List<ModelCatalog.Provider> providers = new ArrayList<>(working.providers());
		providers.set(selected, updated);
		working = new ModelCatalog.Catalog(providers, working.active());
	}

	private void save() {
		applyEdits();
		// the edited provider becomes the active one, with the model selected in its list
		ModelCatalog.Provider provider = working.providers().get(selected);
		String model = selectedModelId(provider);
		working = new ModelCatalog.Catalog(working.providers(),
				new ModelCatalog.Active(provider.id(), model));
		refresh();
		onSaved.accept(working);
	}

	/** The model the human highlighted, or the provider's first model. */
	private String selectedModelId(ModelCatalog.Provider provider) {
		int index = models.getSelectedIndex();
		if (index >= 0 && index < provider.models().size()) {
			return provider.models().get(index).id();
		}
		return provider.models().isEmpty() ? "" : provider.models().get(0).id();
	}

	private void restoreDefaultsForSelected() {
		ModelCatalog.Provider current = working.providers().get(selected);
		ModelCatalog.Catalog presets = ModelCatalog.defaults();
		ModelCatalog.Provider preset = presets.providers().stream()
				.filter(p -> p.id().equals(current.id())).findFirst().orElse(null);
		if (preset == null) {
			status.setText("no shipped default for '" + current.displayName() + "'");
			return;
		}
		List<ModelCatalog.Provider> providers = new ArrayList<>(working.providers());
		providers.set(selected, new ModelCatalog.Provider(current.id(), preset.displayName(),
				preset.api(), preset.baseUrl(), current.apiKey(), preset.retry(),
				preset.models()));
		working = new ModelCatalog.Catalog(providers, working.active());
		refresh();
		status.setText("restored the shipped default for '" + current.id() + "' (key kept)");
	}

	private void addProvider() {
		String id = "provider-" + (working.providers().size() + 1);
		ModelCatalog.Catalog presets = ModelCatalog.defaults();
		ModelCatalog.Provider template = presets.providers().stream()
				.filter(p -> p.api().equals(ModelCatalog.API_OPENAI_COMPAT)).findFirst()
				.orElseThrow();
		List<ModelCatalog.Provider> providers = new ArrayList<>(working.providers());
		providers.add(new ModelCatalog.Provider(id, "New provider", template.api(),
				template.baseUrl(), "", template.retry(), List.of()));
		working = new ModelCatalog.Catalog(providers, working.active());
		selected = working.providers().size() - 1;
		refresh();
	}

	private void addModelFromRow() {
		String id = modelId.getText().trim();
		if (id.isEmpty()) {
			status.setText("a model needs an id");
			return;
		}
		long window;
		long tokens;
		try {
			window = Long.parseLong(modelWindow.getText().trim());
			tokens = Long.parseLong(modelMaxTokens.getText().trim());
		} catch (NumberFormatException e) {
			status.setText("the context window and max tokens must be numbers");
			return;
		}
		ModelCatalog.Provider provider = working.providers().get(selected);
		List<ModelCatalog.ModelSpec> models = new ArrayList<>(provider.models());
		models.add(new ModelCatalog.ModelSpec(id,
				modelDisplay.getText().trim().isEmpty() ? id : modelDisplay.getText().trim(),
				window, tokens, List.of("text")));
		List<ModelCatalog.Provider> providers = new ArrayList<>(working.providers());
		providers.set(selected, new ModelCatalog.Provider(provider.id(), provider.displayName(),
				provider.api(), provider.baseUrl(), provider.apiKey(), provider.retry(), models));
		working = new ModelCatalog.Catalog(providers, working.active());
		loadProviderIntoEditor(selected);
		status.setText("model '" + id + "' added to '" + provider.id() + "'");
	}

	private void removeSelectedModel() {
		int index = models.getSelectedIndex();
		if (index < 0) {
			status.setText("select a model to remove");
			return;
		}
		ModelCatalog.Provider provider = working.providers().get(selected);
		List<ModelCatalog.ModelSpec> remaining = new ArrayList<>(provider.models());
		remaining.remove(index);
		List<ModelCatalog.Provider> providers = new ArrayList<>(working.providers());
		providers.set(selected, new ModelCatalog.Provider(provider.id(), provider.displayName(),
				provider.api(), provider.baseUrl(), provider.apiKey(), provider.retry(),
				remaining));
		working = new ModelCatalog.Catalog(providers, working.active());
		loadProviderIntoEditor(selected);
	}

	private void runProbe() {
		applyEdits();
		ModelCatalog.Provider provider = working.providers().get(selected);
		String model = selectedModelId(provider);
		status.setText("probing '" + provider.displayName() + "' with " + model + "…");
		new Thread(() -> {
			try {
				Provider probed = ProviderConfig.provider(new ProviderConfig.Setup(
						provider.api(), provider.baseUrl(), model, provider.apiKey()),
						ModelCatalog.RETRY_OFF, 64);
				Provider.Response response = probed.complete(new Provider.Request(model,
						List.of(Provider.Turn.of("user", "ping")), List.of()));
				SwingUtilities.invokeLater(() -> status.setText(
						response.text() != null && !response.text().isEmpty()
								? "connected ✓ with " + model
								: "the model answered nothing - check the url and key"));
			} catch (Exception failure) {
				SwingUtilities.invokeLater(() -> status.setText("no response - "
						+ failure.getMessage()));
			}
		}, "catalog-probe").start();
	}

	// ---- headless test access -------------------------------------------------------

	public int providerCount() {
		return working.providers().size();
	}

	public String selectedProviderId() {
		return working.providers().get(selected).id();
	}

	public void selectProviderById(String id) {
		for (int i = 0; i < working.providers().size(); i++) {
			if (working.providers().get(i).id().equals(id)) {
				providers.setSelectedIndex(i);
				selectProvider(i);
				return;
			}
		}
	}

	public void setApiKeyText(String key) {
		apiKey.setText(key);
	}

	public String apiKeyText() {
		return new String(apiKey.getPassword());
	}

	public void setBaseUrlText(String url) {
		baseUrl.setText(url);
	}

	public ModelCatalog.Catalog working() {
		return working;
	}

	public JButton saveButton() {
		return save;
	}

	public JButton restoreButton() {
		return restoreDefaults;
	}

	public JButton addModelButton() {
		return addModel;
	}

	public JButton addProviderButton() {
		return addProvider;
	}

	public JButton removeModelButton() {
		return removeModel;
	}

	public JTextField modelIdField() {
		return modelId;
	}

	public JTextField modelWindowField() {
		return modelWindow;
	}

	public JTextField modelDisplayField() {
		return modelDisplay;
	}

	public JTextField modelMaxTokensField() {
		return modelMaxTokens;
	}

	public DefaultListModel<String> modelRows() {
		return modelRows;
	}

	public JLabel statusLabel() {
		return status;
	}
}
