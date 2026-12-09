# A1200 HDD manager (CTRL+F11)

The manager pauses emulation while images are changed. HD0/HD1 map to
Gayle IDE master/slave, accessed by Kickstart's built-in `scsi.device`.
After mounting/unmounting, close the manager and reset the Amiga.
Mount paths are remembered in `system/a1200/hardfiles.properties`.

Supported image views:

- Whole raw disks with an RDB partition table: exposed as stored.
- 512-byte-block DOS0..DOS5 partition HDFs: an in-memory bootable RDB is
  prepended to the IDE view. File contents and file offsets are unchanged.
  Never repartition these images: writes to the virtual RDB are rejected.
- New disks created by the manager have an unpartitioned physical RDB with
  explicit CHS geometry (default 620 cylinders, 4 heads, 17 sectors/track,
  21,585,920 bytes). Geometry is preserved when reopening the image.
  Partition with HDToolBox using
  `scsi.device`, then format/install the OS inside the Amiga.

Original filesystem contents are written directly to the HDF (not a copy).
Filesystem-level write protection is respected and shown as RO in the table.
Do not mount a writable image in two emulator instances simultaneously.
Back up images before experiments. Creating an image never overwrites an
existing file. VHD, compressed HDF and custom filesystem/large-block partition
images are not supported by this implementation.

Savestates preserve controller state but do NOT rewind HDF contents or
restore mount paths. Restore an accompanying HDF backup with the same mounted
units when loading a state involving HDD writes, or reboot instead.

Verification:

- `Amiga1200IdeTest`: mapped IDENTIFY, multi-sector PIO read/write, bounds
  errors, persistent byte order, overwrite protection, virtual-RDB checksum
  and read/write offset mapping without changing the physical file size.
- `Amiga1200HdfGeometryTest`: persistent geometry, physical RDB checksum,
  writable partition table and ATA IDENTIFY geometry/capacity on IDE unit 1.
- `Amiga1200IdeBootProbe <HDF> [frames]`: muted boot from a disposable writable
  copy, without a floppy. Originals and saved manager configuration untouched.
- User's `workbench-311.hdf`: reaches Workbench desktop at 1500 frames.
- User's `amigasys4.hdf`: detected and loads files, but boot reaches a
  Recoverable Alert 0100 0003 at 2000 frames; cause not yet diagnosed.

ATA completion currently uses synchronous PIO, not cycle-accurate timing.
Multiple-mode/DMA commands are not advertised. Native A500 HDD hardware is
not implemented by this A1200 controller.

## Files button

Select a mounted image in CTRL+F11 and click **Files...**. The modal file manager
runs while the emulator is paused. Double-click directories; use Up and the
partition selector to navigate. Import accepts files and complete directory
trees. Export copies selected entries to a chosen PC directory. Existing names
are rejected, not overwritten. New folder creates a directory in the current
Amiga directory. Rename/delete are not implemented in this first version.

Edits remain in RAM until Apply. Apply creates a uniquely named backup alongside
the original HDF, atomically replaces the image and resets the Amiga to invalidate
its filesystem cache. Finish Amiga disk activity before opening the editor;
save applications first, since reset discards RAM state. Close/discard and export
do not modify the mounted image. Changes detected in the host file during editing
cause Apply to refuse the replacement. Do not edit the same file concurrently.

Native Java implementation, no external runtime dependency. Current limits:
256 MiB image size, 512-byte filesystem blocks, two reserved blocks and standard
midpoint root block. DOS0..3 (OFS/FFS, including international variants) support
imports. DOS4/5 directory-cache variants support browsing/export only. Invalid
checksums, unvalidated bitmaps, shared/cyclic allocation, links and unsupported
filesystems are rejected; do not use this tool as a recovery/repair utility.

Tests: HdfFilesTest exercised new directories, empty files and a 100,000-byte
multi-extension file against the user's DOS1 partition image, a WinFellow RDB
FFS fixture, and an independently formatted OFS image. amitools 0.8.1 (test-only
installation) independently extracted both written files with identical data.

## IDE completion-address regression (Biing, slot 46)

On completion of READ/WRITE SECTORS, the task-file address must identify the
last transferred sector, not the next sector. During an unfinished command it
advances to the next sector as usual. This matches WinUAE's `ide.cpp`,
`put_lbachs(..., last ? nsec - 1 : nsec)`.

Kickstart 3.1 scsi.device reads the completion address while splitting large
requests into 256-sector commands. Reporting the next sector skipped another
512 bytes at each continuation. Biing's BIPRO code was consequently corrupted:
its dos.library name was absent in RAM, OpenLibrary returned zero, and a JSR
through the null library base reached 0xffffffe2. Do not work around this by
changing RAM sizes, patching the executable or reducing the user's MaxTransfer.

Amiga1200IdeTest checks completion addresses for reads/writes, a single sector,
256 sectors (count register zero) and a CHS track crossing. BiingStateProbe runs
the legacy system/a500/state/slot_46.a5s with disposable copies of workbench-311.hdf
and hd1.hdf; it is muted and leaves the user's images unchanged.
