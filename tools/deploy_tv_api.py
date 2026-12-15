#!/usr/bin/env python3
import os,subprocess,hashlib,shlex
from pathlib import Path
import argparse,tempfile
p=argparse.ArgumentParser(description='Deploy GenTV TV API with automatic rollback; uses existing SSH authentication.')
p.add_argument('--host',required=True);p.add_argument('--ssh-option',action='append',default=[])
a=p.parse_args()
remote=['-o','BatchMode=yes','-o','ConnectTimeout=15']
for option in a.ssh_option:remote+=['-o',option]
host=a.host
root=Path(__file__).resolve().parents[1]
output=tempfile.TemporaryDirectory(prefix='gentv-deploy-')
archive=Path(output.name)/'source.tar.gz'
source = root / 'server/wallpaper'
files = ['app.py', 'analytics.py', 'location.py', 'app_icons.py', 'extensions.py', 'extension_sync.py',
         'extensions', 'mobile.py', 'rate_limit.py', 'share_codes.py', 'backup.py', 'health.py',
         'retention.py', 'requirements.txt', 'deploy']
media = ['gentv-default.jpg', 'gentv-default-preview.jpg', 'catWallpaperLoop1080p.mp4',
         'catWallpaperLoop1080p-preview.jpg', 'arowanaWallpaperLoop1080p.mp4', 'arowanaWallpaperLoop1080p-preview.jpg']
# Production may already have optional media that is absent from a source checkout.
files.extend('media/' + name for name in media if (source / 'media' / name).is_file())
subprocess.run(['tar','-czf',str(archive),'-C',str(source),*files],check=True,env=dict(os.environ,COPYFILE_DISABLE='1'))
subprocess.run(['scp',*remote,str(archive),host+':/var/tmp/gentv-tv-api-source.tar.gz'],check=True)
sha=hashlib.sha256(archive.read_bytes()).hexdigest()
script='''set -eu
stage=$(mktemp -d /var/tmp/gentv-deploy.XXXXXX)
trap 'rm -rf "$stage"' EXIT
tar -xzf /var/tmp/gentv-tv-api-source.tar.gz -C "$stage"
sh "$stage/deploy/install-on-server.sh" /var/tmp/gentv-tv-api-source.tar.gz '''+shlex.quote(sha)+'\n'
subprocess.run(['ssh',*remote,host,'sh -s'],input=script,text=True,check=True)
