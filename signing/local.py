"""Local C2 Link builds. Only the explicit publish command writes to GitHub."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import plistlib
import re
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
REPO = 'benchan777/c2-link'
APPS = ('android', 'mac')
CACHE = Path(os.environ.get('C2_CACHE', ROOT.parent / 'c2-build-cache')).resolve()


def run(*args, cwd=ROOT):
    subprocess.run(args, cwd=cwd, check=True)


def output(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True).strip()


def gh(*args):
    return output('gh', 'release', *args, '--repo', REPO)


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def revision():
    require(not output('git', 'status', '--porcelain'), 'Commit changes before building.')
    return output('git', 'rev-parse', 'HEAD')


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def fingerprint(app, ref='HEAD', checks=True):
    paths = ['mac','km'] if app == 'mac' else ['km','android/src/main', 'android/build.gradle',
             'android/settings.gradle', 'android/gradle.properties', 'android/release.pro']
    if checks:
        paths += (['tests', 'signing/mac-checks.sh'] if app == 'mac'
                  else ['android/src/test', 'android/ci/verify.py', 'signing/android-checks.py'])
    tree = output('git', 'ls-tree', '-r', ref, '--', *paths)
    if app == 'mac':
        tree = '\n'.join(line for line in tree.splitlines()
                         if ('\ttests/' not in line or line.endswith(('.swift', '.m')))
                         and (checks or ('\tmac/linux/' not in line and not line.endswith('\tmac/build.sh'))))
    require(tree, 'Missing source tree for ' + app)
    return hashlib.sha256(tree.encode()).hexdigest()


def changed():
    # Each platform has its own most recent published baseline.
    releases = json.loads(gh('list', '--exclude-drafts', '--exclude-pre-releases',
                            '--limit', '100', '--json', 'tagName'))
    baseline = {}
    for release in releases:
        tag = release['tagName']
        if not re.fullmatch(r'v\d+\.\d+\.\d+', tag):
            continue
        data = json.loads(gh('view', tag, '--json', 'assets,targetCommitish'))
        for app in APPS:
            if app not in baseline and any(a['name'].startswith('C2-Link-'+app.title()+'-')
                                           for a in data['assets']):
                ref = data['targetCommitish']
                baseline[app] = ref if re.fullmatch('[0-9a-f]{40}', ref) else 'refs/tags/'+tag
        if len(baseline) == len(APPS):
            break
    return [a for a in APPS if a not in baseline or
            fingerprint(a, baseline[a], False) != fingerprint(a, checks=False)]


def version(app):
    if app == 'mac':
        return plistlib.loads((ROOT/'mac/Info.plist').read_bytes())['CFBundleShortVersionString']
    return re.search(r'versionName\s+"([^"]+)"', (ROOT/'android/build.gradle').read_text())[1]


def artifact(app):
    name = 'C2-Link-Mac-'+version(app)+'.zip' if app == 'mac' else 'android-unsigned.apk'
    folder = CACHE/app
    if app == 'mac':
        sdk = os.environ.get('C2_MAC_SDK_VERSION', '26.1' if sys.platform == 'darwin' else '27.0')
        require(sdk in ('27.0', '26.1'), 'Unsupported macOS SDK')
        folder = folder/('sdk-'+sdk)
    return folder/fingerprint(app)/name


def cached(path):
    stamp = path.with_suffix('.sha256')
    return path.is_file() and stamp.is_file() and digest(path) == stamp.read_text().strip()


def build(app, offline, rebuild):
    dest = artifact(app)
    if not rebuild and cached(dest):
        print('Reusing verified build', dest)
        return
    dest.parent.mkdir(parents=True, exist_ok=True)
    if app == 'android':
        if not shutil.which('aapt'):
            sdk = Path(os.environ.get('ANDROID_HOME', ''))
            tools = sorted(sdk.glob('build-tools/*/aapt'))
            require(tools, 'Set ANDROID_HOME or put aapt on PATH.')
            os.environ['PATH'] = str(tools[-1].parent) + os.pathsep + os.environ['PATH']
        run('gradle', '-p', 'android', 'testDebugUnitTest', 'assembleRelease',
            '--build-cache', '--console=plain', *(['--offline'] if offline else []))
        if not (ROOT/'android/build/compose-screens/monitor.png').exists():
            # Gradle can restore reports without the screenshots written by Robolectric.
            run('gradle', '-p', 'android', 'testDebugUnitTest', '--rerun',
                *(['--offline'] if offline else []))
        run(sys.executable, 'signing/android-checks.py')
        outputs = ROOT/'android/build/outputs'
        src, = (outputs/'apk/release').glob('*unsigned.apk')
        run(sys.executable, 'android/ci/verify.py', src)
        shutil.copyfile(outputs/'mapping/release/mapping.txt', dest.parent/'mapping.txt')
        shutil.copyfile(src, dest)
    else:
        require(sys.platform in ('darwin', 'linux'), 'Mac builds require Linux or macOS.')
        if sys.platform == 'linux':
            run('bash', 'mac/linux/host-tests.sh')
        else:
            run('bash', 'signing/mac-checks.sh')
        # Build in a fresh directory to exclude stale resources and objects.
        with tempfile.TemporaryDirectory() as tmp:
            shutil.copytree(ROOT/'mac', Path(tmp)/'mac', ignore=shutil.ignore_patterns('build'))
            shutil.copytree(ROOT/'km', Path(tmp)/'km')
            run('bash', 'mac/build.sh', cwd=tmp)
            shutil.copyfile(Path(tmp)/'mac/build'/dest.name, dest)
    dest.with_suffix('.sha256').write_text(digest(dest)+'\n')
    print('Verified build', dest)


def prepare(folder, apps, tag, commit):
    files = [artifact(a) for a in apps]
    for path in files:
        require(cached(path), f'Missing or modified build at {path}')
    folder.mkdir(parents=True, exist_ok=False)
    packages = folder/'packages'
    packages.mkdir()
    (packages/'TAG').write_text(tag+'\n')
    run('bash', ROOT/'signing/sign.sh', *files, cwd=folder)
    (folder/'source.json').write_text(json.dumps(dict(commit=commit, apps=apps, tag=tag,
        sums=digest(packages/'SHA256SUMS'))))
    print('Signed locally in', packages)


def cleanup_release(folder, apps, tag):
    """Remove reproducible outputs only after the tag and downloads were verified."""
    def discard(base, name):
        path = base/name
        if not path.exists():
            return
        if path.resolve() != path or path.is_mount():
            print('Skipping linked or mounted path', path)
            return
        if path.is_dir():
            shutil.rmtree(path)
        else:
            path.unlink()

    for app in apps:
        if app not in APPS:
            raise ValueError('Unknown platform')
        build = ROOT/app/'build'
        if output('git', 'ls-files', '--', build):
            print('Skipping build directory containing tracked files', build)
            continue
        # Retain the pinned KM003C checkout and all dependency caches.
        for name in ('km/target', 'km/check', 'km/android', 'km/km003c-rust', 'km/libs', 'km/assets'):
            discard(build, name)
        if app == 'android':
            for name in ('compose-screens', 'generated', 'intermediates', 'kotlin', 'outputs',
                         'reports', 'robolectric-sdk', 'test-results', 'tmp'):
                discard(build, name)
            discard(folder, 'unsigned.apk')
        else:
            # The Mac build runs inside TemporaryDirectory. These are signing copies.
            discard(folder, 'mac.zip')
            discard(folder, 'C2 Link.app')

    # Only remove a clean upload worktree for this tag. Keep its Git branch.
    listing = output('git', 'worktree', 'list', '--porcelain')
    for record in listing.split('\n\n'):
        lines = record.splitlines()
        if 'branch refs/heads/signed-'+tag+'-upload' not in lines:
            continue
        stage = Path(lines[0].removeprefix('worktree '))
        if (not stage.is_absolute() or stage == ROOT or folder.is_relative_to(stage)
                or not (stage/'packages/TAG').is_file()
                or (stage/'packages/TAG').read_text().strip() != tag
                or output('git', '-C', stage, 'status', '--porcelain', '--ignored')):
            print('Keeping modified or unrecognized staging folder', stage)
            continue
        run('git', 'worktree', 'remove', stage)


def publish(folder, notes, commit, staged=False):
    manifest = json.loads((folder/'source.json').read_text())
    tag = manifest['tag']
    require(manifest['commit'] == commit and re.fullmatch(r'v\d+\.\d+\.\d+', tag),
            'Release source or tag mismatch')
    require(output('git', 'ls-remote', 'origin', 'refs/heads/main').split()[0] == commit,
            'Push the verified source to main first')
    require(manifest['apps'] and set(manifest['apps']) <= set(APPS), 'Invalid release platforms')
    require(ROOT != folder and ROOT not in folder.parents, 'Use a private preparation folder')
    packages = folder/'packages'
    sums = packages/'SHA256SUMS'
    require(digest(sums) == manifest['sums'], 'Checksum file changed')
    files = [sums]
    for app in manifest['apps']:
        ext = '.zip' if app == 'mac' else '.apk'
        path = packages/('C2-Link-'+app.title()+'-'+version(app)+ext)
        require(digest(path)+'  '+path.name in sums.read_text().splitlines(), 'Package changed')
        files.append(path)
    require(not output('git', 'ls-remote', 'origin', 'refs/tags/'+tag), 'Tag already exists')
    if not staged:
        require(notes.is_file() and notes.read_text().strip(), 'Missing release notes')
        gh('create', tag, '--draft', '--target', commit, '--title', 'C2 Link '+tag[1:],
           '--notes-file', notes, *files)
    draft = json.loads(gh('view', tag, '--json', 'isDraft,targetCommitish,assets,apiUrl'))
    require(draft['isDraft'] and draft['targetCommitish'] == commit and
            sorted(a['name'] for a in draft['assets']) == sorted(p.name for p in files),
            'Unexpected draft contents')
    if staged:
        # stage.yml already downloaded and compared every asset on the runner.
        release = json.loads(output('gh', 'api', f'repos/{REPO}/releases/' + draft['apiUrl'].rsplit('/', 1)[-1]))
        require(release['tag_name'] == tag and release['draft'] and
                {a['name']: a.get('digest') for a in release['assets']} ==
                {p.name: 'sha256:' + digest(p) for p in files}, 'Staged asset mismatch')
    else:
        with tempfile.TemporaryDirectory() as tmp:
            gh('download', tag, '--dir', tmp)
            for path in files:
                require(digest(Path(tmp)/path.name) == digest(path), 'Draft download mismatch')
    print(gh('edit', tag, '--draft=false', '--latest'))
    require(output('git', 'ls-remote', 'origin', 'refs/tags/'+tag).split()[0] == commit,
            'Check published tag')
    try:
        cleanup_release(folder, manifest['apps'], tag)
    except (OSError, subprocess.CalledProcessError) as error:
        print('Release published. Local cleanup incomplete.', error, file=sys.stderr)


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    for action in ('plan', 'build', 'prepare'):
        command = sub.add_parser(action)
        command.add_argument('platform', choices=(*APPS, 'both', 'auto'), default='auto', nargs='?')
        if action == 'build':
            command.add_argument('--offline', action='store_true')
            command.add_argument('--rebuild', action='store_true')
        if action == 'prepare':
            command.add_argument('--tag', required=True)
            command.add_argument('--out', type=Path, required=True)
    command = sub.add_parser('publish')
    command.add_argument('folder', type=Path)
    mode = command.add_mutually_exclusive_group(required=True)
    mode.add_argument('--notes', type=Path)
    mode.add_argument('--staged', action='store_true', help='Publish an existing verified stage.yml draft')
    args = parser.parse_args()
    commit = revision()
    if args.command == 'publish':
        return publish(args.folder.resolve(), args.notes.resolve() if args.notes else None, commit, args.staged)
    apps = changed() if args.platform == 'auto' else list(APPS) if args.platform == 'both' else [args.platform]
    if not apps:
        print('No app changes since release.')
        return
    for app in apps:
        print(app, version(app), 'cached' if cached(artifact(app)) else 'build required')
    if args.command == 'plan':
        return
    if args.command == 'build':
        run('bash', 'tests/run.sh')
        for app in apps:
            build(app, args.offline, args.rebuild)
    else:
        require(re.fullmatch(r'v\d+\.\d+\.\d+', args.tag), 'Expected vX.Y.Z')
        for app in apps:
            require(args.tag[1:] in (version(app), version(app)+'.0'), 'Version mismatch for '+app)
        folder = args.out.resolve()
        require(ROOT not in folder.parents, 'Choose an output directory outside the checkout.')
        prepare(folder, apps, args.tag, commit)


if __name__ == '__main__':
    main()
