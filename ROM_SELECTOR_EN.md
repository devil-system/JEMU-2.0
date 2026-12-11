# System and expansion ROM selector

Open **Settings → ROM selector…** after selecting a computer. The selector is also
available when that model cannot start because its ROM files are missing.
Systems without separate firmware, such as Atari 2600 and SG-1000, do not show
this menu item. Game cartridges remain in the media loader.

## Choosing firmware

The table shows each system/expansion ROM, its default lookup, a custom file if
assigned, and its status. Some rows are optional or revision alternatives; the
hardware configuration determines which files are loaded. **Not requested yet**
marks candidates the current model has not attempted to read; an early startup
failure can also prevent later ROMs from being requested. Runtime firmware
requests supplement the built-in catalogue.

Select a row and click **Choose ROM…**. Files can stay in any readable folder;
JEMU stores their absolute paths. It does not rename, move or overwrite firmware.
Extract ROMs from archives first. The selector verifies that selected files can
be read, but cannot guarantee that arbitrary firmware is compatible with the
selected hardware.

- **Save for next start** saves the assignments and leaves the current hardware
  running with its existing ROMs.
- **Save & restart** saves them and recreates the selected machine. A paused
  machine remains paused. This is a cold hardware restart, so guest RAM state is
  lost and normal media-restoration rules apply.
- **Cancel** discards edits in the dialog.

Assignments are stored per model ID in the selected JEMU INI. Related models can
share their default ROM directory without sharing custom assignments. Console
BIOSes and actual expansion firmware are supported where used by the emulator;
this selector does not select games.

## Reset to default

**Reset selected to default** removes the custom assignment from one row.
**Reset current profile to defaults** removes all custom assignments in the selected
profile. Both are staged changes until Save; Cancel preserves the previous saved
configuration. Neither operation deletes or changes ROM files. Default lookup
resumes using the standard external ROM directories and filename aliases.

A missing or unreadable explicitly selected ROM produces a ROM error rather than
silently reverting to another image. Reopen the selector to fix the path or reset
the assignment.

## CPC and Plus

CPC models offer **Lower ROM** and **Upper ROM 0–15**, each accepting a raw
16,384-byte image. This matches the bank range implemented by the current ROM-box
emulation. Larger combined dumps must be split into suitable banks first.

Default assignments include BASIC in slot 0 and AMSDOS in slot 7 where applicable.
Slot 5 is normally used by DK'tronics speech; slot 6 by M4 or CPCDOS. Explicit
bank assignments take precedence over automatic expansion ROM assignments. Keep
firmware compatible with the expansion hardware enabled in Extras.

On Plus, the selected system cartridge remains the base firmware. Custom Lower,
Upper 0 and Upper 7 images replace its relevant 16K pages in a private memory
copy. The original CPR is unchanged. Other Upper slots use the external ROM-bank
mapping. The system cartridge itself can also be selected as a firmware resource;
game cartridge loading stays separate.

## Amiga / Cloanto

Kickstart files may use arbitrary filenames. Official `AMIROMTYPE1` encrypted
images are decoded only in memory using `rom.key` beside the selected image.
The key must match; no decoded firmware is written to disk. Select a Kickstart
revision supported by the configured Amiga model. This does not add a separate
AROS extension-ROM implementation.

## Named ROM profiles

Each exact machine/model can store any number of named ROM profiles; there is
no fixed profile-count limit. Profile names must be distinct within that model.
All profiles contain file paths only, never copies of ROM data.

The profile selector offers:

- **New…**: create an empty profile using normal default firmware lookup.
- **Duplicate…**: copy the selected profile, including edits made in the dialog.
- **Rename…**: change a profile name without changing its ROM assignments.
- **Delete…**: remove a profile definition; its ROM files are never deleted.
  At least one profile is retained for each model.

Switching profiles preserves edits to the other profiles in the open dialog.
New profiles, edits, renames, deletions and the selected profile are all staged:
**Cancel** or closing the dialog discards the entire transaction.
**Save for next start** saves all profile changes and the chosen profile while
keeping the running machine's existing firmware selection. **Save & restart**
saves and recreates the selected machine with that profile, preserving whether
it was paused. Later ROM/expansion accesses also retain the running selection
until a new machine instance is created.

**Reset current profile to defaults** clears only the selected profile's custom
assignments. Other profiles and their files remain unchanged.

Existing installations with a single custom ROM selection show it as **Custom**;
installations using the normal lookup start with **Default**. Opening the dialog
does not migrate/write settings. The named profile collection is persisted only
when Save is clicked, and is restored on the next JEMU launch.

## Using your own ROMs without installing default filenames

Custom selections are used directly from their selected folders, even when the
usual `system/<machine>/rom/` files do not exist. You may keep arbitrary names
for your own ROM files. Select all firmware required by the configured hardware.
A compatible ROM image is still required; an arbitrary file is not valid firmware.

After selecting a machine that cannot boot due to missing ROMs, open
**Settings → ROM selector…**, create/select a profile and assign the necessary
files, then choose **Save & restart**. The selector remains accessible on the
missing-ROM screen.

For PC 486's default configuration, select the motherboard BIOS, VGA BIOS and
IBM EGA ROM. All three are exposed before the first successful boot. For an
Amiga, assign the Kickstart slot requested by its model; encrypted Cloanto ROMs
also need the user's `rom.key` beside the selected file. Nothing needs to be
copied into JEMU's standard firmware folders when using a custom profile.
