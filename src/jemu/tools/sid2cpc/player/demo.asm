org #2000
include 'music_generated.asm'
entry:
 di
 ld (old_sp),sp
 ld sp,#3ff0
 ld hl,exit_stub
 ld de,#a000
 ld bc,8
 ldir
 ld bc,#f782
 out (c),c
 ld hl,unlock
 ld bc,#bc00
 ld d,17
.unlock:
 ld a,(hl)
 out (c),a
 inc hl
 dec d
 jr nz,.unlock
 ld hl,detect_stub
 ld de,#a100
 ld bc,detect_end-detect_stub
 ldir
 call #a100
 ld hl,crtc
 ld d,0
.crtc:
 ld b,#bc
 out (c),d
 ld b,#bd
 ld a,(hl)
 out (c),a
 inc hl
 inc d
 ld a,d
 cp 14
 jr nz,.crtc
 ; Classic inks: black 0, dark red 3, grey 13, white 26.
 ld hl,classic_palette
 ld d,0
.classic:
 ld b,#7f
 out (c),d
 ld a,(hl)
 out (c),a
 inc hl
 inc d
 ld a,d
 cp 4
 jr nz,.classic
 ld bc,#7f10
 out (c),c
 ld c,#54
 out (c),c
 ld a,(is_plus)
 or a
 jr z,.palette_ready
 ld bc,#7fb8
 out (c),c
 ld hl,#6004
 ld de,8
 ld b,16
