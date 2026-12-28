/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Small software 3D renderer: perspective projection and depth-sorted solids.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui.board;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

/** Small software 3D renderer: perspective projection and depth-sorted solids. */
final class BoardView extends JPanel {
    private BoardModel model;
    private final Map<String, Float> activity = new HashMap<String, Float>();
    private final List<Face> visible = new ArrayList<Face>();
    private final Consumer<String> selection;
    private double yaw = -0.30, tilt = 0.82, zoom = 1;
    private double minX = -4.6, maxX = 4.6, minZ = -3.75, maxZ = 3.75, fit = 1;
    private Point drag;
    private boolean moved;
    private String selected = "cpu";

    BoardView(Consumer<String> selection) {
        this.selection = selection;
        setBackground(new Color(5, 7, 13));
        setPreferredSize(new Dimension(680, 430));
        setToolTipText("Drag: rotate | Wheel: zoom | Click: component | Double-click: reset view");
        MouseAdapter mouse =
                new MouseAdapter() {
                    public void mousePressed(MouseEvent e) {
                        drag = e.getPoint();
                        moved = false;
                    }

                    public void mouseDragged(MouseEvent e) {
                        if (drag == null) return;
                        int dx = e.getX() - drag.x, dy = e.getY() - drag.y;
                        if (Math.abs(dx) + Math.abs(dy) > 1) moved = true;
                        yaw += dx * 0.008;
                        tilt = Math.max(0.25, Math.min(1.45, tilt + dy * 0.008));
                        drag = e.getPoint();
                        repaint();
                    }

                    public void mouseReleased(MouseEvent e) {
                        drag = null;
                    }

                    public void mouseClicked(MouseEvent e) {
                        if (e.getClickCount() == 2) {
                            resetView();
                            return;
                        }
                        if (moved) return;
                        // Use the same back-to-front order for picking as for drawing.
                        for (int i = visible.size() - 1; i >= 0; i--) {
                            Face face = visible.get(i);
                            if (face.polygon.contains(e.getPoint())) {
                                if (face.id != null) {
                                    selected = face.id;
                                    selection.accept(selected);
                                    repaint();
                                }
                                return;
                            }
                        }
                    }

                    public void mouseWheelMoved(MouseWheelEvent e) {
                        zoom =
                                Math.max(
                                        0.55,
                                        Math.min(2.3, zoom * Math.pow(1.1, -e.getWheelRotation())));
                        repaint();
                    }
                };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
    }

    void resetView() {
        yaw = -0.30;
        tilt = 0.82;
        zoom = 1;
        repaint();
    }

    void setModel(BoardModel model) {
        this.model = model;
        activity.clear();
        visible.clear();
        selected = "cpu";
        minX = -4.6;
        maxX = 4.6;
        minZ = -3.75;
        maxZ = 3.75;
        if (model != null)
            for (BoardModel.Chip c : model.chips()) {
                minX = Math.min(minX, c.x - c.width / 2 - .35);
                maxX = Math.max(maxX, c.x + c.width / 2 + .35);
                minZ = Math.min(minZ, c.z - c.depth / 2 - .35);
                maxZ = Math.max(maxZ, c.z + c.depth / 2 + .35);
            }
        fit = Math.max((maxX - minX) / 9.2, (maxZ - minZ) / 7.5);
        repaint();
    }

    void pulse(String id, boolean changed) {
        Float old = activity.get(id);
        activity.put(id, changed ? 1f : old == null ? 0f : old * 0.65f);
    }

    private double[] project(double x, double y, double z) {
        x = (x - (minX + maxX) / 2) / fit;
        z = (z - (minZ + maxZ) / 2) / fit;
        y /= fit;
        double xx = x * Math.cos(yaw) + z * Math.sin(yaw),
                zz = -x * Math.sin(yaw) + z * Math.cos(yaw);
        double yy = y * Math.cos(tilt) - zz * Math.sin(tilt),
                depth = -y * Math.sin(tilt) - zz * Math.cos(tilt);
        double scale = Math.min(getWidth() / 12.0, getHeight() / 9.5) * zoom * 18 / (18 + depth);
        return new double[] {getWidth() / 2.0 + xx * scale, getHeight() / 2.0 - yy * scale, depth};
    }

