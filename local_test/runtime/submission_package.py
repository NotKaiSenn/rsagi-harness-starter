"""Validate and stage a participant archive without executing its contents."""
from __future__ import annotations
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import shutil
import stat
import tempfile
import zipfile

MAX_FILES = 2000
MAX_BYTES = 200 * 1024 * 1024
MAX_FILE_BYTES = 64 * 1024 * 1024
RESERVED = {'CON', 'PRN', 'AUX', 'NUL', *(f'COM{x}' for x in range(1, 10)), *(f'LPT{x}' for x in range(1, 10))}

class InvalidSubmission(ValueError):
    pass

def safe_name(name: str) -> PurePosixPath:
    if not name or '\\' in name or '\x00' in name or name.startswith('/'):
        raise InvalidSubmission('invalid path')
    parts = name.rstrip('/').split('/')
    if any(not p or p in ('.', '..') or ':' in p or p[-1] in ('.', ' ') or p.split('.')[0].upper() in RESERVED for p in parts):
        raise InvalidSubmission('invalid path component')
    if any(len(p) > 200 for p in parts) or len(name) > 1000:
        raise InvalidSubmission('path too long')
    return PurePosixPath(*parts)

def stage_submission(archive: Path, destination: Path, expected_sha256: str) -> dict:
    """Stage immutable ZIP by digest; reject unsafe names, links and oversized files.

    The caller must supply a fresh destination in an organizer-owned workspace.
    This performs no execution and does not make code safe to run on the host.
    """
    archive, destination = Path(archive), Path(destination)
    if destination.exists(): raise InvalidSubmission('destination already exists')
    with archive.open('rb') as raw:
        h=hashlib.sha256()
        while chunk:=raw.read(1024*1024):h.update(chunk)
        digest=h.hexdigest()
        if digest != expected_sha256: raise InvalidSubmission('archive digest mismatch')
        raw.seek(0)
        try:
            with zipfile.ZipFile(raw) as z:
                items=z.infolist()
                if not items or len(items)>MAX_FILES: raise InvalidSubmission('invalid file count')
                seen=set(); total=0; entries=[]
                for item in items:
                    path=safe_name(item.filename)
                    key=str(path).casefold()
                    if key in seen: raise InvalidSubmission('duplicate path')
                    seen.add(key)
                    mode=(item.external_attr >> 16) & 0xffff
                    if stat.S_ISLNK(mode) or (stat.S_IFMT(mode) not in (0,stat.S_IFREG,stat.S_IFDIR)):
                        raise InvalidSubmission('links or special files are not allowed')
                    if item.flag_bits & 1: raise InvalidSubmission('encrypted archive is not supported')
                    if item.file_size>MAX_FILE_BYTES: raise InvalidSubmission('file too large')
                    total+=item.file_size
                    if total>MAX_BYTES: raise InvalidSubmission('archive expands beyond limit')
                    entries.append((item,path))
                destination.parent.mkdir(parents=True, exist_ok=True)
                tmp=Path(tempfile.mkdtemp(prefix='.submission-',dir=destination.parent))
                try:
                    for item,path in entries:
                        target=tmp.joinpath(*path.parts)
                        if item.is_dir(): target.mkdir(parents=True,exist_ok=True); continue
                        target.parent.mkdir(parents=True,exist_ok=True)
                        with z.open(item) as src, target.open('xb') as out:
                            count=0
                            while chunk:=src.read(1024*1024):
                                count+=len(chunk)
                                if count>item.file_size or count>MAX_FILE_BYTES: raise InvalidSubmission('invalid expanded size')
                                out.write(chunk)
                            if count!=item.file_size: raise InvalidSubmission('invalid expanded size')
                    manifest_path=tmp/'submission.json'
                    if not manifest_path.is_file() or manifest_path.stat().st_size>65536: raise InvalidSubmission('root submission.json required')
                    try: manifest=json.loads(manifest_path.read_text(encoding='utf-8'))
                    except (ValueError,UnicodeError) as e: raise InvalidSubmission('invalid manifest') from e
                    if not isinstance(manifest,dict) or manifest.get('manifest_version')!=1 or manifest.get('api_version')!='0.3.0':
                        raise InvalidSubmission('unsupported manifest or API version')
                    argv=manifest.get('entrypoint')
                    if not isinstance(argv,list) or not 2<=len(argv)<=32 or any(not isinstance(s,str) or not s or len(s)>1024 or '\x00' in s for s in argv):
                        raise InvalidSubmission('entrypoint must be a Python argument list')
                    if argv[0] not in ('python','python3','py') or (argv[0]=='py' and argv[1]=='-3' and len(argv)<3):
                        raise InvalidSubmission('only Python Harness entrypoints are supported')
                    os.rename(tmp,destination)
                except BaseException:
                    shutil.rmtree(tmp,ignore_errors=True)
                    raise
        except (zipfile.BadZipFile,RuntimeError,NotImplementedError) as e:
            raise InvalidSubmission('invalid or unsupported ZIP') from e
    return {'digest':digest,'files':len(items),'expanded_bytes':total,'entrypoint':argv}
