/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Native M4 stream player.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

/** Native M4 stream player. Uses only documented packet ports and ROM response RAM. */
public final class PlusVideoM4Player {
    private PlusVideoM4Player() {}

    private static String replace(String text, String old, String value) {
        if (!text.contains(old)) throw new IllegalStateException("Player source layout changed");
        return text.replace(old, value);
    }

    public static String source() {
        return source(false);
    }

    public static String source(boolean classic) {
        String s = PlusVideoPlayer.source();
        s =
                replace(
                        s,
                        "ld hl,0\nld de,0\nld bc,#4000\nldir\njp init",
                        "ld hl,#5000\nld de,0\nld bc,#4000\nldir\nld bc,#7f8c\nout (c),c\njp init");
        s = replace(s, "ld ix,(#040c)", "call m4_open");
        int a = s.indexOf("frame_loop:\n"),
                z = s.indexOf("ld a,(back_high)\nld d,a\nld e,0\ncall decode", a);
        s = s.substring(0, a) + "frame_loop:\ncall m4_frame\n" + s.substring(z);
        s = replace(s, "call decode\n", "call fast_m4_decode\ncall m4_prefetch\n");
        s = s.replace("jr decode\n", "jp fast_m4_decode\n");
        a = s.indexOf("ld a,(ix+3)");
        z = s.indexOf("palette_done:", a);
        s = s.substring(0, a) + "ld hl,#c002\ncall palette\n" + s.substring(z);
        s = replace(s, "ld de,4\nadd ix,de\n", "");
        if (classic) {
            int begin = s.indexOf("ld hl,unlock\n"), end = s.indexOf("ld hl,crtc_regs\n", begin);
            s = s.substring(0, begin) + s.substring(end);
            begin = s.indexOf("palette:\n");
            end = s.indexOf("ay:\n", begin);
            s =
                    s.substring(0, begin)
                            + "palette:\nld e,0\nld b,#7f\nclassic_palette_loop:\nout (c),e\nld a,(hl)\ninc hl\ninc hl\nor #40\nout (c),a\ninc e\nld a,e\ncp 16\njr nz,classic_palette_loop\nld bc,#7f10\nout (c),c\nld a,#54\nout (c),a\nret\n"
                            + s.substring(end);
            s =
                    replace(
                            s,
                            "black_palette:\nds 32,0",
                            "black_palette:\ndb "
                                    + String.join(",", java.util.Collections.nCopies(16, "20,0")));
        }
        return s
                + "\n"
                + String.join(
                        "\n",
                        "org #0800",
                        "m4_enable:",
                        "ld bc,#7f84",
                        "out (c),c",
                        "ld bc,#df06",
                        "out (c),c",
                        "ret",
                        "m4_disable:",
                        "ld bc,#7f8c",
                        "out (c),c",
                        "ret",
                        "m4_command:",
                        "ld a,(hl)",
                        "inc a",
                        "ld e,a",
                        "ld bc,#fe00",
                        "m4_send:",
                        "ld a,(hl)",
                        "out (c),a",
                        "inc hl",
                        "dec e",
                        "jr nz,m4_send",
                        "ld b,#fc",
                        "out (c),c",
                        "ret",
                        "m4_open:",
                        "call m4_enable",
                        "ld hl,(#ff02)",
                        "ld (m4_response),hl",
                        "ld hl,m4_nmi_off",
                        "call m4_command",
                        "ld a,(m4_fd)",
                        "or a",
                        "jr z,m4_do_open",
                        "ld (m4_close_packet+3),a",
                        "ld hl,m4_close_packet",
                        "call m4_command",
                        "m4_do_open:",
                        "ld hl,m4_open_packet",
                        "call m4_command",
                        "ld hl,(m4_response)",
                        "ld de,3",
                        "add hl,de",
                        "ld a,(hl)",
                        "ld (m4_fd),a",
                        "ld (m4_read_packet+3),a",
                        "inc hl",
                        "ld a,(hl)",
                        "or a",
                        "jp nz,m4_failed",
                        "ld hl,0",
                        "ld (m4_available),hl",
                        "ld de,#0400",
                        "ld bc,16",
                        "call m4_read",
                        "ld hl,#0400",
                        "ld a,(hl)",
                        "cp 74",
                        "jp nz,m4_failed",
                        "inc hl",
                        "ld a,(hl)",
                        "cp 80",
                        "jp nz,m4_failed",
                        "inc hl",
                        "ld a,(hl)",
                        "cp 77",
                        "jp nz,m4_failed",
                        "inc hl",
                        "ld a,(hl)",
                        "cp 86",
                        "jp nz,m4_failed",
                        "ld hl,(#0408)",
                        "ld a,h",
                        "or l",
                        "jp z,m4_failed",
                        "ret",
                        "; Cached stream: keep unconsumed bytes in the M4 response buffer.",
                        "; All payload is copied into CPC RAM before switching off upper ROM.",
                        "m4_read:",
                        "ld (m4_need),bc",
                        "ld (m4_destination),de",
                        "call m4_enable",
                        "m4_read_loop:",
                        "ld hl,(m4_available)",
                        "ld a,h",
                        "or l",
                        "call z,m4_refill",
                        "ld hl,(m4_need)",
                        "ld de,(m4_available)",
                        "or a",
                        "sbc hl,de",
                        "jr c,m4_use_need",
                        "ld (m4_chunk),de",
                        "jr m4_copy_chunk",
                        "m4_use_need:",
                        "ld hl,(m4_need)",
                        "ld (m4_chunk),hl",
                        "m4_copy_chunk:",
                        "ld hl,(m4_cursor)",
                        "ld de,(m4_destination)",
                        "ld bc,(m4_chunk)",
                        "call m4_bulk_copy",
                        "ld (m4_cursor),hl",
                        "ld (m4_destination),de",
                        "ld hl,(m4_available)",
                        "ld de,(m4_chunk)",
                        "or a",
                        "sbc hl,de",
                        "ld (m4_available),hl",
                        "ld hl,(m4_need)",
                        "or a",
                        "sbc hl,de",
                        "ld (m4_need),hl",
                        "ld a,h",
                        "or l",
                        "jr nz,m4_read_loop",
                        "jp m4_disable",
                        "m4_refill:",
                        "ld hl,m4_read_packet",
                        "call m4_command",
                        "ld hl,(m4_response)",
                        "ld de,3",
                        "add hl,de",
                        "ld a,(hl)",
                        "or a",
                        "jr z,m4_read_ok",
                        "cp 20",
                        "jp nz,m4_failed",
                        "m4_read_ok:",
                        "inc hl",
                        "ld e,(hl)",
                        "inc hl",
                        "ld d,(hl)",
                        "ld a,d",
                        "or e",
                        "jp z,m4_failed",
                        "ld (m4_available),de",
                        "ld hl,(m4_response)",
                        "ld de,8",
                        "add hl,de",
                        "ld (m4_cursor),hl",
                        "ret",
                        "m4_frame:",
                        "ld de,#c000",
                        "ld bc,34",
                        "call m4_read",
                        "ld bc,(#c000)",
                        "ld a,b",
                        "or c",
                        "jp z,m4_failed",
                        "ld hl,#3fde",
                        "or a",
                        "sbc hl,bc",
                        "jp c,m4_failed",
                        "ld de,#c022",
                        "call m4_read",
                        "ld hl,#c022",
                        "ret",
                        "; Refill the read-ahead cache for the next frame.",
                        "m4_prefetch:",
                        "ld hl,(remaining)",
                        "ld a,h",
                        "or a",
                        "jr nz,m4_prefetch_more",
                        "ld a,l",
                        "cp 2",
                        "ret c",
                        "m4_prefetch_more:",
                        "ld hl,(m4_available)",
                        "ld a,h",
                        "or l",
                        "ret nz",
                        "call m4_enable",
                        "call m4_refill",
                        "jp m4_disable",
                        "m4_failed:",
                        "ld a,1",
                        "ld (m4_error),a",
                        "ld bc,#7f10",
                        "out (c),c",
                        "ld bc,#7f4c",
                        "out (c),c",
                        "m4_halt:",
                        "halt",
                        "jr m4_halt",
                        "m4_open_packet:",
                        "db m4_open_end-m4_open_packet-1,1,#43,#81,'VIDEO.JMV',0",
                        "m4_open_end:",
                        "m4_read_packet: db 5,#12,#43,3,0,8",
                        "m4_close_packet: db 3,4,#43,3",
                        "m4_nmi_off: db 3,#19,#43,1",
                        "m4_fd: db 0",
                        "m4_error: db 0",
                        "m4_response: dw 0",
                        "m4_cursor: dw 0",
                        "m4_available: dw 0",
                        "m4_need: dw 0",
                        "m4_destination: dw 0",
                        "m4_chunk: dw 0")
                + fastDecoder();
    }
    /**
     * RAM-resident M4 specialization; the CPR decoder and file format stay unchanged. Token
     * low/high lookup pages jump directly into 63-LDI suffixes for literals. Previous-buffer and
     * overlapping LZ copies use separate aligned suffix blocks; their BC flags are irrelevant,
     * since the instruction count is fixed by entry. Extended lengths use the checked-compatible
     * original command path, then return to the fast dispatcher. M4 response copies use 256-LDI
     * blocks plus an exact tail. Code/tables occupy #0c00..#1a00, below the stack and all three
     * screen/data buffers.
     */
    private static String fastDecoder() {
        StringBuilder s =
                new StringBuilder(
                        "\norg #0c00\nfast_m4_decode:\nld c,(hl)\ninc hl\nld b,#10\nld a,(bc)\nld (m4_dispatch+1),a\ninc b\nld a,(bc)\nld (m4_dispatch+2),a\nm4_dispatch:\njp 0\nm4_extended:\ndec hl\njp decode\nm4_skip:\nld a,e\nadd a,c\nld e,a\njr nc,m4_skip_done\ninc d\nm4_skip_done:\njp fast_m4_decode\nm4_previous:\npush hl\nld a,127\nsub c\nadd a,a\nld (m4_previous_jump+1),a\nld h,d\nld l,e\nld a,h\nxor #c0\nld h,a\nm4_previous_jump:\njp #1200\nm4_match:\nld a,255\nsub c\nadd a,a\nld (m4_match_jump+1),a\nld a,(hl)\ninc hl\nld c,a\nld b,0\ncp #80\njr c,m4_match_distance\nand #7f\nld b,a\nld c,(hl)\ninc hl\nm4_match_distance:\npush hl\nld h,d\nld l,e\nor a\nsbc hl,bc\nm4_match_jump:\njp #1300\n");
        for (int page = 0; page < 2; page++) {
            s.append("org #").append(page == 0 ? "1000" : "1100").append('\n');
            for (int token = 0; token < 256; token++) {
                int n = token & 63, type = token >>> 6;
                String target =
                        n == 0
                                ? "m4_extended"
                                : type == 0
                                        ? "m4_skip"
                                        : type == 1
                                                ? "m4_previous"
                                                : type == 2
                                                        ? "(m4_literal_end-" + (2 * n) + ")"
                                                        : "m4_match";
                s.append("db (").append(target).append(page == 0 ? ")&255\n" : ">>8)&255\n");
            }
        }
        for (int type = 0; type < 3; type++) {
            s.append("org #").append(type == 0 ? "1200" : type == 1 ? "1300" : "1400").append('\n');
            for (int n = 0; n < 63; n++) s.append("ldi\n");
            if (type == 2) s.append("m4_literal_end:\n");
            else s.append("pop hl\n");
            s.append("jp fast_m4_decode\n");
        }
        s.append(
                "org #1500\nm4_bulk_copy:\nld a,b\nor a\njr z,m4_bulk_tail\npush bc\nld bc,256\ncall m4_bulk_256\npop bc\ndec b\njr m4_bulk_copy\nm4_bulk_tail:\nld a,c\nor a\nret z\npush hl\nld hl,m4_bulk_end\nor a\nsbc hl,bc\nsbc hl,bc\nld (m4_bulk_jump+1),hl\npop hl\nm4_bulk_jump:\njp 0\norg #1800\nm4_bulk_256:\n");
        for (int n = 0; n < 256; n++) s.append("ldi\n");
        s.append("m4_bulk_end:\nret\n");
        return s.toString();
    }
}
