"""Fail packaging if the encrypted SQLite ARM64 library is absent or incorrect."""
import sys
import zipfile
from pathlib import Path

apk = Path(sys.argv[1])
with zipfile.ZipFile(apk) as archive:
    library_path = 'lib/arm64-v8a/libsqlitejdbc.so'
    if library_path not in archive.namelist():
        native_entries = [name for name in archive.namelist() if name.endswith('.so')]
        raise SystemExit(f'APK is missing {library_path}; packaged native libraries: {native_entries}')
    library = archive.read(library_path)
    if library[:4] != b'\x7fELF' or int.from_bytes(library[18:20], 'little') != 183:
        raise SystemExit('APK SQLite library is not ARM64 ELF')
    native_jar = Path.home() / '.m2/repository/io/github/willena/sqlite-jdbc/3.53.4.0/sqlite-jdbc-3.53.4.0-natives-android.jar'
    with zipfile.ZipFile(native_jar) as natives:
        expected = natives.read('org/sqlite/native/Linux-Android/aarch64/libsqlitejdbc.so')
    if library != expected:
        raise SystemExit('APK SQLite library differs from the pinned encrypted driver')
    if 'lib/arm64-v8a/libsubstrate.so' not in archive.namelist():
        raise SystemExit('APK application library is missing')
print('Verified packaged ARM64 application and encrypted SQLite libraries.')
