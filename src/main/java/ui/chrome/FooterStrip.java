package ui.chrome;

import java.awt.Color;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * The footer strip: the sketch's literal caption, separators included - it is quoted
 * verbatim, never normalized or re-punctuated.
 */
public class FooterStrip extends JPanel {

	private static final String LITERAL = "sketch v0.1 : ① agent chat (clarify → confirm)"
			+ " → ② flow canvas (agent-built, hand-editable)"
			+ " → ③ run log dock (info/error, click-to-diagnose)"
			+ " :: ④ research flow/project management";

	private final JLabel text = new JLabel(LITERAL);

	public FooterStrip() {
		setBackground(new Color(0xF2F2F6));
		text.setForeground(new Color(0x44444C));
		add(text);
	}

	public String getText() {
		return text.getText();
	}
}
