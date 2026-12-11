JEMU - Release mit externen ROMs

Start: Start_JEMU.bat (Windows), sh start_jemu.sh (Linux/macOS), oder
       java -jar JEMU.jar aus diesem Ordner. Java 8 oder neuer.

JEMU.jar: Programm ohne eingebettete ROM-Dateien oder Spielmedien.
src/: Java-Sourcen und Programmressourcen ohne ROM-Dateien und Medien.
system/<system>/rom/: externe ROMs; Unterordner, z.B. pc486/rom/video,
muessen erhalten bleiben. ROMs werden zuerst neben dem JAR gesucht.
system/<system>/file/: leerer Ordner fuer eigene Programme/Spiele.
state/, save/ und ggf. hdd/: leer; keine persoenlichen Daten uebernommen.

Amiga: Kickstarts liegen gemeinsam in system/amiga/rom/.
Medien: system/amiga500/file/, system/amiga600/file/, system/amiga1200/file/.
Speicherstaende und Festplatten werden unter diesen vollstaendigen
Modellnamen abgelegt; 68030/68040 behalten eigene State-Ordner.
Die alten Entwicklungsordner a500/a1200 bleiben im Arbeitsprojekt erhalten.

Es wird keine persoenliche jemu.ini ausgeliefert; Einstellungen entstehen
beim ersten Verwenden. ROM-manifest.json dokumentiert Dateien und Pruefsummen.
Die ROMs sind absichtlich separat, nicht im Programm oder den Sourcen.

Erneuter Release-Build aus dem vollstaendigen Entwicklungsprojekt:
python tools/build_external_release.py --output release --jdk "Pfad zum JDK"
Die portable Kopie allein ist kein eigenstaendiges Build-System.

Default computer / Standardcomputer: Amstrad CPC 6128 Plus (6128PLUS).
Eine gespeicherte Computerauswahl hat weiterhin Vorrang.
English installation guide: ROM_SETUP_EN.txt
Quick system / files / folder list: ROM_LIST_EN.md
Firmware redistribution notes: ROM_RIGHTS_EN.txt

SymbOS NC100/NC200: official card images included with permission from Prodatron.
See AMSTRAD_NC_EN.md; insert the matching system/nc100/file/SymbOS.card or
system/nc200/file/SymbOS.card, then Extras > Boot memory card (Function+X).
