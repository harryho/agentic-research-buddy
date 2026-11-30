package ui;

import agent.ProviderConfig;
import agent.ProviderConfig.Setup;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.nio.file.Path;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;

/**
 * The in-product model setup: endpoint presets, a masked key field, a real
 * test-connection probe with an honest result, and save. Saving persists local-only
 * config; the caller decides how the running studio picks it up.
 */
public class ModelSetupDialog extends JDialog {

	private final JComboBox<String> preset = new JComboBox<>(ProviderConfig.PRESETS.toArray(String[]::new));

	private final JTextField baseUrl = new JTextField(28);

	private final JTextField model = new JTextField(20);

	private final JPasswordField key = new JPasswordField(20);

	private final JLabel probeResult = new JLabel(" ");

	private final JButton test = new JButton("test connection");

	private final JButton save = new JButton("save");

	private final JButton skip = new JButton("skip for now");

	private final java.util.function.Consumer<Setup> onSaved;

	public ModelSetupDialog(java.awt.Window owner, Path workspace, Setup current,
			java.util.function.Consumer<Setup> onSaved) {
		super(owner, "model setup", ModalityType.MODELESS);
		this.onSaved = onSaved;
		setLayout(new BorderLayout());
		JPanel form = new JPanel(new GridLayout(0, 2, 6, 6));
		form.add(new JLabel("preset"));
		form.add(preset);
		form.add(new JLabel("base url"));
		form.add(baseUrl);
		form.add(new JLabel("model"));
		form.add(model);
		form.add(new JLabel("api key (stored locally only)"));
		form.add(key);
		add(form, BorderLayout.CENTER);
		JPanel south = new JPanel(new FlowLayout());
		south.add(test);
		south.add(save);
		south.add(skip);
		south.add(probeResult);
		add(south, BorderLayout.SOUTH);
		preset.addActionListener(e -> applyPreset());
		test.addActionListener(e -> runProbe());
		save.addActionListener(e -> persist());
		skip.addActionListener(e -> {
			ProviderConfig.markFirstRunDone(workspace);
			dispose();
		});
		if (current != null) {
			baseUrl.setText(current.baseUrl());
			model.setText(current.model());
			key.setText(current.apiKey() == null ? "" : current.apiKey());
			// the preset combo must reflect the loaded setup, not sit on the first entry
			boolean matched = false;
			for (int i = 0; i < preset.getItemCount(); i++) {
				String item = preset.getItemAt(i);
				if (current.baseUrl() != null && !current.baseUrl().isEmpty()
						&& item.contains(current.baseUrl())) {
					preset.setSelectedIndex(i);
					matched = true;
				}
			}
			if (!matched && !"demo".equals(current.provider())) {
				preset.setSelectedItem("custom…");
			}
		}
		if (ProviderConfig.firstRunPending(workspace)) {
			probeResult.setText("first run: pick a preset and test the connection, or skip - "
					+ "the studio works offline either way");
		}
		pack();
		setLocationRelativeTo(owner);
	}

	private void applyPreset() {
		String choice = String.valueOf(preset.getSelectedItem());
		int open = choice.indexOf('(');
		if (open >= 0 && !choice.startsWith("custom")) {
			baseUrl.setText(choice.substring(open + 1, choice.length() - 1).replace("http://", "")
					.startsWith("localhost") ? choice.substring(open + 1, choice.length() - 1)
							: choice.substring(open + 1, choice.length() - 1));
		}
	}

	private void runProbe() {
		probeResult.setText("probing…");
		Setup candidate = setup();
		new Thread(() -> {
			boolean ok = ProviderConfig.probe(candidate);
			javax.swing.SwingUtilities.invokeLater(() -> probeResult
					.setText(ok ? "connected ✓" : "no response - check the url and key"));
		}, "model-probe").start();
	}

	private Setup setup() {
		String chosen = String.valueOf(preset.getSelectedItem());
		boolean demo = chosen.startsWith("demo");
		return new Setup(demo ? "demo" : "openai-compat", baseUrl.getText().trim(),
				model.getText().trim(), demo ? "" : new String(key.getPassword()));
	}

	private void persist() {
		try {
			onSaved.accept(setup());
		} finally {
			dispose();
		}
	}

	public JButton testButton() {
		return test;
	}

	public JButton saveButton() {
		return save;
	}

	public JButton skipButton() {
		return skip;
	}

	public JLabel probeLabel() {
		return probeResult;
	}
}
