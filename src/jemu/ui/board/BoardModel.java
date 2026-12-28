/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the Board Model contract used by emulator components.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui.board;

import java.awt.Color;
import java.util.List;

/** Read-only UI model. No emulation hooks, memory reads or global listeners. */
public interface BoardModel {
    String title();

    List<Chip> chips();

    String state(String id);

    default List<Link> links() {
        return java.util.Collections.emptyList();
    }

    default void start() {}

    default void stop() {}

    default void update() {}

    /** Single emulation-thread writer; volatile counters are sampled by Swing. */
    final class Link {
        public final String from, to;
        public volatile long reads, writes;
        public long sampledReads, sampledWrites;
        public float readGlow, writeGlow;
        private long previousReads, previousWrites;

        public Link(String from, String to) {
            this.from = from;
            this.to = to;
        }

        public void sample() {
            long r = reads, w = writes;
            sampledReads = r - previousReads;
            sampledWrites = w - previousWrites;
            previousReads = r;
            previousWrites = w;
            readGlow =
                    sampledReads > 0
                            ? Math.min(1f, 0.25f + (float) Math.log10(1 + sampledReads) / 5)
                            : readGlow * 0.72f;
            writeGlow =
                    sampledWrites > 0
                            ? Math.min(1f, 0.25f + (float) Math.log10(1 + sampledWrites) / 5)
                            : writeGlow * 0.72f;
        }
    }

    final class Chip {
        public final String id, label;
        public final double x, z, width, depth;
        public final Color color;

        public Chip(
                String id,
                String label,
                double x,
                double z,
                double width,
                double depth,
                Color color) {
            this.id = id;
            this.label = label;
            this.x = x;
            this.z = z;
            this.width = width;
            this.depth = depth;
            this.color = color;
        }
    }
}
