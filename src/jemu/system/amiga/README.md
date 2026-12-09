# Canonical Amiga source tree

This tree was initially imported from the maintained A1200 chipset baseline by
the one-time migration utility `tools/bootstrap-amiga-common.ps1`. Work on
shared hardware now happens directly here. A500, A600 and A1200 must differ
through profiles and small model adapters, never through independent copies of
Denise, Agnus, Paula, CIA, Gary, floppy DMA or save-state code.

Legacy jemu.system.a500 and jemu.system.a1200 remain intact as migration
references until their test suites run against the common model adapters.

The public model entry points all live here. The A500 machine loop and 68000
bridge have been imported here; A600 derives from that 68000 model. A1200 and
the shared chipset runtime are native here. The preserved legacy trees are
only comparison backups, never the active UI entry points.

`Amiga500CommonIntegrationTest` and `Amiga1200CommonIntegrationTest` boot
both active descriptors and verify their CPU bridges. Keep both green whenever
the common device contract changes.

ROMs are shared in `rom/`: A500 selects 1.3 first, A600 selects `kick205.rom`
first (then the supplied `kick20.rom` fallback), and A1200 selects 3.1. Keep
model media and state files in their existing `system/a500` and `system/a1200`
folders; only ROM resources are common.
