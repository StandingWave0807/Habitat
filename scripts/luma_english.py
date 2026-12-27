"""Build the English Luma example from the same Python files as the original."""
import hashlib
import json
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SAMPLE = ROOT / 'example-luma'
DOCS = {
    'app.py': 'Display the selected photo, optionally forcing a refresh.',
    'images/loader.py': 'Use the cache unless the caller requests a refresh.',
    'images/network.py': 'Read the image bytes from the remote URL.',
}


def example():
    original = {path.relative_to(SAMPLE).as_posix(): path.read_text('utf8')
                for pattern in ('*.py', 'images/*.py') for path in sorted(SAMPLE.glob(pattern))}
    files = original.copy()
    for path, text in DOCS.items():
        lines = files[path].splitlines(keepends=True)
        index, = [i for i, line in enumerate(lines) if line.strip().startswith('"""')]
        lines[index] = f'    """{text}"""\n'
        files[path] = ''.join(lines)

    def digest(code, link):
        snippet = '\n'.join(code.splitlines()[link['first'] - 1:link['last']])
        return hashlib.sha256(snippet.encode('utf8')).hexdigest()

    def update(link):
        if {'path', 'first', 'last', 'digest'} <= link.keys():
            path = link['path']
            if link['digest'] != digest(original[path], link):
                raise ValueError(f"Outdated reference in {path} at line {link['first']}")
            link['digest'] = digest(files[path], link)
        return link

    for name in ('atlas.json', 'project.hab'):
        data = json.loads((SAMPLE / 'en' / name).read_text('utf8'), object_hook=update)
        files['.habitat/' + name] = json.dumps(data, indent=2, ensure_ascii=False) + '\n'
    return files


if __name__ == '__main__':
    files = example()
    if len(sys.argv) == 2:
        # The IDE fixture creates an empty sample directory before invoking this script.
        destination = Path(sys.argv[1])
        for name, data in files.items():
            target = destination / name
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open('x', encoding='utf8', newline='\n') as file:
                file.write(data)
    else:
        output = ROOT / 'build' / 'Luma-English.zip'
        output.parent.mkdir(exist_ok=True)
        with zipfile.ZipFile(output, 'w', zipfile.ZIP_DEFLATED) as archive:
            for name, data in files.items():
                archive.writestr('Luma/' + name, data)
        print(output)
