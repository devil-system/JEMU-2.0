; AY SOUND card, 2MHz, ports 50h/51h. GPL-2.0-or-later.
org #8800
start:
    di
    ld sp,#ff00
    xor a
    out (#60),a
    call cls
    ld hl,20
    ld de,220
    call setxy
    ld hl,title
    call putstr
    call silence
    ld a,7
    out (#50),a
    ld a,#3e
    out (#51),a
    ld a,8
    out (#50),a
    ld a,12
    out (#51),a
    ld hl,notes
nextnote:
    ld e,(hl)
    inc hl
    ld d,(hl)
    inc hl
    ld a,d
    or e
    jr nz,playnote
    ld hl,notes
    jr nextnote
playnote:
    xor a
    out (#50),a
    ld a,e
    out (#51),a
    ld a,1
    out (#50),a
    ld a,d
    out (#51),a
    ld b,20
notehold:
    push bc
    push hl
    call framewait
    call getkey
    cp 27
    jp z,exit_monitor
    pop hl
    pop bc
    djnz notehold
    jr nextnote
notes: dw 478,426,379,358,319,284,253,239,0
title: db "SOUND TEST - C MAJOR - ESC RETURNS TO MONITOR",0
include "NKC_COMMON.INC"
