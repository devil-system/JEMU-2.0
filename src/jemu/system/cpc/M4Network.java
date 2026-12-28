/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Host transport for the M4 socket commands.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Host transport for the M4 socket commands. All channel I/O is nonblocking. TCP follows Duke's
 * NETAPI; protocol 17 is a JEMU UDP extension because the published M4 firmware documents only TCP.
 * No worker threads survive reset.
 */
final class M4Network implements Closeable {
    private static final int CAPACITY = 65535, MAX_TRANSFER = 2048;
    private final Entry[] entries = new Entry[5];
    private long nextPoll;

    private static final class Packet {
        final byte[] bytes;
        final InetSocketAddress sender;

        Packet(byte[] bytes, InetSocketAddress sender) {
            this.bytes = bytes;
            this.sender = sender;
        }
    }

    private static final class Entry implements Closeable {
        final boolean datagram;
        SocketChannel tcp;
        ServerSocketChannel server;
        DatagramChannel udp;
        InetSocketAddress destination, peer, sendingTarget;
        boolean listening, accepting, eof;
        int status, lastCommand, queuedBytes;
        final ByteBuffer received = ByteBuffer.allocate(CAPACITY);
        ByteBuffer sending;
        final ArrayDeque<Packet> packets = new ArrayDeque<Packet>();

        Entry(boolean datagram) {
            this.datagram = datagram;
        }

        public void close() {
            if (tcp != null)
                try {
                    tcp.close();
                } catch (IOException ignored) {
                }
            if (server != null)
                try {
                    server.close();
                } catch (IOException ignored) {
                }
            if (udp != null)
                try {
                    udp.close();
                } catch (IOException ignored) {
                }
        }
    }

    private static int u(byte[] p, int i) {
        return p[i] & 255;
    }

    private static int word(byte[] p, int i) {
        return u(p, i) | (u(p, i + 1) << 8);
    }

    private static void require(byte[] p, int n) throws IOException {
        if (p.length < n) throw new IOException("Truncated M4 socket command");
    }
    /** M4 stores IPv4 addresses as a little-endian 32-bit value. */
    private static InetSocketAddress address(byte[] p, int offset) throws IOException {
        require(p, offset + 6);
        return new InetSocketAddress(
                InetAddress.getByAddress(
                        new byte[] {p[offset + 3], p[offset + 2], p[offset + 1], p[offset]}),
                word(p, offset + 4));
    }

    private Entry entry(byte[] p) throws IOException {
        require(p, 1);
        int s = u(p, 0);
        if (s < 1 || s > 4 || entries[s] == null) throw new IOException("Invalid M4 socket");
        return entries[s];
    }

    private static DatagramChannel udp() throws IOException {
        DatagramChannel c = DatagramChannel.open(java.net.StandardProtocolFamily.INET);
        try {
            c.configureBlocking(false);
            c.setOption(StandardSocketOptions.SO_BROADCAST, true);
            return c;
        } catch (IOException | RuntimeException ex) {
            c.close();
            throw ex;
        }
    }

    private static byte[] result(byte[] data) {
        byte[] response = new byte[data.length + 3];
        response[1] = (byte) data.length;
        response[2] = (byte) (data.length >>> 8);
        System.arraycopy(data, 0, response, 3, data.length);
        return response;
    }

