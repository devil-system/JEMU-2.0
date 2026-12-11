; JEMU NKC test helpers, GPL-2.0-or-later.
; All drawing uses the GDP64 ports, not host rendering calls.
gdp_wait:
    push af
gdp_wait_loop:
    in a,(#70)
    and 4
    jr z,gdp_wait_loop
    pop af
    ret
gdp_cmd:
    call gdp_wait
    out (#70),a
    ret
setxy:
    call gdp_wait
    ld a,h
    out (#78),a
    ld a,l
    out (#79),a
    ld a,d
    out (#7a),a
    ld a,e
    out (#7b),a
    ret
putstr:
    ld a,(hl)
    or a
    ret z
    inc hl
    call gdp_cmd
    jr putstr
cls:
    ld a,7
    call gdp_cmd
    call gdp_wait
    ld a,3
    out (#71),a
    xor a
    out (#72),a
    ld a,#11
    out (#73),a
    ret
framewait:
    in a,(#70)
    and 2
    jr nz,framewait
framewait_on:
    in a,(#70)
    and 2
    jr z,framewait_on
    ret
getkey:
    in a,(#68)
    bit 7,a
    ret nz
    push af
    in a,(#69)
    pop af
    ret
silence:
    xor a
    ld b,a
    ld a,8
silence_loop:
    out (#50),a
    ld c,a
    xor a
    out (#51),a
    ld a,c
    inc a
    cp 11
    jr nz,silence_loop
    ret
exit_monitor:
    call silence
    jp 0
