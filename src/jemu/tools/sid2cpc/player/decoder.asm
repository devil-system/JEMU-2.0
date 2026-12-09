em_read:
 ld hl,(em_source)
 ld a,(hl)
 inc hl
 ld (em_source),hl
 ld b,a
 ld a,h
 cp #80
 ld a,b
 ret nz
 push af
 ld hl,#4000
 ld (em_source),hl
 ld hl,em_bank
 inc (hl)
 ld a,(hl)
 ld b,#7f
 ld c,a
 out (c),c
 pop af
 ret
em_get:
    ld a,(em_copy_left)
    or a
    jr nz,em_copy
    ld a,(em_flags_left)
    or a
    jr nz,em_flag_ready
    call em_read
    ld (em_flags),a
    ld a,8
    ld (em_flags_left),a
em_flag_ready:
    ld hl,em_flags_left
    dec (hl)
    ld hl,em_flags
    srl (hl)
    jr nc,em_match
    call em_read
    jr em_emit
em_match:
    call em_read
    push af
    call em_read
    ld d,a
    pop af
    ld e,a
    and 15
    add 3
    ld (em_copy_left),a
    srl d
    rr e
    srl d
    rr e
    srl d
    rr e
    srl d
    rr e
    inc de
    ld hl,(em_write)
    or a
    sbc hl,de
    ld a,h
    and 15
    or #80
    ld h,a
    ld (em_copy_pointer),hl
em_copy:
    ld hl,(em_copy_pointer)
    ld a,(hl)
    inc hl
    ld b,a
    ld a,h
    and 15
    or #80
    ld h,a
    ld (em_copy_pointer),hl
    ld hl,em_copy_left
    dec (hl)
    ld a,b
em_emit:
    ld hl,(em_write)
    ld (hl),a
    inc hl
    ld b,a
    ld a,h
    and 15
    or #80
    ld h,a
    ld (em_write),hl
    ld a,b
    ret

em_write: dw #8000
em_source: dw #4000
em_copy_pointer: dw 0
em_remaining: dw 0
em_bank: db #c4
em_flags: db 0
em_flags_left: db 0
em_copy_left: db 0
