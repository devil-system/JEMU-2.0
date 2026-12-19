# 386 / 486 debug exceptions

Debugging is implemented in the shared Java interpreter, so software running
inside the emulated PC can use these facilities. No new debugger UI is required.

| Facility | Implemented behaviour |
| --- | --- |
| DR0-DR3 | Linear addresses, independently of physical paging mappings |
| DR7 L/G enables | Four local/global breakpoint pairs |
| Execution condition | Fault before executing the instruction, at its first prefix |
| Data write / read-write | Trap after successful access/instruction; 1, 2, 4-byte aligned fields and overlapping accesses |
| DR6 | Sticky B0-B3, BD, BS and BT causes; reserved-bit readback |
| DR7 GD | MOV DR access faults before modifying the destination; debug entry releases GD |
| TF | Trap based on TF at instruction start; enabling TF with POPF affects the next instruction |
| RF | Suppresses an execution breakpoint for the retry, then clears on successful execution; IRET/task restore preserves the loaded value |
| Fault frames | RF is set in ordinary fault and instruction-debug-fault frames, not newly acquired for traps |
| MOV/POP SS | Debug inhibition spans SS load and the following instruction |
| REP | Data/TF traps can occur between committed iterations, returning to the prefix while iterations remain |
| 32-bit task switch | Local enables/LE clear, global enables/GE remain; TSS T produces BT and new-task TF applies to its first instruction |

Instruction fetches and implicit descriptor/page-table accesses do not count
as operand data reads. Exception-frame writes do not recursively trigger data
breakpoints. A faulting instruction does not deliver a pending data trap instead
of its actual fault. HLT can wake into a single-step debug handler.

The interpreter reports precise data traps; the historical 386 pipeline's
variable reporting delay without LE/GE is not modelled. Undefined R/W=2 and
LEN=2 encodings are not extended into Pentium I/O/eight-byte breakpoint support.
This is not a claim that every exception-priority interaction, external ICE
signal, task-gate path or 16-bit TSS case has been exhaustively implemented.
TR6/TR7 testing is now implemented for the 386; see [the 386 guide](PC386_EN.md).
The 486 cache/test-register model and full x87 80-bit precision remain open.

Validation is in `tools/I486DebugTest.java`, covering both CPU feature modes,
including a real protected-mode IDT frame and IRETD retry, VM86 nonidentity
paging, overlapping data ranges, failed accesses, SS/REP behaviour and a real
32-bit TSS far-jump transition. Existing CPU/platform tests and Windows 3.1
Enhanced Mode keyboard/WINVER/save-load checks are also exercised.

References: [Intel 386 debug registers](https://www.scs.stanford.edu/05au-cs240c/lab/i386/s12_02.htm),
[Intel 386 debug exceptions](https://www.scs.stanford.edu/05au-cs240c/lab/i386/s12_03.htm).