    synchronized byte[] execute(int command, byte[] p, byte[] table) {
        poll(table, true);
        try {
            switch (command) {
                case 0x4331:
                    {
                        require(p, 3);
                        int protocol = u(p, 2);
                        if (protocol != 0 && protocol != 6 && protocol != 17)
                            return new byte[] {(byte) 255};
                        for (int s = 1; s <= 4; s++)
                            if (entries[s] == null) {
                                Entry e = new Entry(protocol == 17);
                                if (e.datagram) e.udp = udp();
                                entries[s] = e;
                                Arrays.fill(table, s * 16, s * 16 + 16, (byte) 0);
                                return new byte[] {(byte) s};
                            }
                        return new byte[] {(byte) 255};
                    }
                case 0x4332:
                    {
                        Entry e = entry(p);
                        InetSocketAddress remote = address(p, 1);
                        if (remote.getPort() == 0)
                            throw new IOException("Missing destination port");
                        if (e.datagram) {
                            e.destination = remote;
                            e.peer = remote;
                            e.status = 0;
                            e.lastCommand = 3;
                        } else {
                            if (e.tcp != null || e.server != null)
                                throw new IOException("Socket already in use");
                            SocketChannel c = SocketChannel.open();
                            e.tcp = c;
                            c.configureBlocking(false);
                            c.setOption(StandardSocketOptions.TCP_NODELAY, true);
                            e.peer = remote;
                            e.lastCommand = 3;
                            e.status = c.connect(remote) ? 0 : 1;
                        }
                        break;
                    }
                case 0x4333:
                    {
                        Entry e = entry(p);
                        int s = u(p, 0);
                        e.close();
                        entries[s] = null;
                        Arrays.fill(table, s * 16, s * 16 + 16, (byte) 0);
                        break;
                    }
                case 0x4334:
                    {
                        require(p, 3);
                        Entry e = entry(p);
                        int size = word(p, 1);
                        require(p, 3 + size);
                        if (size > MAX_TRANSFER || e.sending != null || e.status != 0)
                            throw new IOException("Socket not ready to send");
                        if (e.datagram) {
                            InetSocketAddress target =
                                    e.destination != null ? e.destination : e.peer;
                            if (target == null)
                                throw new IOException("No UDP destination or received peer");
                            e.sending = ByteBuffer.wrap(Arrays.copyOfRange(p, 3, 3 + size));
                            e.sendingTarget = target;
                        } else {
                            if (e.tcp == null || !e.tcp.isConnected() || e.eof)
                                throw new IOException("TCP not connected");
                            e.sending = ByteBuffer.wrap(Arrays.copyOfRange(p, 3, 3 + size));
                        }
                        e.lastCommand = 1;
                        e.status = 2;
                        break;
                    }
                case 0x4335:
                    {
                        require(p, 3);
                        Entry e = entry(p);
                        int size = Math.min(word(p, 1), MAX_TRANSFER);
                        byte[] data;
                        if (e.datagram) {
                            Packet packet = e.packets.peekFirst();
                            int count = packet == null ? 0 : Math.min(size, packet.bytes.length);
                            data =
                                    packet == null
                                            ? new byte[0]
                                            : Arrays.copyOf(packet.bytes, count);
                            if (packet != null && size > 0) {
                                e.packets.removeFirst();
                                e.queuedBytes -= packet.bytes.length;
                                e.peer = packet.sender;
                            }
                        } else {
                            if (e.tcp == null || !e.tcp.isConnected())
                                throw new IOException("TCP not connected");
                            e.received.flip();
                            data = new byte[Math.min(size, e.received.remaining())];
                            e.received.get(data);
                            e.received.compact();
                            if (e.eof && e.received.position() == 0) e.status = 3;
                        }
                        e.lastCommand = 5;
                        sync(table, u(p, 0), e);
                        return result(data);
                    }
                case 0x4338:
                    {
                        Entry e = entry(p);
                        InetSocketAddress local = address(p, 1);
                        if (e.datagram) {
                            if (e.udp.getLocalAddress() != null)
                                throw new IOException("UDP already bound");
                            e.udp.bind(local);
                        } else {
                            if (e.tcp != null || e.server != null)
                                throw new IOException("TCP already in use");
                            ServerSocketChannel server = ServerSocketChannel.open();
                            try {
                                server.configureBlocking(false);
                                server.setOption(StandardSocketOptions.SO_REUSEADDR, true);
                                server.bind(local, 1);
                                e.server = server;
                            } catch (IOException | RuntimeException ex) {
                                server.close();
                                throw ex;
                            }
                        }
                        e.status = 0;
                        break;
                    }
                case 0x4339:
                    {
                        Entry e = entry(p);
                        if (e.datagram || e.server == null)
                            throw new IOException("TCP listener must be bound");
                        e.listening = true;
                        break;
                    }
                case 0x433a:
                    {
                        Entry e = entry(p);
                        if (e.datagram || e.server == null || !e.listening)
                            throw new IOException("TCP socket not listening");
                        e.accepting = true;
                        e.status = 4;
                        e.lastCommand = 4;
                        break;
                    }
                default:
                    return new byte[] {(byte) 255};
            }
            poll(table, true);
            return new byte[] {0};
        } catch (IOException | RuntimeException ex) {
            if (Boolean.getBoolean("jemu.m4.trace"))
                System.err.println("M4 network command: " + ex);
            // Malformed commands must return a real NETAPI error byte rather
            // than leaving a zero-filled response which looks like success.
            if (command == 0x4332 && p.length > 0) {
                int s = u(p, 0);
                if (s >= 1 && s <= 4 && entries[s] != null) {
                    Entry e = entries[s];
                    e.close();
                    e.status = 255;
                    e.lastCommand = 6;
                    sync(table, s, e);
                }
            }
            return new byte[] {(byte) 255};
        }
    }

