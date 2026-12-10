# CPC / Plus speech synthesizers

Select **Extras > CPC expansions > Speech synthesizer**, then choose
**Amstrad SSA-1** or **DK'Tronics (Speech ROM 5)**. Changing the device resets
the computer so that firmware drivers can initialise.
The **Volume** submenu controls speech independently (default 100%; 0% mutes
only speech while the chip and driver continue to run). The selection is saved
separately for each model. **None** disconnects the device and silences it.
Speech uses a separate mixer input at the normal AY listening level, rather
than the attenuated expansion-DAC input. Quiet LPC output is amplified with
smooth peak limiting; the volume control is applied after this adjustment.
Enabling speech does not reduce the AY level. Volume adjustment does not affect timing.
**Tempo / pitch** provides a separate listening adjustment, saved per model.
The default is **100% (unadjusted)**. At 90%, speech is 10% lower in frequency
and takes about 11% longer. The 100% profile is closer to the supplied original
SSA-1 recording of "Prepare to jump" in pitch and duration; 90% was only a
temporary listening experiment.
Changes take effect without resetting the computer, and do not change volume.
This is a listening calibration, not a verified correction to the hardware model.
The chip-clock profiles still use the 312-clock sample cadence and their
documented oscillator settings. Other systems retain their existing profiles.
The supplied Roland comparison recording is from a Speak&SID prototype using
a SpeakJet, not a SP0256-AL2; its voice and phoneme durations are not a hardware
calibration reference for this core. See [the Speak&SID project](https://github.com/lambdamikel/Speak-SID).

Both devices use the shared Java SP0256 microsequencer and LPC filter, not
host text-to-speech or prerecorded words. Speech advances with emulated time,
including when audio is muted or the emulator is in warp mode.

## External ROM files

Keep these files outside JEMU.jar, under `system/cpc/rom/` beside the JAR:

| File | Size | Purpose |
|---|---:|---|
| `sp0256-al2.bin` | 2,048 bytes | Internal allophone data of the SP0256-AL2 chip; needed by both devices |
| `DKSPEECH.ROM` | 16,384 bytes | DK'Tronics firmware; automatically installed in upper ROM slot 5 when DK'Tronics is selected |

JEMU also accepts an existing `sp0256-al2.bin` in `system/samcoupe/rom/` or
`system/intellivision/rom/`. Use the normal byte order expected by the existing
SAM VoiceBox emulation. Obtain firmware you are entitled to use; the chip ROM
is separate from JEMU's open-source emulation code.

SSA-1 has no CPC extension ROM. Its original software supplies the RSX driver
from disk or cassette; this does not remove the need for the chip's own
allophone ROM image in an emulator.

## DK'Tronics

After selecting DK'Tronics, BASIC should display `SPEECH.ROM 1.1` during startup.
On a Plus system cartridge, press **F1** to enter BASIC first.

```basic
|SPEAK
|SAY,"HELLO"
```

`|SPEAK` lists the original ROM commands and speaks its introduction. On a
CPC 464, use a string variable for RSX string arguments, for example
`a$="HELLO":|SAY,@a$`.

Port `&FBFE` uses bit 7 as busy (zero means another allophone can be accepted).
Writes use only the low six bits. The chip runs at 4 MHz, as on the original
CPC expansion; `|SPED` is a driver delay, not a change to the chip clock.

## Amstrad SSA-1

Insert the supplied SSA-1 utility DSK and run:

```basic
RUN"SSA1"
```

At the loading-address prompt, press **Enter** for the suggested top-of-memory
installation. The original loader then installs the driver and runs its demo.
Its RSX commands include `|SAY`, `|APHONE`, `|SPOUT`, `|QUIET`, and `|SPSTATUS`.

The SSA-1 chip runs at 3.12 MHz. Port `&FBEE` returns SBY in bit 7 (one when
halted) and inverted LRQ in bit 6 (zero when ready for another allophone).
The A10/A4/A0 address decoding includes the `&FAEE` mirror used by the original
OUTI-based driver. The SSA-1 connects all eight data lines, unlike DK'Tronics.

## References

- [SSA-1 interface and original software](https://oldwiki.cpcwiki.eu/index.php/Amstrad_SSA-1_Speech_Synthesizer)
- [DK'Tronics interface and original software](https://www.cpcwiki.eu/index.php/Dk%27tronics_Speech_Synthesizer)
- SP0256 core credits: [licenses/SP0256.txt](licenses/SP0256.txt).
