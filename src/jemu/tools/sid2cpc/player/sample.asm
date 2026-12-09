org #2000
entry:
 di
 ld sp,#3ff0
 ld bc,#f782
 out (c),c
 ld bc,#7f8d
 out (c),c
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
 ld hl,inks
 ld d,0
.inks:
 ld b,#7f
 out (c),d
 ld a,(hl)
 out (c),a
 inc hl
 inc d
 ld a,d
 cp 4
 jr nz,.inks
 ld bc,#7f10
 out (c),c
 ld c,#54
 out (c),c
 ld a,7
 ld e,#3f
 call ay
 ld a,10
 ld e,0
 call ay
restart:
 ld hl,#c000
 ld a,#82
 ld (sample_bank),a
 ld b,#df
 ld c,a
 out (c),c
 ld bc,#7f85
 out (c),c
sample:
 ld a,(hl)
 inc hl
 ld d,a
 and 15
 ld e,a
 ld a,8
 call ay
 ld a,d
 rrca
 rrca
 rrca
 rrca
 and 15
 ld e,a
 ld a,9
 call ay
sample_end:
 nop
 nop
 nop
 nop
 nop
 nop
 ld a,h
 or a
 jr nz,sample
 ld a,(sample_bank)
 inc a
 cp #85
 jp z,restart
 ld (sample_bank),a
 ld b,#df
 ld c,a
 out (c),c
 ld hl,#c000
 jr sample
ay:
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
 ret
sample_bank: db #82
crtc: db 63,40,46,#8e,38,0,25,30,0,7,0,0,#30,0
inks: db #54,#4c,#47,#4b

