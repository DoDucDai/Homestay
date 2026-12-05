"""Seed bundled knowledge using only the portable Python standard library."""
import importlib.util
import json
import os
from pathlib import Path

root = Path(__file__).resolve().parent / 'app'


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


if __name__ == '__main__':
    service = load('homestay_local_rag', root / 'ai-rag/app/server.py')
    service.initialize()
    importer = load('homestay_local_import', root / 'ai-rag/import-knowledge.py')
    bundle = json.loads((root / 'ai-rag/knowledge/published.json').read_text(encoding='utf-8'))
    if bundle.get('schema') != 1:
        raise ValueError('Unsupported knowledge bundle')
    importer.publish(Path(os.environ['AI_RAG_DB_PATH']), bundle['documents'])
    print('Local knowledge ready.')
