"""Offline source-distribution checks. No cloud, database or runtime fixture imports."""
import ast
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

HERE = Path(__file__).resolve().parents[1]


def load_generator():
    spec = importlib.util.spec_from_file_location("prepare_r6_source_test", HERE / "prepare_r6_transactions.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class R6SourceDistributionTest(unittest.TestCase):
    def test_generation_dependency_closure_is_versioned(self):
        module = load_generator()
        seal = {'schema': 'morrow-r6-test-scope-v1', 'mode': 'TEST', 'release': 'offline-r6-unit',
                'artifactSHA256': {name: '0'*64 for name in ('order','payment','user','product','gateway')}}
        output, inputs = module.build(seal)
        self.assertEqual(14, len(output))
        self.assertEqual(12, len(inputs))
        self.assertEqual(9, sum(name.startswith('cloud_r6_') for name in output))
        for name, source in output.items():
            tree = ast.parse(source, filename=name)
            for node in ast.walk(tree):
                imported = ([alias.name.split('.')[0] for alias in node.names] if isinstance(node, ast.Import)
                            else [node.module.split('.')[0]] if isinstance(node, ast.ImportFrom) and node.module else [])
                for dependency in imported:
                    if dependency.startswith('cloud_'):
                        self.assertIn(dependency+'.py', output, (name, dependency))
        self.assertTrue((module.TEMPLATES/'paid-cancel-baseline.java.txt').is_file())

    def test_clean_source_tree_generates_without_ignored_runtime_files(self):
        with tempfile.TemporaryDirectory(prefix='morrow-r6-source-') as folder:
            root = Path(folder)
            linux = root/'infra/linux'
            linux.mkdir(parents=True)
            shutil.copy2(HERE/'prepare_r6_transactions.py', linux)
            shutil.copytree(HERE/'templates/r6', linux/'templates/r6')
            self.assertFalse((root/'infra/local/.runtime').exists())
            command = [sys.executable, '-B', str(linux/'prepare_r6_transactions.py')]
            dry = subprocess.run(command+['--check'], cwd=root, capture_output=True, text=True, encoding='utf8')
            self.assertEqual(0, dry.returncode, dry.stderr)
            seal = root/'seal.json'
            seal.write_text(json.dumps({'schema':'morrow-r6-test-scope-v1','mode':'TEST','release':'offline-r6-unit',
                                        'artifactSHA256':{name:'0'*64 for name in ('order','payment','user','product','gateway')}}))
            destination = root/'generated'
            run = subprocess.run(command+['--seal',str(seal),'--output-dir',str(destination)],cwd=root,
                                 capture_output=True,text=True,encoding='utf8')
            self.assertEqual(0, run.returncode, run.stderr)
            index = json.loads((destination/'r6-script-index.json').read_text(encoding='utf8'))
            self.assertEqual(14, len(index['scriptSHA256']))
            self.assertEqual(5, len(index['runtimeDependencies']))
            self.assertFalse((root/'infra/local/.runtime').exists())
            for name, expected in index['scriptSHA256'].items():
                blob=(destination/name).read_bytes()
                self.assertEqual(expected,hashlib.sha256(blob).hexdigest())
                self.assertNotIn(b'\r\n',blob)


if __name__=='__main__':
    unittest.main()