    private void box(
            double x,
            double z,
            double w,
            double d,
            double bottom,
            double top,
            Color color,
            String id,
            String label) {
        double[][] v = {
            {x - w / 2, bottom, z - d / 2},
            {x + w / 2, bottom, z - d / 2},
            {x + w / 2, bottom, z + d / 2},
            {x - w / 2, bottom, z + d / 2},
            {x - w / 2, top, z - d / 2},
            {x + w / 2, top, z - d / 2},
            {x + w / 2, top, z + d / 2},
            {x - w / 2, top, z + d / 2}
        };
        int[][] faces = {{0, 1, 5, 4}, {1, 2, 6, 5}, {2, 3, 7, 6}, {3, 0, 4, 7}, {4, 5, 6, 7}};
        for (int f = 0; f < faces.length; f++) {
            Polygon p = new Polygon();
            double depth = 0;
            for (int index : faces[f]) {
                double[] q = project(v[index][0], v[index][1], v[index][2]);
                p.addPoint((int) q[0], (int) q[1]);
                depth += q[2];
            }
            long winding = 0;
            for (int i = 0; i < p.npoints; i++) {
                int j = (i + 1) % p.npoints;
                winding += (long) p.xpoints[i] * p.ypoints[j] - (long) p.xpoints[j] * p.ypoints[i];
            }
            if (winding <= 0) continue; // Back-face culling, including hidden chip walls.
            // The PCB and flush copper are a ground layer: an average polygon
            // depth must never allow the large board face to cover its chips.
            visible.add(
                    new Face(
                            p,
                            depth / 4 + (top <= 0 ? 2000 : top < 0.1 ? 1000 : 0),
                            f == 4 ? color : color.darker(),
                            id,
                            f == 4 ? label : null));
        }
    }

    private Color busColor(float read, float write) {
        return new Color(
                (int) (45 + 200 * write),
                (int) (65 + 75 * Math.max(read, write)),
                (int) (80 + 175 * read));
    }

    private void segment(double x1, double z1, double x2, double z2, double width, Color color) {
        double length = Math.hypot(x2 - x1, z2 - z1);
        if (length < 0.0001) return;
        double dx = -(z2 - z1) / length * width / 2, dz = (x2 - x1) / length * width / 2;
        double[][] points = {
            {x1 + dx, z1 + dz}, {x2 + dx, z2 + dz}, {x2 - dx, z2 - dz}, {x1 - dx, z1 - dz}
        };
        Polygon polygon = new Polygon();
        double depth = 0;
        for (double[] p : points) {
            double[] q = project(p[0], 0.04, p[1]);
            polygon.addPoint((int) q[0], (int) q[1]);
            depth += q[2];
        }
        visible.add(new Face(polygon, 1000 + depth / 4, color, null, null));
    }

    private void packet(double[][] route, double phase, Color color) {
        double total = 0;
        for (int i = 1; i < route.length; i++)
            total += Math.hypot(route[i][0] - route[i - 1][0], route[i][1] - route[i - 1][1]);
        double distance = phase * total;
        for (int i = 1; i < route.length; i++) {
            double[] a = route[i - 1], b = route[i];
            double length = Math.hypot(b[0] - a[0], b[1] - a[1]);
            if (length < 0.001) continue;
            if (distance <= length) {
                double t = distance / length,
                        x = a[0] + (b[0] - a[0]) * t,
                        z = a[1] + (b[1] - a[1]) * t;
                segment(
                        x,
                        z,
                        x + (b[0] - a[0]) / length * 0.22,
                        z + (b[1] - a[1]) / length * 0.22,
                        0.11,
                        color);
                return;
            }
            distance -= length;
        }
    }

