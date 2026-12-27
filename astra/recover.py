"""Restore the .29 smali before running the normal integration on the 1.3 fallback."""
from hashlib import sha256
import lzma
from pathlib import Path
import subprocess
import sys

# Fingerprint of all five smali trees decoded with Apktool 2.12.1 from gm-1.0.29.
PRISTINE = 'c39813daf44071dc1974f44b1ec1994106d2f3e1f045ca488f605896e201d84d'


def fingerprint(root):
    digest = sha256()
    for path in sorted(root.glob('smali*/**/*.smali')):
        digest.update(path.relative_to(root).as_posix().encode() + b'\0')
        digest.update(sha256(path.read_bytes()).digest())
    return digest.hexdigest()


def recover(root):
    delta = Path(__file__).with_name('restore-1.3.patch.xz')
    subprocess.run(['patch', '--silent', '--batch', '--forward', '--fuzz=0', '-p1'],
                   cwd=root, input=lzma.decompress(delta.read_bytes()), check=True)
    if fingerprint(root) != PRISTINE:
        raise ValueError('Restored editor sources differ from gm-1.0.29')
    print('Recovered all five gm-1.0.29 smali trees from Astra 1.3.')


if __name__ == '__main__':
    recover(Path(sys.argv[1]))
