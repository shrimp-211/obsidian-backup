"""List supported Minecraft targets for CI, or check a built loader and its embedded engine."""

import io
import json
from pathlib import Path
import re
import sys
import tomllib
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
TARGETS = json.loads((ROOT / 'gradle/minecraft.json').read_text())
ENTRY_POINTS = {
    'fabric': 'fabric/ObsidianBackupFabric',
    'bukkit': 'bukkit/ObsidianBackupPlugin',
    'forge': 'forge/ObsidianBackupForge',
    'neoforge': 'ObsidianBackupMod',
}


def matrix():
    for mc, spec in TARGETS.items():
        build = "mc26.2" if spec["java_version"] == 25 else "."
        for loader in ENTRY_POINTS:
            if loader in ('forge', 'neoforge') and not spec.get(loader + '_version'):
                continue
            yield dict(mc=mc, loader=loader, module='mod-neoforge' if loader == 'neoforge' else loader,
                       java=spec['java_version'], build=build)


def ci_matrix():
    # Fabric and Bukkit share the toolchain, common tests and Maven downloads.
    # Keep ForgeGradle and NeoGradle in separate jobs because of their memory needs.
    for row in matrix():
        if row['loader'] == 'bukkit':
            continue
        yield row


def check_class(jar, name, java):
    path = 'com/obsidian/backup/' + name + '.class'
    version = int.from_bytes(jar.read(path)[6:8], 'big')
    if version != java + 44:
        raise ValueError(f'{path} targets Java {version - 44}, expected Java {java}')


def verify(mc, loader):
    row = next(t for t in matrix() if t['mc'] == mc and t['loader'] == loader)
    directory = ROOT / row['build'] / row['module'] / 'build/libs'
    # Select the requested version even after multiple local builds.
    jars = [p for p in directory.glob(f'*-{mc}-*.jar') if not p.name.endswith('-sources.jar')]
    if len(jars) != 1:
        raise ValueError(f'Expected one {loader} JAR for {mc}, got {jars}')
    with ZipFile(jars[0]) as jar:
        java = row['java']
        check_class(jar, ENTRY_POINTS[loader], java)
        engine = 'common/EmbeddedBackupEngine'
        if loader == 'fabric':
            meta = json.loads(jar.read('fabric.mod.json'))
            if (meta['depends']['minecraft'] != mc or meta['depends']['java'] != f'>={java}'
                    or meta['depends']['fabricloader'] != '>=' + TARGETS[mc]['fabric_loader']):
                raise ValueError(f"Incorrect Fabric dependencies: {meta['depends']}")
            common = next(j['file'] for j in meta['jars'] if '/common-' in j['file'])
            with ZipFile(io.BytesIO(jar.read(common))) as embedded:
                check_class(embedded, engine, java)
        else:
            check_class(jar, engine, java)
            if loader == 'bukkit':
                meta = jar.read('plugin.yml').decode()
                if not re.search(r'^  obackup:\n    aliases: \[ob\]$', meta, re.M):
                    raise ValueError('Missing /obackup command or /ob alias in plugin.yml')
                api = '.'.join(mc.split('.')[:2])
                if f'api-version: "{api}"' not in meta or not re.search(r'^version: ' + re.escape(mc) + '-', meta, re.M):
                    raise ValueError(f'Unexpected plugin.yml for {mc}')
            else:
                path = 'mods.toml' if loader == 'forge' else 'neoforge.mods.toml'
                meta = tomllib.loads(jar.read('META-INF/' + path).decode())
                deps = meta['dependencies']['obsidian_backup']
                target = next(d['versionRange'] for d in deps if d['modId'] == 'minecraft')
                if target != f'[{mc}]':
                    raise ValueError(f'Unexpected Minecraft range: {target}')
    print(f'OK {jars[0].name} (Java {java})')


if __name__ == '__main__':
    if sys.argv[1:] == ['--matrix']:
        print(json.dumps({'include': list(ci_matrix())}, separators=(',', ':')))
    else:
        verify(*sys.argv[1:])