    private void connections() {
        Map<String, BoardModel.Chip> chips = new HashMap<String, BoardModel.Chip>();
        for (BoardModel.Chip chip : model.chips()) chips.put(chip.id, chip);
        double time = System.nanoTime() / 1.0e9;
        int index = 0;
        for (BoardModel.Link link : model.links()) {
            BoardModel.Chip a = chips.get(link.from), b = chips.get(link.to);
            if (a == null || b == null) continue;
            double middle = (a.x + b.x) / 2 + (index % 5 - 2) * 0.16;
            double[][] route = {{a.x, a.z}, {middle, a.z}, {middle, b.z}, {b.x, b.z}};
            Color color = busColor(link.readGlow, link.writeGlow);
            for (int i = 1; i < route.length; i++) {
                if (link.readGlow + link.writeGlow > 0.08)
                    segment(
                            route[i - 1][0],
                            route[i - 1][1],
                            route[i][0],
                            route[i][1],
                            0.11,
                            new Color(color.getRed(), color.getGreen(), color.getBlue(), 45));
                segment(route[i - 1][0], route[i - 1][1], route[i][0], route[i][1], 0.025, color);
            }
            double phase = (time * 0.65 + index * 0.17) % 1;
            if (link.writeGlow > 0.08) packet(route, phase, new Color(255, 100, 95));
            if (link.readGlow > 0.08) packet(route, 1 - phase, new Color(90, 190, 255));
            index++;
        }
    }
    /** Screen-aligned labels remain readable at every camera angle. */
    private void label(Graphics2D graphics, Face face) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            Rectangle bounds = face.polygon.getBounds();
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
            int width = g.getFontMetrics().stringWidth(face.label) + 12;
            int x = bounds.x + (bounds.width - width) / 2, y = bounds.y + bounds.height / 2 - 10;
            g.setColor(new Color(5, 10, 18, 230));
            g.fillRoundRect(x, y, width, 28, 7, 7);
            g.setColor(new Color(235, 246, 255));
            g.drawString(face.label, x + 6, y + 14);
            float r = 0, w = 0;
            for (BoardModel.Link link : model.links())
                if (face.id.equals(link.from) || face.id.equals(link.to)) {
                    r = Math.max(r, link.readGlow);
                    w = Math.max(w, link.writeGlow);
                }
            int half = (width - 15) / 2;
            g.setColor(new Color(30, 48, 65));
            g.fillRect(x + 5, y + 19, half, 4);
            g.fillRect(x + 10 + half, y + 19, half, 4);
            g.setColor(new Color(80, 190, 255));
            g.fillRect(x + 5, y + 19, (int) (half * r), 4);
            g.setColor(new Color(255, 95, 100));
            g.fillRect(x + 10 + half, y + 19, (int) (half * w), 4);
        } finally {
            g.dispose();
        }
    }

    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        visible.clear();
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (model == null) {
                g.setColor(Color.LIGHT_GRAY);
                g.drawString("No machine selected.", 25, 45);
                return;
            }
            box(
                    (minX + maxX) / 2,
                    (minZ + maxZ) / 2,
                    maxX - minX,
                    maxZ - minZ,
                    -0.3,
                    0,
                    new Color(8, 32, 47),
                    null,
                    null);
            for (double x = minX + .1; x < maxX; x += .25)
                segment(x, minZ + .05, x, maxZ - .05, .012, new Color(12, 45, 68));
            for (double z = minZ + .1; z < maxZ; z += .25)
                segment(minX + .05, z, maxX - .05, z, .012, new Color(12, 45, 68));
            segment(minX + .1, minZ + .1, maxX - .1, minZ + .1, .035, new Color(37, 103, 145));
            segment(minX + .1, maxZ - .1, maxX - .1, maxZ - .1, .035, new Color(37, 103, 145));
            connections();
            for (BoardModel.Chip chip : model.chips()) {
                Float pulse = activity.get(chip.id);
                float a = pulse == null ? 0 : pulse;
                Color c =
                        new Color(
                                (int) (chip.color.getRed() * (1 - a) + 52 * a),
                                (int) (chip.color.getGreen() * (1 - a) + 158 * a),
                                (int) (chip.color.getBlue() * (1 - a) + 147 * a));
                float read = 0, write = 0;
                for (BoardModel.Link link : model.links())
                    if (link.from.equals(chip.id) || link.to.equals(chip.id)) {
                        read = Math.max(read, link.readGlow);
                        write = Math.max(write, link.writeGlow);
                    }
                // Strong read/write illumination across the entire package.
                c =
                        new Color(
                                18 + (int) (160 * write),
                                30 + (int) (55 * Math.max(read, write)),
                                45 + (int) (170 * read));
                // Copper traces and contact pins are actual geometry on the PCB.
                box(chip.x, chip.z, chip.width, chip.depth, 0.1, 0.43, c, chip.id, chip.label);
                int pins = Math.max(4, (int) (chip.depth * 7));
                for (int pin = 0; pin < pins; pin++)
                    for (int side = -1; side <= 1; side += 2)
                        box(
                                chip.x + side * (chip.width / 2 + 0.07),
                                chip.z - chip.depth / 2 + (pin + 0.5) * chip.depth / pins,
                                0.14,
                                0.045,
                                0.05,
                                0.13,
                                new Color(135, 157, 175),
                                chip.id,
                                null);
            }
            Collections.sort(
                    visible,
                    new Comparator<Face>() {
                        public int compare(Face a, Face b) {
                            return Double.compare(b.depth, a.depth);
                        }
                    });
            for (Face face : visible) {
                g.setColor(face.color);
                g.fillPolygon(face.polygon);
                if (face.id != null) {
                    g.setColor(
                            face.id.equals(selected)
                                    ? new Color(89, 195, 255)
                                    : new Color(35, 64, 83));
                    g.drawPolygon(face.polygon);
                }
            }
            for (Face face : visible) if (face.label != null) label(g, face);
            g.setColor(new Color(189, 211, 217));
            g.drawString(model.title(), 16, 23);
        } finally {
            g.dispose();
        }
    }

    private static final class Face {
        final Polygon polygon;
        final double depth;
        final Color color;
        final String id, label;

        Face(Polygon p, double d, Color c, String id, String label) {
            polygon = p;
            depth = d;
            color = c;
            this.id = id;
            this.label = label;
        }
    }
}