.hide:
 ld (hl),0
 add hl,de
 djnz .hide
 ld hl,palette
 ld de,#6400
 ld bc,64
 ldir
 xor a
 ld (#6800),a
 ld (#6804),a
 ld (#6c0f),a
 ld bc,#7fa0
 out (c),c
entry.palette_ready:
 call music_start
 ld de,#c000+80*16+40-(title_end-title-1)
 ld hl,title
 call text
 ld de,#c000+80*15+40-(credit_end-credit-1)
 ld hl,credit
 call text
 ld de,#c000+80*22+40-(controls_end-controls-1)
 ld hl,controls
 call text
main:
 ld b,#f5
.vsync:
 in a,(c)
 rra
 jr nc,.vsync
 ld a,5
 call read_row
 and #80
 ld d,a
 ld a,9
 call read_row
 and #10
 or d
 ld d,a
 ld a,(last_key)
 ld e,a
 ld a,d
 ld (last_key),a
 or a
 jr z,.no_toggle
 ld a,e
 or a
 jr nz,.no_toggle
 ld a,(paused)
 xor 1
 ld (paused),a
 or a
 call nz,silence
.no_toggle:
 ld a,8
 call read_row
 bit 2,a
 jp nz,exit
 ld a,(paused)
 or a
 call z,music_tick
 call animate
 call scroll
 ld b,#f5
.end_vsync:
 in a,(c)
 rra
 jr c,.end_vsync
 jp main
exit:
 call silence
 ld bc,#7fc0
 out (c),c
 jp #a000
silence:
 ld a,8
 ld e,0
 call ay
 inc a
 call ay
 inc a
 jp ay
music_start:
 xor a
 ld (em_flags_left),a
 ld (em_copy_left),a
 ld hl,#8000
 ld (em_write),hl
 ld hl,#4000
 ld (em_source),hl
 ld a,#c4
 ld (em_bank),a
 ld hl,INTRO_FRAMES
 ld (em_remaining),hl
 ret
music_tick:
 ld hl,(em_remaining)
 ld a,h
 or l
 jr nz,.ready
 xor a
 ld (em_flags_left),a
 ld (em_copy_left),a
 ld hl,#8000
 ld (em_write),hl
 ld hl,LOOP_POINTER
 ld (em_source),hl
 ld a,LOOP_BANK
 ld (em_bank),a
 ld hl,LOOP_FRAMES
 ld (em_remaining),hl
.ready:
 ld a,(em_bank)
 ld b,#7f
 ld c,a
 out (c),c
 call em_get
 push af
 call em_get
 ld d,a
 pop af
 ld e,a
 ld ix,registers
 ld b,11
.regs:
 srl d
 rr e
 jr nc,.same
 push bc
 push de
 call em_get
 pop de
 pop bc
 ld (ix+0),a
.same:
 inc ix
 djnz .regs
 ld bc,#7fc0
 out (c),c
 ld hl,registers
 xor a
.output:
 ld e,(hl)
 call ay
 inc hl
 inc a
 cp 11
 jr nz,.output
 ld hl,(em_remaining)
 dec hl
 ld (em_remaining),hl
 ret
ay:
 push af
 push bc
 ld bc,#f400
 out (c),a
 ld bc,#f6c0
 out (c),c
 ld c,0
 out (c),c
 ld b,#f4
 out (c),e
 ld bc,#f680
 out (c),c
 ld c,0
 out (c),c
 pop bc
 pop af
 ret
read_row:
 push af
 ld bc,#f40e
 out (c),c
 ld bc,#f6c0
 out (c),c
 ld c,0
 out (c),c
 ld bc,#f792
 out (c),c
 pop af
 or #40
 ld b,#f6
 out (c),a
 ld b,#f4
 in a,(c)
 cpl
 push af
 ld bc,#f782
 out (c),c
 ld bc,#f600
 out (c),c
 pop af
 ret
animate:
 ld a,(phase)
 inc a
 and 63
 ld (phase),a
 ld a,(phase)
 and 3
 ret z
 call spectrum
 ld b,18
.row:
 push bc
 ld a,165
 sub b
 call address
 ld de,17
 add hl,de
 ld de,bins
 pop bc
 ld c,24
.bin:
 ld a,(de)
 cp b
 ld a,0
 jr c,.dark
 ld a,b
 cp 15
 ld a,#f0
 jr nc,.dark
 ld a,#0f
.dark:
 ld (hl),a
 inc hl
 ld (hl),0
 inc hl
 inc de
 dec c
 jr nz,.bin
 djnz .row
 ret
spectrum:
 xor a
 ld (noise_strength),a
 ld hl,bins
 ld (hl),a
 ld de,bins+1
 ld bc,23
 ldir
 ld a,(registers+7)
 ld (mix),a
 ld ix,registers
 ld iy,registers+8
 ld a,3
 ld (voices),a
.voice:
 ld a,(iy+0)
 ld (strength),a
 ld a,(mix)
 rra
 ld (mix),a
 jr c,.noise
 ld l,(ix+0)
 ld h,(ix+1)
 ld de,thresholds
 ld c,0
.find:
 ld a,(de)
 inc de
 ld (threshold),a
 ld a,(de)
 inc de
 push de
 ld d,a
 ld a,(threshold)
 ld e,a
 push hl
 or a
 sbc hl,de
 pop hl
 pop de
 jr nc,.found
 inc c
 ld a,c
 cp 23
 jr c,.find
.found:
 ld a,c
 ld (fundamental),a
 ld a,(strength)
 call add_bin
 ld a,(strength)
 ld l,a
 ld h,0
 ld de,third
 add hl,de
 ld a,(hl)
 ld (harmonic_strength),a
 ld a,(fundamental)
 add 5
 ld c,a
 ld a,(harmonic_strength)
 call add_bin
 ld a,(fundamental)
 add 7
 ld c,a
 ld a,(strength)
 srl a
 srl a
 call add_bin
 ld a,(fundamental)
 add 8
 ld c,a
 ld a,(strength)
 srl a
 srl a
 srl a
 call add_bin
.noise:
 ; Mixer bits 3..5 follow the same shifting voice mask.
 ld a,(mix)
 bit 2,a
 jr nz,.next
 ld a,(strength)
 srl a
 srl a
 ld hl,noise_strength
 add a,(hl)
 ld (hl),a
.next:
 inc ix
 inc ix
 inc iy
 ld hl,voices
 dec (hl)
 jp nz,.voice
 ld a,(noise_strength)
 or a
 ret z
 ld c,0
.noise_bin:
 push af
 call add_bin
 pop af
 inc c
 ld b,a
 ld a,c
 cp 24
 ld a,b
 jr c,.noise_bin
 ret
add_bin:
 ld b,a
 ld a,c
 cp 24
 ret nc
 ld l,c
 ld h,0
 ld de,bins
 add hl,de
 ld a,(hl)
 add b
 cp 19
 jr c,.store
 ld a,18
.store:
 ld (hl),a
 ret
scroll:
 ld a,(phase)
 and 3
 ret nz
 ld hl,(text_ptr)
 ld a,(hl)
 sub 32
 ld l,a
 ld h,0
 add hl,hl
 add hl,hl
 add hl,hl
 ld de,font
 add hl,de
 push hl
 pop ix
 ld hl,#c000+1280+6
 ld a,8
.row:
 push af
 ld d,h
 ld e,l
 inc hl
 ld bc,67
 ldir
 ld a,(ix+0)
 ld b,a
 ld a,(column)
 or a
 ld a,b
 jr nz,.low
 rrca
 rrca
 rrca
 rrca
.low:
 and 15
 ld b,a
 rlca
 rlca
 rlca
 rlca
 or b
 ld (de),a
 inc ix
 ld bc,#0800-68
 add hl,bc
 pop af
 dec a
 jr nz,.row
 ld a,(column)
 xor 4
 ld (column),a
 ret nz
 ld hl,(text_ptr)
 inc hl
 ld a,(hl)
 or a
 jr nz,.pointer
 ld hl,message
.pointer:
 ld (text_ptr),hl
 ret
address:
 ld l,a
 and 7
 add a,a
 add a,a
 add a,a
 add #c0
 ld h,a
 ld a,l
 srl a
 srl a
 srl a
 ld e,a
 ld d,0
 ld l,0
 push hl
 ex de,hl
 add hl,hl
 add hl,hl
 add hl,hl
 add hl,hl
 ld e,l
 ld d,h
 add hl,hl
 add hl,hl
 add hl,de
 pop de
 add hl,de
 ret
text:
 ld a,(hl)
 inc hl
 or a
 ret z
 cp 32
 jr nz,text_draw
 inc de
 inc de
 jr text
text_draw:
 push hl
 push de
 sub 32
 ld l,a
 ld h,0
 add hl,hl
 add hl,hl
 add hl,hl
 ld bc,font
 add hl,bc
 ld b,8
.row:
 ld a,(hl)
 and #f0
 ld c,a
 rrca
 rrca
 rrca
 rrca
 or c
 ld (de),a
 inc de
 ld a,(hl)
 and 15
 ld c,a
 rlca
 rlca
 rlca
 rlca
 or c
 ld (de),a
 dec de
 ld a,d
 add 8
 ld d,a
 inc hl
 djnz .row
 pop de
 inc de
 inc de
 pop hl
 jr text
detect_stub:
 ; Sprite RAM stores only four bits on Plus; ordinary CPC RAM stores all eight.
 ld bc,#7fb8
 out (c),c
 ld a,(#4000)
 ld e,a
 ld a,#ff
 ld (#4000),a
 ld a,(#4000)
 cp 15
 ld a,0
 jr nz,.detected
 inc a
.detected:
 ld (is_plus),a
 ld a,e
 ld (#4000),a
 ld a,(is_plus)
 or a
 jr z,.unmapped
 ld bc,#7fa0
 out (c),c
.unmapped:
 ld bc,#7f8d
 out (c),c
 ret
detect_end:
exit_stub: db #01,#80,#7f,#ed,#49,#c3,#00,#00
classic_palette: db #54,#5c,#40,#4b
is_plus: db 0
old_sp: dw 0
paused: db 0
last_key: db 0
phase: db 0
logo_y: db 32
bar_height: db 0
bar_x: db 0
bar_y: db 0
column: db 0
text_ptr: dw message
message: db '    METALLICA - MASTER OF PUPPETS    ...    SID COVER BY THANOS B. / DJ SPACE    ...    SHARP ATTACKS - CRUNCHY RIFFS - AY METAL MIX    ...    AMSTRAD PLUS DEMO BY DEVIL-SYSTEM    ...    TURN UP THE VOLUME AND LET THE STEEL SPEAK!    ...    ',0
registers: defs 11,0
bins: defs 24,0
mix: db 0
voices: db 0
noise_strength: db 0
strength: db 0
fundamental: db 0
harmonic_strength: db 0
threshold: db 0
third: db 0,0,0,1,1,1,2,2,2,3,3,3,4,4,4,5
thresholds: dw 1250,992,787,625,496,394,313,248,197,156,124,98,78,62,49,39,31,25,20,16,12,10,8,6
title: db 'MASTER OF PUPPETS / METAL MIX',0
title_end:
credit: db 'DJ SPACE - DEVIL-SYSTEM',0
credit_end:
controls: db 'SPACE/FIRE: PAUSE     ESC: RESET',0
controls_end:
wave: db 0,1,2,3,4,5,5,6,6,6,5,5,4,3,2,1,0,255,254,253,252,251,251,250,250,250,251,251,252,253,254,255
crtc: db 63,40,46,#8e,38,0,25,30,0,7,0,0,#30,0
unlock: db #ff,0,#ff,#77,#b3,#51,#a8,#d4,#62,#39,#9c,#46,#2b,#15,#8a,#cd,#ee
palette: incbin 'assets/palette.bin'
font: incbin 'assets/font.bin'
include 'decoder.asm'
assert $<#4000