    synchronized void poll(byte[] table, boolean force) {
        long now = System.nanoTime();
        if (!force && now < nextPoll) return;
        nextPoll = now + 1000000;
        for (int s = 1; s <= 4; s++) {
            Entry e = entries[s];
            if (e == null) continue;
            try {
                if (e.status >= 240) {
                    sync(table, s, e);
                    continue;
                }
                if (e.accepting) {
                    SocketChannel accepted = e.server.accept();
                    if (accepted != null) {
                        e.tcp = accepted;
                        accepted.configureBlocking(false);
                        accepted.setOption(StandardSocketOptions.TCP_NODELAY, true);
                        e.peer = (InetSocketAddress) accepted.getRemoteAddress();
                        e.server.close();
                        e.server = null;
                        e.accepting = false;
                        e.listening = false;
                        e.status = 0;
                    }
                }
                if (e.tcp != null && e.tcp.isConnectionPending() && e.tcp.finishConnect())
                    e.status = 0;
                if (e.sending != null) {
                    if (e.datagram) {
                        int length = e.sending.remaining();
                        int count = e.udp.send(e.sending, e.sendingTarget);
                        if (count > 0 || length == 0) {
                            e.sending = null;
                            e.sendingTarget = null;
                            e.status = 0;
                        }
                    } else {
                        e.tcp.write(e.sending);
                        if (!e.sending.hasRemaining()) {
                            e.sending = null;
                            e.status = 0;
                        }
                    }
                }
                if (e.datagram && e.udp.getLocalAddress() != null) {
                    // Bound the queue and per-poll work even under a UDP flood.
                    for (int n = 0;
                            n < 16 && e.packets.size() < 16 && e.queuedBytes < CAPACITY;
                            n++) {
                        e.received.clear();
                        SocketAddress sender = e.udp.receive(e.received);
                        if (sender == null) break;
                        byte[] bytes = new byte[e.received.position()];
                        e.received.flip();
                        e.received.get(bytes);
                        e.packets.addLast(new Packet(bytes, (InetSocketAddress) sender));
                        e.queuedBytes += bytes.length;
                    }
                } else if (e.tcp != null && e.tcp.isConnected() && !e.eof) {
                    for (int n = 0; n < 4 && e.received.hasRemaining(); n++) {
                        int count = e.tcp.read(e.received);
                        if (count == 0) break;
                        if (count < 0) {
                            e.eof = true;
                            break;
                        }
                    }
                    if (e.eof && e.received.position() == 0 && e.sending == null) e.status = 3;
                }
            } catch (IOException | RuntimeException ex) {
                if (Boolean.getBoolean("jemu.m4.trace"))
                    System.err.println("M4 socket " + s + ": " + ex);
                e.close();
                e.status = 255;
                e.lastCommand = 6;
            }
            sync(table, s, e);
        }
    }

    private static void sync(byte[] table, int s, Entry e) {
        int at = s * 16,
                count =
                        e.datagram
                                ? (e.packets.isEmpty() ? 0 : e.packets.peekFirst().bytes.length)
                                : e.received.position();
        table[at] = (byte) e.status;
        table[at + 1] = (byte) e.lastCommand;
        table[at + 2] = (byte) count;
        table[at + 3] = (byte) (count >>> 8);
        InetSocketAddress peer =
                e.datagram && !e.packets.isEmpty() ? e.packets.peekFirst().sender : e.peer;
        if (peer != null) {
            byte[] ip = peer.getAddress().getAddress();
            for (int i = 0; i < 4; i++) table[at + 4 + i] = ip[3 - i];
            table[at + 8] = (byte) peer.getPort();
            table[at + 9] = (byte) (peer.getPort() >>> 8);
        }
    }

    public synchronized void close() {
        for (int s = 1; s <= 4; s++) {
            if (entries[s] != null) entries[s].close();
            entries[s] = null;
        }
        nextPoll = 0;
    }
}
