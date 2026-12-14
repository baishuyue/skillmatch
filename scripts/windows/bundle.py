"""Windows UI smoke distribution: strict input checks and a fixed entry list."""
import hashlib
import io
from pathlib import Path
import struct
import sys
import zipfile


def check_jar(payload):
    with zipfile.ZipFile(io.BytesIO(payload)) as jar:
        names = set(jar.namelist())
        wanted = {
            'glass.dll', 'prism_sw.dll', 'prism_d3d.dll', 'javafx_font.dll', 'javafx_iio.dll',
            'com/dgut/skillmatch/SkillMatchApp.class', 'javafx/fxml/FXMLLoader.class',
            'css/app.css', 'art/departure.jpg', 'fxml/auth-sky.fxml', 'fxml/login.fxml',
            'fxml/register.fxml', 'com/dgut/skillmatch/ui/RegisterController.class',
        }
        if wanted - names:
            raise ValueError(f"Missing Windows resources: {sorted(wanted - names)}")
        if any(Path(n).name.startswith('.env') or n.endswith(('.so', '.dylib', '.log', '.dump'))
               or n.endswith('/UiSmoke.class') for n in names):
            raise ValueError("Unexpected platform, local data or test harness inside application")
        for name in wanted:
            if not name.endswith('.dll'):
                continue
            data = jar.read(name)
            offset = struct.unpack_from('<I', data, 60)[0]
            if data[:2] != b'MZ' or data[offset:offset+6] != b'PE\0\0\x64\x86':
                raise ValueError(f"Expected Win64 x86 DLL: {name}")


def build(root, revision, out):
    app, = (root/'target').glob('*-shaded.jar')
    entries = {
        'lib/skillmatch.jar': app.read_bytes(),
        'lib/check.jar': (root/'target/check.jar').read_bytes(),
        'Check-UI.cmd': (root/'scripts/windows/Check-UI.cmd').read_text(encoding='ascii')
                        .replace('\n', '\r\n').encode('ascii'),
        'README.md': (root/'docs/windows-ui-smoke.md').read_bytes(),
        'REVISION.txt': (revision + '\n').encode('ascii'),
    }
    check_jar(entries['lib/skillmatch.jar'])
    with zipfile.ZipFile(io.BytesIO(entries['lib/check.jar'])) as jar:
        if 'com/dgut/skillmatch/ui/UiSmoke.class' not in jar.namelist():
            raise ValueError("Missing check entry point")
    entries['SHA256SUMS'] = ''.join(
        f'{hashlib.sha256(body).hexdigest()}  {name}\n' for name, body in entries.items()
    ).encode('ascii')
    with zipfile.ZipFile(out, 'x', compression=zipfile.ZIP_DEFLATED) as archive:
        for name, body in entries.items():
            archive.writestr('SkillMatch-UI/' + name, body)
    with zipfile.ZipFile(out) as archive:
        if archive.testzip() is not None:
            raise ValueError("Archive CRC failed")
    print(f'{hashlib.sha256(out.read_bytes()).hexdigest()}  {out}')


if __name__ == '__main__':
    build(Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3]))
