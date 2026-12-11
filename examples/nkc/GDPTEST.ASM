; GDP64 page, vector and font exercise. JEMU original test, GPL-2.0-or-later.
org #8800
start:
    di
    ld sp,#ff00
    xor a
    ld (pageid),a
nextpage:
    ld a,(pageid)
    out (#60),a
    call cls
    ld hl,20
    ld de,230
    call setxy
    ld hl,title
    call putstr
    ld a,(pageid)
    rrca
    rrca
    rrca
    rrca
    and 3
    add a,48
    call gdp_cmd
    ld hl,40
    ld de,40
    call setxy
    ld a,200
    out (#75),a
    ld a,140
    out (#77),a
    ld a,#10
    call gdp_cmd
    ld a,#12
    call gdp_cmd
    ld a,#16
    call gdp_cmd
    ld a,#14
    call gdp_cmd
    ld hl,40
    ld de,40
    call setxy
    ld a,#11
    call gdp_cmd
    ld hl,40
    ld de,180
    call setxy
    ld a,#15
    call gdp_cmd
    ld hl,280
    ld de,90
    call setxy
    ld a,#33
    out (#73),a
    ld hl,large
    call putstr
    ld a,(pageid)
    add a,#50
    ld (pageid),a
    jp nc,nextpage
    xor a
    ld (shown),a
main:
    call framewait
    call getkey
    cp 27
    jp z,exit_monitor
    ld a,(count)
    inc a
    ld (count),a
    cp 50
    jr nz,main
    xor a
    ld (count),a
    ld a,(shown)
    add a,#10
    and #30
    ld (shown),a
    out (#60),a
    jr main
pageid: db 0
shown: db 0
count: db 0
title: db "GDP64 TEST - PAGE ",0
large: db "NKC",0
include "NKC_COMMON.INC"
