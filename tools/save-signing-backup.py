#!/usr/bin/env python3
"""Save existing local signing credentials. Never installs apps or replaces keys."""
import argparse
import hashlib
import os
import pathlib
import re
import shutil
import subprocess
import tempfile
import time
import zipfile

NAMES = ('readaloud.p12', 'key-password', 'certificate-sha256')
NOTICE = ('PRIVATE SIGNING BACKUP\n\n'
          'Contains the permanent FW Read Aloud signing key, its password, and its public certificate fingerprint.\n'
          'Keep this archive in private storage. Do not upload it to a public repository or send it in chat.\n'
          'The password is included for recovery, so the archive itself must be kept private.\n'
          'Restoring an app update requires this original signing identity.\n')

def credentials(source):
    source = pathlib.Path(source)
    if any(not (source / name).is_file() for name in NAMES):
        raise ValueError('The original signing files were not found on this phone. GitHub secrets cannot be downloaded; no replacement key will be generated.')
    values = {name: (source / name).read_bytes() for name in NAMES}
    pin = values['certificate-sha256'].decode('ascii').strip()
    if not re.fullmatch('[a-f0-9]{64}', pin) or not values['key-password'].strip():
        raise ValueError('The saved signing details are incomplete. Original files were left unchanged.')
    if not shutil.which('keytool'):
        raise ValueError('Java keytool is needed to verify the saved key. It is installed by the signing setup.')
    result = subprocess.run(['keytool', '-exportcert', '-keystore', str(source / 'readaloud.p12'),
        '-storepass:file', str(source / 'key-password'), '-alias', 'readaloud'], capture_output=True)
    if result.returncode or hashlib.sha256(result.stdout).hexdigest() != pin:
        raise ValueError('The saved key, password and certificate do not match. Original files were left unchanged.')
    return values

def destination():
    downloads = pathlib.Path.home() / 'storage' / 'downloads'
    if not (downloads.is_dir() and os.access(downloads, os.W_OK)) and shutil.which('termux-setup-storage'):
        print('Allow Termux storage access if Android asks. This only saves a signing backup.', flush=True)
        subprocess.run(['termux-setup-storage'], check=False)
        for _ in range(30):
            if downloads.is_dir() and os.access(downloads, os.W_OK):
                break
            time.sleep(1)
    if downloads.is_dir() and os.access(downloads, os.W_OK):
        return downloads
    private = pathlib.Path.home() / 'FW-ReadAloud'
    print('Downloads is unavailable. Saving the backup in Termux private storage instead.', flush=True)
    return private

def matches(path, values):
    try:
        with zipfile.ZipFile(path) as archive:
            return set(archive.namelist()) == set(NAMES) | {'README.txt'} and all(archive.read(n) == values[n] for n in NAMES)
    except (OSError, ValueError, zipfile.BadZipFile, KeyError):
        return False

def save_backup(source, folder=None):
    values = credentials(source)
    folder = pathlib.Path(folder) if folder is not None else destination()
    folder.mkdir(parents=True, exist_ok=True)
    standard = folder / 'FW-ReadAloud-Signing-Backup.zip'
    if standard.is_file() and matches(standard, values):
        return standard
    descriptor, temporary = tempfile.mkstemp(prefix='.fw-readaloud-backup-', suffix='.zip', dir=folder)
    os.close(descriptor)
    temporary = pathlib.Path(temporary)
    try:
        with zipfile.ZipFile(temporary, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
            for name, data in values.items():
                archive.writestr(name, data)
            archive.writestr('README.txt', NOTICE)
        if not matches(temporary, values):
            raise ValueError('Backup verification failed. Original files were left unchanged.')
        # Exclusive creation preserves an existing backup, even if another process races us.
        target = standard
        while True:
            try:
                output = target.open('xb')
                break
            except FileExistsError:
                target = folder / ('FW-ReadAloud-Signing-Backup-' + os.urandom(4).hex() + '.zip')
        try:
            with output, temporary.open('rb') as input_file:
                shutil.copyfileobj(input_file, output)
                output.flush()
                os.fsync(output.fileno())
            if not matches(target, values):
                raise ValueError('The saved backup did not verify.')
        except BaseException:
            target.unlink(missing_ok=True)
            raise
        return target
    finally:
        temporary.unlink(missing_ok=True)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=pathlib.Path, default=pathlib.Path.home() / '.fw-signing' / 'readaloud')
    parser.add_argument('--destination', type=pathlib.Path)
    args = parser.parse_args()
    os.umask(0o077)
    try:
        saved = save_backup(args.source, args.destination)
    except (ValueError, OSError, UnicodeError) as error:
        raise SystemExit('Backup not saved: ' + str(error))
    print('Signing backup saved and verified: ' + str(saved))
    print('Keep this ZIP private: it contains the signing key and its password.')

if __name__ == '__main__':
    main()
