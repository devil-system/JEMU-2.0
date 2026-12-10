# M4 networking in JEMU

Enable the M4 board and select **Extras > CPC expansions > M4 TCP/UDP/DNS
networking**. Networking is off by default. JEMU uses the host PC's network;
an ESP8266, Wi-Fi radio and access-point association are not emulated.

## Supported functions

| Function | Status |
|---|---|
| IPv4 TCP client connections | Supported |
| TCP bind, listen and incoming connection acceptance | Supported using the M4 NETAPI |
| IPv4 hostname resolution | Supported using the host resolver |
| UDP send, receive and local-port binding | Supported as a JEMU extension |
| UDP broadcast transmission | Enabled on UDP sockets; delivery depends on the host network |
| M4 web administration interface | Not implemented |

The official M4 documentation currently specifies TCP only. UDP here is an
explicit emulator extension, not a claim that original M4 firmware supports it.
No additional guest command numbers or ROM modifications are needed for UDP.

## Guest socket API

Commands use the normal M4 command/acknowledgement ports, response buffer and
socket table. Socket numbers **1 through 4** are shared by TCP and UDP.
Socket 0 is reserved for hostname lookup results.

| Command | Parameters after the command word |
|---|---|
| `&4331 NETSOCKET` | domain, type, protocol: use **6 for TCP**, **17 for UDP**; domain/type are ignored as in Duke's examples |
| `&4332 NETCONNECT` | socket byte, IPv4 dword, port word |
| `&4333 NETCLOSE` | socket byte |
| `&4334 NETSEND` | socket byte, length word, payload |
| `&4335 NETRECV` | socket byte, maximum length word |
| `&4336 NETHOSTIP` | zero-terminated hostname |
| `&4338 NETBIND` | socket byte, local IPv4 dword, local port word |
| `&4339 NETLISTEN` | TCP socket byte |
| `&433A NETACCEPT` | TCP socket byte |

Words and IPv4 dwords are **little-endian**. For example `127.0.0.1` is sent as
`01 00 00 7F`, and port 4660 as `34 12`. Address `0.0.0.0` binds to the host's
available IPv4 interfaces. Ports are real host ports; an occupied port reports
failure. TCP `NETBIND` is intended for the documented bind/listen server flow.

`NETSOCKET` returns the slot number or `&FF`. Other socket commands return a
zero success byte or `&FF` on failure. `NETRECV` additionally returns the actual
length word and payload. Transfers are limited to **2048 bytes per command**;
larger TCP messages must be transferred in chunks.

The socket table is at `&FE00` (the ROM link table at `&FF06` points to it).
Each slot occupies 16 bytes: status at +0, last operation at +1, received byte
count at +2, peer IPv4 at +4 and peer port at +8. Status values include idle 0,
connecting 1, sending 2, peer closed 3, waiting for acceptance 4, and error 255.
The table is refreshed while the CPC polls it, with host polling limited to once
per millisecond. TCP connect, accept, send and receive do not block the emulated
CPU. Resetting or disabling M4, or disabling networking, closes its sockets.

## TCP server example

1. Put Duke's `tcpserv.bin` in your mounted M4 folder.
2. Enable M4 networking and run `RUN"TCPSERV.BIN"` on the CPC.
3. Connect a TCP client on the same PC to **127.0.0.1, port 4660**.
4. Text sent to the CPC is echoed back by the original CPC program.

For a client on another computer, use the JEMU host PC's LAN IP and the port
chosen by the CPC program. JEMU does not change firewall or router settings.

The M4 sequence is socket -> bind -> listen -> accept. `NETACCEPT` returns
immediately and sets status 4 while waiting. The accepted connection replaces
the listener **in the same socket slot**, matching Duke's example; it does not
allocate a second guest descriptor. The peer address and port appear in the
socket table.

## UDP extension

Allocate a socket with protocol **17**. `NETCONNECT` sets a default destination
for `NETSEND`; there is no TCP handshake. A UDP receiver can instead use
`NETBIND` on a chosen local port. An unconnected bound socket can reply to the
sender of its most recently **consumed** datagram using `NETSEND`.

`NETRECV` consumes one datagram, preserving packet boundaries. If the requested
size is too short, the unread portion of that datagram is discarded. The socket
table reports the size and sender of the next queued datagram. A zero-byte
receive request leaves the datagram queued. Queues and per-poll work are bounded.
This is a minimal UDP mapping over the existing M4 commands, not a new SENDTO /
RECVFROM command set. IPv6 and multicast membership controls are not provided.

## Validation and references

The packet-interface regression test uses real loopback TCP/UDP peers. It covers
binary data, partial TCP receives, EOF with buffered data, datagram boundaries,
size limits, changing UDP reply destinations, malformed commands, socket limits
and release of listening ports on reset/network disable. A separate integration
test boots the external M4 ROM and executes Duke's unmodified `tcpserv.bin` on
the emulated CPC6128, verifying a real TCP echo exchange.

These are local tests; Internet services and LAN broadcast delivery have not
been exhaustively tested.

- [Official M4 command and socket-table documentation](https://www.spinpoint.org/cpc/m4info.txt)
- [Duke's TCP client/server examples](https://github.com/M4Duke/M4examples)
- Tests: `Test/src/jemu/system/cpc/M4NetworkRegressionTest.java` and
  `Test/src/jemu/system/cpc/CPCM4NetworkIntegrationTest.java` in the development workspace.
