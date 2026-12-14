"""Adapt only SQLite's hosted metadata for the pinned Gluon GraalVM 22 compiler.

The driver bytecode, native libraries, encryption and licenses remain unchanged.
Never modify the original dependency in Maven's cache. Install the generated JAR
under the separate 'gluon22' classifier before using the Android profile.
"""
from pathlib import Path
import zipfile

root = Path(__file__).resolve().parents[1]
source = Path.home() / '.m2/repository/io/github/willena/sqlite-jdbc/3.53.4.0/sqlite-jdbc-3.53.4.0.jar'
target = root / 'target/android-sqlite/sqlite-jdbc-3.53.4.0-gluon22.jar'
metadata = 'META-INF/native-image/io.github.willena/sqlite-jdbc/native-image.properties'
target.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(source) as original:
    if b'SqliteJdbcFeature' not in original.read(metadata):
        raise SystemExit('Unexpected SQLite hosted metadata; review the compatibility adapter.')
    with zipfile.ZipFile(target, 'w', compression=zipfile.ZIP_DEFLATED) as adapted:
        for entry in original.infolist():
            if entry.filename != metadata:
                adapted.writestr(entry, original.read(entry.filename))
with zipfile.ZipFile(source) as original, zipfile.ZipFile(target) as adapted:
    if set(original.namelist()) - set(adapted.namelist()) != {metadata}:
        raise SystemExit('Unexpected files removed from SQLite dependency.')
    for name in adapted.namelist():
        if original.read(name) != adapted.read(name):
            raise SystemExit('SQLite runtime content was changed: ' + name)
print('Verified SQLite runtime contents; replaced hosted feature with project JNI metadata.')
