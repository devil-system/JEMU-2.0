; NKC PONG, JEMU original test game, GPL-2.0-or-later.
; Z80 4MHz, GDP64K, KEY, optional SOUND at 50h/51h.
; W/S or cursor up/down. ESC returns to the original monitor.
org #8800
start:
    di
    ld sp,#ff00
    xor a
    out (#60),a
    ld (human),a
    ld (computer),a
    ld (beepcount),a
    call cls
    call silence
    ld hl,76
    ld de,244
    call setxy
    ld hl,title
    call putstr
    call scores
    call serve
    ld a,100
    ld (lefty),a
    ld (righty),a
    call drawall
main:
    call framewait
    call beepstep
    ld a,1
    call gdp_cmd
    call drawall
    call getkey
    cp 27
    jp z,exit_monitor
    cp 87
    jr z,moveup
    cp 119
    jr z,moveup
    cp 11
    jr z,moveup
    cp 83
    jr z,movedown
    cp 115
    jr z,movedown
    cp 10
    jr z,movedown
    jr userdone
moveup:
    ld a,(lefty)
    cp 214
    jr nc,userdone
    add a,6
    ld (lefty),a
    jr userdone
movedown:
    ld a,(lefty)
    cp 8
    jr c,userdone
    sub 6
    ld (lefty),a
userdone:
    ld a,(bally)
    cp 20
    jr nc,aimid
    ld a,8
    jr aiset
aimid:
    sub 12
    cp 216
    jr c,aiset
    ld a,216
aiset:
    ld b,a
    ld a,(righty)
    cp b
    jr z,ai_done
    jr c,ai_up
    dec a
    jr ai_store
ai_up:
    inc a
ai_store:
    ld (righty),a
ai_done:
    ld a,(bally)
    ld b,a
    ld a,(vy)
    add a,b
    ld (bally),a
    cp 5
    jr c,bouncey
    cp 235
    jr c,ymoved
bouncey:
    ld a,(vy)
    neg
    ld (vy),a
    call beep
ymoved:
    ld hl,(ballx)
    ld de,3
    ld a,(vx)
    or a
    jr z,moveright
    or a
    sbc hl,de
    jr xmoved
moveright:
    add hl,de
xmoved:
    ld (ballx),hl
    ld a,h
    or a
    jr nz,testright
    ld a,l
    cp 26
    jr nc,updated
    ld a,(bally)
    ld b,a
    ld a,(lefty)
    cp b
    jr nc,missleft
    add a,32
    cp b
    jr c,missleft
    xor a
    ld (vx),a
    call beep
    jr updated
missleft:
    ld a,(computer)
    inc a
    cp 10
    jr c,savecomputer
    xor a
savecomputer:
    ld (computer),a
    call scores
    call serve
    jr updated
testright:
    cp 1
    jr c,updated
    ld a,l
    cp 228
    jr c,updated
    ld a,(bally)
    ld b,a
    ld a,(righty)
    cp b
    jr nc,missright
    add a,32
    cp b
    jr c,missright
    ld a,1
    ld (vx),a
    call beep
    jr updated
missright:
    ld a,(human)
    inc a
    cp 10
    jr c,savehuman
    xor a
savehuman:
    ld (human),a
    call scores
    call serve
    xor a
    ld (vx),a
updated:
    xor a
    call gdp_cmd
    call drawall
    jp main
serve:
    ld hl,256
    ld (ballx),hl
    ld a,120
    ld (bally),a
    ld a,2
    ld (vy),a
    ld a,1
    ld (vx),a
    ret
drawall:
    ld a,#14
    out (#73),a
    ld hl,20
    ld a,(lefty)
    ld e,a
    ld d,0
    call setxy
    ld a,10
    call gdp_cmd
    ld hl,488
    ld a,(righty)
    ld e,a
    ld d,0
    call setxy
    ld a,10
    call gdp_cmd
    ld a,#11
    out (#73),a
    ld hl,(ballx)
    ld a,(bally)
    ld e,a
    ld d,0
    call setxy
    ld a,11
    call gdp_cmd
    ret
scores:
    ld hl,240
    ld de,228
    ld a,(human)
    call digit
    ld hl,264
    ld de,228
    ld a,(computer)
    call digit
    ret
digit:
    push af
    call setxy
    push hl
    push de
    ld a,1
    call gdp_cmd
    ld a,#11
    out (#73),a
    ld a,10
    call gdp_cmd
    pop de
    pop hl
    call setxy
    xor a
    call gdp_cmd
    pop af
    add a,48
    call gdp_cmd
    ret
beep:
    ld a,7
    out (#50),a
    ld a,#3e
    out (#51),a
    xor a
    out (#50),a
    ld a,170
    out (#51),a
    ld a,1
    out (#50),a
    xor a
    out (#51),a
    ld a,8
    out (#50),a
    ld a,10
    out (#51),a
    ld a,4
    ld (beepcount),a
    ret
beepstep:
    ld a,(beepcount)
    or a
    ret z
    dec a
    ld (beepcount),a
    ret nz
    call silence
    ret
ballx: dw 256
bally: db 120
vx: db 1
vy: db 2
lefty: db 100
righty: db 100
human: db 0
computer: db 0
beepcount: db 0
title: db "NKC PONG - W/S OR ARROWS - ESC TO QUIT",0
include "NKC_COMMON.INC"
