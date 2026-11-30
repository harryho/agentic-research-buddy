package ui.canvas;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Point2D;

/**
 * Wire drawing for the canvas: a straight connector with a solid arrowhead at the target,
 * in the sketch's visual language. The geometry helpers are pure so the arrow's placement
 * is testable without a paint run.
 */
public final class WireRenderer {

	private WireRenderer() {
	}

	/** The wire color. */
	public static final Color WIRE_COLOR = new Color(0x5A5A66);

	/** The arrowhead's apex: the endpoint itself, so wires visually touch their target. */
	public static Point2D arrowTip(double x1, double y1, double x2, double y2, double length) {
		return new Point2D.Double(x2, y2);
	}

	/** The arrowhead's two base corners, perpendicular around the tip line. */
	public static Point2D[] arrowBase(double x1, double y1, double x2, double y2, double length,
			double halfWidth) {
		double dx = x2 - x1;
		double dy = y2 - y1;
		double distance = Math.hypot(dx, dy);
		if (distance < 1e-6) {
			return new Point2D[] { new Point2D.Double(x2, y2), new Point2D.Double(x2, y2) };
		}
		double ux = dx / distance;
		double uy = dy / distance;
		Point2D tip = arrowTip(x1, y1, x2, y2, length);
		return new Point2D[] {
				new Point2D.Double(tip.getX() - ux * length - uy * halfWidth,
						tip.getY() - uy * length + ux * halfWidth),
				new Point2D.Double(tip.getX() - ux * length + uy * halfWidth,
						tip.getY() - uy * length - ux * halfWidth) };
	}

	/** Draws one wire: line to the arrowhead's tip, filled triangle head at the target. */
	public static void drawWire(Graphics2D g, double x1, double y1, double x2, double y2) {
		g.setColor(WIRE_COLOR);
		g.drawLine((int) x1, (int) y1, (int) x2, (int) y2);
		int headLength = 14;
		int headHalf = 5;
		Point2D tip = arrowTip(x1, y1, x2, y2, headLength);
		Point2D[] base = arrowBase(x1, y1, x2, y2, headLength, headHalf);
		java.awt.geom.Path2D head = new java.awt.geom.Path2D.Double();
		head.moveTo(tip.getX(), tip.getY());
		head.lineTo(base[0].getX(), base[0].getY());
		head.lineTo(base[1].getX(), base[1].getY());
		head.closePath();
		g.fill(head);
	}
}
