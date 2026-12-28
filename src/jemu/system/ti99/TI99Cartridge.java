/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Classic99 C/D CPU-ROM and G GROM companion files, or an ordinary banked ROM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Classic99 C/D CPU-ROM and G GROM companion files, or an ordinary banked ROM. */
final class TI99Cartridge {
    final byte[] rom, grom;
    final boolean inverted;

    private TI99Cartridge(byte[] r, byte[] g) {
        this(r, g, false);
    }

    private TI99Cartridge(byte[] r, byte[] g, boolean inverted) {
        rom = r;
        grom = g;
        this.inverted = inverted;
    }

    static TI99Cartridge read(Path selected) throws IOException {
        String name = selected.getFileName().toString();
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".rpk")) return readRpk(selected);
        int dot = lower.lastIndexOf('.');
        if (dot < 1) throw new IOException("TI99 module must be a .bin, .rom or .grm file");
        // Classic99/js99'er convention: cartridge images whose base name ends
        // in "3" use the inverted bank order (for example Mario3.bin).
        // Mario Bros is a 64 KiB image and relies on this from its first bank
        // switch, so the convention must be detected before parsing C/D/G
        // companion names as well.
        boolean inferredInverted = lower.substring(0, dot).endsWith("3");
        if (!lower.endsWith(".bin") && !lower.endsWith(".rom") && !lower.endsWith(".grm"))
            throw new IOException("Unsupported TI99 module format: " + name);
        char suffix = lower.charAt(dot - 1);
        byte[] cpu = null, graphics = null;
        if (suffix == 'c' || suffix == 'd' || suffix == 'g') {
            String base = name.substring(0, dot - 1);
            Path c = find(selected, base + "c" + name.substring(dot));
            Path d = find(selected, base + "d" + name.substring(dot));
            Path g = find(selected, base + "g" + name.substring(dot));
            if (c != null) cpu = Files.readAllBytes(c);
            if (d != null) {
                byte[] second = Files.readAllBytes(d);
                if (cpu == null || cpu.length != 8192 || second.length != 8192)
                    throw new IOException("A split C/D module needs two 8 KiB CPU banks");
                byte[] joined = new byte[16384];
                System.arraycopy(cpu, 0, joined, 0, 8192);
                System.arraycopy(second, 0, joined, 8192, 8192);
                cpu = joined;
            }
            if (g != null) graphics = Files.readAllBytes(g);
        } else if (lower.endsWith(".grm")) graphics = Files.readAllBytes(selected);
        else cpu = Files.readAllBytes(selected);
        if (cpu == null && graphics == null)
            throw new IOException("No TI99 module data: " + selected);
        if (cpu != null && (cpu.length == 0 || cpu.length > 0x200000))
            throw new IOException("Invalid CPU ROM size");
        if (graphics != null && (graphics.length == 0 || graphics.length > 0xa000))
            throw new IOException("Invalid GROM size");
        return new TI99Cartridge(cpu, graphics, inferredInverted);
    }

    private static Path find(Path selected, String name) throws IOException {
        Path parent = selected.toAbsolutePath().getParent();
        try (java.nio.file.DirectoryStream<Path> paths = Files.newDirectoryStream(parent)) {
            for (Path p : paths) if (p.getFileName().toString().equalsIgnoreCase(name)) return p;
        }
        return null;
    }

    private static TI99Cartridge readRpk(Path path) throws IOException {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(path.toFile())) {
            java.util.Map<String, java.util.zip.ZipEntry> entries =
                    new java.util.HashMap<String, java.util.zip.ZipEntry>();
            java.util.Enumeration<? extends java.util.zip.ZipEntry> list = zip.entries();
            while (list.hasMoreElements()) {
                java.util.zip.ZipEntry entry = list.nextElement();
                if (entries.size() >= 256) throw new IOException("RPK contains too many entries");
                if (entries.put(entry.getName(), entry) != null)
                    throw new IOException("Duplicate RPK entry: " + entry.getName());
            }
            byte[] xml = readEntry(zip, entries, "layout.xml", 65536);
            javax.xml.parsers.DocumentBuilderFactory factory =
                    javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            org.w3c.dom.Document doc =
                    factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(xml));
            if (!"romset".equals(doc.getDocumentElement().getTagName()))
                throw new IOException("Invalid RPK root (expected romset)");
            org.w3c.dom.NodeList pcbs = doc.getElementsByTagName("pcb");
            if (pcbs.getLength() != 1)
                throw new IOException("RPK must contain exactly one PCB configuration");
            org.w3c.dom.Element pcb = (org.w3c.dom.Element) pcbs.item(0);
            String type = pcb.getAttribute("type").toLowerCase(Locale.ROOT);
            if (!type.equals("standard")
                    && !type.equals("paged")
                    && !type.equals("paged378")
                    && !type.equals("paged379i"))
                throw new IOException("Unsupported RPK cartridge board: " + type);
            java.util.Map<String, String> resources = new java.util.HashMap<String, String>();
            org.w3c.dom.NodeList roms = doc.getElementsByTagName("rom");
            for (int i = 0; i < roms.getLength(); i++) {
                org.w3c.dom.Element rom = (org.w3c.dom.Element) roms.item(i);
                String id = rom.getAttribute("id"), file = rom.getAttribute("file");
                if (id.isEmpty() || file.isEmpty() || resources.put(id, file) != null)
                    throw new IOException("Invalid/duplicate RPK resource: " + id);
            }
            byte[] first = null, second = null, grom = null;
            java.util.Set<String> seen = new java.util.HashSet<String>();
            org.w3c.dom.NodeList sockets = pcb.getElementsByTagName("socket");
            if (sockets.getLength() > 3) throw new IOException("Unsupported RPK socket layout");
            for (int i = 0; i < sockets.getLength(); i++) {
                org.w3c.dom.Element socket = (org.w3c.dom.Element) sockets.item(i);
                String id = socket.getAttribute("id"),
                        file = resources.get(socket.getAttribute("uses"));
                if (!seen.add(id)) throw new IOException("Duplicate RPK socket: " + id);
                if (!id.equals("rom_socket")
                        && !id.equals("rom2_socket")
                        && !id.equals("grom_socket"))
                    throw new IOException("Unsupported RPK socket: " + id);
                if (file == null) throw new IOException("Missing RPK ROM resource for " + id);
                int limit =
                        id.equals("grom_socket")
                                ? 0xa000
                                : type.equals("standard") || type.equals("paged") ? 8192 : 0x200000;
                byte[] data = readEntry(zip, entries, file, limit);
                if (data.length == 0) throw new IOException("Empty RPK ROM: " + file);
                if (id.equals("grom_socket")) grom = data;
                else if (id.equals("rom_socket")) first = data;
                else second = data;
            }
            if (second != null && !type.equals("paged"))
                throw new IOException("rom2_socket requires paged PCB");
            if (second != null && first == null)
                throw new IOException("Missing first CPU ROM bank");
            if (type.equals("paged") && (first == null || second == null))
                throw new IOException("Paged PCB requires both CPU ROM banks");
            byte[] cpu = first;
            if (type.equals("paged")) {
                cpu = new byte[16384];
                System.arraycopy(first, 0, cpu, 0, first.length);
                System.arraycopy(second, 0, cpu, 8192, second.length);
            }
            if (type.startsWith("paged37")
                    && (cpu == null
                            || cpu.length % 8192 != 0
                            || Integer.bitCount(cpu.length / 8192) != 1))
                throw new IOException(
                        "Banked RPK ROM must have a power-of-two count of 8 KiB banks");
            if (cpu == null && grom == null) throw new IOException("RPK has no ROM data");
            return new TI99Cartridge(cpu, grom, type.equals("paged379i"));
        } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException ex) {
            throw new IOException("Invalid RPK layout.xml: " + ex.getMessage(), ex);
        }
    }

    private static byte[] readEntry(
            java.util.zip.ZipFile zip,
            java.util.Map<String, java.util.zip.ZipEntry> entries,
            String name,
            int limit)
            throws IOException {
        java.util.zip.ZipEntry entry = entries.get(name);
        if (entry == null || entry.isDirectory())
            throw new IOException("Missing RPK entry: " + name);
        if (entry.getSize() > limit) throw new IOException("RPK entry too large: " + name);
        try (java.io.InputStream input = zip.getInputStream(entry);
                java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096];
            int count;
            while ((count = input.read(chunk)) != -1) {
                if (output.size() + count > limit)
                    throw new IOException("RPK entry exceeds size limit: " + name);
                output.write(chunk, 0, count);
            }
            return output.toByteArray();
        }
    }
}
