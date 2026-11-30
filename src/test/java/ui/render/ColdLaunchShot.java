package ui.render;

import java.nio.file.Path;

/** Writes the cold-launch evidence PNG (target/render/e1/actual-launch-1903x1192.png). */
public final class ColdLaunchShot {

	private ColdLaunchShot() {
	}

	public static void main(String[] args) throws Exception {
		Path out = Path.of(args.length > 0 ? args[0] : "target/render/e1");
		StudioRenderHarness.Shot shot = StudioRenderHarness.coldLaunch(out);
		StudioRenderHarness.Shot maximized = StudioRenderHarness.coldLaunchMaximized(out);
		StudioRenderHarness.writeReport(out, shot, maximized);
		System.out.println("cold launch painted to " + shot.png());
		System.out.println("cold launch painted to " + maximized.png());
	}
}
