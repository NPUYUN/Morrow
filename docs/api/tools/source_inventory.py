"""Read Spring mapping annotations without claiming a running service."""
import os
import re
from pathlib import Path

def backend_sources(root, suffix='.java'):
    """Skip Maven build trees, including temporary Java copies used by concurrent tests."""
    backend = root / 'backend'
    files = []
    for directory, children, names in os.walk(backend):
        path = Path(directory)
        if 'src' not in path.relative_to(backend).parts:
            children[:] = [child for child in children if child != 'target']
        files.extend(path / name for name in names if name.endswith(suffix))
    return sorted(files, key=lambda path: path.relative_to(root).as_posix())

def mapping_paths(args):
    if not args:return ['']
    m=re.search(r'(?:value|path)\s*=\s*(\{[^}]*\}|"[^"]*")',args,re.S)
    text=m.group(1) if m else args.split('produces=')[0].split('consumes=')[0]
    paths=re.findall(r'"([^"]*)"',text)
    return paths or ['']
def scan(root):
    rows=[]
    # Path ordering is case-insensitive on WindowsPath but case-sensitive on PosixPath.
    # Sort normalized strings explicitly so generated evidence is byte-stable on both.
    for f in backend_sources(root, 'Controller.java'):
        if '/controller/' not in f.as_posix():continue
        s=f.read_text(encoding='utf-8');cls=s.find('public class ')
        if cls<0:continue
        bases=list(re.finditer(r'@RequestMapping(?:\(([^)]*)\))?',s[:cls],re.S))
        base=mapping_paths(bases[-1].group(1)) if bases else ['']
        prefix=f.relative_to(root).parts[1].replace('-','_')
        for m in re.finditer(r'@(Get|Post|Put|Delete|Patch|Request)Mapping(?:\(([^)]*)\))?',s[cls:],re.S):
            args=m.group(2) or ''
            methods=[m.group(1).upper()] if m.group(1)!='Request' else (re.findall(r'RequestMethod\.(GET|POST|PUT|PATCH|DELETE)',args) or ['ANY'])
            tail=s[cls+m.end():cls+m.end()+1800]
            decl=re.search(r'public\s+([^\n{]+?)\s+(\w+)\s*\(([\s\S]*?)\)\s*\{',tail)
            if not decl:continue
            for b in base:
                for path in mapping_paths(args):
                    url=re.sub('/+','/',f'/{prefix}/{b.strip("/")}/{path.strip("/")}').rstrip('/')
                    for method in methods:
                        rows.append(dict(method=method,path=url,source=f.relative_to(root).as_posix(),line=s[:cls+m.start()].count('\n')+1,handler=decl.group(2),signature=re.sub(r'\s+',' ',decl.group(0))[:700]))
    return rows
