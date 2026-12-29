#!/usr/bin/env python3
"""Verify the downloaded APK with Android's official apksigner implementation."""
import pathlib
import re
import subprocess
import sys

def verify(apk, expected):
    if not re.fullmatch(r'[a-f0-9]{64}', expected):
        raise ValueError('Invalid permanent signer pin')
    if not pathlib.Path(apk).is_file():
        raise ValueError('APK is missing')
    result = subprocess.run(['apksigner', 'verify', '--verbose', '--print-certs', str(apk)],
                            check=True, text=True, capture_output=True)
    pins = re.findall(r'^Signer #[0-9]+ certificate SHA-256 digest: ([a-f0-9]{64})$', result.stdout, re.M)
    if pins != [expected]:
        raise ValueError('APK signer does not match the permanent signing identity')
    print('Android APK signature verified; permanent signer matches.')

if __name__ == '__main__':
    try:
        if len(sys.argv) != 3:
            raise ValueError('Usage: verify-apk.py APP.apk EXPECTED_CERTIFICATE_SHA256')
        verify(sys.argv[1], sys.argv[2])
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        raise SystemExit('APK verification failed: ' + str(error))
