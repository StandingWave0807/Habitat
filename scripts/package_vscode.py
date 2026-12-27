"""Package only reviewed extension files and the writing contract also bundled by JetBrains."""
import json
from pathlib import Path
from tempfile import NamedTemporaryFile
from zipfile import ZipFile, ZIP_DEFLATED
from xml.etree import ElementTree as xml
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'vscode'
CONTRACT = ROOT / 'src/META-INF/habitat-writing.json'
EVIDENCE = ROOT / 'src/META-INF/habitat-evidence.json'
FILES = ('package.json', 'package.nls.json', 'package.nls.zh-cn.json', 'extension.js',
         'core.js', 'evidence.js', 'trail.js', 'storage.js', 'codex.js', 'README.md')


def build():
    package = json.loads((SOURCE/'package.json').read_text('utf8'))
    version = package['version']
    if xml.parse(ROOT/'src/META-INF/plugin.xml').findtext('version') != version:
        raise ValueError('The two IDE packages must use the same version')
    tool, = package['contributes']['languageModelTools']
    schema = json.loads(CONTRACT.read_text('utf8'))['schema']
    if schema['properties']['notes'] != tool['inputSchema']['properties']['notes']:
        raise ValueError('Mismatched writing schema')
    labels = json.loads((SOURCE/'package.nls.json').read_text('utf8'))
    if set(labels) != set(json.loads((SOURCE/'package.nls.zh-cn.json').read_text('utf8'))):
        raise ValueError('Localization keys differ')
    manifest = f'''<?xml version="1.0" encoding="utf-8"?>
<PackageManifest Version="2.0.0" xmlns="http://schemas.microsoft.com/developer/vsx-schema/2011">
  <Metadata>
    <Identity Language="en-US" Id="{package['name']}" Version="{version}" Publisher="{package['publisher']}"/>
    <DisplayName>Habitat</DisplayName>
    <Description xml:space="preserve">{escape(labels['description'])}</Description>
    <Tags>habitat,documentation,codex</Tags><Categories>Other</Categories><GalleryFlags>Public</GalleryFlags>
    <Properties>
      <Property Id="Microsoft.VisualStudio.Code.Engine" Value="{package['engines']['vscode']}"/>
      <Property Id="Microsoft.VisualStudio.Code.ExtensionKind" Value="workspace"/>
      <Property Id="Microsoft.VisualStudio.Code.ExecutesCode" Value="true"/>
      <Property Id="Microsoft.VisualStudio.Code.ExtensionDependencies" Value=""/>
      <Property Id="Microsoft.VisualStudio.Code.ExtensionPack" Value=""/>
    </Properties>
  </Metadata>
  <Installation><InstallationTarget Id="Microsoft.VisualStudio.Code"/></Installation>
  <Dependencies/>
  <Assets>
    <Asset Type="Microsoft.VisualStudio.Code.Manifest" Path="extension/package.json" Addressable="true"/>
    <Asset Type="Microsoft.VisualStudio.Services.Content.Details" Path="extension/README.md" Addressable="true"/>
  </Assets>
</PackageManifest>'''
    types = '''<?xml version="1.0" encoding="utf-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="json" ContentType="application/json"/>
  <Default Extension="js" ContentType="application/javascript"/>
  <Default Extension="md" ContentType="text/markdown"/>
  <Default Extension="vsixmanifest" ContentType="text/xml"/>
</Types>'''
    xml.fromstring(types)
    xml.fromstring(manifest)
    target = ROOT/'build'/f'Habitat-{version}.vsix'
    target.parent.mkdir(exist_ok=True)
    with NamedTemporaryFile(dir=target.parent, suffix='.tmp', delete=False) as file:
        tmp = Path(file.name)
    try:
        with ZipFile(tmp, 'w', ZIP_DEFLATED) as archive:
            archive.writestr('extension.vsixmanifest', manifest)
            archive.writestr('[Content_Types].xml', types)
            for name in FILES:
                archive.write(SOURCE/name, 'extension/'+name)
            archive.write(CONTRACT, 'extension/'+CONTRACT.name)
            archive.write(EVIDENCE, 'extension/'+EVIDENCE.name)
        with ZipFile(tmp) as archive:
            if archive.testzip() or any(archive.read('extension/'+f.name) != f.read_bytes() for f in (CONTRACT, EVIDENCE)):
                raise ValueError('VSIX validation failed')
        tmp.replace(target)
    finally:
        tmp.unlink(missing_ok=True)
    return target


if __name__ == '__main__':
    print(build())
