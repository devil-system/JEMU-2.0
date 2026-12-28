/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Optional loopback-only JSON-lines command/response transport.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.basic;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;
import jemu.core.device.Computer;
import jemu.system.vic20.Json;

/** Optional loopback-only JSON-lines command/response transport. */
final class BasicRemote implements Closeable {
    static final int PORT = 65021;
    private final Supplier<Computer> current;
    private final ServerSocket server;
    private volatile Socket client;
    private volatile boolean closed, modify;

    BasicRemote(Supplier<Computer> current, int port) throws IOException {
        this.current = current;
        server = new ServerSocket();
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 4);
        server.setSoTimeout(1000);
        Thread worker = new Thread(this::serve, "JEMU BASIC remote");
        worker.setDaemon(true);
        worker.start();
    }

    void setModify(boolean value) {
        modify = value;
    }

    int port() {
        return server.getLocalPort();
    }

    private void serve() {
        while (!closed) {
            try (Socket socket = server.accept()) {
                client = socket;
                socket.setSoTimeout(1000);
                Reader in = new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8);
                Writer out =
                        new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
                StringBuilder line = new StringBuilder();
                while (!closed) {
                    int ch;
                    try {
                        ch = in.read();
                    } catch (SocketTimeoutException e) {
                        continue;
                    }
                    if (ch < 0) break;
                    if (ch == '\n') {
                        String response = handle(line.toString());
                        out.write(response);
                        out.write('\n');
                        out.flush();
                        line.setLength(0);
                    } else if (ch != '\r') {
                        if (line.length() >= 262144) break;
                        line.append((char) ch);
                    }
                }
            } catch (SocketTimeoutException ignored) {
            } catch (IOException ignored) {
            } finally {
                client = null;
            }
        }
    }

    String handle(String line) {
        try {
            // Bound nesting before passing external data to the existing recursive parser.
            int depth = 0;
            boolean quoted = false, escape = false;
            for (char ch : line.toCharArray()) {
                if (escape) {
                    escape = false;
                    continue;
                }
                if (ch == '\\' && quoted) {
                    escape = true;
                    continue;
                }
                if (ch == '"') {
                    quoted = !quoted;
                    continue;
                }
                if (!quoted) {
                    if (ch == '{' || ch == '[') {
                        if (++depth > 16)
                            throw new IllegalArgumentException("JSON nesting too deep");
                    } else if (ch == '}' || ch == ']') depth--;
                }
            }
            Object parsed = Json.parse(line);
            if (!(parsed instanceof Map))
                throw new IllegalArgumentException("Expected a JSON object");
            Map<?, ?> req = (Map<?, ?>) parsed;
            String cmd = string(req, "cmd");
            Computer c = current.get();
            Map<String, Object> reply = new LinkedHashMap<String, Object>();
            reply.put("ok", true);
            if (cmd.equals("status")) {
                reply.put("machine", c == null ? null : c.getName());
                reply.put("supported", BasicMachine.supports(c));
                reply.put("running", c != null && c.isRunning());
                reply.put("allow_modify", modify);
                reply.put("protocol", "jemu-basic-1");
                return json(reply);
            }
            BasicMachine m = new BasicMachine(c);
            if (Arrays.asList("put", "load", "run", "stop", "reset", "poke").contains(cmd)
                    && !modify)
                throw new IllegalStateException(
                        "Changes are disabled; enable Allow remote changes in the workbench");
            switch (cmd) {
                case "get":
                    reply.put("text", m.get());
                    break;
                case "put":
                case "load":
                    reply.put("bytes", m.send(string(req, "text")).length);
                    break;
                case "run":
                    m.run();
                    break;
                case "stop":
                    m.paused(
                            () -> {
                                m.key(new java.awt.Canvas(), true);
                                return null;
                            });
                    try {
                        c.start();
                        Thread.sleep(220);
                    } finally {
                        m.paused(
                                () -> {
                                    m.key(new java.awt.Canvas(), false);
                                    return null;
                                });
                    }
                    break;
                case "vars":
                    reply.put("text", m.variables());
                    break;
                case "peek":
                case "poke":
                    {
                        int addr = integer(req, "addr"),
                                len = cmd.equals("peek") ? integer(req, "len") : 0;
                        byte[] data = null;
                        if (cmd.equals("poke")) {
                            Object raw = req.get("data");
                            if (!(raw instanceof List))
                                throw new IllegalArgumentException("data must be a byte array");
                            List<?> list = (List<?>) raw;
                            if (list.size() > 4096)
                                throw new IllegalArgumentException("Maximum 4096 bytes");
                            data = new byte[list.size()];
                            for (int i = 0; i < data.length; i++) {
                                Object v = list.get(i);
                                if (!(v instanceof Number)
                                        || ((Number) v).doubleValue() != ((Number) v).intValue()
                                        || ((Number) v).intValue() < 0
                                        || ((Number) v).intValue() > 255)
                                    throw new IllegalArgumentException("Invalid byte");
                                data[i] = (byte) ((Number) v).intValue();
                            }
                            len = data.length;
                        }
                        if (addr < 0 || len < 0 || len > 4096 || addr > 65536 - len)
                            throw new IllegalArgumentException(
                                    "Invalid memory range (maximum 4096 bytes)");
                        final int a = addr, n = len;
                        final byte[] b = data;
                        if (b != null)
                            m.paused(
                                    () -> {
                                        m.put(a, b);
                                        return null;
                                    });
                        else
                            reply.put(
                                    "data",
                                    m.paused(
                                            () -> {
                                                List<Integer> values = new ArrayList<Integer>();
                                                for (int i = 0; i < n; i++)
                                                    values.add(m.peek(a + i));
                                                return values;
                                            }));
                        break;
                    }
                case "reset":
                    m.paused(
                            () -> {
                                c.reset();
                                return null;
                            });
                    break;
                default:
                    throw new IllegalArgumentException("Unknown command: " + cmd);
            }
            return json(reply);
        } catch (Exception e) {
            Map<String, Object> error = new LinkedHashMap<String, Object>();
            error.put("ok", false);
            error.put("error", e.getMessage());
            return json(error);
        }
    }

    private static String string(Map<?, ?> req, String key) {
        Object v = req.get(key);
        if (!(v instanceof String)) throw new IllegalArgumentException("Missing string: " + key);
        return (String) v;
    }

    private static int integer(Map<?, ?> req, String key) {
        Object v = req.get(key);
        if (!(v instanceof Number) || ((Number) v).doubleValue() != ((Number) v).intValue())
            throw new IllegalArgumentException("Invalid integer: " + key);
        return ((Number) v).intValue();
    }

    static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Boolean || value instanceof Number) return value.toString();
        if (value instanceof Map) {
            StringBuilder s = new StringBuilder("{");
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (s.length() > 1) s.append(',');
                s.append(json(e.getKey().toString())).append(':').append(json(e.getValue()));
            }
            return s.append('}').toString();
        }
        if (value instanceof List) {
            StringBuilder s = new StringBuilder("[");
            for (Object v : (List<?>) value) {
                if (s.length() > 1) s.append(',');
                s.append(json(v));
            }
            return s.append(']').toString();
        }
        StringBuilder s = new StringBuilder("\"");
        for (char ch : value.toString().toCharArray()) {
            if (ch == '"' || ch == '\\') s.append('\\').append(ch);
            else if (ch < 32) s.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
            else s.append(ch);
        }
        return s.append('"').toString();
    }

    public void close() throws IOException {
        closed = true;
        Socket s = client;
        if (s != null) s.close();
        server.close();
    }
}
