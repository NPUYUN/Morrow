"""Private fixture-file boundary shared by Windows and the Linux release lifecycle."""
import os
from pathlib import Path
import platform

def is_private_runtime_file(filename,root):
 filename=Path(filename).resolve(strict=True)
 if filename.is_relative_to((Path(root)/'infra/local/.runtime').resolve()):return True
 declared=os.environ.get('MORROW_DEPLOYMENT_RUNTIME_ROOT')
 if platform.system()!='Linux' or not declared:return False
 runtime=Path(declared).resolve(strict=True)
 return runtime!=Path('/srv/morrow') and runtime.is_relative_to(Path('/srv/morrow')) and not runtime.is_relative_to(Path(root).resolve()) and (filename.is_relative_to(runtime) or filename.is_relative_to(Path('/etc/morrow'))) and filename.stat().st_mode&0o077==0
